"""Issue #451: a note already linked to a place, opened while the
saved-places read failed, could only retry by first unlinking the
place -- the retry entry was gated on having no current pin, and the
chooser offered only 「不关联地点」 plus the current place. Retrying
must be possible in place, and cancelling or a failed retry must keep
the existing link. Source wiring check, mirroring
test_note_pin_load_failure.py (#333).
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/'
         'TravelNotesActivity.java').read_text(encoding='utf-8')


class PinRetryWithExisting(unittest.TestCase):
    def test_retry_not_gated_on_unlinking_first(self):
        self.assertNotIn(
            'boolean retry = pinsLoadFailed && knownPins.isEmpty() && current.pin == null;',
            NOTES,
            'existing link must not block the retry entry (#451)')

    def test_chooser_offers_in_place_retry_keeping_link(self):
        choose = NOTES[NOTES.index('private void choosePin()'):]
        choose = choose[:choose.index('\n    private void drawPhotos(')]
        self.assertIn('重新读取收藏', choose,
                      'chooser offers re-reading saved places (#451)')
        self.assertIn('retryPins()', choose,
                      'retry re-reads without clearing the draft pin first')
        self.assertIn('pinsLoadFailed', choose,
                      'retry row only appears after a failed read')

    def test_failure_is_named_on_the_entry(self):
        self.assertIn('收藏读取失败', NOTES)
        draw = NOTES[NOTES.index('private void drawEditor()'):]
        draw = draw[:draw.index('\n    private void drawReceived(')]
        self.assertIn('收藏读取失败', draw,
                      'entry names the failure even with a linked place')


if __name__ == '__main__':
    unittest.main()
