"""Issue #726: after the system reclaimed the process, the restored
session still showed the confirmed draft's stops and times, but the
travel map had no stops at all: the preview lived only in-process
(pending/retained) and nothing republished the restored draft.
Restoring the session must republish its confirmed stops (no fake
road lines), and the map must say the roads were not restored."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/ItineraryActivity.java').read_text(encoding='utf-8')
PREVIEW = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/TripMapPreview.java').read_text(encoding='utf-8')
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places/TravelMapPanel.java').read_text(encoding='utf-8')


class TripMapProcessRestore(unittest.TestCase):
    def test_session_restore_republishes_confirmed_draft(self):
        self.assertIn('TripMapPreview.restoreConfirmed(plannedRoute, draftRevision)',
                      ACTIVITY)

    def test_only_explicit_changes_claim_the_map(self):
        self.assertIn('state.putString(MAP_OWNER, mapOwner);', ACTIVITY)
        self.assertIn('mapOwner = state.getString(MAP_OWNER);', ACTIVITY)
        begin = ACTIVITY[ACTIVITY.index('private void begin('):ACTIVITY.index('private void showBottom(')]
        self.assertIn('mapOwner = TripMapPreview.claim(null);', begin)
        intent = ACTIVITY[ACTIVITY.index('protected void onNewIntent('):
                          ACTIVITY.index('protected void onSaveInstanceState(')]
        self.assertLess(intent.index('PlaceSelection.sameSelection('),
                        intent.index('mapOwner = TripMapPreview.claim(null);'))
        self.assertIn('mapOwner = TripMapPreview.claim(mapOwner);', ACTIVITY)

    def test_publication_gates_navigation_not_chat_completion(self):
        finish = ACTIVITY[ACTIVITY.index('private void finishPlan('):
                          ACTIVITY.index('private static String planFailure(')]
        guard = finish.index('TripMapPreview.tryPublish(mapOwner, completedDraft)')
        self.assertLess(finish.index('showBottom();'), guard)
        self.assertLess(guard, finish.index('&& screenResumed'))
        self.assertLess(guard, finish.index('startActivity('))

    def test_preview_supports_stops_only_restore(self):
        self.assertIn('restoreConfirmed', PREVIEW)
        self.assertIn('stopsOnly', PREVIEW)

    def test_map_says_roads_not_restored(self):
        self.assertIn('道路未恢复', PANEL)
        self.assertIn('stopsOnly()', PANEL)


if __name__ == '__main__':
    unittest.main()
