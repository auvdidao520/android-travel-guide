"""Host regression for issue #632: saving a nickname, then rotating
before the write lands, recreated AccountActivity; the recreated
page read the old record, and the original write's success (or its
validation failure) was delivered only to the destroyed instance --
no notice, no refresh to the stored value, and the restored draft
left the user unable to tell whether the save landed.

The submitted save's outcome must be retained across recreation
and delivered to the live page exactly once: success re-reads the
stored nickname (clearing only the submitted draft, never a newer
edit), failure shows the reason and keeps the draft, and the write
is never re-submitted. Mirror of the logout path (#617).
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACCOUNT = (ROOT / 'app/src/main/java/com/example/travelguide/accounts/'
           'AccountActivity.java').read_text(encoding='utf-8')


def method(name):
    start = ACCOUNT.index(f'private void {name}(')
    end = ACCOUNT.index('\n    }', start)
    return ACCOUNT[start:end]


class NicknameSaveRotation(unittest.TestCase):
    def test_outcome_retained_and_delivered_to_recreated_page(self):
        self.assertIn('private static PendingNicknameSave retainedNicknameSave;',
                      ACCOUNT)
        self.assertIn('attachedNicknameSave.attach(nicknameSaveWakeup);',
                      ACCOUNT)
        self.assertIn('nicknameSave.complete(!workFailed, error);', ACCOUNT)
        deliver = method('deliverNicknameSave')
        self.assertIn('if (!pending.tryConsume()) return;', deliver)
        self.assertIn('attachedNicknameSave.detach(nicknameSaveWakeup);',
                      ACCOUNT)
        self.assertIn('showToast(message)', deliver)

    def test_recreated_page_rereads_without_resubmitting(self):
        deliver = method('deliverNicknameSave')
        self.assertIn('!nicknameSaveStartedHere', deliver)
        self.assertIn('enqueue(() -> {}, null);', deliver)
        self.assertNotIn('store.updateNickname', deliver)
        self.assertEqual(1, ACCOUNT.count('store.updateNickname('),
                         'the write runs exactly once')

    def test_success_clears_only_the_submitted_draft(self):
        deliver = method('deliverNicknameSave')
        self.assertIn('pending.succeeded()', deliver)
        self.assertIn('pending.submittedInput.equals(currentDraft)', deliver,
                      'a newer edit typed after rotation survives; '
                      'only the submitted draft gives way to the '
                      'stored value')
        # Clearing moves the baseline to the submitted input and
        # keeps the visible field attached (#655).
        self.assertIn('nicknameSaved = currentDraft;', deliver)
        self.assertIn('nicknameDraftText = currentDraft;', deliver)
        self.assertNotIn('nicknameField = null;', deliver)

    def test_second_save_blocked_while_one_is_active(self):
        self.assertIn(
            'retainedNicknameSave != null && retainedNicknameSave.isActive()',
            ACCOUNT)
        # The retained outcome, not the destroyed page's callback,
        # is the one toast for this save.
        self.assertIn('nicknameSave == null', ACCOUNT)


if __name__ == '__main__':
    unittest.main()
