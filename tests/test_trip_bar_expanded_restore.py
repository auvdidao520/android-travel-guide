"""Host regression for issue #339: the trip bar's expanded flag lived
only in the panel instance, so rotation folded the same draft's stop
list and edit entry away. It must ride in saved state, restore before
first render, and reset when a genuinely new draft arrives.
Source-contract check, not Android.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
         'TravelMapPanel.java').read_text(encoding='utf-8')


class TripBarExpandedRestore(unittest.TestCase):
    def test_expanded_saved_and_restored(self):
        save = re.search(r'public void saveMap\(Bundle state\) \{.*?\n    }',
                         PANEL, re.S).group(0)
        self.assertIn('TRIP_BAR_EXPANDED', save)
        self.assertIn('tripBarExpanded', save)
        ctor = PANEL.split('public void saveMap')[0]
        self.assertIn('TRIP_BAR_EXPANDED', ctor,
                      'constructor must restore the expanded flag')
        self.assertLess(ctor.index('TRIP_BAR_EXPANDED'),
                        ctor.index('renderTripBar();'),
                        'restore before the first trip-bar render')

    def test_new_draft_resets_expanded(self):
        show = re.search(r'public void showTrip\(.*?\n    }', PANEL, re.S).group(0)
        self.assertIn('tripBarExpanded = false', show,
                      'a new draft starts folded; same draft keeps state')

    def test_same_draft_edit_keeps_expanded(self):
        # Issue #469: reordering stops inside the same draft produces
        # a new route instance that keeps the draft revision; judging
        # newness by route identity folded the bar the user had open.
        # Same-draft must be decided by draft revision (the same route
        # instance also counts, e.g. a late road result).
        show = re.search(r'public void showTrip\(.*?\n    }', PANEL, re.S).group(0)
        self.assertIn('draftRevision', show,
                      'same draft is recognised by revision, not instance')


if __name__ == '__main__':
    unittest.main()
