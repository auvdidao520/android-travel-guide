"""Host regression for issue #728: a build with the new
ovsaPlanTripUrl entry could plan 1-3 stops server-side, but the
Android picker still forced exactly three -- one/two candidates
showed 还没有可选地点 and checking one/two of three never enabled
去排行程. The new entry must open selection at 1-3 stops (0 cannot
submit); the legacy entries keep their three-stop contract.
Source-contract check, not an Android runtime test; the entry rule
itself is host-tested in PlannerEntryHostTest.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryActivity.java').read_text(encoding='utf-8')
ENTRY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
         'PlannerEntry.java').read_text(encoding='utf-8')


def choose_from():
    start = ACTIVITY.index('public static void chooseFrom(')
    end = ACTIVITY.index('\n    // Reuse the existing chat page', start)
    return ACTIVITY[start:end]


class PlanTripPickerOneToThree(unittest.TestCase):
    def test_entry_min_stops(self):
        self.assertIn('int minStops()', ENTRY)
        body = ENTRY[ENTRY.index('int minStops()'):]
        body = body[:body.index('\n    }')]
        self.assertIn('PLAN_TRIP', body)
        self.assertIn('? 1 : 3', body,
                      'only the new entry opens below three (#728)')

    def test_picker_uses_entry_minimum(self):
        picker = choose_from()
        # #771 extracted the entry decision into plannerMinStops() so
        # the places-map entry shares the same minimum; the picker
        # must still take its minimum from PlannerEntry, via it.
        self.assertIn('plannerMinStops()', picker)
        helper = ACTIVITY[ACTIVITY.index('static int plannerMinStops()'):]
        helper = helper[:helper.index('\n    }')]
        self.assertIn('PlannerEntry.decide(', helper)
        self.assertIn('.minStops()', helper)
        self.assertIn('options.size() < minStops', picker,
                      'one/two candidates must open the picker '
                      'on the new entry (#728)')
        self.assertNotIn('options.size() < 3', picker)
        self.assertIn('chosen.size() < 3', picker)
        self.assertIn('setEnabled(chosen.size() >= minStops)', picker)
        self.assertNotIn('setEnabled(chosen.size() == 3)', picker)

    def test_picker_wording_follows_minimum(self):
        picker = choose_from()
        self.assertIn('选择 1–3 个地点', picker)
        self.assertIn('选择 3 个地点', picker,
                      'legacy wording stays for legacy entries')

    def test_legacy_text_entry_still_requires_three(self):
        self.assertIn('places.size() != 3', ACTIVITY)
        self.assertIn('先在出行页选择 3 个地点', ACTIVITY)


if __name__ == '__main__':
    unittest.main()
