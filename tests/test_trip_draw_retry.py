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



class TripOverlayRemovalFailure(unittest.TestCase):
    """Issue #719: redraw cleared tripPending, then removed the old
    trip overlays OUTSIDE the try. One marker.remove() throwing in
    the SDK escaped the UI callback and left tripPending=false, so
    the same retained draft never redrew even after the SDK
    recovered. Cleanup failure must take the same bounded-retry
    path as a draw failure (#230), and a failed removal must keep
    the overlay tracked so the retry can remove it instead of
    orphaning it on the map."""

    def test_cleanup_runs_inside_the_protected_draw(self):
        body = draw_trip_body()
        try_at = body.index('try {')
        # The pre-draw cleanup whose failure aborts the draw; the
        # no-draft stale-overlay retry (#777) legitimately runs
        # before the try and is guarded by removeTripOverlays itself.
        cleanup_at = body.index('if (!removeTripOverlays())')
        self.assertGreater(cleanup_at, try_at,
                           'old-overlay cleanup must be inside the try '
                           'whose catch restores tripPending')
        # A cleanup that reports failure aborts this draw before any
        # new marker is added, so the catch keeps the draft pending.
        self.assertIn('if (!removeTripOverlays())', body)

    def test_removal_failure_is_contained_and_overlay_stays_tracked(self):
        body = re.search(r'private boolean removeTripOverlays\(\) \{.*?\n    \}\n',
                         PANEL, re.S)
        self.assertIsNotNone(body, 'removeTripOverlays must report success/failure')
        text = body.group(0)
        self.assertIn('catch (RuntimeException | LinkageError', text,
                      'one overlay remove() throwing must not escape')
        self.assertIn('return removed;', text)

class TripMarkerRemovalSwallowedBySdk(unittest.TestCase):
    """Issue #763: the AMap SDK can swallow the layer error inside
    Marker.remove() and return normally with isRemoved()==false.
    Treating the normal return as success dropped the only reference
    to the old numbered marker, so it stayed on the map and no later
    redraw ever retried removing it. Cleanup must verify the SDK's
    own removed state and keep an unremoved marker tracked for the
    existing bounded redraw retry."""

    def test_unremoved_marker_stays_tracked_and_cleanup_reports_failure(self):
        body = re.search(r'private boolean removeTripOverlays\(\) \{.*?\n    \}\n',
                         PANEL, re.S).group(0)
        self.assertIn('isRemoved()', body,
                      'remove() returning normally is not proof of removal (#763)')
        check_at = body.index('isRemoved()')
        drop_at = body.index('markers.remove()')
        self.assertLess(check_at, drop_at,
                        'the reference may only be dropped after isRemoved() '
                        'confirms the SDK removed the marker')
        self.assertIn('removed = false', body,
                      'an unremoved marker must fail cleanup so drawTrip '
                      'aborts and retries instead of drawing over it')


class SupersededCleanupRetryWithoutDraft(unittest.TestCase):
    """Issue #777: starting a new plan superseded the old draft, but
    the first removeTripOverlays() in resumeMap() failed once (one
    marker remove() threw) and its result was ignored. With trip
    already null, drawTrip()'s guard returned before any cleanup on
    every later resume, so the old numbered markers stayed on the
    map even after the SDK recovered. No current draft must not
    mean cleanup is done: while stale trip overlays remain tracked,
    the existing bounded triggers (resume / map-ready / size) must
    retry removing exactly those overlays."""

    def test_no_draft_still_retries_stale_overlay_cleanup(self):
        body = draw_trip_body()
        self.assertIn('if (trip == null)', body,
                      'drawTrip must handle the no-draft case explicitly '
                      'instead of returning past stale overlays (#777)')
        no_draft = body[body.index('if (trip == null)'):]
        no_draft = no_draft[:no_draft.index('if (!tripPending)')]
        self.assertIn('tripMarkers.isEmpty()', no_draft)
        self.assertIn('tripLines.isEmpty()', no_draft)
        self.assertIn('removeTripOverlays();', no_draft,
                      'stale overlays with no current draft must be '
                      'retried on the bounded draw triggers (#777)')

    def test_size_trigger_also_retries_stale_cleanup(self):
        size = re.search(r'protected void onSizeChanged\(int w,int h,int oldw,int oldh\) \{.*?\n    \}\n',
                         PANEL, re.S).group(0)
        self.assertIn('trip == null', size)
        self.assertIn('post(this::drawTrip)', size)


if __name__ == '__main__':
    unittest.main()
