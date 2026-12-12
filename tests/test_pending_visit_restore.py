"""Issue #367: marking a stop visited and rotating before the SQLite
write commits recreated the route page from the stale progress, and
the destroyed page's callback was discarded, so the restored page
kept naming the just-visited stop as next. The pending visit write
must survive recreation in saved state, replay on the restored page
(serialised behind the original write), and refresh progress from
its final result; a failed write keeps the original progress.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ROUTE = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
         '/ItineraryRouteActivity.java').read_text(encoding='utf-8')


def method(name):
    match = re.search(r'(?:private|protected|public)[^\n]*\b' + name
                      + r'\([^\n]*\) \{.*?\n    }', ROUTE, re.S)
    assert match, name
    return match.group(0)


class PendingVisitRestore(unittest.TestCase):
    def test_pending_visit_survives_recreation(self):
        self.assertIn('pendingVisit', ROUTE)
        saved = method('onSaveInstanceState')
        self.assertIn('pendingVisit', saved)

    def test_restored_page_replays_pending_visit(self):
        # Replay is triggered once the restored page has loaded, and
        # the write itself runs on a queue shared across instances so
        # it stays ordered behind the destroyed page's original write.
        self.assertIn('replayPendingVisit()', ROUTE)
        self.assertIn('VISIT_IO', ROUTE)
        apply_body = method('applyVisit')
        self.assertIn('VISIT_IO.execute', apply_body)
        self.assertIn('setVisited', apply_body)

    def test_mark_visit_records_pending_before_writing(self):
        body = method('markVisit')
        self.assertIn('pendingVisit =', body)
        self.assertIn('applyVisit(', body)


if __name__ == '__main__':
    unittest.main()
