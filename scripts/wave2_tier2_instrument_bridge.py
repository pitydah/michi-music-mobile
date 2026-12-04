#!/usr/bin/env python3
"""Explicit Linux host relay for an independently calibrated signed MW2V/v3 instrument.

No simulated response, signing key, calibration generation or playback control here.
The instrument firmware must perform its own live physical safety checks and sign.
This program only transfers bounded frames between localhost and the verified USB tty.
"""
import argparse
import hashlib
import fcntl
import os
from pathlib import Path
import re
import select
import socket
import stat
import struct
import termios
import time

MAGIC = b'MW2V'
DOMAIN = b'Michi/Wave2/CalibratedVolume/v3'
MAX_CHALLENGE = 4096
MIN_RESPONSE, MAX_RESPONSE = 20, 140


def remaining(deadline):
    t = deadline - time.monotonic()
    if t <= 0:
        raise TimeoutError('instrument deadline')
    return t


def read_exact(fd, n, deadline):
    result = bytearray()
    while len(result) < n:
        if not select.select([fd], [], [], remaining(deadline))[0]:
            raise TimeoutError('read deadline')
        try:
            chunk = os.read(fd, n - len(result))
        except BlockingIOError:
            continue
        if not chunk:
            raise EOFError('closed')
        result.extend(chunk)
    return bytes(result)


def write_exact(fd, payload, deadline):
    data = memoryview(payload)
    while data:
        if not select.select([], [fd], [], remaining(deadline))[1]:
            raise TimeoutError('write deadline')
        try:
            written = os.write(fd, data)
        except BlockingIOError:
            continue
        if written <= 0:
            raise EOFError('closed')
        data = data[written:]


def read_frame(fd, low, high, deadline):
    header = read_exact(fd, 8, deadline)
    size = struct.unpack('>I', header[4:])[0]
    if header[:4] != MAGIC or not low <= size <= high:
        raise ValueError('invalid frame')
    return read_exact(fd, size, deadline)


def frame(payload):
    return MAGIC + struct.pack('>I', len(payload)) + payload


def challenge_scope(payload):
    # DataOutput.writeUTF lengths are network order. All fields inspected here
    # are ASCII; other UTF fields are skipped without interpreting device/session IDs.
    off = 0
    def utf():
        nonlocal off
        if off + 2 > len(payload):
            raise ValueError('truncated UTF length')
        n = struct.unpack_from('>H', payload, off)[0]
        off += 2
        if off + n > len(payload):
            raise ValueError('truncated UTF')
        value = payload[off:off + n]
        off += n
        return value
    if utf() != DOMAIN:
        raise ValueError('unsupported domain')
    off += 8  # owner revision
    utf()  # service session
    off += 8 + 8 + 4  # media epoch, route generation, Android device ID
    utf()  # route address
    digest = utf()
    if off + 17 > len(payload):
        raise ValueError('missing profile')
    profile = struct.unpack_from('>iiiiB', payload, off)
    off += 17
    utf()  # calibration ID
    if off + 8 + 32 != len(payload):
        raise ValueError('invalid challenge tail')
    return digest, profile


def verify_tty(path, vid, pid, serial):
    # Revalidate the enumerated physical USB parent and its character device.
    dev = path.resolve(strict=True)
    if dev.parent != Path('/dev') or not re.fullmatch(r'tty(?:ACM|USB)[0-9]+', dev.name):
        raise ValueError('not a supported USB serial tty')
    info = dev.stat()
    if not stat.S_ISCHR(info.st_mode):
        raise ValueError('not a character device')
    parent = (Path('/sys/class/tty') / dev.name / 'device').resolve(strict=True)
    usb = next((p for p in (parent, *parent.parents)
                if (p / 'idVendor').is_file() and (p / 'idProduct').is_file()), None)
    if usb is None or (usb / 'idVendor').read_text().strip().lower() != vid or \
            (usb / 'idProduct').read_text().strip().lower() != pid or \
            (usb / 'serial').read_text().strip() != serial:
        raise ValueError('physical instrument identity mismatch')
    return dev, info.st_rdev, usb, usb.stat().st_ino, parent.stat().st_ino


def exchange(conn, args, expected_profile, fd, identity):
    conn.setblocking(False)
    deadline = time.monotonic() + 0.65  # inside Android's 0.8 s transport budget
    request = read_frame(conn.fileno(), 1, MAX_CHALLENGE, deadline)
    if challenge_scope(request) != (args.provision_sha256.encode('ascii'), expected_profile):
        raise ValueError('unapproved provision or profile')
    if verify_tty(args.tty, args.vid, args.pid, args.serial) != identity:
        raise OSError('instrument changed before exchange')
    # Only the instrument's challenge protocol is sent. Never transmit a command
    # that alters the physical attenuator or permits an unsafe level.
    termios.tcflush(fd, termios.TCIFLUSH)
    write_exact(fd, frame(request), deadline)
    response = read_frame(fd, MIN_RESPONSE, MAX_RESPONSE, deadline)
    if response[8] not in (0, 1) or response[9] not in (0, 1) or \
            struct.unpack_from('>H', response, 10)[0] != len(response) - 12:
        raise ValueError('invalid response shape')
    if verify_tty(args.tty, args.vid, args.pid, args.serial) != identity:
        raise OSError('instrument changed during exchange')
    write_exact(conn.fileno(), frame(response), deadline)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--tty', type=Path, required=True)
    p.add_argument('--vid', required=True)
    p.add_argument('--pid', required=True)
    p.add_argument('--serial', required=True)
    p.add_argument('--provision', type=Path, required=True)
    p.add_argument('--provision-sha256', required=True)
    args = p.parse_args()
    if not re.fullmatch('[0-9a-f]{4}', args.vid) or not re.fullmatch('[0-9a-f]{4}', args.pid) or \
            not args.serial.strip() or not re.fullmatch('[0-9a-f]{64}', args.provision_sha256):
        p.error('explicit VID, PID, serial and reviewed SHA-256 required')
    if not args.provision.is_file() or not 1 <= args.provision.stat().st_size <= 4096:
        p.error('provision missing or too large')
    raw = args.provision.read_bytes()
    if len(raw) > 4096 or hashlib.sha256(raw).hexdigest() != args.provision_sha256:
        p.error('provision digest mismatch')
    lines = raw.decode('ascii').splitlines()
    if len(lines) != 9 or lines[0] != 'Michi/Wave2/Tier2Provision/v1':
        p.error('invalid provision')
    port, rate, enc, mask = map(int, (lines[1], lines[5], lines[6], lines[7]))
    if not 1024 <= port <= 65535 or not 8000 <= rate <= 384000 or enc not in (2, 21, 22) or mask not in (4, 12):
        p.error('invalid port or PCM profile')
    expected = (rate, enc, mask, 0, 1)
    identity = verify_tty(args.tty, args.vid, args.pid, args.serial)
    dev, rdev, *_ = identity
    fd = os.open(dev, os.O_RDWR | os.O_NOCTTY | os.O_NONBLOCK | os.O_CLOEXEC | os.O_NOFOLLOW)
    try:
        opened = os.fstat(fd)
        if not stat.S_ISCHR(opened.st_mode) or opened.st_rdev != rdev or \
                verify_tty(args.tty, args.vid, args.pid, args.serial) != identity:
            raise OSError('instrument changed during open')
        fcntl.ioctl(fd, termios.TIOCEXCL)
        attrs = termios.tcgetattr(fd)
        raw_attrs = list(attrs)
        raw_attrs[6] = list(attrs[6])
        raw_attrs[0] = raw_attrs[1] = raw_attrs[3] = 0
        raw_attrs[2] = termios.CS8 | termios.CREAD | termios.CLOCAL
        raw_attrs[4] = raw_attrs[5] = termios.B115200
        raw_attrs[6][termios.VMIN] = 0
        raw_attrs[6][termios.VTIME] = 0
        try:
            termios.tcsetattr(fd, termios.TCSANOW, raw_attrs)
            # Keep exactly one open serial instance. Reopening a USB tty can
            # toggle modem control lines on some devices; no automatic reopen.
            with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as server:
                server.bind(('127.0.0.1', port))
                server.listen(1)
                print('Tier2 instrument relay listening on localhost; no audio or safety claim', flush=True)
                while True:
                    conn, _ = server.accept()
                    with conn:
                        try:
                            exchange(conn, args, expected, fd, identity)
                        except (OSError, EOFError, ValueError, TimeoutError, termios.error):
                            # Terminate on loss of physical identity; otherwise reject
                            # this exchange. Never synthesize or cache a response.
                            if verify_tty(args.tty, args.vid, args.pid, args.serial) != identity:
                                raise OSError('instrument detached')
                            print('Instrument exchange rejected', flush=True)
        finally:
            termios.tcsetattr(fd, termios.TCSANOW, attrs)
    finally:
        os.close(fd)


if __name__ == '__main__':
    main()
