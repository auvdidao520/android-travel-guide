"""Host regression guard for SavedPlaceLinks.forNotebook fault isolation.

One saved place that violates NotesStore.Pin limits (id > 200, label empty or
> 120) must not make the whole notebook place list disappear: over-long names
are truncated to 120 and invalid entries are skipped one by one. The pin cap
must stay aligned with TravelNotesActivity.withSavedPins and the docs (100),
and the preview workflow must trigger on both notebook entry files.

The profile's saved-places total must not reuse that capped candidate list:
with 101 or 104 saved places it reported 100 while the saved list showed
101/104 (issue #172). The count must come from the same uncapped
PlaceStore.list() the saved list renders, coordinates filter included in
neither, while the notebook pin cap itself stays.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
LINKS = (ROOT / 'app/src/main/java/com/example/travelguide/places/SavedPlaceLinks.java').read_text(encoding='utf-8')
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/TravelNotesActivity.java').read_text(encoding='utf-8')
WORKFLOW = (ROOT / '.github/workflows/android-itinerary-preview.yml').read_text(encoding='utf-8')
DOCS = (ROOT / 'docs/travel-notes.md').read_text(encoding='utf-8')
PROFILE = (ROOT / 'app/src/main/java/com/example/travelguide/DeviceProfileActivity.java').read_text(encoding='utf-8')
PLACES = (ROOT / 'app/src/main/java/com/example/travelguide/places/PlacesActivity.java').read_text(encoding='utf-8')


class SavedPlaceLinks(unittest.TestCase):
    def test_invalid_place_is_skipped_individually(self):
        body = re.search(r'List<NotesStore\.Pin> forNotebook\(.*?\n    }', LINKS, re.S).group(0)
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

    def test_profile_saved_count_not_capped_by_notebook_candidates(self):
        refresh = re.search(r'private void refreshCounts\(\).*?\n    }', PROFILE, re.S).group(0)
        self.assertIn('SavedPlaceLinks.savedCount(this)', refresh)
        self.assertNotIn('forNotebook(this).size()', refresh)
        # Same uncapped source the saved list renders (store.list()), so
        # 101/104 saved places count as 101/104, not the 100-pin cap; and
        # no coordinates filter, which the saved list does not apply either.
        self.assertIn('List<Place> marks = store.list();', PLACES)
        body = re.search(r'int savedCount\(.*?\n    }', LINKS, re.S).group(0)
        self.assertIn('return db.list().size();', body)
        self.assertNotIn('100', body)
        self.assertNotIn('hasCoordinates', body)

    def test_preview_workflow_covers_notebook_entry_files(self):
        self.assertIn('places/SavedPlaceLinks.java', WORKFLOW)
        self.assertIn('DeviceProfileActivity.java', WORKFLOW)


if __name__ == '__main__':
    unittest.main()
