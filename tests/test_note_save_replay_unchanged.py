"""Issue #603: a note save already landed, but the restored page
still holds it as pending confirmation and replays the same id,
title, body, place and photos. The replay must not rewrite
updated_at (card date / recent order); only a real edit updates it.
New-note and edit recoveries still report their outcome once.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
STORE = (ROOT / 'app/src/main/java/com/example/travelguide/notes/NotesStore.java').read_text(encoding='utf-8')
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/notes/TravelNotesActivity.java').read_text(encoding='utf-8')


class NoteSaveReplayUnchanged(unittest.TestCase):
    def test_identical_save_short_circuits_before_touching_updated_at(self):
        save = re.search(r'private void save\(String id.*?\n    \}\n', STORE, re.S).group(0)
        # The stored row is compared with the submitted content...
        self.assertIn('NoteRules.unchanged(', save)
        # ...and an unchanged confirmation returns before any
        # updated_at write can happen.
        self.assertLess(save.index('NoteRules.unchanged('),
                        save.index('values.put("updated_at", now)'))
        unchanged_block = save[save.index('NoteRules.unchanged('):]
        self.assertIn('db.setTransactionSuccessful();', unchanged_block)
        self.assertIn('return;', unchanged_block)

    def test_real_edit_still_updates_timestamp(self):
        save = re.search(r'private void save\(String id.*?\n    \}\n', STORE, re.S).group(0)
        self.assertIn('values.put("updated_at", now);', save)
        self.assertIn('db.update("notes", values, "id=? AND imported=0"', save)

    def test_recovery_reports_outcome_once(self):
        run = re.search(r'private void runSave\(\) \{(.*?)\n    \}\n', ACTIVITY, re.S).group(1)
        # One store call per run; the live instance clears the
        # pending save and returns to the list exactly once.
        self.assertEqual(1, run.count('store.save('))
        self.assertIn('pendingSave = null;', run)
        self.assertIn('showList();', run)


if __name__ == '__main__':
    unittest.main()
