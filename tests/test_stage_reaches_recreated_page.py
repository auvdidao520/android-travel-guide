"""Issue #835: the pre-rotation page's in-flight status GET received
"t3 started" after the recreated page had snapshotted "t3 created".
The shared receipt stage advanced, but the update was reported only
to the destroyed page's callback, so the visible page kept showing
行程工单已创建 until the draft arrived. A stage advance must reach
the currently observing (recreated) page, never move backwards, and
must not add a query or resubmit. Source-contract check; behaviour
is host-tested in PlanTripClientHostTest.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ASYNC = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
         'AsyncPlanTrip.java').read_text(encoding='utf-8')
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryActivity.java').read_text(encoding='utf-8')


class StageReachesRecreatedPage(unittest.TestCase):
    def test_receipt_notifies_current_observer(self):
        self.assertIn('void observeStage(Consumer<String> listener)', ASYNC)
        report = re.search(r'private synchronized void reportStage.*?\n    }',
                           ASYNC, re.S).group(0)
        self.assertIn('stageListener', report,
                      'advance goes to the live page, not only the '
                      'querying (possibly destroyed) owner (#835)')
        self.assertIn('stageRank(next) < stageRank(stage)', report,
                      'stage still never moves backwards (#175)')

    def test_recreated_page_observes_before_snapshot(self):
        resume = re.search(r'private void resumePlanReceipt.*?\n    }',
                           ACTIVITY, re.S).group(0)
        self.assertIn('request.observeStage(', resume)
        self.assertLess(resume.index('request.observeStage('),
                        resume.index('taskStage = request.stage();'),
                        'observe first, then snapshot: no advance can '
                        'fall between them (#835)')

    def test_destroyed_page_unregisters_only_its_own_listener(self):
        self.assertIn('clearStageListener(', ASYNC)
        self.assertIn('clearStageListener(stageObserver)', ACTIVITY)


if __name__ == '__main__':
    unittest.main()
