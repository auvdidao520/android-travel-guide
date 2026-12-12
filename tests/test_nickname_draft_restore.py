"""Host regression for issue #345: editing the profile nickname
without saving and then rotating lost the unsaved input, because the
draft triple (account id, stored nickname, typed text) lived only in
the old AccountActivity instance and saved state held only the avatar
chooser target. The triple must ride in saved state and seed the
recreated instance, so NicknameDraft.resolve can restore the same
account's unsaved text -- and only that account's. This checks the
wiring; the resolve rule itself is host-tested in
NicknameDraftHostTest. Not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

SOURCE = Path(__file__).resolve().parents[1] / (
    'app/src/main/java/com/example/travelguide/accounts/AccountActivity.java')
JAVA = SOURCE.read_text(encoding='utf-8')


def method(pattern):
    match = re.search(pattern + r'.*?\n    }', JAVA, re.S)
    assert match, f'AccountActivity must define {pattern}'
    return match.group(0)


class NicknameDraftRestore(unittest.TestCase):
    def test_draft_triple_saved_and_restored(self):
        save = method(r'protected void onSaveInstanceState\(Bundle out\)')
        for key in ('NICKNAME_ACCOUNT', 'NICKNAME_SAVED', 'NICKNAME_DRAFT'):
            self.assertIn(key, save, f'{key} must be written to saved state')
        create = method(r'public void onCreate\(Bundle savedState\)')
        for key in ('NICKNAME_ACCOUNT', 'NICKNAME_SAVED', 'NICKNAME_DRAFT'):
            self.assertIn(key, create, f'{key} must be read back on recreation')

    def test_saved_text_comes_from_visible_field(self):
        # The typed text is captured from the field at save time, not
        # only from a stale snapshot taken at render time.
        save = method(r'protected void onSaveInstanceState\(Bundle out\)')
        self.assertIn('nicknameField', save)

    def test_restored_text_feeds_resolve_before_first_render(self):
        # After recreation there is no old field, so the restored text
        # must be what resolve() sees when the profile first renders.
        profile = method(r'private void showProfile\(')
        self.assertIn('NicknameDraft.resolve', profile)
        self.assertIn('nicknameDraftText', profile)


if __name__ == '__main__':
    unittest.main()
