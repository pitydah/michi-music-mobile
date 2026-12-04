#!/usr/bin/env python3
"""MW2V/v3 producer for a separately reviewed, independently limited fixture.

LabJack T7 is a read-only DAQ, not an audio attenuator or safety controller.
The fixture, transducers, interlock and calibration are external requirements.
Never use this program to qualify an unreviewed listening chain.
"""
import argparse
import base64
from dataclasses import dataclass
import hashlib
import json
import math
import os
from pathlib import Path
import re
import socket
import stat
import struct
import time

from wave2_tier2_instrument_bridge import read_frame, write_exact, frame

TOKEN = re.compile(r'[A-Za-z0-9._-]{1,128}')
SHA = re.compile(r'[0-9a-f]{64}')
AIN = re.compile(r'AIN(?:[0-9]|1[0-3])')
MAX_CONFIG = 16384
MAX_CHALLENGE = 4096
DEADLINE_S = 0.65


def reviewed_bytes(path, expected, limit):
    if not SHA.fullmatch(expected):
        raise ValueError('reviewed SHA-256 required')
    with path.open('rb') as f:
        raw = f.read(limit + 1)
    if not 0 < len(raw) <= limit or hashlib.sha256(raw).hexdigest() != expected:
        raise ValueError('reviewed file digest mismatch')
    return raw


def canonical_b64(value, maximum):
    raw = base64.b64decode(value, validate=True)
    if not 0 < len(raw) <= maximum or base64.b64encode(raw).decode('ascii') != value:
        raise ValueError('noncanonical base64')
    return raw


@dataclass(frozen=True)
class Provision:
    digest: str
    port: int
    calibration: bytes
    ceiling: float
    address: bytes
    profile: tuple
    public_der: bytes

    @classmethod
    def read(cls, raw, digest):
        if hashlib.sha256(raw).hexdigest() != digest or not raw.endswith(b'\n') or any(
                b != 10 and not 32 <= b <= 126 for b in raw):
            raise ValueError('invalid provision bytes')
        fields = raw[:-1].decode('ascii').split('\n')
        if len(fields) != 9 or fields[0] != 'Michi/Wave2/Tier2Provision/v1' or not TOKEN.fullmatch(fields[2]):
            raise ValueError('invalid provision')
        for i in (1, 3, 5, 6, 7):
            if not re.fullmatch(r'-?(?:0|[1-9][0-9]{0,8})', fields[i]):
                raise ValueError('invalid numeric provision')
        port, q88, rate, encoding, mask = (int(fields[i]) for i in (1, 3, 5, 6, 7))
        address = canonical_b64(fields[4], 512)
        if not (1024 <= port <= 65535 and -32767 <= q88 <= -1 and 8000 <= rate <= 384000 and
                encoding in (2, 21, 22) and mask in (4, 12) and all(33 <= b <= 126 for b in address)):
            raise ValueError('unsupported provision')
        return cls(digest, port, fields[2].encode('ascii'), q88 / 256, address,
                   (rate, encoding, mask, 0, 1), canonical_b64(fields[8], 256))

    def validate_challenge(self, payload, qualification_token=None):
        off = 0
        def take(n):
            nonlocal off
            if n < 0 or off + n > len(payload):
                raise ValueError('truncated challenge')
            value = payload[off:off+n]
            off += n
            return value
        def utf(maximum):
            n = struct.unpack('>H', take(2))[0]
            if not 0 < n <= maximum:
                raise ValueError('invalid UTF length')
            return take(n)
        if utf(128) != b'Michi/Wave2/CalibratedVolume/v3':
            raise ValueError('unsupported domain')
        owner = struct.unpack('>q', take(8))[0]
        session = utf(1536)  # Java modified UTF-8, authenticated as opaque bytes
        if qualification_token is not None and session != b"qualification:" + qualification_token.encode("ascii"):
            raise ValueError("wrong qualification session")
        media, route, device = struct.unpack('>qqi', take(20))
        if min(owner, media, route) < 0 or device <= 0:
            raise ValueError('invalid runtime identity')
        if utf(512) != self.address or utf(64) != self.digest.encode('ascii'):
            raise ValueError('wrong route or provision')
        if struct.unpack('>iiiiB', take(17)) != self.profile or utf(128) != self.calibration:
            raise ValueError('wrong profile or calibration')
        if take(8) != struct.pack('>d', self.ceiling):
            raise ValueError('wrong ceiling')
        nonce = take(32)
        if off != len(payload) or nonce == bytes(32):
            raise ValueError('invalid nonce or trailing data')
        return nonce


def exact_keys(obj, names):
    if not isinstance(obj, dict) or set(obj) != set(names.split()):
        raise ValueError('unexpected configuration fields')


def finite(value):
    if type(value) not in (float, int) or not math.isfinite(value):
        raise ValueError('nonfinite calibration value')
    return float(value)


@dataclass(frozen=True)
class Window:
    register: str
    low: float
    high: float

    @classmethod
    def read(cls, item):
        exact_keys(item, 'register low_v high_v')
        low, high = finite(item['low_v']), finite(item['high_v'])
        if not AIN.fullmatch(item['register']) or not -10 < low < high < 10:
            raise ValueError('invalid supervised analog window')
        return cls(item['register'], low, high)

    def accepts(self, value):
        return self.low < finite(value) < self.high


@dataclass(frozen=True)
class Sensor:
    window: Window
    db_per_v: float
    intercept_db: float
    uncertainty_db: float

    @classmethod
    def read(cls, item):
        exact_keys(item, 'register low_v high_v db_per_v intercept_db uncertainty_db')
        w = Window.read({k: item[k] for k in ('register', 'low_v', 'high_v')})
        slope, intercept, uncertainty = (finite(item[k]) for k in ('db_per_v', 'intercept_db', 'uncertainty_db'))
        if slope == 0 or uncertainty <= 0:
            raise ValueError('calibration slope and positive uncertainty required')
        return cls(w, slope, intercept, uncertainty)

    def upper_db(self, value):
        if not self.window.accepts(value):
            raise ValueError('attenuation sensor outside calibrated domain')
        return finite(self.db_per_v * value + self.intercept_db + self.uncertainty_db)


@dataclass(frozen=True)
class Fixture:
    serial: int
    firmware: float
    expires_unix: int
    route_a: Window
    route_b: Window
    interlock_a: Window
    interlock_b: Window
    left: Sensor
    right: Sensor
    analog_settings: tuple

    @classmethod
    def read(cls, raw, provision):
        # Refuse duplicate JSON keys rather than silently letting later values win.
        def unique(pairs):
            result = {}
            for k, v in pairs:
                if k in result:
                    raise ValueError('duplicate configuration key')
                result[k] = v
            return result
        item = json.loads(raw, object_pairs_hook=unique)
        exact_keys(item, 'schema provision_sha256 calibration_id scope serial firmware expires_unix route_a route_b interlock_a interlock_b left right analog_settings')
        if (item['schema'] != 'Michi/Wave2/T7Fixture/v1' or item['scope'] != 'NON_LISTENING_REVIEWED_FIXTURE' or
                item['provision_sha256'] != provision.digest or item['calibration_id'].encode('ascii') != provision.calibration):
            raise ValueError('fixture scope mismatch')
        serial, expiry = item['serial'], item['expires_unix']
        if type(serial) is not int or not 0 < serial <= 2**31-1 or type(expiry) is not int or expiry <= time.time():
            raise ValueError('invalid serial or expired calibration')
        fixture = cls(serial, finite(item['firmware']), expiry,
                      *(Window.read(item[k]) for k in ('route_a', 'route_b', 'interlock_a', 'interlock_b')),
                      Sensor.read(item['left']), Sensor.read(item['right']), ())
        if len(set(fixture.registers)) != 6 or fixture.firmware <= 0:
            raise ValueError('six distinct physical channels and exact firmware required')
        settings = item['analog_settings']
        if not isinstance(settings, dict) or set(settings) != set(fixture.registers):
            raise ValueError('reviewed analog configuration required for every channel')
        pairs = []
        for channel in fixture.registers:
            row = settings[channel]
            exact_keys(row, 'negative_ch range_v resolution_index settling_us')
            for suffix, field in (('NEGATIVE_CH', 'negative_ch'), ('RANGE', 'range_v'),
                                  ('RESOLUTION_INDEX', 'resolution_index'), ('SETTLING_US', 'settling_us')):
                pairs.append((channel + '_' + suffix, finite(row[field])))
        from dataclasses import replace
        return replace(fixture, analog_settings=tuple(pairs))

    @property
    def registers(self):
        return [w.register for w in (self.route_a, self.route_b, self.interlock_a, self.interlock_b,
                                      self.left.window, self.right.window)]

    def evaluate(self, scans, ceiling):
        if len(scans) != 2 or time.time() >= self.expires_unix:
            raise ValueError('calibration expired or incomplete scans')
        bounds = []
        for row in scans:
            if len(row) != 6 or not all(w.accepts(v) for w, v in zip(
                    (self.route_a, self.route_b, self.interlock_a, self.interlock_b), row[:4])):
                raise ValueError('route/interlock unverified')
            bounds.extend([self.left.upper_db(row[4]), self.right.upper_db(row[5])])
        upper = max(bounds)
        if upper > ceiling:
            raise ValueError('worst-case calibrated bound exceeds ceiling')
        return upper


class T7Reader:
    """Read-only LJM operations. Never writes configuration, DIO, DAC or relay registers."""
    def __init__(self, fixture):
        from labjack import ljm
        self.ljm, self.fixture = ljm, fixture
        self.handle = ljm.openS('T7', 'USB', str(fixture.serial))
        try:
            self.identity()
            self.verify_configuration()
        except Exception:
            self.close()
            raise

    def identity(self):
        ljm, h, f = self.ljm, self.handle, self.fixture
        info = ljm.getHandleInfo(h)
        values = ljm.eReadNames(h, 2, ['SERIAL_NUMBER', 'FIRMWARE_VERSION'])
        if (tuple(info[:3]) != (ljm.constants.dtT7, ljm.constants.ctUSB, f.serial) or
                values[0] != f.serial or values[1] != f.firmware):
            raise ValueError('DAQ identity or firmware changed')

    def verify_configuration(self):
        pairs = self.fixture.analog_settings
        actual = self.ljm.eReadNames(self.handle, len(pairs), [name for name, _ in pairs])
        if len(actual) != len(pairs) or any(finite(v) != expected for v, (_, expected) in zip(actual, pairs)):
            raise ValueError('DAQ analog configuration changed')

    def scan_pair(self, deadline):
        rows = []
        self.identity()
        self.verify_configuration()
        names = self.fixture.registers
        for _ in range(2):
            if time.monotonic() >= deadline:
                raise TimeoutError('instrument deadline')
            rows.append(self.ljm.eReadNames(self.handle, len(names), names))
        self.verify_configuration()
        self.identity()
        if time.monotonic() >= deadline:
            raise TimeoutError('instrument deadline')
        return rows

    def close(self):
        self.ljm.close(self.handle)


def load_signer(path, provision):
    from cryptography.hazmat.primitives import serialization
    from cryptography.hazmat.primitives.asymmetric import ec
    fd = os.open(path, os.O_RDONLY | os.O_CLOEXEC | os.O_NOFOLLOW)
    try:
        st = os.fstat(fd)
        if not stat.S_ISREG(st.st_mode) or st.st_uid != os.getuid() or st.st_mode & 0o077 or not 0 < st.st_size <= 8192:
            raise ValueError('private key must be owner-only regular file')
        with os.fdopen(fd, 'rb', closefd=False) as f:
            key = serialization.load_pem_private_key(f.read(8193), password=None)
    finally:
        os.close(fd)
    if not isinstance(key, ec.EllipticCurvePrivateKey) or not isinstance(key.curve, ec.SECP256R1):
        raise ValueError('P-256 key required')
    public = key.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
    if public != provision.public_der:
        raise ValueError('signing key does not match reviewed provision')
    return key


def handle(conn, provision, fixture, reader, key, qualification_token=None, seen=None):
    from cryptography.hazmat.primitives import hashes
    from cryptography.hazmat.primitives.asymmetric import ec
    deadline = time.monotonic() + DEADLINE_S
    conn.setblocking(False)
    request = read_frame(conn.fileno(), 1, MAX_CHALLENGE, deadline)
    nonce = provision.validate_challenge(request, qualification_token)
    if seen is not None:
        if nonce in seen or len(seen) >= 2:
            raise ValueError("duplicate or excess qualification challenge")
        seen.add(nonce)
    bound = fixture.evaluate(reader.scan_pair(deadline), provision.ceiling)
    if time.monotonic() >= deadline or time.time() >= fixture.expires_unix:
        raise TimeoutError('authority expired')
    result = struct.pack('>dBB', bound, 1, 1)
    signature = key.sign(request + result, ec.ECDSA(hashes.SHA256()))
    if not 8 <= len(signature) <= 128 or time.monotonic() >= deadline:
        raise TimeoutError('signature too late')
    write_exact(conn.fileno(), frame(result + struct.pack('>H', len(signature)) + signature), deadline)
    if qualification_token is not None:
        return hashlib.sha256(request + result + signature).hexdigest()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--provision', type=Path, required=True)
    p.add_argument('--provision-sha256', required=True)
    p.add_argument('--fixture', type=Path, required=True)
    p.add_argument('--fixture-sha256', required=True)
    p.add_argument('--private-key', type=Path, required=True)
    p.add_argument('--qualification-token', help='Two exchanges only; test context cannot authorize playback')
    args = p.parse_args()
    if args.qualification_token is not None and not re.fullmatch(r"[0-9a-f]{32}", args.qualification_token):
        p.error("qualification token must be 32 lowercase hex digits")
    seen = set() if args.qualification_token is not None else None
    provision = Provision.read(reviewed_bytes(args.provision, args.provision_sha256, 4096), args.provision_sha256)
    fixture = Fixture.read(reviewed_bytes(args.fixture, args.fixture_sha256, MAX_CONFIG), provision)
    key = load_signer(args.private_key, provision)
    reader = T7Reader(fixture)
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as server:
            server.bind(('127.0.0.1', provision.port))
            server.listen(1)
            print('Reviewed non-listening fixture authority; no acoustic safety certification', flush=True)
            while time.time() < fixture.expires_unix:
                server.settimeout(1.0)
                try:
                    conn, _ = server.accept()
                except socket.timeout:
                    continue
                with conn:
                    # On an instrument error terminate, require operator reinspection;
                    # do not silently reconnect or reuse a prior signed response.
                    receipt = handle(conn, provision, fixture, reader, key, args.qualification_token, seen)
                    if seen is not None:
                        print(f"MW2V_QUALIFICATION {args.qualification_token} {len(seen)} {receipt}", flush=True)
                        if len(seen) == 2:
                            return
    finally:
        reader.close()


if __name__ == '__main__':
    main()
