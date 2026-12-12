"""Host regression guard for issue #358.

Choosing a same-coordinate leg (B->C) while another leg's road query
(A->B) is still in flight must only report that B->C cannot be
queried. The same-point branch used to call clearEstimate(), which
dropped every leg's callbacks, timers and pending results, so the
A->B answer was rejected when it arrived and never drawn. Two valid
queries already coexist per leg (#221); a leg that sends no request
must not cancel the others either.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
         / 'ItineraryEstimatePanel.java').read_text(encoding='utf-8')


class SamePointEstimate(unittest.TestCase):
    def test_same_point_branch_keeps_other_legs_pending(self):
        body = re.search(r'private void request\(.*?'
                         r'\n    private void receive\(', PANEL, re.S).group(0)
        branch = re.search(r'if \(segment\.samePoint\(\)\) \{(.*?)\n        \}',
                           body, re.S).group(1)
        # Only the notice for this leg; no clearing of shared state.
        self.assertIn('起点和终点坐标相同，无法查询用时。', branch)
        for clearing in ('clearEstimate()', 'stopTimers()',
                         'roadCallbacks.clear()', 'estimate.clear()',
                         'timeouts.clear()', 'picker.dismiss()'):
            self.assertNotIn(clearing, branch)


if __name__ == '__main__':
    unittest.main()
