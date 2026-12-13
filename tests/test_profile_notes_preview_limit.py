"""Issue #840: 「我的」 previews only the newest three notes, but
every refresh read every note's full body via NotesStore.list()
before truncating, and opening the notebook queued behind that
full read on the same links executor. The preview must read only
the newest three plus the exact total, in the original order, from
one snapshot. Source-contract check.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PROFILE = (ROOT / 'app/src/main/java/com/example/travelguide/'
           'DeviceProfileActivity.java').read_text(encoding='utf-8')
STORE = (ROOT / 'app/src/main/java/com/example/travelguide/notes/'
         'NotesStore.java').read_text(encoding='utf-8')


class ProfileNotesPreviewLimit(unittest.TestCase):
    def test_store_preview_limits_and_counts_in_one_snapshot(self):
        preview = re.search(r'public Preview preview\(int limit\).*?\n    }',
                            STORE, re.S)
        self.assertIsNotNone(preview, 'NotesStore preview snapshot (#840)')
        body = preview.group(0)
        self.assertIn('COUNT(*)', body, 'exact total without bodies')
        self.assertIn('LIMIT', body, 'only previewed bodies are read')
        self.assertIn('updated_at DESC, id DESC', body,
                      'same order as list() (#840)')

    def test_profile_uses_preview_not_full_list(self):
        self.assertIn('store.preview(ProfilePreview.RECENT_LIMIT)', PROFILE)
        self.assertNotIn('store.list()', PROFILE,
                         'profile must not read every note body (#840)')


if __name__ == '__main__':
    unittest.main()
