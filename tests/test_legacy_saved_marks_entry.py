"""Issue #486: the legacy account page's 「旧版地图标记」 entry opened
PlacesActivity on the Amap search screen instead of that account's
local saved marks, even though the intent already carried the
account id. The entry must also pass start_saved so the page loads
local marks first; switching to search afterwards keeps the
original search flow.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACCOUNT = (ROOT / 'app/src/main/java/com/example/travelguide/accounts/AccountActivity.java').read_text(encoding='utf-8')
PLACES = (ROOT / 'app/src/main/java/com/example/travelguide/places/PlacesActivity.java').read_text(encoding='utf-8')


class LegacySavedMarksEntry(unittest.TestCase):
    def test_entry_carries_account_and_start_saved(self):
        block = re.search(r'addJumpRow\("旧版地图标记".*?\}\);', ACCOUNT, re.S).group(0)
        self.assertIn('PlacesActivity.EXTRA_ACCOUNT_ID', block)
        self.assertIn('PlacesActivity.EXTRA_START_SAVED, true', block)

    def test_start_saved_loads_local_marks_not_search(self):
        # The saved flag from the intent seeds the initial page state,
        # and a saved first screen loads local marks instead of searching.
        self.assertIn('getBooleanExtra(EXTRA_START_SAVED, false)', PLACES)
        self.assertIn('if (pageState.saved) loadSaved();', PLACES)


if __name__ == '__main__':
    unittest.main()
