"""Issue #617: logout submitted, then rotation recreates
AccountActivity before the local session clear lands. The recreated
page reads the still-signed-in session and shows the profile; the
original logout then succeeds but its callback goes only to the
destroyed instance, leaving the live page on the profile while
already signed out.

The submitted logout's outcome must be retained across recreation
and delivered to the live page exactly once: the recreated page
re-reads the real session (login form after a confirmed clear, the
retained refresh-failure notice kept as-is), and the logout is
never re-submitted to recover. Mirror of the guest-auth path (#602)
in the opposite direction.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACCOUNT = (ROOT / 'app/src/main/java/com/example/travelguide/accounts/AccountActivity.java').read_text(encoding='utf-8')


class LogoutRotation(unittest.TestCase):
    def test_outcome_retained_and_delivered_to_recreated_page(self):
        self.assertIn('private static PendingLogout retainedLogout;', ACCOUNT)
        self.assertIn('attachedLogout.attach(logoutWakeup);', ACCOUNT)
        self.assertIn('logout.complete(!workFailed, error);', ACCOUNT)
        deliver = re.search(r'private void deliverLogout\(\) \{(.*?)\n    \}', ACCOUNT, re.S).group(1)
        self.assertIn('if (!pending.tryConsume()) return;', deliver)
        self.assertIn('attachedLogout.detach(logoutWakeup);', ACCOUNT)

    def test_recreated_page_rereads_session_without_resubmitting(self):
        deliver = re.search(r'private void deliverLogout\(\) \{(.*?)\n    \}', ACCOUNT, re.S).group(1)
        # Only a recreated page needs the extra re-read; the page
        # that submitted re-rendered from its own callback. The
        # re-read never assumes success and never logs out again.
        self.assertIn('!logoutStartedHere', deliver)
        self.assertIn('enqueue(() -> {}, null);', deliver)
        self.assertIn('showToast(message)', deliver)
        self.assertNotIn('store.logout', deliver)
        self.assertEqual(1, ACCOUNT.count('store.logout('))

    def test_second_logout_blocked_while_one_is_active(self):
        self.assertIn('retainedLogout != null && retainedLogout.isActive()', ACCOUNT)


if __name__ == '__main__':
    unittest.main()
