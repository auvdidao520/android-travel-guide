"""Issue #832: the day editor chose 恢复原始单日安排 while no stop was
visited; another screen then marked a stop in the second day (titled
第 1 天) visited before 保存. The write transaction re-read the fresh
visited marks but ran only the generic draft guard, which borrows the
#712 emptied-in-this-draft explanation, so the restore merged the
visited stop into the first day. The restore intent must travel to
the transaction and be rechecked there with the strict restore guard
against the fresh marks; a manual emptied-day removal (#712) keeps
the generic guard. Source-contract check; the guard semantics
themselves are host-tested in ItineraryDaysHostTest (#712/#165).
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryDaysActivity.java').read_text(encoding='utf-8')
STORE = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
         'ItineraryDayStore.java').read_text(encoding='utf-8')


class RestoreSingleVisitedRecheck(unittest.TestCase):
    def test_transaction_rechecks_restore_with_fresh_marks(self):
        save = re.search(r'static Result save\(.*?\n    }\n', STORE, re.S).group(0)
        self.assertIn('boolean restoreSingle', save,
                      'restore intent must reach the write transaction (#832)')
        self.assertIn('keepsVisitedOnRestore(current.days, current.visited)',
                      save,
                      'strict restore guard against fresh visited marks (#832)')
        self.assertIn('next.keepsEditedVisited(current.days, current.visited)', save,
                      'manual drafts keep the generic guard (#712)')

    def test_activity_marks_only_the_restore_choice(self):
        self.assertIn('change(single, true)', ACTIVITY,
                      'the restore button marks its draft (#832)')
        persist = re.search(r'private void persist\(\).*?\n    }\n',
                            ACTIVITY, re.S).group(0)
        self.assertIn('ItineraryDayStore.save(store, before, next, restoreSingle)',
                      persist, 'persist passes the restore intent (#832)')

    def test_restore_intent_survives_recreation(self):
        self.assertIn('putBoolean(RESTORE_SINGLE, restoreSingle)', ACTIVITY)
        self.assertIn('getBoolean(RESTORE_SINGLE)', ACTIVITY)


if __name__ == '__main__':
    unittest.main()
