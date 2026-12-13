"""Issue #846: legacy async map planning across rotations. Page B's
status query got a canonical 202 with Retry-After: 5; ~180ms later
the destroyed page A's older query returned 202 with Retry-After: 1
and overwrote the still-valid 5s wait, so page C polled after ~1.4s.
The new entry already keeps the later deadline for the same receipt
(AsyncPlanTrip.recordNextPollWait); the legacy entry must do the
same for both waiting steps and transient-failure backoffs, while an
elapsed window is never reused.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ASYNC = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
         '/AsyncMapDraft.java').read_text(encoding='utf-8')


class LegacyWaitNotShortened(unittest.TestCase):
    def test_waiting_step_keeps_later_deadline(self):
        self.assertIn('nextPollAtNanos = Math.max(nextPollAtNanos,', ASYNC)
        # The unconditional overwrite is gone.
        self.assertNotIn(
            'nextPollAtNanos = System.nanoTime()'
            ' + TimeUnit.MILLISECONDS.toNanos(step.waitMs);', ASYNC)

    def test_failure_backoff_keeps_later_deadline(self):
        self.assertNotIn(
            'nextPollAtNanos = System.nanoTime()'
            ' + TimeUnit.MILLISECONDS.toNanos(delayMs);', ASYNC)
        # Both record paths go through the max-keeping helper.
        self.assertGreaterEqual(ASYNC.count('recordNextPollWait('), 3)


if __name__ == '__main__':
    unittest.main()
