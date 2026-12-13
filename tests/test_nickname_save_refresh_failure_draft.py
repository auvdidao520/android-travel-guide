"""Host regression for issue #655: nickname saved, but the profile
re-read right after the write failed once. The page and its editable
field stayed; the user typed a newer unsaved nickname, tapped the
refresh retry, and the recovered profile overwrote the new draft
with the just-saved value.

deliverNicknameSave cleared the submitted draft by nulling the
field reference, disconnecting the still-visible EditText: the next
render could only read the (nulled) draft text. Clearing must keep
the field attached and move the draft baseline to the submitted
input instead -- text still equal to it gives way to the stored
(normalised) value, text typed after it is an unsaved edit and
survives the recovered render, never auto-saved.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACCOUNT = (ROOT / 'app/src/main/java/com/example/travelguide/accounts/'
           'AccountActivity.java').read_text(encoding='utf-8')
DRAFT = (ROOT / 'app/src/main/java/com/example/travelguide/accounts/'
         'NicknameDraft.java').read_text(encoding='utf-8')


def method(name):
    start = ACCOUNT.index(f'private void {name}(')
    end = ACCOUNT.index('\n    }', start)
    return ACCOUNT[start:end]


class NicknameSaveRefreshFailureDraft(unittest.TestCase):
    def test_clearing_submitted_draft_keeps_visible_field(self):
        deliver = method('deliverNicknameSave')
        self.assertIn('nicknameDraftText = nicknameField.getText().toString();', deliver)
        self.assertNotIn('nicknameField = null;', deliver,
                         'nulling the field disconnects the still-'
                         'visible EditText; a newer nickname typed '
                         'after a failed re-read is then lost (#655)')

    def test_baseline_moves_to_submitted_input(self):
        deliver = method('deliverNicknameSave')
        # Draft baseline becomes the submitted input: unchanged text
        # resolves to the stored value, later typing differs from
        # the baseline and is kept as an unsaved edit.
        self.assertIn('nicknameSaved = NicknameDraft.afterSave(', deliver)
        self.assertIn('pending.accountId, pending.submittedInput, pending.succeeded()', deliver)
        self.assertIn('pending > 0 || savingNickname(account.id)', method('showProfile'))
        self.assertIn('!draftText.equals(draftSaved)', DRAFT)

    def test_render_still_reads_live_field(self):
        self.assertIn(
            'nicknameField == null ? nicknameDraftText\n'
            '                        : nicknameField.getText().toString()',
            ACCOUNT)


if __name__ == '__main__':
    unittest.main()
