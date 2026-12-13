"""Issue #901: the history empty page's 「去对话规划行程」 launched a
blank chat on top of the conversation already in the task, hiding
its unsubmitted input, while the bottom tab on the same page reuses
that conversation.

The empty-page entry is an ordinary jump, like the tab: it must
reuse an existing chat (REORDER_TO_FRONT | SINGLE_TOP) and carry no
selection/draft extra, so onNewIntent keeps the conversation and
its input untouched -- no new selection, no submit, no dispatch.
With no chat in the task the same Intent simply opens a fresh one.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
HISTORY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
           '/ItineraryHistoryActivity.java').read_text(encoding='utf-8')
CHAT = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
        '/ItineraryActivity.java').read_text(encoding='utf-8')


class HistoryEmptyChatReuse(unittest.TestCase):
    def test_empty_page_entry_reorders_existing_chat(self):
        block = re.search(r'去对话规划行程.*?, 18\);', HISTORY, re.S).group(0)
        self.assertIn('ItineraryActivity.class', block)
        self.assertIn('FLAG_ACTIVITY_REORDER_TO_FRONT', block)
        self.assertIn('FLAG_ACTIVITY_SINGLE_TOP', block)
        # Ordinary jump only: no explicit new-selection or draft
        # extra that would replace state or trigger planning.
        self.assertNotIn('putExtra', block)
        self.assertNotIn('putStringArrayListExtra', block)

    def test_reused_chat_keeps_state_without_extras(self):
        # The no-extra reuse path returns before any selection
        # handling, so the unsubmitted input survives the jump.
        self.assertIn('if (!intent.hasExtra(PLACES)) return;', CHAT)


if __name__ == '__main__':
    unittest.main()
