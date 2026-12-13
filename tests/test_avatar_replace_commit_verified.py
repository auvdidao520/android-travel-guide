"""Host regression for issue #708: replacing an avatar whose final
AtomicFile commit silently failed (AOSP finishWrite only logs a
failed rename) was reported as 「头像已保存」 while the old avatar
stayed in place -- finishWrite returning without exception was
treated as proof the new image landed.

updateAvatar must verify the committed bytes are exactly the newly
encoded image (mere existence of an old avatar proves nothing) and
fail with an explicit not-updated message otherwise, so the UI
shows failure and the user can retry with the old avatar intact.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
STORE = (ROOT / 'app/src/main/java/com/example/travelguide/accounts/'
         'AccountStore.java').read_text(encoding='utf-8')


def update_avatar():
    start = STORE.index('public void updateAvatar(')
    nxt = STORE.index('private Bitmap decodeAvatar(', start)
    return STORE[start:nxt]


class AvatarReplaceCommitVerified(unittest.TestCase):
    def test_committed_bytes_compared_with_new_image(self):
        body = update_avatar()
        self.assertIn('finishWrite', body)
        after = body[body.index('finishWrite'):]
        self.assertRegex(
            after, r'Arrays\.equals\(',
            'after finishWrite the stored bytes must be compared '
            'with the new image, not assumed committed')
        self.assertIn('openRead', after,
                      'verification must read the committed file back')

    def test_mismatch_reports_not_updated(self):
        body = update_avatar()
        self.assertIn('头像未更新，请重试。', body,
                      'a failed replace must say this save did not '
                      'update the avatar, never report success')

    def test_no_existence_only_success(self):
        body = update_avatar()
        self.assertNotRegex(
            body, r'\.exists\(\)',
            'existence of the (old) avatar file is not proof the '
            'new image replaced it')


if __name__ == '__main__':
    unittest.main()
