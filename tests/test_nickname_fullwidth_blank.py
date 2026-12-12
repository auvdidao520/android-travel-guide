"""Host regression for issue #683: a nickname of only full-width
spaces (U+3000 from a Chinese IME) saved successfully, leaving
the 「我的」 card with a blank title and a blank default-avatar
glyph. String.trim() only removes chars <= U+0020, so the
register fallback, the edit validation and the profile-card
display all treated U+3000 as a real name, while ASCII spaces
took the blank path.

Invisible blank must follow one rule (strip(), as in #656 and
NoteRules): an all-blank optional nickname at register falls
back to the username, editing to all-blank is rejected, and a
legacy all-blank record displays as the username.
AccountStore needs Android SQLite, so its half is a
source-contract check; ProfileCard display behaviour is covered
by ProfileCardHostTest.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / 'app/src/main/java/com/example/travelguide/accounts/'
STORE = (BASE / 'AccountStore.java').read_text(encoding='utf-8')
CARD = (BASE / 'ProfileCard.java').read_text(encoding='utf-8')


def method(source, signature):
    start = source.index(signature)
    end = source.index('\n    }', start)
    return source[start:end]


class NicknameFullwidthBlank(unittest.TestCase):
    def test_register_optional_nickname_blank_falls_back(self):
        register = method(STORE, 'public Account register(')
        self.assertIn('rawNickname.strip().isEmpty()', register,
                      'all-blank optional nickname (incl. U+3000) '
                      'must fall back to the username (#683)')
        self.assertNotIn('rawNickname.trim()', register)

    def test_edit_nickname_blank_is_rejected(self):
        normalize = method(STORE, 'private static String normalizeNickname(')
        self.assertIn('raw.strip()', normalize,
                      'nickname validation must strip U+3000 so '
                      'an all-blank edit is rejected (#683)')
        self.assertNotIn('.trim()', normalize)

    def test_profile_card_display_falls_back(self):
        of = method(CARD, 'public static ProfileCard of(')
        self.assertIn('nickname.strip()', of,
                      'legacy all-blank nickname must display as '
                      'the username, glyph included (#683)')
        self.assertNotIn('.trim()', of)


if __name__ == '__main__':
    unittest.main()
