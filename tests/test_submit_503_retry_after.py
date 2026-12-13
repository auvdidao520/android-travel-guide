"""Issue #841: the first planning POST answered a bare gateway 503
with a valid Retry-After, body {} -- outcome uncertain, original
receipt kept, no resubmit (all correct) -- but both entries then
polled the receipt almost immediately instead of honouring the
advertised wait (RFC 9110 10.2.3). The same header on a 202, or on a
status GET, was honoured; only the uncertain-submit branch dropped
the parsed hint.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ITIN = ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
CLIENT = (ITIN / 'PlanTripClient.java').read_text(encoding='utf-8')
ASYNC_PLAN = (ITIN / 'AsyncPlanTrip.java').read_text(encoding='utf-8')
ASYNC_MAP = (ITIN / 'AsyncMapDraft.java').read_text(encoding='utf-8')


class Submit503RetryAfter(unittest.TestCase):
    def test_new_entry_keeps_hint_on_uncertain_submit(self):
        # The bare-gateway branch returns the parsed hint instead of 0.
        self.assertIn(
            'return new Submission(false, explicitRejection.retryAfterMs, null);',
            CLIENT)
        # An uncertain submission with a hint records the wait before
        # the first GET; without one it still polls at once (#124).
        self.assertIn('else if (submission.retryAfterMs() > 0)', ASYNC_PLAN)
        self.assertIn('recordNextPollWait(submission.retryAfterMs());',
                      ASYNC_PLAN)

    def test_legacy_entry_keeps_hint_on_uncertain_submit(self):
        self.assertIn('failure.retryAfterMs', ASYNC_MAP)
        # The recorded window only ever extends, never shortens.
        self.assertIn('Math.max(nextPollAtNanos', ASYNC_MAP)


if __name__ == '__main__':
    unittest.main()
