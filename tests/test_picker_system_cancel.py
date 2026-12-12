"""Issue #401: in the "选择 3 个地点" picker, checking a place writes
the ID into the host-owned pickerSelection immediately (so rotation
can restore the checks, #241). Tapping the dialog's 取消 cleared it,
but dismissing with the Android system back button (Dialog cancel)
had no callback, so reopening showed the cancelled checks again.
Both cancel paths must abandon the unsubmitted selection; rotation
must not (recreation dismisses the dialog without cancelling it, so
an OnCancelListener keeps #241 intact).
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            '/ItineraryActivity.java').read_text(encoding='utf-8')


class PickerSystemCancel(unittest.TestCase):
    def test_system_cancel_clears_unsubmitted_selection(self):
        body = re.search(
            r'setOnCancelListener\((.*?)\}\s*\);',
            ACTIVITY, re.S)
        self.assertIsNotNone(
            body, 'picker dialog must handle system-back cancel')
        self.assertIn('pickerSelection.clear()', body.group(1))

    def test_negative_button_still_clears(self):
        body = re.search(
            r'setNegativeButton\("取消", \((.*?)\) -> \{(.*?)\}\)',
            ACTIVITY, re.S)
        self.assertIsNotNone(body)
        self.assertIn('pickerSelection.clear()', body.group(2))

    def test_no_dismiss_listener_would_break_rotation_restore(self):
        # OnDismissListener also fires when recreation tears the dialog
        # down; clearing there would destroy the #241 restore.
        self.assertNotIn('setOnDismissListener', ACTIVITY)


if __name__ == '__main__':
    unittest.main()
