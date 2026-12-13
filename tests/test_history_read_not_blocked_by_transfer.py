"""Issue #807: history refresh and load-older shared the single
transfer executor with external file writes, so reopening the list
during a slow export waited for the write before even reading the
local library. Local read-only history queries need their own queue;
transfers keep theirs (second transfer still blocked).
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
HISTORY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
           'ItineraryHistoryActivity.java').read_text(encoding='utf-8')


class HistoryReadNotBlockedByTransfer(unittest.TestCase):
    def test_reads_use_separate_executor(self):
        self.assertRegex(HISTORY, r'ExecutorService READ = '
                                  r'Executors\.newSingleThreadExecutor\(\)')
        refresh = re.search(r'private void refresh\b.*?'
                            r'\n    /\*\*\n     \* Replaces the list',
                            HISTORY, re.S).group(0)
        self.assertIn('READ.execute', refresh)
        self.assertNotIn('IO.execute', refresh)
        older = re.search(r'private void loadOlder\(\) \{.*?'
                          r'\n    private Button action',
                          HISTORY, re.S).group(0)
        self.assertIn('READ.execute', older)
        write = re.search(r'private void writeExport\b.*?'
                          r'\n    private void finishTransfer',
                          HISTORY, re.S).group(0)
        self.assertIn('IO.execute', write,
                      'external writes stay on the transfer queue')


if __name__ == '__main__':
    unittest.main()
