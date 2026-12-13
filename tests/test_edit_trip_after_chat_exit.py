"""Issue #849: after the original chat was exited with system back,
the map still showed the draft and 「回对话修改行程」 stayed tappable,
but the button only sent a reuse Intent with no draft parameters, so
a fresh chat opened blank -- nothing editable or savable. The map
must hand the shown draft (route + revision) to the chat, and a
chat with no live draft must adopt it; a live chat holding the same
draft keeps its conversation untouched.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
PANEL = (ROOT / 'app/src/main/java/com/example/travelguide/places'
         '/TravelMapPanel.java').read_text(encoding='utf-8')
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            '/ItineraryActivity.java').read_text(encoding='utf-8')
PREVIEW = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
           '/TripMapPreview.java').read_text(encoding='utf-8')


class EditTripAfterChatExit(unittest.TestCase):
    def test_map_hands_shown_draft_to_chat(self):
        self.assertIn('ItineraryActivity.MAP_DRAFT_ROUTE', PANEL)
        self.assertIn('trip.route().toJson()', PANEL)
        self.assertIn('ItineraryActivity.MAP_DRAFT_REVISION', PANEL)
        self.assertIn('trip.draftRevision()', PANEL)
        # Reuse flags stay: a live chat is reordered, not duplicated.
        self.assertIn('FLAG_ACTIVITY_REORDER_TO_FRONT', PANEL)
        self.assertIn('FLAG_ACTIVITY_SINGLE_TOP', PANEL)

    def test_chat_adopts_draft_when_none_live(self):
        self.assertIn('adoptMapDraft(', ACTIVITY)
        self.assertIn('plannedRoute = route;', ACTIVITY)
        # No fabricated user request: the adopted draft renders
        # without a request bubble.
        self.assertIn('if (lastRequest == null && rows == null)', ACTIVITY)

    def test_adopted_draft_keeps_map_ownership(self):
        # Editing the adopted draft must not clear the retained trip
        # (and its roads) through a mismatched owner ticket.
        self.assertIn('ownerTicketFor(', PREVIEW)
        self.assertIn('TripMapPreview.ownerTicketFor(revision)', ACTIVITY)


if __name__ == '__main__':
    unittest.main()
