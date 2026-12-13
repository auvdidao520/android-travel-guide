"""Host regression for issue #707: a history route map whose SDK view
was created but never sent the loaded callback only changed its
status text after the 12s timeout -- no in-place retry -- and
returning to the page re-armed the same dead instance's timeout
instead of recreating it, so editing users had to leave and reopen.
The timeout must offer an in-place reload (tap the status), resume
after a timeout must recreate the base map, the prepared route /
mode / edits must survive (retry touches only the SDK view), and a
late callback from the replaced instance must not mark the new one
ready. Source-contract check, not a real AMap test.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
MAP = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
       'ItineraryRouteMap.java').read_text(encoding='utf-8')


def body(pattern):
    return re.search(pattern, MAP, re.S).group(0)


class HistoryMapLoadTimeoutRetry(unittest.TestCase):
    def test_timeout_offers_in_place_reload(self):
        timeout = body(r'private final Runnable timeout = \(\) -> \{.*?\n    };')
        self.assertIn('loadTimedOut = true', timeout,
                      'timeout must arm the reload state, not just text')
        self.assertIn('showLoadTimeout()', timeout)
        helper = body(r'private void showLoadTimeout\(\) \{.*?\n    }')
        self.assertIn('点击重新加载', helper,
                      'timeout text must tell the user how to retry')
        self.assertIn('state.setClickable(true)', helper)
        self.assertRegex(MAP, r'state\.setOnClickListener\(v -> \{[^}]*retryLoad\(\)',
                         'tapping the status must reload in place')

    def test_retry_recreates_only_the_sdk_view(self):
        retry = body(r'private void retryLoad\(\) \{.*?\n    }')
        self.assertIn('releaseMap()', retry,
                      'the dead instance must be released')
        self.assertIn('startMap()', retry,
                      'a fresh base map must be created in place')
        for kept in (r'\broute\s*=[^=]', r'\bmode\s*=[^=]', r'\brows\b',
                     r'\bshownSegments\s*=[^=]'):
            self.assertNotRegex(retry, kept,
                                'retry must keep route/mode/edits: ' + kept)

    def test_resume_after_timeout_recreates_instead_of_rewaiting(self):
        resume = body(r'void resume\(\) \{.*?\n    }')
        self.assertRegex(
            resume, r'(?s)loadTimedOut.*?retryLoad\(\)',
            'returning after a timeout must recreate, not re-wait '
            'on the instance that never called back')

    def test_late_callback_from_replaced_instance_is_ignored(self):
        self.assertIn('if (closed || view != mapView) return;', MAP,
                      'only the current instance may mark the map ready')


if __name__ == '__main__':
    unittest.main()
