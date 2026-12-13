"""Host regression for issue #709: with only the legacy text
planner configured, a preference containing an ordinary newline
(pasted, despite the single-line composer display) cleared the
previous unsaved plan in begin() and was then rejected locally by
OvsaClient's single-line rule -- no request was sent and the old
plan was gone.

The legacy TEXT entry must normalise ordinary newlines (CRLF/CR/LF)
to spaces in the composer submit path, before begin() can clear
anything, while the wire format, the 120-char cap and the newer
entries stay unchanged. Source-contract check plus the pure
PlannerInput host test; not a device clipboard test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryActivity.java').read_text(encoding='utf-8')
INPUT = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
         'PlannerInput.java').read_text(encoding='utf-8')
CLIENT = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
          'OvsaClient.java').read_text(encoding='utf-8')


class LegacyTextPlannerNewlinePreference(unittest.TestCase):
    def submit(self):
        start = ACTIVITY.index('private void submit()')
        nxt = ACTIVITY.index('private void begin(', start)
        return ACTIVITY[start:nxt]

    def test_newlines_normalised_for_text_entry_before_request(self):
        submit = self.submit()
        self.assertIn('PlannerEntry.TEXT', submit,
                      'normalisation is scoped to the legacy entry')
        self.assertIn('PlannerInput.legacySingleLine(text)', submit,
                      'ordinary newlines become spaces before sending')
        self.assertLess(submit.index('legacySingleLine'),
                        submit.index('requestPlan(text)'),
                        'normalise before the request (and its begin)')

    def test_map_goal_checked_before_replacing_draft(self):
        submit = self.submit()
        guard = submit.index('entry != PlannerEntry.TEXT && !OvsaClient.validCharacters(composer.getText(), true)')
        dispatch = submit.index('requestPlan(text)')
        self.assertIn('composer.setError(', submit[guard:dispatch])
        self.assertIn('return;', submit[guard:dispatch])

    def test_single_line_helper_covers_crlf_cr_lf(self):
        self.assertIn('legacySingleLine', INPUT)
        for token in (r"'\r'", r"'\n'"):
            self.assertIn(token, INPUT)

    def test_wire_rule_and_cap_unchanged(self):
        # The legacy client's single-line rule (#85) stays strict;
        # only the composer input is normalised to meet it.
        self.assertIn('if (c < 32 || c == 127) return false;', CLIENT)
        self.assertIn('preferenceLimit()', self.submit())


if __name__ == '__main__':
    unittest.main()
