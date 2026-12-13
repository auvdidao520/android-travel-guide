"""Issue #698 wiring: preparing a note export finishes while the
page is backgrounded (Home / another app, still alive). The
callback must consult the export gate instead of launching the
system save picker at once, keep the preparing state while held,
and launch exactly once when the page resumes. The note itself is
unchanged and no target file is written before the user picks a
location. Source-contract check, not an Android runtime test;
gate rules are host-tested in NoteExportGateHostTest.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/'
         'TravelNotesActivity.java').read_text(encoding='utf-8')


def method(signature):
    start = NOTES.index(signature)
    end = NOTES.index('\n    }', start)
    return NOTES[start:end]


class NoteExportBackgroundPicker(unittest.TestCase):
    def test_preparation_consults_gate_before_picker(self):
        prepare = method('private void prepareExport(')
        self.assertIn('exportGate.prepared()', prepare,
                      'prepared export must ask the gate whether '
                      'the page is resumed (#698)')
        self.assertIn('heldExportToken', prepare,
                      'a handoff prepared in the background is '
                      'held, not launched or dropped (#698)')

    def test_resume_releases_held_picker_once(self):
        resume = method('protected void onResume(')
        self.assertIn('exportGate.resumed()', resume)
        self.assertIn('exportGate.consumeHeldOnResume()', resume,
                      'returning to the note page releases the '
                      'held picker exactly once (#698)')
        self.assertIn('openExportPicker(', resume)
        pause = method('protected void onPause(')
        self.assertIn('exportGate.paused()', pause)


if __name__ == '__main__':
    unittest.main()
