"""Issue #790: opening the notebook deduped saved-pin candidates by
rescanning the kept list for every candidate (O(n^2) ID comparisons
on the UI thread), and rotation reprocessed the same list. Since
#812 the notebook reads candidates itself; dedup stays hash-set
based (linear, order preserved) and no candidate list is unpacked
from intent or saved state on recreation.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/'
         'TravelNotesActivity.java').read_text(encoding='utf-8')


class NotePinDedupLinear(unittest.TestCase):
    def test_no_quadratic_rescan_in_candidate_load(self):
        self.assertNotIn('noneMatch', NOTES)
        self.assertIn('HashSet<String> seen', NOTES)
        load = re.search(r'private void loadSavedPins\(\) \{.*?'
                         r'\n    /\*\* An import still running',
                         NOTES, re.S).group(0)
        self.assertIn('seen.add(pin.id)', load)

    def test_recreation_does_not_unpack_candidate_list(self):
        self.assertNotIn('unpackPins', NOTES)
        self.assertNotIn('knownPinIds', NOTES)
        restore = re.search(r'private void restorePinsOutcome\(Bundle savedState\)'
                            r'.*?loadSavedPins\(\);\n    }', NOTES, re.S).group(0)
        self.assertIn('containsKey("pinsLoadFailed")', restore)


if __name__ == '__main__':
    unittest.main()
