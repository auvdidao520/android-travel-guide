"""Issue #474: history import merged read, close and save into one
「无法读取或保存」 outcome, so a close() failure after a complete,
validated read abandoned the import before the store was reached.
Reading (with cleanup distinguished, as note import does since
#399) and the local save must fail as different outcomes."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            / 'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


class ItineraryImportCloseFailure(unittest.TestCase):
    def test_read_close_and_save_are_distinct(self):
        body = re.search(r'private void importCopy\(Uri file\) \{.*?\n    private void writeExport',
                         ACTIVITY, re.S).group(0)
        self.assertIn('ItineraryExchange.readAndClose(input)', body)
        # Save failure is reported as a save failure, not a bad file.
        self.assertIn('无法保存到本机', body)
        self.assertNotIn('无法读取或保存该文件', body)


if __name__ == '__main__':
    unittest.main()
