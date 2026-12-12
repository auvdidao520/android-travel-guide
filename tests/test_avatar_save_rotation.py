"""Issue #485: avatar save failure notice lost when rotation recreates
AccountActivity while the background write is still running.

The submitted save's outcome must be retained across recreation and
delivered to the live page exactly once; the image must not be
re-read or re-written to recover the notice.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACCOUNT = (ROOT / 'app/src/main/java/com/example/travelguide/accounts/AccountActivity.java').read_text(encoding='utf-8')


class AvatarSaveRotation(unittest.TestCase):
    def test_outcome_retained_and_delivered_to_recreated_page(self):
        self.assertIn('private static PendingAvatarSave retainedAvatarSave;', ACCOUNT)
        # Recreated page attaches to the retained outcome.
        self.assertIn('attachedAvatarSave.attach(avatarSaveWakeup);', ACCOUNT)
        # The one submitted save completes the holder; delivery claims once.
        self.assertIn('avatarSave.complete(!workFailed, error);', ACCOUNT)
        self.assertIn('if (!pending.tryConsume()) return;', ACCOUNT)
        # Destroyed page detaches instead of swallowing the notice.
        self.assertIn('attachedAvatarSave.detach(avatarSaveWakeup);', ACCOUNT)

    def test_image_written_once_and_never_replayed_for_notice(self):
        self.assertEqual(1, ACCOUNT.count('store.updateAvatar('))
        deliver = re.search(r'private void deliverAvatarSave\(\) \{(.*?)\n    \}', ACCOUNT, re.S).group(1)
        self.assertNotIn('updateAvatar', deliver)
        self.assertNotIn('loadAvatar', deliver)

    def test_second_pick_blocked_while_save_active(self):
        pick = re.search(r'private void pickAvatar\(long accountId\) \{(.*?)\n    \}', ACCOUNT, re.S).group(1)
        self.assertIn('retainedAvatarSave.isActive()', pick)


if __name__ == '__main__':
    unittest.main()
