"""Host regression guard for SavedPlaceLinks.forNotebook fault isolation.

One saved place that violates NotesStore.Pin limits (id > 200, label empty or
> 120) must not make the whole notebook place list disappear: over-long names
are truncated to 120 and invalid entries are skipped one by one. The pin cap
must stay aligned with TravelNotesActivity.withSavedPins and the docs (100),
and the preview workflow must trigger on both notebook entry files.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
LINKS = (ROOT / 'app/src/main/java/com/example/travelguide/places/SavedPlaceLinks.java').read_text(encoding='utf-8')
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/TravelNotesActivity.java').read_text(encoding='utf-8')
WORKFLOW = (ROOT / '.github/workflows/android-itinerary-preview.yml').read_text(encoding='utf-8')
DOCS = (ROOT / 'docs/travel-notes.md').read_text(encoding='utf-8')


class SavedPlaceLinks(unittest.TestCase):
    def test_invalid_place_is_skipped_individually(self):
        body = re.search(r'forNotebook.*?\n    }', LINKS, re.S).group(0)
        self.assertIn('catch (IllegalArgumentException ignored)', body)
        self.assertIn('new NotesStore.Pin(place.id, pinLabel(place.name))', body)

    def test_long_name_truncated_to_pin_limit(self):
        self.assertIn('label.length() <= 120', LINKS)
        self.assertIn('int end = 120;', LINKS)
        self.assertIn('Character.isHighSurrogate', LINKS)

    def test_pin_cap_aligned_at_100(self):
        self.assertIn('pins.size() >= 100', LINKS)
        self.assertIn('ids.size() >= 100', NOTES)
        self.assertIn('up to 100 pins', DOCS)

    def test_preview_workflow_covers_notebook_entry_files(self):
        self.assertIn('places/SavedPlaceLinks.java', WORKFLOW)
        self.assertIn('DeviceProfileActivity.java', WORKFLOW)


if __name__ == '__main__':
    unittest.main()
