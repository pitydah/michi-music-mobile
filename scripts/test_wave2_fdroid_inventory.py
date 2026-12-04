#!/usr/bin/env python3
"""Synthetic negative/positive fixtures for the license gate; not actual F-Droid evidence."""
import copy
import json
import tempfile
from pathlib import Path
from unittest.mock import patch
import unittest
from verify_wave2_fdroid_inventory import verify, cyclonedx, parse_json, inventory_delta, main


class InventoryTests(unittest.TestCase):
    def setUp(self):
        self.artifact = {'name': 'sample.aar', 'sha256': 'a' * 64, 'bytes': 123}
        self.report = {'schema': 'michi-fdroid-resolved-v1', 'configuration': 'fdroidReleaseRuntimeClasspath', 'root': 'project :app',
                       'components': [{'id': 'project :app', 'external': False, 'coordinate': None},
                                      {'id': 'example:sample:1', 'external': True, 'coordinate': 'example:sample:1'}],
                       'edges': [{'from': 'project :app', 'to': 'example:sample:1', 'requested': 'example:sample:1'}],
                       'artifacts': [dict(self.artifact, component='example:sample:1')]}
        self.review = {'schema': 'michi-fdroid-license-review-v1', 'reviews': {'example:sample:1': {
            'decision': 'approved', 'licenseExpression': 'Apache-2.0', 'evidence': 'synthetic fixture only', 'artifacts': [copy.deepcopy(self.artifact)]}}}

    def test_invalid_external_flag(self):
        self.report['components'][1]['external'] = 'true'
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_external_root(self):
        self.report['root'] = 'example:sample:1'
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_internal_coordinate_hidden(self):
        self.report['components'][0]['coordinate'] = 'com.google.firebase:sample:1'
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_malformed_coordinates(self):
        for coordinate in ('example::1', ' example:sample:1', 'example:sample:1 2'):
            self.report['components'][1]['coordinate'] = coordinate
            with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_duplicate_artifact_basename(self):
        self.report['artifacts'].append(dict(self.report['artifacts'][0], sha256='b'*64))
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_artifact_names(self):
        for name in ('.', '..', ' sample.aar', 'sample.aar\n', 'a/b'):
            self.report['artifacts'][0]['name'] = name
            with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_review_bytes_strict(self):
        self.report['artifacts'][0]['bytes'] = 1
        self.review['reviews']['example:sample:1']['artifacts'][0]['bytes'] = True
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_false_metadata_only(self):
        self.review['reviews']['example:sample:1']['metadataOnly'] = True
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_control_in_component_id(self):
        self.report['components'][1]['id'] += '\n'
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_invalid_spdx(self):
        for expression in ('MIT OR', 'not-a-license', 'LicenseRef-local', 'MIT AND (Apache-2.0'):
            self.review['reviews']['example:sample:1']['licenseExpression'] = expression
            with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_spdx_expression_export(self):
        self.review['inventorySha256'] = 'b'*64
        self.review['reviews']['example:sample:1']['licenseExpression'] = 'mit OR apache-2.0'
        verify(self.report, self.review)
        bom = cyclonedx(self.report, self.review)
        self.assertEqual(bom['components'][0]['licenses'], [{'expression': 'MIT OR Apache-2.0'}])

    def test_duplicate_json_keys(self):
        with self.assertRaises(ValueError): parse_json(b'{"a":1,"a":2}')

    def test_nonfinite_json(self):
        with self.assertRaises(ValueError): parse_json(b'{"a":NaN}')

    def test_delta_identical(self):
        delta = inventory_delta(self.report, copy.deepcopy(self.report))
        self.assertFalse(delta['changedArtifacts'])
        self.assertFalse(delta['addedEdges'])
        self.assertEqual(delta['approval'], 'NOT_TRANSFERRED')

    def test_delta_artifact_change(self):
        new = copy.deepcopy(self.report)
        new['artifacts'][0]['sha256'] = 'b' * 64
        self.assertIn('example:sample:1', inventory_delta(self.report, new)['changedArtifacts'])

    def test_delta_requested_selector(self):
        new = copy.deepcopy(self.report)
        new['edges'][0]['requested'] = 'example:sample:+'
        delta = inventory_delta(self.report, new)
        self.assertEqual(len(delta['addedEdges']), 1)
        self.assertEqual(len(delta['removedEdges']), 1)

    def test_delta_version_change(self):
        new = copy.deepcopy(self.report)
        new['components'][1].update(id='example:sample:2', coordinate='example:sample:2')
        new['edges'][0].update(to='example:sample:2', requested='example:sample:2')
        new['artifacts'][0]['component'] = 'example:sample:2'
        delta = inventory_delta(self.report, new)
        self.assertEqual(delta['addedCoordinates'], ['example:sample:2'])
        self.assertEqual(delta['removedCoordinates'], ['example:sample:1'])

    def test_delta_rejects_bad_graph(self):
        new = copy.deepcopy(self.report)
        new['edges'].clear()
        with self.assertRaises(ValueError): inventory_delta(self.report, new)

    def test_duplicate_dependency_edge(self):
        self.report['edges'].append(copy.deepcopy(self.report['edges'][0]))
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_bad_dependency_selector(self):
        self.report['edges'][0]['requested'] = 'example:sample:\n1'
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_draft_delta_no_approval(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            previous, current, output = (root / x for x in ('old.json', 'new.json', 'review.json'))
            previous.write_text(json.dumps(self.report))
            new = copy.deepcopy(self.report)
            new['artifacts'][0]['sha256'] = 'b' * 64
            current.write_text(json.dumps(new))
            with patch('sys.argv', ['verify', str(current), str(output), '--draft-review', '--previous-inventory', str(previous)]):
                self.assertEqual(main(), 0)
            draft = json.loads(output.read_text())
            self.assertEqual(draft['reviews']['example:sample:1']['decision'], 'unreviewed')
            self.assertEqual(draft['delta']['approval'], 'NOT_TRANSFERRED')
            self.assertIn('example:sample:1', draft['delta']['changedArtifacts'])
            self.assertNotEqual(draft['previousInventorySha256'], draft['inventorySha256'])

    def test_exact_review(self):
        self.assertEqual(verify(self.report, self.review), (1, 1))

    def test_changed_artifact(self):
        self.report['artifacts'][0]['sha256'] = 'b' * 64
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_missing_review(self):
        self.review['reviews'].clear()
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_unreviewed(self):
        self.review['reviews']['example:sample:1']['decision'] = 'unreviewed'
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_wrong_variant(self):
        self.report['configuration'] = 'normalReleaseRuntimeClasspath'
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_unreachable_node(self):
        self.report['edges'].clear()
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_forbidden(self):
        self.report['components'][1]['coordinate'] = 'com.google.android.gms:play-services:1'
        with self.assertRaises(ValueError): verify(self.report, self.review)

    def test_metadata_only_requires_review(self):
        self.report['artifacts'].clear()
        self.review['reviews']['example:sample:1']['artifacts'].clear()
        with self.assertRaises(ValueError): verify(self.report, self.review)
        self.review['reviews']['example:sample:1']['metadataOnly'] = True
        self.assertEqual(verify(self.report, self.review), (1, 0))


if __name__ == '__main__':
    unittest.main()
