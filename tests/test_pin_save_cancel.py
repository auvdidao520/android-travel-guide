"""Host regression for issue #338: after tapping 保存 in the add-pin
editor only the save button was disabled; 取消 stayed tappable, closed
the dialog, and the queued write still landed. While a save is in
flight the editor must say so and offer no cancel; a failed save
re-enables both buttons. Source-contract check, not Android.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
         'TravelMapPanel.java').read_text(encoding='utf-8')


class PinSaveCancel(unittest.TestCase):
    def add_pin(self):
        match = re.search(
            r'private void addPin\(LatLng position\).*?\n    private void choosePinFile',
            PANEL, re.S)
        assert match
        return match.group(0)

    def test_cancel_disabled_while_saving(self):
        add = self.add_pin()
        self.assertIn('cancel.setEnabled(false)', add)
        self.assertIn('editor.setCancelable(false)', add,
                      'back/outside tap must not fake a cancel either')
        self.assertIn('正在保存', add, 'saving state must be visible')

    def test_failure_reenables_cancel(self):
        add = self.add_pin()
        self.assertIn('cancel.setEnabled(true)', add)
        self.assertIn('editor.setCancelable(true)', add)


if __name__ == '__main__':
    unittest.main()
