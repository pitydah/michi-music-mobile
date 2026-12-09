"""Synthetic parser regressions, not Android or instrument qualification. NOT_RUN."""
import unittest
from wave2_tier2_qualify_host import mappings, receipts, host_receipts, installed_target

TOKEN = 'a' * 32
DIGEST = 'b' * 64
MARK = f'INSTRUMENTATION_STATUS: wave2QualificationReceipt={TOKEN}:{DIGEST}:READ_ONLY_TWO_SIGNED_EXCHANGES'
OK = '\n'.join([MARK, 'INSTRUMENTATION_STATUS_CODE: 0', 'OK (1 test)', 'INSTRUMENTATION_CODE: -1'])
HOST = f'MW2V_QUALIFICATION {TOKEN} 1 {"c"*64}\nMW2V_QUALIFICATION {TOKEN} 2 {"d"*64}\n'


class QualificationParsers(unittest.TestCase):
    def test_exact_reverse_mapping(self):
        self.assertEqual(mappings('UsbFfs tcp:18091 tcp:18091\n'), {'tcp:18091': 'tcp:18091'})
        for bad in ['invalid', 'UsbFfs tcp:1 tcp:1\nUsbFfs tcp:1 tcp:2']:
            with self.assertRaises(ValueError):
                mappings(bad)

    def test_exact_instrumentation_target(self):
        component = "org.example.test/androidx.test.runner.AndroidJUnitRunner"
        line = f"instrumentation:{component} (target=org.example)"
        self.assertEqual(installed_target(line, component), "org.example")
        for bad in [line+"\n"+line, line.replace("org.example)", "bad target)"), "missing"]:
            with self.assertRaises(ValueError):
                installed_target(bad, component)

    def test_android_receipt(self):
        receipts(OK, TOKEN, DIGEST)
        for bad in [OK.replace(TOKEN, '0'*32), OK.replace('OK (1 test)', 'OK (0 tests)'),
                    OK + '\nINSTRUMENTATION_STATUS_CODE: -2', OK+'\n'+MARK,
                    OK.replace('INSTRUMENTATION_CODE: -1', 'INSTRUMENTATION_CODE: 0')]:
            with self.assertRaises(ValueError):
                receipts(bad, TOKEN, DIGEST)

    def test_independent_host_receipts(self):
        self.assertEqual(host_receipts(HOST, TOKEN), ['c'*64, 'd'*64])
        for bad in [HOST.replace('d'*64, 'c'*64), HOST.splitlines()[0],
                    HOST.replace(' 2 ', ' 1 '), HOST.replace(TOKEN, '0'*32), HOST+HOST]:
            with self.assertRaises(ValueError):
                host_receipts(bad, TOKEN)
