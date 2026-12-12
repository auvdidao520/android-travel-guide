"""Issue #595: consent already granted and still valid, but SDK init
threw on the spot; the page offered 「启用应用内地图」 (re-opening the
terms) instead of 「重试加载地图」. Init failure must offer a plain
retry when consent stands, and the consent entry only when it does
not. The external Amap entry stays either way."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/places'
            / 'PlacesMapActivity.java').read_text(encoding='utf-8')


class PlacesMapInitFailureRetry(unittest.TestCase):
    def test_init_failure_branches_on_consent(self):
        body = re.search(r'private void initMap\(Bundle state\) \{.*?\n    }',
                         ACTIVITY, re.S).group(0)
        catch = body[body.index('catch (RuntimeException | LinkageError e)'):]
        self.assertIn('无法初始化应用内地图', catch)
        self.assertIn('if (AmapGate.hasConsent(this)) addRetryButton();',
                      catch)
        self.assertIn('else addConsentButton();', catch)

    def test_retry_reinits_without_terms_and_external_stays(self):
        self.assertIn('showRetryButton("重试加载地图", v -> retryMap())',
                      ACTIVITY)
        retry = re.search(r'private void retryMap\(\) \{.*?\n    }',
                          ACTIVITY, re.S).group(0)
        self.assertIn('initMap(null);', retry)
        self.assertNotIn('askConsent', retry)
        self.assertIn('在高德地图打开', ACTIVITY)


if __name__ == '__main__':
    unittest.main()
