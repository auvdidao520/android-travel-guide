"""Issue #764: ContentResolver.openInputStream() may return null
when the document provider crashed, without throwing. The importer
handed that null to the exchange parser, which defined null as an
invalid file, so a perfectly valid trip was reported as
「文件不是有效的行程」. No stream means nothing was read: it must
take the unreadable/retry outcome, and only content that was
actually read and failed validation may be called invalid. Neither
failure writes to the store."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
EXCHANGE = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            / 'ItineraryExchange.java').read_text(encoding='utf-8')
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            / 'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


class ItineraryImportNullStream(unittest.TestCase):
    def test_null_stream_is_unreadable_not_invalid(self):
        read = re.search(r'static Trip read\(InputStream input\).*?\n    \}\n',
                         EXCHANGE, re.S).group(0)
        self.assertNotIn('if (input == null) throw new BadFile', read,
                         'a null stream read zero bytes; it is not a bad file (#764)')
        self.assertIn('if (input == null) throw new IOException', read,
                      'a null stream must surface as an IO/read failure')

    def test_unreadable_outcome_invites_retrying_same_file(self):
        self.assertIn('暂时无法读取该文件', ACTIVITY)
        self.assertIn('重试原文件', ACTIVITY)
        # The invalid-format wording stays for content actually read.
        self.assertIn('文件不是有效的行程，未导入。', ACTIVITY)


if __name__ == '__main__':
    unittest.main()
