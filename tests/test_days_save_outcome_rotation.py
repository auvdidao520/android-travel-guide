"""Issue #496 wiring: the day-layout save outcome mailbox must be
wired into ItineraryDaysActivity -- the save registers in flight,
a callback landing on a destroyed page publishes instead of being
discarded, the recreated page attaches and shows the failure with
the draft retained (save button as the retry entry), and no second
write is started automatically.
Source-contract check, not an Android runtime test; the mailbox
rules themselves are host-tested in
ItineraryDaysSaveMailboxHostTest.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
DAYS = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
        'ItineraryDaysActivity.java').read_text(encoding='utf-8')


def method(pattern, text=DAYS):
    match = re.search(pattern, text, re.S)
    assert match, pattern
    return match.group(0)


class DaysSaveOutcomeRotation(unittest.TestCase):
    def test_save_registers_and_publishes_when_page_gone(self):
        persist = method(r'private void persist\(\) \{.*?\n    @Override '
                         r'public void onBackPressed')
        self.assertIn('SAVE_MAILBOX.begin(', persist,
                      'an accepted save registers as in flight')
        self.assertIn('SAVE_MAILBOX.publish(', persist,
                      'a result landing after rotation is published '
                      'for the restored page, not discarded')

    def test_restored_page_attaches_and_shows_outcome(self):
        self.assertIn('SAVE_MAILBOX.attach(', DAYS)
        self.assertIn('SAVE_MAILBOX.detach(', DAYS)
        self.assertIn('inFlight(id)', DAYS,
                      'restored page knows a save is still settling '
                      'and stays busy instead of writing again')
        self.assertIn('saveNotice', DAYS,
                      'the save result is shown on the restored page, '
                      'not replaced by the generic draft hint')


    def test_unshown_outcome_not_consumed_before_readback(self):
        # Issue #664: an outcome arriving before this page's
        # read-back lands must stay in the mailbox, not move into
        # an instance field a second rotation would drop.
        handle = method(r'private boolean handleSaveOutcome\(.*?\n    \}')
        self.assertIn('if (original == null) return false;', handle,
                      'not-yet-loaded page does not consume the outcome')
        self.assertNotIn('pendingSaveOutcome', DAYS,
                         'no instance field holds the unshown outcome')
        self.assertIn('SAVE_MAILBOX.peek(id)', DAYS,
                      'load-failure page can still tell the save result')
        load = method(r'private void load\(Bundle restored\) \{.*?'
                      r'\n    /\*\*\n     \* Transient read failure')
        self.assertGreaterEqual(load.count('SAVE_MAILBOX.attach('), 1,
                                'successful read-back re-attaches so the '
                                'held outcome is delivered then')


if __name__ == '__main__':
    unittest.main()
