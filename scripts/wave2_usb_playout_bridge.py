#!/usr/bin/env python3
"""Explicit Linux relay for an independent MW2P/v1 instrument, never a clock producer.

One reviewed scope, one physical tty and one lease per process. No signing key,
synthetic measurement, playback controls or automatic reopening/forwarding.
"""
import argparse
import hashlib
import fcntl
import os
from pathlib import Path
import re
import socket
import stat
import struct
import termios
import time
import uuid

from wave2_tier2_instrument_bridge import read_exact, write_exact, verify_tty, remaining

MAGIC = b'MW2P'
DOMAIN = b'Michi/Wave2/IndependentUsbPlayout/v1'
ENCODINGS = {
    b'SIGNED_16_LE': (2,), b'SIGNED_24_LE_PACKED': (3, 4), b'SIGNED_32_LE': (4,),
    b'NATIVE_16_IN_32_LE': (2,), b'NATIVE_24_IN_32_LE': (3, 4),
}


def read_frame(fd, low, high, deadline):
    header = read_exact(fd, 8, deadline)
    size = struct.unpack('>I', header[4:])[0]
    if header[:4] != MAGIC or not low <= size <= high:
        raise ValueError('MW2P frame')
    return read_exact(fd, size, deadline)


def frame(payload):
    return MAGIC + struct.pack('>I', len(payload)) + payload


def parse_request(payload, *, include_rate=False, include_geometry=False):
    """Return exact scope hash (through cadence), lease UUID, sequence and nonce.
    ASCII subset of DataOutput.writeUTF; unsupported IDs fail closed, not normalized.
    """
    if not 1 <= len(payload) <= 4096:
        raise ValueError('challenge length')
    off = 0
    def take(n):
        nonlocal off
        if n < 0 or off + n > len(payload):
            raise ValueError('truncated challenge')
        result = payload[off:off+n]; off += n
        return result
    def utf():
        value = take(struct.unpack('>H', take(2))[0])
        if not value or len(value) > 512 or any(c < 32 or c > 126 for c in value):
            raise ValueError('unsupported UTF field')
        return value
    if utf() != DOMAIN:
        raise ValueError('protocol domain')
    owner = struct.unpack('>q', take(8))[0]
    utf()  # service session
    epoch, route, device = struct.unpack('>qqi', take(20))
    utf()  # address
    utf()  # exact device key
    rate, channels = struct.unpack('>ii', take(8))
    encoding, signature = utf(), utf()
    width, cadence = struct.unpack('>ii', take(8))
    if min(owner, epoch, route, device) < 0 or not 8000 <= rate <= 384000 or channels not in (1, 2) or \
            width not in ENCODINGS.get(encoding, ()) or not 125 <= cadence <= 16000 or cadence % 125 or \
            not re.fullmatch(rb'(?:[0-9a-f]{64}|native:(?:flac|alac):(?:16|24|32):[0-9a-f]{64})', signature):
        raise ValueError('unsupported PCM scope')
    native_bits = {b'NATIVE_16_IN_32_LE': b'16', b'NATIVE_24_IN_32_LE': b'24', b'SIGNED_32_LE': b'32'}
    if signature.startswith(b'native:'):
        if native_bits.get(encoding) != signature.split(b':')[2]:
            raise ValueError('native provenance mismatch')
    elif encoding.startswith(b'NATIVE_'):
        raise ValueError('native provenance absent')
    scope = hashlib.sha256(payload[:off]).hexdigest()
    lease = utf().decode('ascii')
    if str(uuid.UUID(lease)) != lease:
        raise ValueError('invalid lease UUID')
    sequence = struct.unpack('>q', take(8))[0]
    nonce = take(32)
    if off != len(payload) or sequence <= 0 or nonce == bytes(32):
        raise ValueError('challenge tail')
    if include_geometry:
        return scope, lease, sequence, nonce, rate, channels, encoding, width
    return (scope, lease, sequence, nonce, rate) if include_rate else (scope, lease, sequence, nonce)


class Lease:
    def __init__(self, scope):
        if not re.fullmatch('[0-9a-f]{64}', scope):
            raise ValueError('reviewed scope SHA-256 required')
        self.scope, self.lease, self.sequence, self.nonce, self.frames = scope, None, 0, None, 0
        self.failed = False

    def request(self, payload):
        scope, lease, seq, nonce = parse_request(payload)
        if self.failed or scope != self.scope or seq != self.sequence + 1 or \
                (self.lease is not None and self.lease != lease) or nonce == self.nonce:
            raise ValueError('scope, lease or sequence changed')
        self.lease, self.sequence, self.nonce = lease, seq, nonce

    def response(self, payload):
        if not 18 <= len(payload) <= 138:
            raise ValueError('response length')
        frames, size = struct.unpack_from('>qH', payload)
        if not 8 <= size <= 128 or size != len(payload)-10 or frames < self.frames or \
                (self.sequence == 1 and frames != 0):
            raise ValueError('invalid counter or signature shape')
        self.frames = frames
        # The Android verifier, NOT the relay, authenticates the signature.


def exchange(conn, fd, lease, revalidate, flush=termios.tcflush):
    """Any failed exchange terminates the lease: no stale serial response on retry."""
    conn.setblocking(False)
    deadline = time.monotonic() + 0.150  # under the Android client's 180 ms budget
    try:
        request = read_frame(conn.fileno(), 1, 4096, deadline)
        lease.request(request)
        revalidate()
        flush(fd, termios.TCIFLUSH)
        write_exact(fd, frame(request), deadline)
        response = read_frame(fd, 18, 138, deadline)
        lease.response(response)
        revalidate()
        remaining(deadline)
        write_exact(conn.fileno(), frame(response), deadline)
    except BaseException:
        lease.failed = True
        raise


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--tty', type=Path, required=True)
    p.add_argument('--vid', required=True); p.add_argument('--pid', required=True)
    p.add_argument('--serial', required=True); p.add_argument('--port', type=int, required=True)
    p.add_argument('--scope-sha256', required=True, help='reviewed exact challenge prefix, through cadence')
    a = p.parse_args()
    if not all(re.fullmatch('[0-9a-f]{4}', v) for v in (a.vid, a.pid)) or not a.serial.strip() or not 1024 <= a.port <= 65535:
        p.error('explicit reviewed instrument identity and port required')
    lease = Lease(a.scope_sha256)
    identity = verify_tty(a.tty, a.vid, a.pid, a.serial)
    dev, rdev, *_ = identity
    fd = os.open(dev, os.O_RDWR | os.O_NOCTTY | os.O_NONBLOCK | os.O_CLOEXEC | os.O_NOFOLLOW)
    try:
        def revalidate():
            opened = os.fstat(fd)
            if not stat.S_ISCHR(opened.st_mode) or opened.st_rdev != rdev or verify_tty(a.tty,a.vid,a.pid,a.serial) != identity:
                raise OSError('instrument identity lost')
        revalidate(); fcntl.ioctl(fd, termios.TIOCEXCL)
        saved = termios.tcgetattr(fd); raw = list(saved); raw[6] = list(saved[6])
        raw[0] = raw[1] = raw[3] = 0; raw[2] = termios.CS8 | termios.CREAD | termios.CLOCAL
        raw[4] = raw[5] = termios.B115200; raw[6][termios.VMIN] = raw[6][termios.VTIME] = 0
        try:
            termios.tcsetattr(fd, termios.TCSANOW, raw)
            with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as server:
                server.bind(('127.0.0.1', a.port)); server.listen(1)
                while not lease.failed:
                    # Do not leave a stale lease waiting forever once established.
                    server.settimeout(1.5 if lease.sequence else None)
                    conn, _ = server.accept()
                    with conn: exchange(conn, fd, lease, revalidate)
        finally:
            termios.tcsetattr(fd, termios.TCSANOW, saved)
    finally:
        os.close(fd)


if __name__ == '__main__':
    main()
