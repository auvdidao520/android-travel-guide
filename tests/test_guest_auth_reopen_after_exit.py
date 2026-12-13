"""Issue #695: registration submitted, then the user leaves the
account page with system back before the write lands and immediately
reopens it. The reopened page reads the not-yet-signed-in state and
shows the form; the original operation then succeeds, but onDestroy
dropped the retained outcome because the old page was finishing, so
nothing refreshes the reopened page and it stays on the login form
while already signed in. (Rotation, #602, never took that branch.)

Leaving for good must only drop an outcome that already finished
(the next visit's own session re-read shows the real state then);
a still-running submitted operation stays retained so the reopened
page attaches to it and is refreshed / told the failure exactly
once. The operation is never re-submitted and no password is kept.
Source-contract check, not an Android runtime test; the holder
rules are host-tested in PendingGuestAuthHostTest.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACCOUNT = (ROOT / 'app/src/main/java/com/example/travelguide/accounts/'
           'AccountActivity.java').read_text(encoding='utf-8')


def method(signature):
    start = ACCOUNT.index(signature)
    end = ACCOUNT.index('\n    }', start)
    return ACCOUNT[start:end]


class GuestAuthReopenAfterExit(unittest.TestCase):
    def test_still_running_auth_survives_leaving_for_good(self):
        destroy = method('protected void onDestroy(')
        self.assertIn('attachedGuestAuth.detach(guestAuthWakeup);', destroy)
        # Only a finished outcome is dropped on the way out; a
        # still-running one stays retained for the reopened page.
        self.assertIn('attachedGuestAuth.isFinished()', destroy,
                      'finishing must not drop a still-running '
                      'submitted registration (#695)')
        self.assertNotIn(
            'if (isFinishing() && retainedGuestAuth == attachedGuestAuth)\n'
            '            retainedGuestAuth = null;', destroy,
            'the unconditional finishing drop strands the '
            'reopened page on the login form (#695)')

    def test_reopened_page_attaches_and_refreshes_on_success(self):
        create = method('public void onCreate(')
        self.assertIn('attachedGuestAuth.attach(guestAuthWakeup);', create,
                      'reopened page attaches to the retained outcome')
        deliver = method('private void deliverGuestAuth(')
        self.assertIn('if (!pending.tryConsume()) return;', deliver)
        self.assertIn('pending.succeeded() && !guestAuthStartedHere',
                      deliver)
        self.assertIn('enqueue(() -> {}, null);', deliver,
                      'success refreshes the reopened page to the '
                      'real session instead of the login form')
        self.assertIn('showToast(message)', deliver,
                      'a failure is shown honestly on the reopened page')

    def test_operation_never_resubmitted(self):
        self.assertEqual(1, ACCOUNT.count('store.register('))
        self.assertEqual(1, ACCOUNT.count('store.login('))
        self.assertIn(
            'retainedGuestAuth != null && retainedGuestAuth.isActive()',
            ACCOUNT, 'no second submit while the first is running')


if __name__ == '__main__':
    unittest.main()
