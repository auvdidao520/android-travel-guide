"""Issue #853: a plan the user deliberately stopped (or cancelled
waiting for) was correctly recognised -- 「此行程已停止。」-- but the
auxiliary hint still said 「你的偏好还在输入框里，可直接发送重试」,
inviting the user to restart exactly what they just stopped.

The hint must know the failure was a deliberate stop/cancel: the
restored preference stays editable without a retry nudge, a newer
draft is still named as new, and ordinary failures keep the retry
hint.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            '/ItineraryActivity.java').read_text(encoding='utf-8')
INPUT = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
         '/PlannerInput.java').read_text(encoding='utf-8')


class StoppedPlanNoRetryHint(unittest.TestCase):
    def test_hint_receives_deliberate_stop_flag(self):
        self.assertIn('PlannerInput.failureHint(composer.getText().toString(),'
                      ' lastRequest,', ACTIVITY)
        self.assertIn('STOPPED_ERROR.equals(error)', ACTIVITY)
        self.assertIn('CANCELLED_ERROR.equals(error)', ACTIVITY)
        # The recognised stop/cancel texts are the same constants the
        # hint check compares against, so they cannot drift apart.
        self.assertIn('case STOPPED: return STOPPED_ERROR;', ACTIVITY)
        self.assertIn('case CANCELLED: return CANCELLED_ERROR;', ACTIVITY)

    def test_stopped_hint_does_not_encourage_retry(self):
        self.assertIn('boolean deliberateStop', INPUT)
        self.assertIn('你的偏好还在输入框里，可修改后再发送。', INPUT)
        # Ordinary failures keep the direct-retry hint.
        self.assertIn('你的偏好还在输入框里，可直接发送重试。', INPUT)


if __name__ == '__main__':
    unittest.main()
