"""Issue #453: exporting a note and rotating while the chosen file
is written swallowed the failure -- exportNote only notified the
destroyed editor, so an incomplete file looked complete. The write
outcome must be retained (PendingExportWrite, mirroring the note
import #400), saved state must mark the pending write, and the
recreated page must receive it exactly once without re-writing or
deleting the target. Source wiring check; delivery rules are
host-tested in PendingExportWriteHostTest.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/'
         'TravelNotesActivity.java').read_text(encoding='utf-8')


class ExportWriteRotation(unittest.TestCase):
    def test_outcome_is_retained_not_sent_to_destroyed_instance(self):
        self.assertIn('PendingExportWrite', NOTES)
        self.assertIn('retainedExportWrite', NOTES)
        export = NOTES[NOTES.index('private void exportNote('):]
        export = export[:export.index('\n    private void loadPhoto(')]
        self.assertIn('.complete(', export,
                      'write records its outcome in the retained holder')
        self.assertNotIn('fail(request,', export,
                         'write failure no longer goes only to the old instance')

    def test_pending_write_rides_in_saved_state(self):
        save = NOTES[NOTES.index('protected void onSaveInstanceState('):]
        self.assertIn('pendingExportWrite', save,
                      'recreation knows a write outcome is still owed')

    def test_recreated_page_receives_and_detaches(self):
        self.assertIn('deliverExportWriteOutcome', NOTES)
        self.assertIn('attachedExportWrite.detach(', NOTES,
                      'destroyed instance stops receiving wakeups')
        self.assertIn('所选文件可能为空或不完整', NOTES,
                      'failure still warns the file may be incomplete')
        self.assertIn('导出结果未能确认', NOTES,
                      'process death says unconfirmed instead of guessing')


if __name__ == '__main__':
    unittest.main()
