"""Host regression for issue #237: waiting on an async ticket, the process
is reclaimed, and the recreated page says the receipt can no longer be
checked while the bubble still shows the original preference -- but the
composer was empty, so a manual retry had to retype it.

The saved draft must carry the last request whenever a request is in
flight and the user has typed nothing new, async ticket or not; a newer
draft the user typed meanwhile still wins. When the same process resumes
the original receipt (rotation), the restored copy is cleared again so
the in-flight request is not sitting in the composer ready to resend.
Receipts themselves stay in-process only: nothing here persists or
resends them. (CI retrigger: the fix commit produced no workflow run.)
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            '/ItineraryActivity.java').read_text(encoding='utf-8')


def method(name):
    match = re.search(rf'{name}\([^)]*\) \{{.*?\n    }}', ACTIVITY, re.S)
    assert match, f'{name} must exist'
    return match.group(0)


class AsyncRetryDraft(unittest.TestCase):
    def test_saved_draft_carries_last_request_for_async_wait_too(self):
        save = method('onSaveInstanceState')
        # In-flight + nothing new typed -> the original preference is the
        # retry text, with no async exclusion (#237).
        self.assertIn('loading && input.isEmpty() ? lastRequest : input', save)
        self.assertNotIn('asyncDraft == null && asyncPlan == null', save)

    def test_resumed_receipt_clears_restored_retry_text(self):
        create = method('onCreate')
        # Same-process rotation resumes the original receipt; the copy
        # saved for a possible process death must not stay in the
        # composer as a ready-to-resend duplicate.
        self.assertIn('resumeDraftReceipt((AsyncMapDraft) retained)', create)
        self.assertIn('resumePlanReceipt((AsyncPlanTrip) retained)', create)
        self.assertIn('composer.setText("")', create)

    def test_manual_same_text_is_not_the_retry_copy(self):
        # Issue #466: the user may hand-type exactly the last request
        # while waiting; string equality alone must not mark that
        # input as the system-generated retry copy. Saved state must
        # record which kind of text the draft is, and the restore
        # clear must key on that record, not on equality.
        save = method('onSaveInstanceState')
        self.assertIn('DRAFT_RETRY_COPY', save)
        create = method('onCreate')
        self.assertIn('DRAFT_RETRY_COPY', create)
        self.assertNotIn(
            'resumingReceipt && lastRequest.equals(composer.getText()'
            '.toString())', create)

    def test_receipts_stay_in_process_only(self):
        save = method('onSaveInstanceState')
        # Only the error text mentions the ticket; the draft stored is
        # the preference text, never a receipt object.
        draft = [line for line in save.splitlines() if 'putString(DRAFT' in line]
        self.assertEqual(1, len(draft))
        self.assertNotIn('async', draft[0])


if __name__ == '__main__':
    unittest.main()
