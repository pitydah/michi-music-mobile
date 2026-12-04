"""Host tests: real P-256 signatures and MW2P frames, simulated DAQ only."""
import base64
import json
from pathlib import Path
import socket
import struct
import sys
import tempfile
import time
import types
import unittest
from dataclasses import replace
from unittest.mock import patch
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.exceptions import InvalidSignature
from wave2_usb_playout_bridge import frame, parse_request, read_frame
from wave2_usb_playout_t7_authority import (CONFIG, COUNTERS, Fixture, CounterAuthority,
                                            T7CounterReader, uint)
from wave2_tier2_t7_authority import load_signer
from test_wave2_usb_playout_bridge import request


class FakeReader:
    def __init__(self):
        self.rows = [(0,0,0)]*2
        self.bad_identity = False
        self.delay = 0
        self.reads = 0

    def read(self, deadline):
        self.reads += 1
        if self.delay: time.sleep(self.delay)
        return self.rows.pop(0)

    def identity(self):
        if self.bad_identity: raise OSError('detached')


class AuthorityTests(unittest.TestCase):
    def setUp(self):
        self.key = ec.generate_private_key(ec.SECP256R1())
        self.payload,self.scope = request()
        self.conf = {'schema':'Michi/Wave2/T7PlayoutFixture/v1','scope':'NON_LISTENING_SOURCE_COMMIT_REVIEWED',
                     'scope_sha256':self.scope,'serial':123,'firmware':1.0,'expires_unix':int(time.time())+3600,
                     'port':19091,'rate':96000,'public_der_b64':base64.b64encode(self.key.public_key().public_bytes(
                         serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)).decode('ascii'),
                     'usb_path':'1-2.3','vid':'1234','pid':'5678','usb_serial':'123','fixture_id':'host-test-only'}
        self.f = Fixture.read(json.dumps(self.conf).encode())
        self.r = FakeReader()
        self.a = CounterAuthority(self.f,self.r,self.key)

    def send(self, payload, expected=None, authority=None):
        authority = authority or self.a
        c,s = socket.socketpair()
        with c,s:
            c.sendall(frame(payload))
            if expected is None:
                with self.assertRaises((ValueError, OSError, TimeoutError, EOFError)):
                    authority.exchange(s)
                self.assertTrue(authority.failed)
                return
            authority.exchange(s)
            result = read_frame(c.fileno(),18,138,time.monotonic()+1)
            frames,n = struct.unpack_from('>qH',result)
            self.assertEqual(frames,expected)
            self.assertEqual(n,len(result)-10)
            self.key.public_key().verify(result[10:],payload+result[:8],ec.ECDSA(hashes.SHA256()))
            with self.assertRaises(InvalidSignature):
                self.key.public_key().verify(result[10:],payload+struct.pack('>q',frames+1),ec.ECDSA(hashes.SHA256()))
            return result

    def test_wire_zero_then_actual_counts(self):
        self.send(self.payload,0)
        self.assertEqual(self.r.reads,2)
        time.sleep(.005)
        self.r.rows = [(5,1,0),(7,1,0)]
        self.send(request(seq=2,nonce=2)[0],7)
        # No movement just because wall time advances.
        self.r.rows = [(7,1,0)]*2
        self.send(request(seq=3,nonce=3)[0],7)

    def test_zero_initial_requires_both_scans(self):
        for rows in ([(0,1,0)]*2,[(0,0,0),(1,1,0)],[(0,0,1)]*2):
            with self.subTest(rows=rows):
                r=FakeReader(); r.rows=rows
                self.send(self.payload,authority=CounterAuthority(self.f,r,self.key))

    def test_bad_scope_replay_and_zero_nonce(self):
        for bad in (request(rate=48000)[0],request(seq=2)[0],request(nonce=0)[0],self.payload[:-1]):
            with self.subTest(bad=bad[-8:]):
                self.send(bad,authority=CounterAuthority(self.f,FakeReader(),self.key))
        self.send(self.payload,0)
        self.send(self.payload)
        self.r.rows=[(0,0,0)]*2
        self.send(request(seq=2,nonce=2)[0]) # no resurrection

    def test_rate_config_is_not_implicit(self):
        self.send(self.payload,authority=CounterAuthority(replace(self.f,rate=48000),self.r,self.key))

    def test_counter_regression_fault_and_restart(self):
        for bad in ((2,1,0),(4,0,0),(4,2,0),(4,1,1),(4.5,1,0),(2**32,1,0)):
            with self.subTest(bad=bad):
                r=FakeReader(); a=CounterAuthority(self.f,r,self.key)
                self.send(self.payload,0,authority=a); time.sleep(.003)
                r.rows=[(3,1,0)]*2; self.send(request(seq=2,nonce=2)[0],3,authority=a)
                r.rows=[bad]*2; self.send(request(seq=3,nonce=3)[0],authority=a)

    def test_no_counter_wrap_or_rate_guess(self):
        self.send(self.payload,0)
        self.r.rows=[(2**32-1,1,0)]*2
        self.send(request(seq=2,nonce=2)[0])

    def test_expiry_and_stale_challenge(self):
        for attribute,value in [('last',time.monotonic()-2),('first',time.monotonic()-1801)]:
            with self.subTest(attribute=attribute):
                a=CounterAuthority(self.f,FakeReader(),self.key)
                self.send(self.payload,0,authority=a)
                setattr(a,attribute,value)
                self.send(request(seq=2,nonce=2)[0],authority=a)
        self.send(self.payload,authority=CounterAuthority(replace(self.f,expires_unix=0),self.r,self.key))

    def test_loss_before_signature_output_and_deadline(self):
        self.r.bad_identity=True
        self.send(self.payload)
        r=FakeReader(); r.delay=.16
        self.send(self.payload,authority=CounterAuthority(self.f,r,self.key))

    def test_reviewed_schema_and_private_key(self):
        for k,v in [('scope','LISTENING'),('scope_sha256','x'),('usb_path','../../x'),('expires_unix',1),('rate',True),('public_der_b64','!')]:
            with self.subTest(k=k), self.assertRaises(ValueError):
                Fixture.read(json.dumps({**self.conf,k:v}).encode())
        with self.assertRaises(ValueError): Fixture.read(b'{"schema":1,"schema":2}')
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/'key.pem'
            p.write_bytes(self.key.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.NoEncryption()))
            p.chmod(0o600); load_signer(p,self.f)
            p.chmod(0o644)
            with self.assertRaises(ValueError): load_signer(p,self.f)
            p.chmod(0o600)
            with self.assertRaises(ValueError): load_signer(p,replace(self.f,public_der=b'other'))

    def test_scope_and_rate_canonical(self):
        self.assertEqual(parse_request(self.payload,include_rate=True)[-1],96000)
        self.assertEqual(parse_request(self.payload)[0],self.scope)

    def reference(self, **kw):
        payload, digest = request(rate=8000, encoding='NATIVE_16_IN_32_LE', bits=16, width=2, **kw)
        conf = {**self.conf, 'schema':'Michi/Wave2/T7PlayoutFixture/v2', 'scope':'NON_LISTENING_AD5545_REFERENCE_REVIEWED',
                'scope_sha256':digest, 'rate':8000, 'expected_frames':3}
        return payload, Fixture.read(json.dumps(conf).encode())

    def test_reference_exact_arm_and_budget(self):
        payload, f = self.reference()
        for bad in ((0,0,0,1),(0,1,0,0),(0,0,0,2)):
            with self.subTest(bad=bad):
                r=FakeReader(); r.rows=[bad]*2
                self.send(payload,authority=CounterAuthority(f,r,self.key))
        r=FakeReader();r.rows=[(0,0,0,0)]*2;a=CounterAuthority(f,r,self.key)
        self.send(payload,0,authority=a)
        def q(seq): return self.reference(seq=seq,nonce=seq)[0]
        r.rows=[(0,0,0,0),(0,0,0,1)];self.send(q(2),0,authority=a)
        time.sleep(.005)
        r.rows=[(1,1,0,1),(3,1,0,1)];self.send(q(3),3,authority=a)
        r.rows=[(4,1,0,1)]*2;self.send(q(4),authority=a)
        self.assertTrue(a.failed)

    def test_reference_disarm_and_geometry(self):
        payload,f=self.reference();r=FakeReader();r.rows=[(0,0,0,0)]*2;a=CounterAuthority(f,r,self.key)
        self.send(payload,0,authority=a)
        r.rows=[(0,0,0,1),(0,0,0,0)]
        self.send(self.reference(seq=2,nonce=2)[0],authority=a)
        payload,f=self.reference(channels=1)
        self.send(payload,authority=CounterAuthority(f,FakeReader(),self.key))
        self.assertIsNone(self.f.expected_frames)

    def test_register_validation_and_live_reader(self):
        for bad in (-1,2**32,1.1,float('nan'),True):
            with self.subTest(bad=bad), self.assertRaises(ValueError): uint(bad)
        class Ljm:
            constants=types.SimpleNamespace(dtT7=7,ctUSB=1)
            def openS(self,*args):
                if args != ('T7','USB','123'): raise AssertionError(args)
                return 42
            def registerDeviceReconnectCallback(self,h,cb): self.cb=cb
            def getHandleInfo(self,h): return (7,1,123,0,0,64)
            def eReadNames(self,h,n,names):
                if n != len(names): raise AssertionError('shape')
                return [self.values[k] for k in names]
            def close(self,h): self.closed=True
        fake=Ljm()
        fake.values={'SERIAL_NUMBER':123,'FIRMWARE_VERSION':1.0,**CONFIG,'DIO_DIRECTION':0,'DIO_STATE':0,**dict(zip(COUNTERS,(10,1,0)))}
        with patch.dict(sys.modules,{'labjack':types.SimpleNamespace(ljm=fake)}), patch('wave2_usb_playout_t7_authority.usb_identity',return_value=('port',1,1,2)):
            r=T7CounterReader(self.f)
            try:
                self.assertEqual(r.read(time.monotonic()+1),(10,1,0))
                for name,bad in [('DIO16_EF_INDEX',8),('STREAM_ENABLE',1),('DIO_DIRECTION',1),('DIO_STATE',8),('FIRMWARE_VERSION',2)]:
                    value=fake.values[name];fake.values[name]=bad
                    with self.assertRaises(ValueError): r.read(time.monotonic()+1)
                    fake.values[name]=value
                fake.cb(42)
                with self.assertRaises(ValueError): r.read(time.monotonic()+1)
            finally: r.close()
            self.assertTrue(fake.closed)


if __name__ == '__main__': unittest.main()
