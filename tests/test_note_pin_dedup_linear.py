"""Issue #790: opening the notebook deduped saved-pin candidates by
rescanning the kept list for every candidate (O(n^2) ID comparisons
on the UI thread), and rotation unpacked the launch-intent candidates
only to clear and redo the same work from saved state.

Dedup must be hash-set based (linear, order preserved), and a
recreation with a saved pins outcome must not unpack the intent list.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/'
         'TravelNotesActivity.java').read_text(encoding='utf-8')


class NotePinDedupLinear(unittest.TestCase):
    def test_no_quadratic_rescan_in_pin_unpack(self):
        for name in ('unpackPins', 'restorePins'):
            match = re.search(r'private void ' + name + r'\b.*?\n    }\n',
                              NOTES, re.S)
            self.assertIsNotNone(match, name)
            self.assertNotIn('noneMatch', match.group(0),
                             name + ' rescans kept pins per candidate')
        self.assertIn('HashSet', NOTES)

    def test_recreation_skips_intent_unpack_when_saved_outcome(self):
        create = re.search(r'public void onCreate\(Bundle savedState\).*?'
                           r'frame = new LinearLayout', NOTES, re.S).group(0)
        self.assertIn('containsKey("pinsLoadFailed")', create)
        self.assertRegex(create, r'if \(savedState[^)]*containsKey'
                                 r'\("pinsLoadFailed"\)\)\s*restorePins')
        self.assertIn('else unpackPins()', create)


if __name__ == '__main__':
    unittest.main()
