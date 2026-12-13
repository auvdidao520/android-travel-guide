"""Issue #481: double-tapping the same saved place's 「在地图查看」
on 「我的」 queued two independent reads. The first opened the map;
the second finished while the page was paused, was deferred (#354),
and reopened the same map right after the user pressed back.

One in-flight open request for the same place must execute once:
the tap is gated per place id until its outcome is delivered (or
dropped/superseded), so a duplicate tap never queues a second
delivery. A different place is a different request.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
PROFILE = (ROOT / 'app/src/main/java/com/example/travelguide'
           '/DeviceProfileActivity.java').read_text(encoding='utf-8')
GATE = (ROOT / 'app/src/main/java/com/example/travelguide'
        '/ProfileLaunchGate.java').read_text(encoding='utf-8')


class ProfileSavedMapDoubleTap(unittest.TestCase):
    def test_gate_is_keyed_by_place(self):
        self.assertIn('long beginLaunch(String', GATE)
        self.assertIn('void finish(String', GATE)

    def test_open_saved_on_map_gates_same_place_until_delivery(self):
        body = re.search(r'private void openSavedOnMap\(String id\) \{.*?\n    \}\n',
                         PROFILE, re.S).group(0)
        # The duplicate tap is refused before queueing a second read.
        self.assertIn('savedMapGate.beginLaunch(id, pendingLaunches)', body)
        self.assertLess(body.index('savedMapGate.beginLaunch(id, pendingLaunches)'),
                        body.index('if (claim == 0) return;'))
        self.assertLess(body.index('if (claim == 0) return;'), body.index('links.execute'))
        # The gate is held through deferral and released on delivery
        # or drop, so returning from the map cannot reopen it and a
        # later genuine tap still works.
        self.assertIn('savedMapGate.finish(id)', body)
        # Since #627 the deferral is the one pending-launch slot
        # shared with the notebook entry; the per-place gate is
        # its release, so a superseded map outcome frees the place
        # without launching.
        self.assertIn('pendingLaunches.deferLaunch(', body)


if __name__ == '__main__':
    unittest.main()
