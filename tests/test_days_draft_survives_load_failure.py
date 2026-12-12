"""Issue #495: a multi-day draft was edited but not saved, rotation
recreated the page while the database briefly could not read the
trip, and the failure page's own saved state dropped the draft --
the next rotation, with the database recovered, restored only the
original layout. A page that has not loaded the record yet must
carry the restored identity/draft/edit form through its saved
state unchanged; the identity check on the next successful load
still decides whether the draft may be applied, and nothing is
written automatically.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
DAYS = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
        'ItineraryDaysActivity.java').read_text(encoding='utf-8')


def method(pattern, text=DAYS):
    match = re.search(pattern, text, re.S)
    assert match, pattern
    return match.group(0)


class DaysDraftSurvivesLoadFailure(unittest.TestCase):
    def test_unloaded_page_carries_restored_draft_through(self):
        save = method(r'protected void onSaveInstanceState\(Bundle out\) '
                      r'\{.*?\n    private boolean dirty\(\)')
        self.assertIn('pendingRestore', save,
                      'a page whose load failed (or has not finished) '
                      'must carry the restored state through instead '
                      'of saving an empty state')
        for key in ('BEFORE', 'ROUTE', 'DRAFT', 'EDIT'):
            self.assertIn(key, save,
                          f'{key} must survive the failure page so the '
                          'next load can identity-check and restore it')

    def test_carry_through_never_writes(self):
        save = method(r'protected void onSaveInstanceState\(Bundle out\) '
                      r'\{.*?\n    private boolean dirty\(\)')
        self.assertNotIn('persist()', save)
        self.assertNotIn('ItineraryDayStore.save', save)


if __name__ == '__main__':
    unittest.main()
