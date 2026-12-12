"""Host regression guard for SavedPlaceLinks fault isolation and map entry.

One saved place that violates NotesStore.Pin limits (id > 200, label empty or
> 120) must not make the whole notebook place list disappear: over-long names
are truncated to 120 and invalid entries are skipped one by one. The pin cap
must not cap the candidate list (issue #263),
and the preview workflow must trigger on both notebook entry files.

The profile's saved-places total and recent previews come from one
snapshot read (issue #260: two reads could straddle a concurrent save
and show a total of 2 above 3 previews), and that total must not reuse
the capped candidate list:
with 101 or 104 saved places it reported 100 while the saved list showed
101/104 (issue #172). The count must come from the same uncapped
PlaceStore.list() the saved list renders, coordinates filter included in
neither, and the notebook chooser itself must not cap candidates (#263).

A failed saved-marks read must end the loading state in place: the
skeleton cards are removed and a retry that re-runs loadSaved() is
offered, mirroring the search failure branch (issue #194). Showing only
the failure status left two "正在读取" cards forever, and the selected
saved tab is disabled, so there was no in-place way to retry.

The notebook map entry (openMap) must build the PlacesMapActivity intent
through the same factory as the ordinary places entry (#171): without the
place ids and the real-coordinate flags, routeCandidates() yields nothing
and AI itinerary misreports a coordinate-bearing saved place as having no
usable coordinate.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
LINKS = (ROOT / 'app/src/main/java/com/example/travelguide/places/SavedPlaceLinks.java').read_text(encoding='utf-8')
PIN_LABELS = (ROOT / 'app/src/main/java/com/example/travelguide/places/PinLabels.java').read_text(encoding='utf-8')
NOTES = (ROOT / 'app/src/main/java/com/example/travelguide/notes/TravelNotesActivity.java').read_text(encoding='utf-8')
WORKFLOW = (ROOT / '.github/workflows/android-itinerary-preview.yml').read_text(encoding='utf-8')
DOCS = (ROOT / 'docs/travel-notes.md').read_text(encoding='utf-8')
PROFILE = (ROOT / 'app/src/main/java/com/example/travelguide/DeviceProfileActivity.java').read_text(encoding='utf-8')
PLACES = (ROOT / 'app/src/main/java/com/example/travelguide/places/PlacesActivity.java').read_text(encoding='utf-8')
MAP = (ROOT / 'app/src/main/java/com/example/travelguide/places/PlacesMapActivity.java').read_text(encoding='utf-8')


class SavedPlaceLinks(unittest.TestCase):
    def test_invalid_place_is_skipped_individually(self):
        body = re.search(r'List<NotesStore\.Pin> forNotebook\(.*?\n    }', LINKS, re.S).group(0)
        self.assertIn('catch (IllegalArgumentException ignored)', body)
        self.assertIn('new NotesStore.Pin(place.id,', body)

    def test_long_name_truncated_to_pin_limit(self):
        self.assertIn('label.length() <= 120', PIN_LABELS)
        self.assertIn('int end = 120;', PIN_LABELS)
        self.assertIn('Character.isHighSurrogate', PIN_LABELS)
        # Label logic lives in the pure PinLabels (host-tested, #359);
        # SavedPlaceLinks only delegates, no second implementation.
        self.assertIn('PinLabels.candidate(place.name, place.address,', LINKS)

    def test_no_pin_cap_hides_saved_places(self):
        # Issue #263: the 101st saved place silently vanished from the
        # notebook chooser. No stage may cap the candidate list at 100.
        self.assertNotIn('pins.size() >= 100', LINKS)
        self.assertNotIn('ids.size() >= 100', NOTES)
        self.assertNotIn('Math.min(100', NOTES)
        self.assertNotIn('up to 100 pins', DOCS)

    def test_same_name_candidates_carry_address(self):
        # Issue #264: two branches sharing a name rendered identically in
        # the chooser, so the wrong address could be linked. Duplicate
        # names must carry their address (coordinate fallback), while the
        # saved pin keeps its own id.
        body = re.search(r'List<NotesStore\.Pin> forNotebook\(.*?\n    }', LINKS, re.S).group(0)
        self.assertIn('candidateLabel(place,', body)
        self.assertIn('place.address', LINKS)
        self.assertIn('place.latitude', LINKS)

    def test_profile_saved_count_not_capped_by_notebook_candidates(self):
        refresh = re.search(r'private void refreshCounts\(\).*?\n    }', PROFILE, re.S).group(0)
        self.assertIn('SavedPlaceLinks.savedSnapshot(this, ProfilePreview.RECENT_LIMIT)', refresh)
        self.assertNotIn('forNotebook(this).size()', refresh)
        # Same uncapped source the saved list renders (store.list()), so
        # 101/104 saved places count as 101/104, not the 100-pin cap; and
        # no coordinates filter, which the saved list does not apply either.
        self.assertIn('List<Place> marks = store.list();', PLACES)
        body = re.search(r'SavedSnapshot savedSnapshot\(.*?\n    }', LINKS, re.S).group(0)
        self.assertIn('List<Place> all = db.list();', body)
        self.assertIn('all.size()', body)
        self.assertNotIn('100', body)
        self.assertNotIn('hasCoordinates', body)

    def test_saved_load_failure_clears_skeletons_and_offers_retry(self):
        # The catch branch must not only set the status text (#194).
        load = re.search(r'private void loadSaved\(\).*?\n    }', PLACES, re.S).group(0)
        self.assertIn('deliver(token, () -> savedLoadFailed(token))', load)
        self.assertNotIn('status.setText("无法读取本账号标记点。")', load)
        failed = re.search(r'private void savedLoadFailed\(int token\).*?\n    }', PLACES, re.S).group(0)
        # Loading placeholders end, failure is stated, retry re-reads in place.
        self.assertIn('results.removeAllViews();', failed)
        self.assertIn('status.setText("无法读取本账号标记点。");', failed)
        self.assertIn('"重试读取"', failed)
        self.assertIn('v -> loadSaved()', failed)

    def test_picker_selection_survives_recreation(self):
        # Issue #241: the picker's checked IDs live in the host activity
        # (saved/restored in its Bundle), not only in the dialog closure,
        # for both picker hosts: the places list and the places map.
        for source in (PLACES, MAP):
            self.assertIn('pickerSelection', source)
            self.assertIn('STATE_PICKER_SELECTION', source)
            self.assertIn('getStringArrayList(STATE_PICKER_SELECTION)', source)
            self.assertIn('putStringArrayList(STATE_PICKER_SELECTION', source)
        self.assertIn('chooseFrom(this, names, ids, addresses, stops, pickerSelection)',
                      PLACES)
        self.assertIn('chooseFrom(this, names, ids, labels, routeCandidates(),',
                      MAP)

    def test_preview_workflow_covers_notebook_entry_files(self):
        self.assertIn('places/SavedPlaceLinks.java', WORKFLOW)
        self.assertIn('DeviceProfileActivity.java', WORKFLOW)

    def test_notebook_map_entry_shares_places_map_intent_factory(self):
        # #171: openMap must not hand-roll a partial intent (names/labels/
        # coordinates only); it delegates to the one shared factory.
        body = re.search(r'openMap.*?\n    }', LINKS, re.S).group(0)
        self.assertIn('PlacesMapActivity.intent(app, List.of(place))', body)
        self.assertNotIn('new Intent(app, PlacesMapActivity.class)', body)
        self.assertNotIn('putStringArrayListExtra', body)

    def test_places_map_entry_shares_same_intent_factory(self):
        body = re.search(r'void showMap\(.*?\n    }', PLACES, re.S).group(0)
        self.assertIn('PlacesMapActivity.intent(this, places)', body)
        self.assertNotIn('new Intent(this, PlacesMapActivity.class)', body)
        self.assertNotIn('putStringArrayListExtra', body)

    def test_map_intent_factory_carries_ids_and_real_coordinate_flags(self):
        body = re.search(r'static Intent intent\(.*?\n    }', MAP, re.S).group(0)
        # Only coordinate-bearing places are pinned; none left means no map.
        self.assertIn('if (place == null || !place.hasCoordinates()) continue;', body)
        self.assertIn('if (names.isEmpty()) return null;', body)
        # Ids and the plannable-coordinate flag routeCandidates() requires:
        # a demo/invalid stop stays unplannable, a real saved place does not
        # turn "coordinate-less" just because it was opened from a note.
        self.assertIn('ids.add(place.id);', body)
        self.assertIn('routeCoordinates[i] = real.get(i);', body)
        self.assertIn('real.add(place.routeStop() != null);', body)
        self.assertIn('.putStringArrayListExtra("ids", ids)', body)
        self.assertIn('.putExtra(REAL_COORDINATES, routeCoordinates)', body)
        self.assertIn('.putStringArrayListExtra("names", names)', body)
        self.assertIn('.putStringArrayListExtra("labels", labels)', body)
        self.assertIn('.putExtra("coordinates", points)', body)
        self.assertIn('.putExtra("configured", AmapGate.hasConfiguredKey(context))', body)

    def test_profile_saved_total_and_recent_share_one_snapshot(self):
        # Issue #260: the total and the recent previews were two
        # separate reads, so a save landing between them showed a
        # total of 2 above 3 previews. One snapshot call must derive
        # both from a single store list.
        refresh = re.search(r'private void refreshCounts\(\).*?\n    }', PROFILE, re.S).group(0)
        self.assertIn('SavedPlaceLinks.savedSnapshot(this, ProfilePreview.RECENT_LIMIT)', refresh)
        self.assertNotIn('SavedPlaceLinks.savedCount(this)', refresh)
        self.assertNotIn('SavedPlaceLinks.recentSaved(this', refresh)
        body = re.search(r'SavedSnapshot savedSnapshot\(.*?\n    }', LINKS, re.S).group(0)
        self.assertEqual(1, body.count('new PlaceStore('))
        self.assertEqual(1, body.count('db.list()'))
        self.assertIn('all.size()', body)


if __name__ == '__main__':
    unittest.main()
