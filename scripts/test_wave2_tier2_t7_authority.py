"""Synthetic protocol/calibration regressions; never real acoustic evidence."""
import base64
import hashlib
import json
import struct
import time
import unittest
from wave2_tier2_t7_authority import Provision, Fixture


def utf(b):
    return struct.pack('>H', len(b)) + b


class AuthorityTest(unittest.TestCase):
    def setUp(self):
        b64 = lambda b: base64.b64encode(b).decode('ascii')
        raw = ('\n'.join(['Michi/Wave2/Tier2Provision/v1', '18091', 'test-only', '-7680',
                          b64(b'dac'), '48000', '2', '12', b64(b'not-a-real-key')])+'\n').encode()
        self.p = Provision.read(raw, hashlib.sha256(raw).hexdigest())
        def window(i):
            return {'register': f'AIN{i}', 'low_v': 1.0, 'high_v': 4.0}
        def sensor(i):
            return {**window(i), 'db_per_v': 5.0, 'intercept_db': -55.0, 'uncertainty_db': 2.0}
        self.config = {'schema': 'Michi/Wave2/T7Fixture/v1', 'provision_sha256': self.p.digest,
                       'calibration_id': 'test-only', 'scope': 'NON_LISTENING_REVIEWED_FIXTURE',
                       'serial': 123, 'firmware': 1.0, 'expires_unix': int(time.time())+1000,
                       'route_a': window(0), 'route_b': window(1), 'interlock_a': window(2),
                       'interlock_b': window(3), 'left': sensor(4), 'right': sensor(5),
                       'analog_settings': {f'AIN{i}': {'negative_ch': 199, 'range_v': 10.0,
                           'resolution_index': 1, 'settling_us': 0} for i in range(6)}}
        self.fixture = Fixture.read(json.dumps(self.config).encode(), self.p)

    def request(self, address=b'dac', digest=None, profile=None, ceiling=None, nonce=None, session=b'session'):
        return (utf(b'Michi/Wave2/CalibratedVolume/v3') + struct.pack('>q', 1) + utf(session) +
                struct.pack('>qqi', 2, 3, 4) + utf(address) + utf((digest or self.p.digest).encode()) +
                struct.pack('>iiiiB', *(profile or self.p.profile)) + utf(self.p.calibration) +
                struct.pack('>d', self.p.ceiling if ceiling is None else ceiling) +
                (bytes(range(32)) if nonce is None else nonce))

    def test_exact_request(self):
        self.assertEqual(self.p.validate_challenge(self.request()), bytes(range(32)))

    def test_qualification_session_cannot_reuse_playback_context(self):
        token = "a" * 32
        self.assertEqual(self.p.validate_challenge(self.request(session=("qualification:"+token).encode()), token), bytes(range(32)))
        with self.assertRaises(ValueError):
            self.p.validate_challenge(self.request(), token)

    def test_reject_inexact_request(self):
        for request in (self.request(address=b'wrong'), self.request(digest='0'*64),
                        self.request(profile=(96000, 2, 12, 0, 1)), self.request(ceiling=0),
                        self.request(nonce=bytes(32)), self.request()[:-1], self.request()+b'0'):
            with self.assertRaises(ValueError):
                self.p.validate_challenge(request)

    def test_worst_channel_and_scan(self):
        self.assertEqual(self.fixture.evaluate([[2]*6, [2,2,2,2,2,3]], self.p.ceiling), -38)

    def test_fail_closed(self):
        for row in ([0,2,2,2,2,2], [2,2,2,4,2,2], [2,2,2,2,float('nan'),2],
                    [2,2,2,2,2], [2,2,2,2,2,9]):
            with self.assertRaises(ValueError):
                self.fixture.evaluate([[2]*6, row], self.p.ceiling)
        with self.assertRaises(ValueError):
            self.fixture.evaluate([[2]*6, [2]*6], -50)

    def test_reject_duplicate_channels_and_expiry(self):
        self.config['right']['register'] = self.config['left']['register']
        with self.assertRaises(ValueError):
            Fixture.read(json.dumps(self.config).encode(), self.p)
        self.config['right']['register'] = 'AIN5'
        self.config['expires_unix'] = 1
        with self.assertRaises(ValueError):
            Fixture.read(json.dumps(self.config).encode(), self.p)

    def test_require_reviewed_settings(self):
        del self.config['analog_settings']['AIN0']
        with self.assertRaises(ValueError):
            Fixture.read(json.dumps(self.config).encode(), self.p)

    def test_reject_wrong_scope_and_duplicate_keys(self):
        self.config['scope'] = 'LISTENING'
        with self.assertRaises(ValueError):
            Fixture.read(json.dumps(self.config).encode(), self.p)
        with self.assertRaises(ValueError):
            Fixture.read(b'{"schema":1,"schema":2}', self.p)


if __name__ == '__main__':
    unittest.main()
