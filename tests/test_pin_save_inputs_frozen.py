"""Host regression for issue #605: the add-pin editor showed
正在保存… and disabled 保存/取消, but 名称/备注 stayed editable.
Edits made while the queued write ran were silently dropped when
the old form saved successfully and the dialog closed. Submitted
inputs must freeze until the outcome is known; a failed save
re-enables them for retry. Source-contract check, not Android.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
         'TravelMapPanel.java').read_text(encoding='utf-8')


class PinSaveInputsFrozen(unittest.TestCase):
    def add_pin(self):
        match = re.search(
            r'private void addPin\(LatLng position\).*?\n    private void choosePinFile',
            PANEL, re.S)
        assert match
        return match.group(0)

    def test_inputs_frozen_before_write_is_queued(self):
        add = self.add_pin()
        queued = add.index('pinIo.execute')
        for field in ('name', 'note'):
            frozen = add.index(f'{field}.setEnabled(false)')
            self.assertLess(frozen, queued,
                            f'{field} must freeze before the write runs')

    def test_failure_reenables_inputs_for_retry(self):
        add = self.add_pin()
        self.assertIn('name.setEnabled(true)', add)
        self.assertIn('note.setEnabled(true)', add)


if __name__ == '__main__':
    unittest.main()
