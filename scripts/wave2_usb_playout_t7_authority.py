#!/usr/bin/env python3
"""MW2P/v1 producer for a reviewed, instrumented DAC consumption fixture.

Reads physical T7 hardware counters only. A plain LRCLK, USB completion,
feedback or host elapsed time is NOT a source-frame consumption witness.
No device writes, counter reset, playback control or simulated CLI mode.
"""
import argparse
from dataclasses import dataclass
import json
from pathlib import Path
import re
import socket
import struct
import threading
import time

from wave2_tier2_t7_authority import (canonical_b64, exact_keys, finite,
                                      load_signer, reviewed_bytes)
from wave2_tier2_instrument_bridge import remaining, write_exact
from wave2_usb_playout_bridge import Lease, frame, parse_request, read_frame

# DIO16/17/18 count SOURCE_COMMIT, START, FAULT respectively; no clock output.
# DIO0..3: active-low supervised route A/B, interlock, healthy latch.
COUNTERS = ('DIO16_EF_READ_A', 'DIO17_EF_READ_A', 'DIO18_EF_READ_A')
CONFIG = {'STREAM_ENABLE': 0, **{f'DIO_EF_CLOCK{i}_ENABLE': 0 for i in range(3)},
          **{f'DIO{i}_EF_INDEX': 7 for i in (16, 17, 18)},
          **{f'DIO{i}_EF_ENABLE': 1 for i in (16, 17, 18)},
          **{f'DIO{i}_EF_ENABLE': 0 for i in range(4)}}
INPUT_MASK = 0x7000f
DEADLINE_S = 0.150
MAX_AGE_S = 1.5
MAX_LEASE_S = 1800  # no wrap acceptance, even at 384 kHz
MAX_COUNTER = 0xffffffff


def uint(value, maximum=MAX_COUNTER):
    if type(value) not in (int, float) or not 0 <= finite(value) <= maximum or int(value) != value:
        raise ValueError('invalid unsigned DAQ register')
    return int(value)


@dataclass(frozen=True)
class Fixture:
    scope_sha256: str
    serial: int
    firmware: float
    expires_unix: int
    port: int
    rate: int
    public_der: bytes
    usb_path: str
    vid: str
    pid: str
    usb_serial: str
    fixture_id: str
    expected_frames: int | None = None  # reviewed AD5545 reference only

    @classmethod
    def read(cls, raw):
        def unique(pairs):
            result = {}
            for k, v in pairs:
                if k in result:
                    raise ValueError('duplicate fixture field')
                result[k] = v
            return result
        obj = json.loads(raw, object_pairs_hook=unique)
        reference = obj.get('schema') == 'Michi/Wave2/T7PlayoutFixture/v2'
        exact_keys(obj, 'schema scope scope_sha256 serial firmware expires_unix port rate public_der_b64 usb_path vid pid usb_serial fixture_id' + (' expected_frames' if reference else ''))
        if reference:
            if obj['scope'] != 'NON_LISTENING_AD5545_REFERENCE_REVIEWED' or obj['rate'] != 8000 or                     type(obj['expected_frames']) is not int or not 1 <= obj['expected_frames'] <= 8000*1800:
                raise ValueError('invalid finite AD5545 reference run')
        elif obj['schema'] != 'Michi/Wave2/T7PlayoutFixture/v1' or obj['scope'] != 'NON_LISTENING_SOURCE_COMMIT_REVIEWED':
            raise ValueError('unreviewed measurement fixture')
        for k, pat in [('scope_sha256', r'[0-9a-f]{64}'), ('usb_path', r'[0-9]+-[0-9]+(?:\.[0-9]+)*'),
                       ('vid', r'[0-9a-f]{4}'), ('pid', r'[0-9a-f]{4}'),
                       ('usb_serial', r'[A-Za-z0-9._-]{1,128}'), ('fixture_id', r'[A-Za-z0-9._-]{1,128}')]:
            if not isinstance(obj[k], str) or not re.fullmatch(pat, obj[k]):
                raise ValueError('invalid reviewed identity')
        for k, lo, hi in [('serial',1,2**31-1), ('expires_unix',1,2**63-1), ('port',1024,65535), ('rate',8000,384000)]:
            if type(obj[k]) is not int or not lo <= obj[k] <= hi:
                raise ValueError('invalid fixture integer')
        if obj['expires_unix'] <= time.time() or finite(obj['firmware']) <= 0:
            raise ValueError('expired fixture or invalid firmware')
        return cls(obj['scope_sha256'],obj['serial'],obj['firmware'],obj['expires_unix'],obj['port'],obj['rate'],
                   canonical_b64(obj['public_der_b64'],256),obj['usb_path'],obj['vid'],obj['pid'],obj['usb_serial'],obj['fixture_id'],obj.get('expected_frames'))


def usb_identity(fixture):
    # Explicit reviewed Linux physical port, not auto discovery or a VID/PID guess.
    p = (Path('/sys/bus/usb/devices') / fixture.usb_path).resolve(strict=True)
    def read(name):
        return (p/name).read_text().strip()
    if (read('idVendor'),read('idProduct'),read('serial')) != (fixture.vid,fixture.pid,fixture.usb_serial):
        raise ValueError('DAQ enumeration mismatch')
    return p, p.stat().st_ino, int(read('busnum')), int(read('devnum'))


class T7CounterReader:
    """Live command-response reads of integer registers; never resets or configures DAQ."""
    def __init__(self, fixture):
        from labjack import ljm
        self.ljm, self.fixture = ljm, fixture
        self.enumeration = usb_identity(fixture)
        self.reconnected = threading.Event()
        self.handle = ljm.openS('T7','USB',str(fixture.serial))
        try:
            # LJM may reconnect internally; a reconnect invalidates the entire lease.
            self.callback = lambda _handle: self.reconnected.set()
            ljm.registerDeviceReconnectCallback(self.handle,self.callback)
            self.identity()
        except BaseException:
            self.close()
            raise

    def identity(self):
        if self.reconnected.is_set() or usb_identity(self.fixture) != self.enumeration:
            raise ValueError('DAQ reconnected or enumeration changed')
        if tuple(self.ljm.getHandleInfo(self.handle)[:3]) != (self.ljm.constants.dtT7,self.ljm.constants.ctUSB,self.fixture.serial):
            raise ValueError('DAQ handle identity changed')

    def read(self, deadline):
        self.identity(); remaining(deadline)
        reference = self.fixture.expected_frames is not None
        config = {**CONFIG, 'DIO4_EF_ENABLE':0} if reference else CONFIG
        names = ['SERIAL_NUMBER','FIRMWARE_VERSION',*config,'DIO_DIRECTION','DIO_STATE',*COUNTERS]
        # Check all configuration and health on both scans of an exchange.
        values = self.ljm.eReadNames(self.handle,len(names),names)
        self.identity(); remaining(deadline)
        if len(values) != len(names):
            raise ValueError('incomplete DAQ response')
        row = dict(zip(names,values))
        if row['SERIAL_NUMBER'] != self.fixture.serial or row['FIRMWARE_VERSION'] != self.fixture.firmware or any(row[k] != v for k,v in config.items()):
            raise ValueError('DAQ firmware or counter configuration changed')
        state = uint(row['DIO_STATE'])
        if uint(row['DIO_DIRECTION']) & (INPUT_MASK | (0x10 if reference else 0)) or state & 0xf:
            raise ValueError('route, interlock, latch or input direction invalid')
        counters = tuple(uint(row[k]) for k in COUNTERS)
        # Reference ARM is separately supervised, active low; missing/open is inactive.
        return counters + (int(not (state & 0x10)),) if reference else counters

    def close(self):
        self.ljm.close(self.handle)


class CounterAuthority:
    """One physical run: no resets, wraps, guessed frames, or restart after failure."""
    def __init__(self, fixture, reader, key):
        self.fixture, self.reader, self.key = fixture, reader, key
        self.lease = Lease(fixture.scope_sha256)
        self.first = self.last = None
        self.last_row = (0,0,0)
        self.armed = False
        self.failed = False

    def check_time(self, deadline):
        remaining(deadline)
        now = time.monotonic()
        if time.time() >= self.fixture.expires_unix or (self.first is not None and now-self.first >= MAX_LEASE_S) or (self.last is not None and now-self.last >= MAX_AGE_S):
            raise TimeoutError('fixture/lease expired')
        return now

    def observe(self, row, initial, now):
        reference = self.fixture.expected_frames is not None
        if len(row) != (4 if reference else 3):
            raise ValueError('incomplete counter observation')
        frames,start,fault = (uint(x) for x in row[:3])
        if reference:
            armed = bool(uint(row[3], 1))
            if (initial and armed) or (self.armed and not armed) or ((start or frames) and not armed) or                     frames > self.fixture.expected_frames:
                raise ValueError('physical arm or finite frame budget violated')
            self.armed = armed
        old_frames,old_start,_ = self.last_row
        if fault != 0 or start not in (0,1) or start < old_start or frames < old_frames or (frames and not start):
            raise ValueError('physical counter reset, fault or invalid start marker')
        if initial and (frames or start):
            raise ValueError('physical run not stopped at lease start')
        # Time bounds are rejection guards ONLY; never generate or advance frames.
        # 1% reviewed maximum source clock tolerance, plus two frames for read edge.
        elapsed = max(0.0, now-self.first)
        if frames > int(elapsed*self.fixture.rate*1.01)+2:
            raise ValueError('counter exceeds physical rate envelope')
        self.last_row = (frames,start,fault)
        return frames

    def exchange(self, conn):
        from cryptography.hazmat.primitives import hashes
        from cryptography.hazmat.primitives.asymmetric import ec
        if self.failed:
            raise ValueError('terminal lease')
        started = time.monotonic()
        deadline = started+DEADLINE_S
        try:
            conn.setblocking(False)
            payload = read_frame(conn.fileno(),1,4096,deadline)
            self.check_time(deadline)
            _,_,seq,_,rate,channels,encoding,width = parse_request(payload, include_geometry=True)
            if rate != self.fixture.rate:
                raise ValueError('reviewed source rate mismatch')
            if self.fixture.expected_frames is not None and (channels,encoding,width) != (2,b'NATIVE_16_IN_32_LE',2):
                raise ValueError('reviewed AD5545 native PCM16 stereo wire geometry mismatch')
            self.lease.request(payload)
            if self.first is None:
                self.first = time.monotonic()
            # The first response is zero ONLY after two physical zero observations.
            # The final count is the actual later integer register, not interpolation.
            for _ in range(2):
                row = self.reader.read(deadline)
                frames = self.observe(row,seq==1,self.check_time(deadline))
            result = struct.pack('>q',frames)
            signature = self.key.sign(payload+result,ec.ECDSA(hashes.SHA256()))
            response = result+struct.pack('>H',len(signature))+signature
            self.lease.response(response)
            self.reader.identity()
            self.check_time(deadline)
            write_exact(conn.fileno(),frame(response),deadline)
            self.last = started
        except BaseException:
            self.failed = self.lease.failed = True
            raise


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--fixture',type=Path,required=True)
    p.add_argument('--fixture-sha256',required=True)
    p.add_argument('--private-key',type=Path,required=True)
    a = p.parse_args()
    f = Fixture.read(reviewed_bytes(a.fixture,a.fixture_sha256,16384))
    key = load_signer(a.private_key,f)
    reader = T7CounterReader(f)
    try:
        authority = CounterAuthority(f,reader,key)
        with socket.socket(socket.AF_INET,socket.SOCK_STREAM) as server:
            server.bind(('127.0.0.1',f.port)); server.listen(1)
            print('MW2P reviewed source-consumption fixture; no acoustic certification',flush=True)
            while not authority.failed and time.time() < f.expires_unix:
                server.settimeout(1.0 if authority.last is not None else 0.5)
                try:
                    conn,_ = server.accept()
                except socket.timeout:
                    if authority.last is not None:
                        # No indefinite stale run; never reopen or reset the hardware.
                        if time.monotonic()-authority.last >= MAX_AGE_S: return
                    continue
                with conn:
                    authority.exchange(conn)
    finally:
        reader.close()


if __name__ == '__main__':
    main()
