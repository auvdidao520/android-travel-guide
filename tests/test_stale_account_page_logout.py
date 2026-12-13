"""Issue #718: account A was switched to B on a second account
page while an older AccountActivity (still showing A) stayed in
the back stack. Returning to the old page and tapping 退出登录
deleted 0 session rows (the active session is B), yet reported
「已退出登录。」 and only then redrew as B -- B was never logged
out. Distinct from #617 (the logout itself landed).

Two layers: the profile page re-reads the real session when it
returns to the foreground, and AccountStore.logout must refuse
when the conditional delete matched no row, so a stale page can
never report success or log out somebody else's account.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / 'app/src/main/java/com/example/travelguide/accounts/'
ACTIVITY = (BASE / 'AccountActivity.java').read_text(encoding='utf-8')
STORE = (BASE / 'AccountStore.java').read_text(encoding='utf-8')


def method(source, signature):
    start = source.index(signature)
    return source[start:source.index('\n    }', start)]


class StaleAccountPageLogout(unittest.TestCase):
    def test_logout_refuses_when_session_switched(self):
        logout = method(STORE, 'public void logout(')
        self.assertIn('throws AccountException', logout)
        self.assertRegex(logout, r'int \w+ = .*\.delete\("active_session"')
        self.assertIn('!= 1', logout)
        self.assertIn('本次未退出', logout)

    def test_profile_rereads_session_on_return_to_foreground(self):
        resume = method(ACTIVITY, 'protected void onResume()')
        # Only a page already showing a profile, not busy and not
        # the first resume after onCreate (which already reads).
        self.assertIn('showingGuest', resume)
        self.assertIn('busy', resume)
        self.assertIn('enqueue(() -> {}, null);', resume)
        # The refresh never submits a logout itself.
        self.assertNotIn('store.logout', resume)
        self.assertEqual(1, ACTIVITY.count('store.logout('))


if __name__ == '__main__':
    unittest.main()
