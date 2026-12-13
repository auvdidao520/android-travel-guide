"""Issue #716: the app-supplied hot word 「杭帮菜」 auto-submitted
under whatever category tab was selected (default 景点 110000), so a
cuisine shortcut was sent to Amap as a sight search until the user
manually switched to 餐饮. Unlike a keyword the user typed and
confirmed under the current tab, each built-in hot word carries its
own intended category and must select it before searching; the
category tabs then redraw from the same field via selectScreen.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PLACES = (ROOT / 'app/src/main/java/com/example/travelguide/places/PlacesActivity.java').read_text(encoding='utf-8')


class HotSearchCategory(unittest.TestCase):
    def test_hot_words_carry_their_own_category(self):
        hot = re.search(r'热门搜索.*?\n        LinearLayout historyHead', PLACES, re.S)
        self.assertIsNotNone(hot)
        body = hot.group(0)
        # 杭帮菜 is a cuisine: it must search 餐饮 (050000), never the
        # default 景点 tab it happened to be tapped from (#716).
        self.assertIn('"杭帮菜", PoiSearch.Category.FOOD', PLACES)
        self.assertIn('"西湖", PoiSearch.Category.SIGHT', PLACES)
        self.assertIn('"灵隐寺", PoiSearch.Category.SIGHT', PLACES)
        # The chip selects its category before submitting, so
        # search()/runSearch and the tab styling all see it.
        self.assertRegex(body, r'category = \w+\.category;')
        self.assertLess(body.index('category ='), body.index('search();'))


if __name__ == '__main__':
    unittest.main()
