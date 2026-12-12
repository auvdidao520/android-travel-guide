"""Issue #639: a legacy async-map receipt poll answered HTTP 202
with a chunked (no Content-Length) waiting body over the 16 KiB
cap. The length-known path kept the real status, but the
streaming overflow in readResponse hardcoded status 200, so the
still-pending ticket looked like a damaged final draft and the
receipt was abandoned instead of repolled within the deadline.

The body cap stays; the overflow failure must carry the actual
HTTP status the caller received, at every readResponse call site
(exchange, error-body read, plan-trip poll). A damaged final 200
stays terminal because its real status is 200. Source-contract
check.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
OVSA = (BASE / 'OvsaClient.java').read_text(encoding='utf-8')
PLAN = (BASE / 'PlanTripClient.java').read_text(encoding='utf-8')
ASYNC = (BASE / 'AsyncMapDraft.java').read_text(encoding='utf-8')


class LegacyReceiptOversized202(unittest.TestCase):
    def test_overflow_keeps_actual_status(self):
        body = re.search(r'static String readResponse\(.*?\n    \}\n',
                         OVSA, re.S).group(0)
        self.assertNotIn('INVALID_REPLY, 200', body,
                         'streaming overflow must not invent a 200')
        self.assertRegex(body, r'INVALID_REPLY, status\)')

    def test_callers_pass_their_status(self):
        self.assertIn('readResponse(in, connection, deadline, readMs, status)', OVSA)
        self.assertIn('readResponse(in,c,deadline,READ_MS,code)', PLAN)

    def test_202_invalid_reply_still_repolls(self):
        # The legacy waiter only repolls a bad waiting body marked
        # 202; with the real status preserved it can do so.
        self.assertIn('failure.status == 202', ASYNC)
        self.assertIn('Problem.INVALID_REPLY', ASYNC)


if __name__ == '__main__':
    unittest.main()
