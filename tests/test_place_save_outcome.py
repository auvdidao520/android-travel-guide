"""Issue #497 wiring: the Amap place-detail save must register with
the place-save mailbox, publish its outcome when the detail is
closed or the page is gone instead of writing only into the closed
dialog, and the list/restored page must show the result -- failure
with a retry that re-saves the same place only on the user's tap.
Source-contract check, not an Android runtime test; mailbox rules
are host-tested in PlaceSaveMailboxHostTest.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
PLACES = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
          'PlacesActivity.java').read_text(encoding='utf-8')


class PlaceSaveOutcome(unittest.TestCase):
    def test_save_publishes_outcome_beyond_the_detail(self):
        self.assertIn('SAVE_MAILBOX.begin(', PLACES,
                      'an accepted save registers as in flight')
        self.assertIn('SAVE_MAILBOX.publish(', PLACES,
                      'a result landing after the detail closed is '
                      'published, not written only into the dialog')

    def test_list_page_shows_result_with_retry(self):
        self.assertIn('SAVE_MAILBOX.attach(', PLACES)
        self.assertIn('SAVE_MAILBOX.detach(', PLACES)
        self.assertIn('保存标记点失败', PLACES,
                      'failure is named on the list/restored page')
        self.assertIn('重试保存', PLACES,
                      'failure offers a retry for the same place')


if __name__ == '__main__':
    unittest.main()
