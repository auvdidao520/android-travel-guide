"""Host regression for issue #553: an unsaved history-map edit was
carried in saved state (ORIGINAL + DRAFT) and applied only after the
async record read. Rotating again before that read finished dropped
both fields -- dirty() is false while entry/route are still null --
so the second recreation silently lost the edit. The pending restore
must be carried through recreation until the read lands, applied
only against the same record version, and a version mismatch must
be stated instead of silently discarding the draft. Source-contract
check (Activity lifecycle, no host JVM harness for it).
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACT = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
       'ItineraryRouteActivity.java').read_text(encoding='utf-8')


def body(pattern):
    match = re.search(pattern, ACT, re.S)
    assert match, pattern
    return match.group(0)


class HistoryMapDraftDoubleRotation(unittest.TestCase):
    def test_pending_restore_captured_before_load(self):
        # The received ORIGINAL/DRAFT pair is kept in fields before
        # the async load starts, not read only inside its callback.
        self.assertRegex(ACT, r'pendingOriginal\s*=\s*state\.getString\(ORIGINAL\)')
        self.assertRegex(ACT, r'pendingDraft\s*=\s*state\.getString\(DRAFT\)')

    def test_save_state_carries_pending_restore_until_read(self):
        save = body(r'protected void onSaveInstanceState\(Bundle state\) \{.*?\n    }')
        self.assertIn('pendingOriginal', save)
        self.assertIn('pendingDraft', save)
        self.assertRegex(save, r'putString\(ORIGINAL,\s*pendingOriginal\)')
        self.assertRegex(save, r'putString\(DRAFT,\s*pendingDraft\)')

    def test_unknown_schedule_holds_draft_for_reread(self):
        # Issue #614: schedule state unreadable + same record version
        # must hold the pending pair (not clear it, not claim a
        # conflict), carry it through another recreation even after
        # the record itself loaded, and re-read on return so a
        # recovered schedule state can restore or truly conflict.
        self.assertIn('HOLD_UNKNOWN', ACT)
        self.assertNotIn('entry == null && pendingDraft != null', ACT)
        save = body(r'protected void onSaveInstanceState\(Bundle state\) \{.*?\n    }')
        self.assertRegex(save, r'else if \(pendingDraft != null\)')
        resume = body(r'protected void onResume\(\) \{.*?\n    }')
        self.assertIn('scheduleUnknown', resume)
        self.assertIn('pendingDraft', resume)
        self.assertIn('load(null)', resume)

    def test_version_mismatch_is_stated_not_silent(self):
        self.assertIn('未保存的修改未恢复', ACT)


if __name__ == '__main__':
    unittest.main()
