"""Host regression for issue #631: on the legacy async map-draft
entry the submission was accepted (202), but the first status GET
was rate-limited once (429 + Retry-After) and the app reported the
service busy and abandoned the accepted receipt, although polling
the same receipt again delivers the draft. A 429 on the status
query is the gateway throttling the query, not a submit-time
rejection: keep polling the same receipt inside the original
deadline after the advertised delay, never resubmit, and keep a
submit-time 429 (and an explicit terminal error body) terminal --
mirroring the plan-trip entry (#494). Source-contract check, not
an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ASYNC = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
         'AsyncMapDraft.java').read_text(encoding='utf-8')
CLIENT = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
          'OvsaClient.java').read_text(encoding='utf-8')


def method(source, name):
    start = source.index(name)
    nxt = source.find('\n    private ', start + 1)
    nxt2 = source.find('\n    static ', start + 1)
    ends = [n for n in (nxt, nxt2) if n != -1]
    return source[start:min(ends) if ends else len(source)]


class LegacyReceiptPoll429(unittest.TestCase):
    def test_poll_429_busy_keeps_polling_same_receipt(self):
        self.assertIn('rateLimitedPoll(error)', ASYNC)
        helper = method(ASYNC, 'static boolean rateLimitedPoll(')
        self.assertIn('failure.status == 429', helper)
        self.assertIn('OvsaClient.Problem.BUSY', helper,
                      'only a busy classification earns the grace; an '
                      'explicit terminal code stays terminal')
        await_body = method(ASYNC, 'MapDraftWire.Reply await(')
        self.assertIn('checkDraftReceipt(selected, receipt, budgetMs())',
                      await_body, 'the same receipt is re-polled')
        self.assertNotIn('beginDraftReceipt', await_body,
                         'the POST is never resent from the poll loop')

    def test_submit_429_stays_a_definite_rejection(self):
        submit = method(ASYNC, 'static boolean uncertainSubmit(')
        self.assertNotIn('429', submit,
                         'a submit-time 429 must not become uncertain')
        self.assertNotIn('rateLimitedPoll', submit)

    def test_advertised_delay_is_carried_and_honoured(self):
        self.assertIn('final int retryAfterMs;', CLIENT)
        failure = method(CLIENT, 'static Failure failure(')
        self.assertIn('getHeaderField("Retry-After")', failure)
        self.assertIn('getHeaderFieldDate("Date", 0)', failure,
                      'a date-form Retry-After anchors on the '
                      'response Date, not the phone clock')
        await_body = method(ASYNC, 'MapDraftWire.Reply await(')
        self.assertIn('error.retryAfterMs', await_body,
                      'the poll pause honours the advertised delay '
                      'inside the original deadline')


if __name__ == '__main__':
    unittest.main()
