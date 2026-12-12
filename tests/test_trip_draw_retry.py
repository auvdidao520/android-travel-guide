"""Host regression guard for issue #230.

drawTrip() cleared tripPending before drawing; when the map SDK
failed to create a polyline (null overlay) or threw, the catch
removed all trip overlays but never restored the pending flag, so
returning to the travel tab (resumeMap -> drawTrip) never retried
the same retained draft and the map stayed empty until a new plan.

The fix restores tripPending in the failure path (bounded: retry
only happens on the existing resume/size/show triggers, never in a
loop) and treats a null marker like a null polyline.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places/TravelMapPanel.java').read_text(encoding='utf-8')
HISTORY_MAP = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/ItineraryRouteMap.java').read_text(encoding='utf-8')


def draw_trip_body():
    match = re.search(r'private void drawTrip\(\) \{.*?\n    \}\n', PANEL, re.S)
    assert match, 'drawTrip not found'
    return match.group(0)


class TripDrawRetry(unittest.TestCase):
    def test_failure_restores_pending_for_resume_retry(self):
        body = draw_trip_body()
        catch = re.search(r'catch \(RuntimeException \| LinkageError error\) \{(.*?)\n        \}', body, re.S)
        self.assertIsNotNone(catch, 'drawTrip failure catch not found')
        self.assertIn('removeTripOverlays();', catch.group(1))
        self.assertIn('tripPending = trip != null;', catch.group(1))

    def test_null_marker_is_a_draw_failure_not_a_silent_gap(self):
        body = draw_trip_body()
        self.assertIn('if (marker == null) throw new IllegalStateException', body)

    def test_resume_still_calls_draw_trip(self):
        resume = re.search(r'public void resumeMap\(\) \{.*?\n    \}\n', PANEL, re.S).group(0)
        self.assertIn('drawTrip();', resume)


class HistoryMapDrawRetry(unittest.TestCase):
    """Issue #430: the history route map's first draw threw once
    (renderer hiccup after the base map reported ready), the map was
    hidden, and resume() never redrew — returning after the SDK
    recovered still showed no markers until the trip was reopened.
    A failed draw must be remembered (with its fit intent) and
    retried once per resume; a successful draw clears the debt."""

    def test_failed_draw_is_remembered_with_fit_intent(self):
        body = re.search(r'private void draw\(boolean fit\) \{.*?\n    \}\n',
                         HISTORY_MAP, re.S).group(0)
        catch = re.search(r'catch \(RuntimeException \| LinkageError ignored\) \{(.*?)\n        \}',
                          body, re.S)
        self.assertIsNotNone(catch)
        self.assertIn('drawFailed = true;', catch.group(1))
        self.assertIn('failedFit = fit;', catch.group(1))
        # #604: a complete draw clears the debt; a partial draw
        # that missed a stop keeps it armed for the same retry.
        self.assertIn('drawFailed = missingStops > 0 || drawnLegs < visible.size();', body)

    def test_resume_retries_failed_draw_once(self):
        resume = re.search(r'void resume\(\) \{.*?\n    \}\n',
                           HISTORY_MAP, re.S).group(0)
        self.assertIn('drawFailed', resume)
        # #425: a camera the user already moved is not yanked back.
        self.assertIn('draw(failedFit && !userMovedCamera)', resume)

if __name__ == '__main__':
    unittest.main()
