"""Host regression for issue #633: on the legacy async map-draft
entry a still-processing 202 advertised its wait as an HTTP-date
Retry-After (gateway Date + 7 s). The legacy path dropped the
response Date and measured the date against the phone clock, so a
phone 60 s ahead of the gateway saw the date as already past and
re-polled after the 2 s default -- querying the same
still-processing ticket early, while the equivalent delay-seconds
form waited the full 7 s.

A date-form Retry-After must be measured from this response's own
Date header (falling back to the phone clock only when the
response carries none), keeping the existing 15 s cap and the
total deadline, and never resubmitting. Mirrors the plan-trip
entry (#364). Source-contract check, not an Android runtime test.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
CLIENT = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
          'OvsaClient.java').read_text(encoding='utf-8')
WIRE = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
        'MapDraftWire.java').read_text(encoding='utf-8')


class Legacy202RetryAfterDate(unittest.TestCase):
    def test_response_date_reaches_the_step_decoder(self):
        self.assertIn('getHeaderFieldDate("Date", 0)', CLIENT,
                      'the exchange must read the response Date')
        self.assertIn('long responseDateMs', CLIENT,
                      'the decoder contract carries the response Date')
        self.assertIn('MapDraftWire.step(json, code, retry, taskHeader, '
                      'responseDateMs, selected)', CLIENT)

    def test_step_anchors_date_form_on_response_date(self):
        self.assertIn('long responseDateMs', WIRE)
        self.assertIn(
            'OvsaClient.retryAfterMs(retryAfter, responseDateMs, '
            'System.currentTimeMillis())', WIRE,
            'date-form Retry-After is measured from the gateway '
            'clock, so phone skew cannot erase the advertised wait')
        self.assertNotIn('retryAfterMs(retryAfter, 0,', WIRE,
                         'the 0 placeholder forced the phone clock')

    def test_cap_and_default_wait_unchanged(self):
        self.assertIn('waitMs > 0 ? waitMs : 2_000', WIRE,
                      'absent/unusable hint keeps the 2 s default; '
                      'the 15 s cap lives in retryAfterMs itself')


if __name__ == '__main__':
    unittest.main()
