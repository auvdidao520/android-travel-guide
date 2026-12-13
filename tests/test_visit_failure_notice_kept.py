"""Issue #802: on the history route map, a failed visit write showed
its retry notice, but a late road-query result re-rendered the page
and replaced the notice with the normal progress line. The failure
notice must live in page state that renderProgress re-applies, until
the next visit attempt settles it.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ROUTE = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
         'ItineraryRouteActivity.java').read_text(encoding='utf-8')


class VisitFailureNoticeKept(unittest.TestCase):
    def test_failure_notice_is_state_rendered_every_time(self):
        self.assertIn('visitFailureNotice', ROUTE)
        render = re.search(r'private void renderProgress\b.*?'
                           r'\n    private void markVisit',
                           ROUTE, re.S).group(0)
        self.assertIn('visitFailureNotice', render,
                      're-render must keep the failure notice')
        apply_body = re.search(r'private void applyVisit\b.*?'
                               r'\n    private void chooseDirections',
                               ROUTE, re.S).group(0)
        self.assertIn('Outcome.FAILED', apply_body)
        self.assertIn('visitFailureNotice =', apply_body)

    def test_next_visit_attempt_clears_notice(self):
        mark = re.search(r'private void markVisit\b.*?'
                         r'\n    /\*\*', ROUTE, re.S).group(0)
        self.assertIn('visitFailureNotice = null', mark)


if __name__ == '__main__':
    unittest.main()
