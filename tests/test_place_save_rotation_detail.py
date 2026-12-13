"""Issue #696: 「保存标记点」 tapped in a place detail, rotation
recreates PlacesActivity while the write is still settling. The
detail reopens (#689) but its save button is enabled again as
「保存标记点」 -- the restored detail never re-attaches to the
in-flight save -- and when the original write succeeds the outcome
goes to the list status only, leaving the open detail showing
unsaved. Tapping again starts a second write.

The mailbox must track the in-flight save per place (not only per
account, so other places stay saveable), the restored detail for
that place must show saving and stay disabled, and the settled
outcome must update that open detail's button/result -- success
to saved, failure back to a retryable save. Source-contract
check, not an Android runtime test; mailbox rules are host-tested
in PlaceSaveMailboxHostTest.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
PLACES = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
          'PlacesActivity.java').read_text(encoding='utf-8')


def method(signature):
    start = PLACES.index(signature)
    end = PLACES.index('\n    }', start)
    return PLACES[start:end]


class PlaceSaveRotationDetail(unittest.TestCase):
    def test_restored_detail_shows_saving_for_in_flight_place(self):
        details = method('private void details(')
        self.assertIn('SAVE_MAILBOX.inFlight(accountId, place.id)',
                      details,
                      'restored detail must ask whether this place '
                      'is already being saved (#696)')
        self.assertIn('保存中', details,
                      'in-flight place shows saving, not a fresh '
                      '「保存标记点」 (#696)')

    def test_save_registers_place_identity(self):
        save = method('private void savePlaceMark(')
        self.assertIn('SAVE_MAILBOX.begin(accountId, place.id)', save)
        self.assertIn('place.id', save.split('SAVE_MAILBOX.publish(')[1],
                      'published outcome carries the place id so '
                      'the open detail can recognise it (#696)')

    def test_outcome_updates_open_detail(self):
        handle = method('private boolean handlePlaceSaveOutcome(')
        self.assertIn('openDetail', handle,
                      'settled outcome must reach the open detail, '
                      'not only the list status (#696)')
        self.assertIn('已保存', handle)
        self.assertIn('保存标记点', handle,
                      'failure returns the detail button to a '
                      'retryable save (#696)')


if __name__ == '__main__':
    unittest.main()
