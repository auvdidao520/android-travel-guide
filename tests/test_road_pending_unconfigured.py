"""Host regression for issue #727: with no AMap Android key in the
build, an edited leg stayed labelled 路线待查询 forever although
queryPendingRoads never sends a query without a key. The pending
label must distinguish a build that cannot query at all
(本机未配置，不能查路), a state consent can recover
(同意高德地图后可查路线), and a query that really is queued or
running (路线待查询). Source-contract check, not an Android
runtime test; the label mapping itself is host-tested in
TripMapPreviewHostTest.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
PLAN_ROW = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'PlanRow.java').read_text(encoding='utf-8')
ACTIVITY = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary/'
            'ItineraryActivity.java').read_text(encoding='utf-8')


class RoadPendingUnconfigured(unittest.TestCase):
    def test_pending_label_distinguishes_local_query_state(self):
        self.assertIn('enum RoadQuery', PLAN_ROW)
        for state in ('QUEUED', 'UNCONFIGURED', 'AWAITING_CONSENT'):
            self.assertIn(state, PLAN_ROW)
        self.assertIn('本机未配置，不能查路', PLAN_ROW)
        self.assertIn('同意高德地图后可查路线', PLAN_ROW)
        # 路线待查询 is earned only by the queued/running state.
        label = PLAN_ROW[PLAN_ROW.index('private static PlanRow roadLabel'):]
        label = label[:label.index('\n    }')]
        self.assertIn('RoadQuery.QUEUED', label)
        self.assertIn('RoadQuery.UNCONFIGURED', label)
        self.assertIn('RoadQuery.AWAITING_CONSENT', label)

    def test_session_sync_reads_key_before_consent(self):
        sync = ACTIVITY[ACTIVITY.index('private void syncRoadRows()'):]
        sync = sync[:sync.index('\n    }')]
        self.assertIn('AmapGate.hasConfiguredKey(this)', sync)
        self.assertIn('AmapGate.hasConsent(this)', sync)
        self.assertLess(sync.index('hasConfiguredKey'),
                        sync.index('hasConsent'),
                        'no key cannot be recovered by consent (#727)')
        self.assertIn('PlanRow.RoadQuery.UNCONFIGURED', sync)
        self.assertIn('PlanRow.RoadQuery.AWAITING_CONSENT', sync)
        self.assertIn('PlanRow.RoadQuery.QUEUED', sync)

    def test_snapshot_rewrites_every_live_pending_label(self):
        snapshot = PLAN_ROW[PLAN_ROW.index('private static String snapshotText'):]
        snapshot = snapshot[:snapshot.index('\n    }')]
        for suffix in ('路线待查询', '本机未配置，不能查路',
                       '同意高德地图后可查路线'):
            self.assertIn(suffix, snapshot,
                          'live pending state must not freeze into '
                          'history (#552/#727): ' + suffix)
        self.assertIn('保存时未获得用时', snapshot)


if __name__ == '__main__':
    unittest.main()
