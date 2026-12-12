"""Issue #444: a real version conflict on history-route save was shown
as the generic retryable failure, so retrying with the stale baseline
looped forever. The Activity must carry the conflict decision through
to the status line instead of discarding it."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/ItineraryRouteActivity.java').read_text(encoding='utf-8')


class HistoryRouteConflict(unittest.TestCase):
    def test_conflict_reaches_status_line(self):
        block = re.search(r'private void save\(\) \{.*?\n    private void showOriginal', ACTIVITY, re.S).group(0)
        self.assertIn('Decision.CONFLICT', block)
        self.assertIn('HistoryRouteSave.failureMessage(conflict)', block)


if __name__ == '__main__':
    unittest.main()
