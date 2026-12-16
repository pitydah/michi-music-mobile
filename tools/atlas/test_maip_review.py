"""Authored regression scenarios; execution delegated to authorized integrator."""
import copy
import unittest
from maip_editor import draft_dossier, validate_dossier


class ReviewDossierTest(unittest.TestCase):
    def setUp(self):
        source = {"title": "Fixture", "url": "https://example.org/fact"}
        self.corpus = {"revision": 1, "records": [{"genreId": "fixture", "revision": "r1",
            "overview": "Synthetic fact", "source": source, "milestones": [], "scenes": [], "relations": [],
            "reviews": [{"approvalId": "fixture-review", "licenseRef": "fixture-rights"}]}]}
        self.binding = {"payloadSha256": "a" * 64}
        self.dossier = draft_dossier(self.binding, self.corpus)

    def approved(self):
        d = copy.deepcopy(self.dossier)
        d.update(status="approved", releaseReviewer="Fixture", releaseReviewedOn="2026-01-01", releaseRationale="Synthetic approval")
        f = d["facts"][0]
        f.update(status="approved", reviewer="Fixture", reviewedOn="2026-01-01", rationale="Synthetic review")
        f["rights"][0].update(decision="original-paraphrase", attribution="Fixture", basis="Synthetic rights decision")
        return d

    def test_pending_rejected(self):
        with self.assertRaises(ValueError):
            validate_dossier(self.dossier, self.binding, self.corpus)

    def test_exact_review_binding(self):
        d = self.approved()
        self.assertEqual(len(validate_dossier(d, self.binding, self.corpus)), 64)
        changed = copy.deepcopy(self.corpus)
        changed["records"][0]["overview"] += " changed"
        with self.assertRaises(ValueError):
            validate_dossier(d, self.binding, changed)
        with self.assertRaises(ValueError):
            validate_dossier(d, {"payloadSha256": "b" * 64}, self.corpus)

    def test_binding_rejects_numeric_type_substitution(self):
        binding = {**self.binding, "baseRevision": 0, "nextRevision": 1}
        d = self.approved()
        d["binding"] = copy.deepcopy(binding)
        self.assertEqual(64, len(validate_dossier(d, binding, self.corpus)))
        for field, substitute in (("baseRevision", False), ("nextRevision", True),
                                  ("nextRevision", 1.0), ("baseRevision", 0.0)):
            altered = copy.deepcopy(d)
            altered["binding"][field] = substitute
            with self.assertRaises(ValueError):
                validate_dossier(altered, binding, self.corpus)

    def test_missing_rights_rejected(self):
        d = self.approved()
        d["facts"][0]["rights"] = []
        with self.assertRaises(ValueError):
            validate_dossier(d, self.binding, self.corpus)

    def test_review_mutation_changes_digest(self):
        d = self.approved()
        before = validate_dossier(d, self.binding, self.corpus)
        d["facts"][0]["rationale"] = "Different synthetic review"
        self.assertNotEqual(before, validate_dossier(d, self.binding, self.corpus))
