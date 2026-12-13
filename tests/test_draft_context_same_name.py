"""Issue #758: replacing a draft stop with a different place of the
same name changed the route but not the conversation card, which
decided 「当前草案」 by comparing display titles. Divergence must come
from stop identity (id, coordinates, order) via DraftContext, while
「从地图带入」 keeps showing the original input names (#470).
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            '/ItineraryActivity.java').read_text(encoding='utf-8')


class DraftContextSameName(unittest.TestCase):
    def test_divergence_decided_by_identity_not_title(self):
        self.assertIn('DraftContext.plannedTitle(', ACTIVITY)
        self.assertNotIn('planned.equals(contextTitle())', ACTIVITY)

    def test_original_input_card_unchanged(self):
        body = re.search(r'private String contextTitle\(\) \{.*?\n    }',
                         ACTIVITY, re.S).group(0)
        self.assertIn('places', body)
        self.assertNotIn('plannedRoute', body)
        self.assertIn('label("当前草案"', ACTIVITY)


if __name__ == '__main__':
    unittest.main()
