"""Issue #863: from the travel map the user picked the next stop and
launched external Amap navigation; Android reclaimed the app process
meanwhile, and on return the travel page was restored first -- base
map rebuilt, but the stops, trip bar and next-stop entry were gone
with no explanation. The panel only picked up the in-process
retained preview, and its saved state held camera/expanded flags
but not the route. The shown draft's route + revision must ride in
saved state and restore stops-only (roads honestly unrestored, no
fabricated geometry, no re-dispatch) when the process died; a
superseded draft must not be resurrected.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places'
         '/TravelMapPanel.java').read_text(encoding='utf-8')
PREVIEW = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
           '/TripMapPreview.java').read_text(encoding='utf-8')


class TravelPageProcessRestore(unittest.TestCase):
    def test_panel_saves_shown_draft_route(self):
        self.assertIn('state.putString(TRIP_ROUTE, trip.route().toJson())',
                      PANEL)
        self.assertIn('state.putString(TRIP_REVISION, trip.draftRevision())',
                      PANEL)
        # A superseded draft is not saved for resurrection.
        self.assertIn('superseded(trip)', PANEL)

    def test_panel_restores_draft_after_process_death(self):
        self.assertIn('restoreSavedTrip(', PANEL)
        self.assertIn('savedState.getString(TRIP_ROUTE)', PANEL)

    def test_restore_is_stops_only_and_unclaimed_only(self):
        self.assertIn('public static TripMapPreview restoreSavedTrip(',
                      PREVIEW)
        # Only seed an unclaimed process, like restoreConfirmed (#726).
        self.assertIn('owner != null', PREVIEW)
        self.assertIn('stopsOnly', PREVIEW)


if __name__ == '__main__':
    unittest.main()
