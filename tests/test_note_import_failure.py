"""Host regression guard for issue #361.

Importing a valid note JSON whose local save then fails used to show
「请选择有效的旅行游记 JSON（不超过 4 MB）」: the activity merged every
IOException/RuntimeException into the file-format message, sending
the user to pick another file when the file was fine and the device
write was not. Parse/photo validation and the local write must fail
as different outcomes with different advice.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
TRANSFER = (ROOT / 'app/src/main/java/com/example/travelguide/notes'
            / 'NoteTransfer.java').read_text(encoding='utf-8')
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/notes'
            / 'TravelNotesActivity.java').read_text(encoding='utf-8')


class NoteImportFailure(unittest.TestCase):
    def test_save_failure_is_a_distinct_outcome(self):
        self.assertIn('class SaveFailed extends IOException', TRANSFER)
        body = re.search(r'void importFrom\(InputStream input\).*?\n    }',
                         TRANSFER, re.S).group(0)
        # Since #399 the persistence phase lives in saveReceived(),
        # shared with the Uri entry that must close the provider
        # stream before committing; check the two phases there.
        save = re.search(r'private void saveReceived\(.*?\)'
                         r' throws IOException \{.*?\n    }',
                         TRANSFER, re.S).group(0)
        # Parsing stays a plain (invalid-file) IOException; only the
        # persistence phase is wrapped as SaveFailed.
        self.assertIn('saveReceived(NoteExchange.read(input))', body)
        self.assertIn('throw new SaveFailed', save)

    def test_activity_advises_storage_retry_not_another_file(self):
        body = re.search(r'private void importNote\(Uri selection\).*?'
                         r'\n    private void exportNote', ACTIVITY, re.S).group(0)
        self.assertIn('catch (NoteTransfer.SaveFailed', body)
        self.assertIn('检查存储', body)
        # The format advice remains for genuinely invalid files.
        self.assertIn('请选择有效的旅行游记 JSON（不超过 4 MB）', body)


    def test_provider_read_failure_is_a_distinct_outcome(self):
        # Issue #467: the document provider interrupting the transfer
        # (or refusing to open) is not an invalid file. It must fail
        # as its own outcome advising a retry of the same file once
        # the provider recovers.
        exchange = (ROOT / 'app/src/main/java/com/example/travelguide/notes'
                    / 'NoteExchange.java').read_text(encoding='utf-8')
        self.assertIn('class ReadFailed extends IOException', exchange)
        self.assertIn('ReadFailed', TRANSFER)
        body = re.search(r'private void importNote\(Uri selection\).*?'
                         r'\n    private void exportNote', ACTIVITY, re.S).group(0)
        self.assertIn('READ_FAILURE', body)
        self.assertIn('同一个文件', body)

    def test_picker_is_separate_from_transfer_and_consumes_matching_result_once(self):
        choose = re.search(r'private void chooseImport\(\) \{.*?\n    }',
                           ACTIVITY, re.S).group(0)
        self.assertIn('importPickerRequest != 0', choose)
        self.assertLess(choose.index('importPickerRequest = request;'),
                        choose.index('startActivityForResult(picker, request)'))
        self.assertIn('ActivityNotFoundException | SecurityException', choose)
        self.assertIn('importPickerRequest = 0;', choose)
        self.assertNotIn('setBusy(true)', choose, 'choosing a file is not an import')
        result = re.search(r'if \(importPickerRequest != 0 && requestCode == importPickerRequest\)'
                           r' \{.*?return;', ACTIVITY, re.S).group(0)
        self.assertLess(result.index('importPickerRequest = 0;'),
                        result.index('importNote(selection)'))
        for name in ('importPickerRequest', 'nextImportPickerRequest'):
            self.assertIn('putInt("' + name + '"', ACTIVITY)
            self.assertIn('getInt("' + name + '"', ACTIVITY)

    def test_toolbar_back_cannot_bypass_running_import(self):
        # Issue #618: system back is blocked while a note import
        # runs, but the list toolbar's back finished the page
        # unconditionally. Reopening the notebook then showed a
        # fresh list whose import gate knew nothing of the retained
        # run, so its outcome was never delivered and the same file
        # could be submitted again. Both back actions must hold
        # while the import gate is held, and say why.
        show_list = re.search(r'private void showList\(\) \{.*?\n    \}\n',
                              ACTIVITY, re.S).group(0)
        self.assertNotIn('header("返回", v -> finish()', show_list,
            'toolbar back must not finish unconditionally during import')
        self.assertIn('leaveList', show_list)
        leave = re.search(r'private void leaveList\(\) \{.*?\n    \}\n',
                          ACTIVITY, re.S)
        self.assertIsNotNone(leave, 'list leaving goes through one guarded exit')
        self.assertIn('importGateHeld()', leave.group(0))
        self.assertIn('正在导入游记', leave.group(0))
        back = re.search(r'public void onBackPressed\(\) \{.*?\n    \}\n',
                         ACTIVITY, re.S).group(0)
        self.assertIn('importGateHeld()', back)
        self.assertIn('正在导入游记', back)


if __name__ == '__main__':
    unittest.main()
