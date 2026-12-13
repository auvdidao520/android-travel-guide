"""Host regression for issue #730: a prepared note-export snapshot
lived only in getCacheDir(), which Android may reclaim while the
system save picker is open; confirming a new document then left a
0-byte file and an export failure. The snapshot awaiting user
confirmation must live in non-reclaimable private storage
(getFilesDir()), with the legacy cache location still readable /
discardable / prunable for tokens prepared by an older build.
Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
TRANSFER = (ROOT / 'app/src/main/java/com/example/travelguide/notes/'
            'NoteTransfer.java').read_text(encoding='utf-8')


class NoteExportSnapshotNotCache(unittest.TestCase):
    def test_staging_directory_is_not_cache(self):
        staging = TRANSFER[TRANSFER.index('private File stagingDirectory()'):]
        staging = staging[:staging.index('\n    }')]
        self.assertIn('getFilesDir()', staging)
        self.assertNotIn('getCacheDir()', staging,
                         'cache may be reclaimed while the picker '
                         'is open (#730)')

    def test_legacy_cache_snapshot_still_reachable(self):
        self.assertIn('legacyStagingDirectory', TRANSFER)
        transfer = TRANSFER[TRANSFER.index('void transferPrepared('):]
        transfer = transfer[:transfer.index('\n    void discard')]
        self.assertIn('legacy', transfer,
                      'a token prepared by an older build must '
                      'still write out, not strand the document')

    def test_discard_and_prune_cover_both_locations(self):
        discard = TRANSFER[TRANSFER.index('void discard('):]
        discard = discard[:discard.index('\n    void prune')]
        self.assertIn('legacy', discard)
        prune = TRANSFER[TRANSFER.index('void prune('):]
        prune = prune[:prune.index('\n    private File stagingDirectory')]
        self.assertIn('legacyStagingDirectory', prune)


if __name__ == '__main__':
    unittest.main()
