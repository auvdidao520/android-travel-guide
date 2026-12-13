"""Issue #757: while a plan was in flight the user typed a different
preference in the composer. finishPlan rightly kept that newer draft
instead of restoring the failed request, but render() showed
「你的偏好还在输入框里。」 for any non-empty composer, so sending would
have sent the new text while the bubble implied it was the old one.

The hint must be derived from what the composer actually holds versus
the failed request, and a blank-only composer counts as nothing typed,
so the failed preference is restored into it.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
            '/ItineraryActivity.java').read_text(encoding='utf-8')


class FailureHintNewDraft(unittest.TestCase):
    def test_hint_compares_composer_with_failed_request(self):
        self.assertIn(
            'PlannerInput.failureHint(composer.getText().toString(),'
            ' lastRequest,', ACTIVITY)
        # Non-empty alone must never again claim the preference is
        # still in the composer.
        self.assertNotIn('error != null && composer.length() > 0', ACTIVITY)
        self.assertNotIn('label("你的偏好还在输入框里。"', ACTIVITY)

    def test_blank_composer_gets_failed_preference_restored(self):
        finishes = re.findall(
            r'private void finishPlan\(long generation.*?\n    }',
            ACTIVITY, re.S)
        self.assertTrue(finishes)
        self.assertIn(
            'PlannerInput.normalize(composer.getText().toString())'
            '.isEmpty()', '\n'.join(finishes))


if __name__ == '__main__':
    unittest.main()
