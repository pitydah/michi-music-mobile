#!/usr/bin/env python3
"""Synthetic schema fixtures, not official CycloneDX schema certification."""
import hashlib
import json
import tempfile
import unittest
from pathlib import Path

from verify_wave2_cyclonedx_schema import BASE, NAMES, validate_bom


class SchemaFixtures(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name)
        self.lock = {}
        self.write(NAMES[0], {'$id': BASE + NAMES[0], 'type': 'object',
                             'required': ['bomFormat'], 'properties': {'bomFormat': {'$ref': NAMES[1]}}})
        self.write(NAMES[1], {'type': 'string', 'enum': ['CycloneDX']})
        self.write(NAMES[2], {'type': 'object'})

    def write(self, name, value):
        raw = json.dumps(value).encode()
        (self.dir / name).write_bytes(raw)
        self.lock[name] = hashlib.sha256(raw).hexdigest()

    def valid_bom(self):
        return {'bomFormat': 'CycloneDX', 'specVersion': '1.5'}

    def test_local_ref(self):
        self.assertEqual(validate_bom(self.valid_bom(), self.dir, self.lock), self.lock)

    def test_bad_bom(self):
        with self.assertRaises(ValueError): validate_bom({'bomFormat': 'invalid', 'specVersion': '1.5'}, self.dir, self.lock)

    def test_wrong_spec_version(self):
        for version in ('1.4', '1.6', '', None):
            bom = self.valid_bom()
            bom['specVersion'] = version
            with self.assertRaises(ValueError): validate_bom(bom, self.dir, self.lock)

    def test_missing_bom_format(self):
        with self.assertRaises(ValueError): validate_bom({'specVersion': '1.5'}, self.dir, self.lock)

    def test_bad_hash(self):
        self.lock[NAMES[1]] = '0'*64
        with self.assertRaises(ValueError): validate_bom(self.valid_bom(), self.dir, self.lock)

    def test_missing_schema(self):
        del self.lock[NAMES[2]]
        with self.assertRaises(ValueError): validate_bom(self.valid_bom(), self.dir, self.lock)

    def test_remote_reference_blocked(self):
        self.write(NAMES[0], {'$id': BASE + NAMES[0], '$ref': 'https://example.invalid/schema.json'})
        with self.assertRaises(ValueError): validate_bom(self.valid_bom(), self.dir, self.lock)

    def test_wrong_identity(self):
        self.write(NAMES[0], {'$id': 'https://example.invalid/not-cdx', 'type': 'object'})
        with self.assertRaises(ValueError): validate_bom(self.valid_bom(), self.dir, self.lock)


if __name__ == '__main__':
    unittest.main()
