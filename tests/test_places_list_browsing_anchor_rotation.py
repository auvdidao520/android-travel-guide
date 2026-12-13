"""Host regression for issue #701: scrolling down the place search
results or the saved-marks list, then rotating, returned to the
list top even when the reload produced the identical list. Only
the query conditions rode the saved state; the browsing position
did not, and the dynamic ScrollView has no stable id for
Android's automatic view-state saving.

Saving state while browsing the rendered list must capture the
place at the viewport top as an anchor (PlacesListAnchor,
host-tested), the recreated page must restore it by place id
after the reload renders, and a fresh user search must not jump
to the old anchor. Source-contract check, not an Android runtime
test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
PLACES = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
          'PlacesActivity.java').read_text(encoding='utf-8')


def method(signature):
    start = PLACES.index(signature)
    return PLACES[start:PLACES.index('\n    }', start)]


class PlacesListBrowsingAnchorRotation(unittest.TestCase):
    def test_save_state_captures_visible_place_before_persisting(self):
        save = method('protected void onSaveInstanceState(')
        self.assertIn('captureVisibleListAnchor();', save,
                      'browsing position must be captured at save '
                      'time (#701)')
        self.assertIn('STATE_LIST_ANCHOR_ID', save)
        self.assertLess(save.index('captureVisibleListAnchor();'),
                        save.index('STATE_LIST_ANCHOR_ID'))

    def test_capture_only_while_browsing_rendered_list(self):
        capture = method('private void captureVisibleListAnchor()')
        self.assertIn('listAnchor.isActive()', capture,
                      'a restored, unconsumed anchor is never '
                      'overwritten by the not-yet-scrolled top')
        self.assertIn('resultRowViews.isEmpty()', capture,
                      'list not rendered yet: nothing to capture')
        self.assertIn('resultsScroll.getScrollY()', capture)
        self.assertIn('PlacesListAnchor.visibleIndex(', capture)

    def test_recreation_restores_anchor_after_render(self):
        create = method('public void onCreate(')
        self.assertIn('PlacesListAnchor.restore(', create,
                      'recreation must read the anchor back (#701)')
        render = method('private void render(')
        self.assertIn('restoreListAnchor();', render,
                      'the reload renders, then the anchor scrolls '
                      'back to the browsed place (#701)')

    def test_fresh_user_search_drops_anchor(self):
        search = method('private void search()')
        self.assertIn('listAnchor = PlacesListAnchor.none();', search,
                      'a new user search starts at its own top, '
                      'not the pre-rotation anchor (#701)')


if __name__ == '__main__':
    unittest.main()
