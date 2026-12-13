"""Host regression for issue #729: returning to an already-open
history page after a new trip was saved above the visible record
kept the old pixel offset, so the first visible record changed.
Same-instance render must capture the visible record's id/offset
before rebuilding and resolve it in the refreshed list (nearest
neighbour when gone), exactly like the recreation path (#488).
Source-contract check, not an Android runtime test; the resolve
rules are host-tested in HistoryScrollAnchorHostTest.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
HISTORY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
           'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


def render():
    start = HISTORY.index('private void render(')
    end = HISTORY.index('/** The first (partly) visible record', start)
    return HISTORY[start:end]


class HistoryRefreshAnchorInsert(unittest.TestCase):
    def test_render_captures_anchor_before_rebuild(self):
        body = render()
        self.assertIn('captureAnchor()', body,
                      'same-instance refresh must capture the '
                      'visible record, not only parked pixels (#729)')
        self.assertLess(body.index('captureAnchor()'),
                        body.index('renderContent('))

    def test_render_resolves_anchor_in_refreshed_list(self):
        body = render()
        self.assertIn('anchor.resolveIndex(rowIds)', body)
        self.assertIn('row.getTop() - offset', body)
        self.assertLess(body.index('anchor.resolveIndex(rowIds)'),
                        body.index('scrollTo(0, parkedY)'))

    def test_top_position_is_not_dragged_down_by_insert(self):
        body = render()
        self.assertIn('parkedY > 0', body,
                      'a user parked at the top must still see '
                      'the newly saved trip first (#729)')


if __name__ == '__main__':
    unittest.main()
