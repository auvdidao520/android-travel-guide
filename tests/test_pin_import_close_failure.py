"""Issue #564: travel-map pin import used try-with-resources, so a
close() failure after a complete, validated read discarded the whole
import as 「无法访问文件」. Reading must distinguish cleanup failure
(readAndClose, as note/itinerary import do since #399/#474), and the
local save failure stays its own outcome."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places'
         / 'TravelMapPanel.java').read_text(encoding='utf-8')


class PinImportCloseFailure(unittest.TestCase):
    def test_import_reads_via_read_and_close(self):
        body = re.search(r'private void importPins\(Uri uri, long importId\) \{.*?\n    /\*\*',
                         PANEL, re.S).group(0)
        self.assertIn('MapPinCodec.readAndClose(in)', body)
        self.assertNotIn('try (InputStream in', body)
        self.assertIn('未导入：保存标记失败', body)


if __name__ == '__main__':
    unittest.main()
