"""Issue #575: typing only full-width spaces (U+3000) in the planner
composer passed String.trim() (which strips only <= U+0020), so the
chat treated it as a new request, cleared the previous unsaved draft
and map preview in begin(), and only then did the backend reject the
blank goal with 400. Pure-whitespace input must be stopped in the
composer with 「先写一句偏好」 before any reset; the Unicode-whitespace
rules are host-tested in PlannerInputHostTest. Source wiring check;
not an Android runtime test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryActivity.java').read_text(encoding='utf-8')


class PlannerBlankInput(unittest.TestCase):
    def test_submit_normalizes_unicode_whitespace_before_reset(self):
        start = ACTIVITY.index('private void submit()')
        submit = ACTIVITY[start:ACTIVITY.index('\n    private ', start + 1)]
        self.assertIn('PlannerInput.normalize(composer.getText().toString())',
                      submit)
        self.assertNotIn('.trim()', submit)
        # The blank check (and its prompt) precedes requestPlan, the
        # only path into begin()'s draft/preview reset.
        self.assertLess(submit.index('先写一句偏好'),
                        submit.index('requestPlan(text)'))


if __name__ == '__main__':
    unittest.main()
