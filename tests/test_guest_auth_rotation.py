"""Issue #602: registration submitted, then rotation recreates
AccountActivity before the local write lands. The recreated page
reads the not-yet-signed-in state and shows the form again; the
original operation then succeeds but its callback goes only to the
destroyed instance, leaving the live page on the registration form
while already signed in.

The submitted operation's outcome must be retained across recreation
and delivered to the live page exactly once: success refreshes the
recreated page to the real session, failure keeps the form and shows
the result. The password is never saved and the registration is
never re-submitted to recover.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACCOUNT = (ROOT / 'app/src/main/java/com/example/travelguide/accounts/AccountActivity.java').read_text(encoding='utf-8')


class GuestAuthRotation(unittest.TestCase):
    def test_outcome_retained_and_delivered_to_recreated_page(self):
        self.assertIn('private static PendingGuestAuth retainedGuestAuth;', ACCOUNT)
        # Recreated page attaches to the retained outcome.
        self.assertIn('attachedGuestAuth.attach(guestAuthWakeup);', ACCOUNT)
        # The one submitted operation completes the holder; delivery
        # claims it exactly once.
        self.assertIn('guestAuth.complete(!workFailed, error);', ACCOUNT)
        deliver = re.search(r'private void deliverGuestAuth\(\) \{(.*?)\n    \}', ACCOUNT, re.S).group(1)
        self.assertIn('if (!pending.tryConsume()) return;', deliver)
        # Destroyed page detaches instead of swallowing the outcome.
        self.assertIn('attachedGuestAuth.detach(guestAuthWakeup);', ACCOUNT)

    def test_success_refreshes_recreated_page_failure_keeps_form(self):
        deliver = re.search(r'private void deliverGuestAuth\(\) \{(.*?)\n    \}', ACCOUNT, re.S).group(1)
        # Only a recreated page needs the extra refresh, and only on
        # success: failure keeps the form already on screen.
        self.assertIn('pending.succeeded() && !guestAuthStartedHere', deliver)
        self.assertIn('enqueue(() -> {}, null);', deliver)
        self.assertIn('showToast(message)', deliver)

    def test_registration_submitted_once_and_password_never_saved(self):
        self.assertEqual(1, ACCOUNT.count('store.register('))
        self.assertEqual(1, ACCOUNT.count('store.login('))
        deliver = re.search(r'private void deliverGuestAuth\(\) \{(.*?)\n    \}', ACCOUNT, re.S).group(1)
        self.assertNotIn('register', deliver)
        self.assertNotIn('login', deliver)
        saved = re.search(r'protected void onSaveInstanceState\(Bundle out\) \{(.*?)\n    \}', ACCOUNT, re.S).group(1)
        self.assertNotIn('password', saved.lower())

    def test_second_submit_blocked_while_auth_active(self):
        self.assertIn('retainedGuestAuth != null && retainedGuestAuth.isActive()', ACCOUNT)


if __name__ == '__main__':
    unittest.main()
