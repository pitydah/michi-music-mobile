import tempfile
import unittest
from pathlib import Path
from verify_wave2_junit_gate import evaluate


class GateTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.p = Path(self.temp.name) / 'junit.xml'
        self.expected = ['Suite#test']
    def tearDown(self):
        self.temp.cleanup()
    def runxml(self, xml):
        self.p.write_text(xml)
        return evaluate(self.expected, [self.p])
    def test_pass(self):
        self.assertTrue(self.runxml('<testsuite><testcase classname="Suite" name="test"/></testsuite>')['pass'])
    def test_skip(self):
        self.assertFalse(self.runxml('<testsuite><testcase classname="Suite" name="test"><skipped/></testcase></testsuite>')['pass'])
    def test_fail(self):
        self.assertFalse(self.runxml('<testsuite><testcase classname="Suite" name="test"><failure/></testcase></testsuite>')['pass'])
    def test_error(self):
        self.assertFalse(self.runxml('<testsuite><testcase classname="Suite" name="test"><error/></testcase></testsuite>')['pass'])
    def test_missing(self):
        self.assertFalse(evaluate(self.expected,[self.p])['pass'])
    def test_empty(self):
        self.assertFalse(self.runxml('<testsuite/>')['pass'])
    def test_wrong_id(self):
        self.assertFalse(self.runxml('<testsuite><testcase classname="Other" name="test"/></testsuite>')['pass'])
    def test_duplicate(self):
        self.assertFalse(self.runxml('<testsuite><testcase classname="Suite" name="test"/><testcase classname="Suite" name="test"/></testsuite>')['pass'])
    def test_unrelated_fail(self):
        self.assertFalse(self.runxml('<testsuite><testcase classname="Suite" name="test"/><testcase classname="Other" name="bad"><failure/></testcase></testsuite>')['pass'])
    def test_summary_fail(self):
        self.assertFalse(self.runxml('<testsuite failures="1"><testcase classname="Suite" name="test"/></testsuite>')['pass'])
    def test_bad_xml(self):
        self.assertFalse(self.runxml('<testsuite>')['pass'])
    def test_bad_root(self):
        self.assertFalse(self.runxml('<other><testcase classname="Suite" name="test"/></other>')['pass'])
    def test_empty_expected(self):
        with self.assertRaises(ValueError): evaluate([], [self.p])
    def test_no_reports(self):
        with self.assertRaises(ValueError): evaluate(self.expected, [])
    def test_duplicate_expected(self):
        with self.assertRaises(ValueError): evaluate(self.expected*2,[self.p])
    def test_aggregate_failure(self):
        self.assertFalse(self.runxml('<testsuites errors="1"><testsuite><testcase classname="Suite" name="test"/></testsuite></testsuites>')['pass'])
    def test_nested(self):
        self.assertTrue(self.runxml('<testsuites><testsuite><testcase classname="Suite" name="test"/></testsuite></testsuites>')['pass'])
if __name__ == '__main__': unittest.main()
