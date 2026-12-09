import hashlib
import socket
import struct
import threading
import unittest
import uuid

from wave2_usb_playout_bridge import Lease, exchange, frame, parse_request


def utf(value):
    value = value.encode('ascii')
    return struct.pack('>H', len(value)) + value


def request(seq=1, nonce=1, rate=96000, encoding='NATIVE_24_IN_32_LE', bits=24, lease=None, width=4, channels=2):
    prefix = (utf('Michi/Wave2/IndependentUsbPlayout/v1') + struct.pack('>q', 1) + utf('session') +
              struct.pack('>qqi', 2, 3, 4) + utf('route') + utf('dac-key') + struct.pack('>ii', rate, channels) +
              utf(encoding) + utf(f'native:flac:{bits}:' + 'a'*64) + struct.pack('>ii', width, 125))
    payload = prefix + utf(lease or str(uuid.UUID(int=1))) + struct.pack('>q', seq) + bytes([nonce])*32
    return payload, hashlib.sha256(prefix).hexdigest()


def response(frames=0):
    return struct.pack('>qH', frames, 8) + b'12345678'  # simulated shape only, NOT a valid signature


class RelayTests(unittest.TestCase):
    def test_parse(self):
        req, scope = request()
        self.assertEqual(parse_request(req), (scope, str(uuid.UUID(int=1)), 1, b'\x01'*32))
        for bad in (req[:-1], req+b'\x00', request(seq=0)[0], request(rate=0)[0], request(bits=16)[0], request(encoding='FLOAT_32_LE')[0]):
            with self.subTest(bad=bad[-8:]), self.assertRaises(ValueError):
                parse_request(bad)

    def test_scope_and_sequence(self):
        req, scope = request()
        for bad in (request(seq=2)[0], request(rate=44100)[0]):
            with self.assertRaises(ValueError): Lease(scope).request(bad)
        lease = Lease(scope); lease.request(req); lease.response(response())
        for bad in (req, request(seq=2, nonce=1)[0], request(seq=2, nonce=2, lease=str(uuid.UUID(int=2)))[0]):
            with self.assertRaises(ValueError): lease.request(bad)
        lease.request(request(seq=2, nonce=2)[0]); lease.response(response(42))
        with self.assertRaises(ValueError): lease.response(response(41))

    def run_exchange(self, payload, reply, identity_loss=False):
        _, scope = request(); lease = Lease(scope)
        checks = []
        def check():
            checks.append(True)
            if identity_loss and len(checks) == 2: raise OSError('detached')
        client, server = socket.socketpair(); relay, instrument = socket.socketpair()
        with client, server, relay, instrument:
            client.settimeout(1); instrument.settimeout(1)
            client.sendall(frame(payload)); received = []
            def sensor():
                packet = b''
                while len(packet) < len(frame(payload)):
                    chunk = instrument.recv(len(frame(payload))-len(packet))
                    if not chunk: return
                    packet += chunk
                received.append(packet); instrument.sendall(reply)
            thread=threading.Thread(target=sensor, daemon=True); thread.start()
            try:
                exchange(server,relay.fileno(),lease,check,flush=lambda *_: None)
            except (OSError, ValueError, EOFError, TimeoutError):
                self.assertTrue(lease.failed)
                server.close(); relay.close(); thread.join(1)
                self.assertEqual(client.recv(8),b'')
                return False, received, checks
            thread.join(1)
            self.assertEqual(client.recv(4096),reply)
            return True, received, checks

    def test_socket_exact_relay(self):
        req,_=request(); ok,seen,checks=self.run_exchange(req,frame(response()))
        self.assertTrue(ok); self.assertEqual(seen,[frame(req)]); self.assertEqual(len(checks),2)

    def test_reject_invalid_instrument(self):
        req,_=request()
        for reply in (frame(response(1)), frame(response()[:-1]), b'MW2V'+frame(response())[4:]):
            with self.subTest(reply=reply):
                self.assertFalse(self.run_exchange(req,reply)[0])

    def test_identity_lost_after_reply(self):
        self.assertFalse(self.run_exchange(request()[0],frame(response()),True)[0])

if __name__=='__main__': unittest.main()
