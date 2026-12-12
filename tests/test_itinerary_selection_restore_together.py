"""Host regression for issue #610: the chat page reused for a new
selection (B) saved only the place names in its instance state.
After process death Android restores the original launch Intent
(A) plus that state, so the page displayed B while the planner
still submitted A's ids and route coordinates. Names, original
ids and the selected route are one selection: they must be saved
together and restored together, with the launch Intent only as
the no-saved-selection fallback. Source-contract check, not an
Android runtime test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryActivity.java').read_text(encoding='utf-8')


class ItinerarySelectionRestoreTogether(unittest.TestCase):
    def test_save_keeps_ids_and_route_with_names(self):
        save = ACTIVITY[ACTIVITY.index('protected void onSaveInstanceState('):
                        ACTIVITY.index('private boolean hasPlannerEndpoint(')]
        self.assertIn('state.putStringArrayList(PLACES,', save)
        self.assertIn('state.putStringArrayList(IDS,', save,
                      'original ids ride with the displayed names (#610)')
        self.assertIn('state.putString(SELECTED_ROUTE,', save,
                      'route coordinates ride with the displayed names (#610)')

    def test_restore_takes_whole_selection_from_state(self):
        create = ACTIVITY[ACTIVITY.index('protected void onCreate('):
                          ACTIVITY.index('public Object onRetainNonConfigurationInstance(')]
        self.assertIn('state.getStringArrayList(IDS)', create)
        self.assertIn('state.getString(SELECTED_ROUTE)', create)
        # The launch Intent is only the fallback when no selection
        # was saved; it must not supply ids/route for saved names.
        self.assertIn('restoredSelection', create)
        self.assertIn('getIntent().getStringArrayListExtra(IDS)', create)
        self.assertIn('getIntent().getStringExtra(SELECTED_ROUTE)', create)


if __name__ == '__main__':
    unittest.main()
