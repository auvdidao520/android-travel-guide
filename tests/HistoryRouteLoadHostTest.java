package com.example.travelguide.itinerary;

/**
 * Regression for issue #353: a transient storage read failure while
 * opening the history map was reported as 「没有可编辑的坐标」 even
 * though the trip's coordinates were intact, and the original-plan
 * entry stayed disabled with no hint to retry. Read failure, a
 * route-less legacy record, and a readable route are three distinct
 * outcomes.
 */
public final class HistoryRouteLoadHostTest {
    private static int cases;

    public static void main(String[] args) {
        check("route shows", HistoryRouteLoad.Outcome.SHOW_ROUTE,
            HistoryRouteLoad.decide(false, true));
        // Auxiliary reads failing after the route itself was read keep
        // the (fail-closed) map instead of hiding it.
        check("route survives later read failure",
            HistoryRouteLoad.Outcome.SHOW_ROUTE,
            HistoryRouteLoad.decide(true, true));
        check("route-less record has no coordinates",
            HistoryRouteLoad.Outcome.NO_COORDINATES,
            HistoryRouteLoad.decide(false, false));
        check("read failure is not missing coordinates",
            HistoryRouteLoad.Outcome.READ_FAILED,
            HistoryRouteLoad.decide(true, false));

        String failed = HistoryRouteLoad.message(
            HistoryRouteLoad.Outcome.READ_FAILED);
        if (!failed.contains("暂时无法读取") || !failed.contains("重试")
                || failed.contains("没有可编辑的坐标"))
            throw new AssertionError("read-failed message: " + failed);
        cases++;
        check("no-coordinates message unchanged",
            "没有可编辑的坐标。原始行程仍可在历史页查看。",
            HistoryRouteLoad.message(HistoryRouteLoad.Outcome.NO_COORDINATES));
        check("show has no message", null,
            HistoryRouteLoad.message(HistoryRouteLoad.Outcome.SHOW_ROUTE));

        // Issue #426: only the day-schedule flag read failed. That
        // is neither "scheduled" nor "unscheduled": the page stays
        // safely read-only but must say the schedule state could
        // not be read and can be retried, never claim a saved day
        // layout exists.
        check("scheduled state", HistoryRouteLoad.Schedule.SCHEDULED,
            HistoryRouteLoad.schedule(Boolean.TRUE));
        check("unscheduled state", HistoryRouteLoad.Schedule.UNSCHEDULED,
            HistoryRouteLoad.schedule(Boolean.FALSE));
        check("unknown state", HistoryRouteLoad.Schedule.UNKNOWN,
            HistoryRouteLoad.schedule(null));
        String unknownScheduleMsg = HistoryRouteLoad.scheduleMessage(
            HistoryRouteLoad.Schedule.UNKNOWN);
        if (!unknownScheduleMsg.contains("分天状态暂无法读取") || !unknownScheduleMsg.contains("重试")
                || unknownScheduleMsg.contains("已保存分天"))
            throw new AssertionError("unknown schedule message: " + unknownScheduleMsg);
        cases++;
        check("scheduled message unchanged",
            "已保存分天安排，地图行程只读；调整顺序或地点请前往「分天安排」。",
            HistoryRouteLoad.scheduleMessage(HistoryRouteLoad.Schedule.SCHEDULED));
        check("unscheduled has no schedule message", null,
            HistoryRouteLoad.scheduleMessage(HistoryRouteLoad.Schedule.UNSCHEDULED));

        // Issue #426: only the day-schedule flag read failed. That
        // is neither "scheduled" nor "unscheduled": the page stays
        // safely read-only but must say the schedule state could
        // not be read and can be retried, never claim a saved day
        // layout exists.
        check("scheduled state", HistoryRouteLoad.Schedule.SCHEDULED,
            HistoryRouteLoad.schedule(Boolean.TRUE));
        check("unscheduled state", HistoryRouteLoad.Schedule.UNSCHEDULED,
            HistoryRouteLoad.schedule(Boolean.FALSE));
        check("unknown state", HistoryRouteLoad.Schedule.UNKNOWN,
            HistoryRouteLoad.schedule(null));
        String unknownScheduleMsg = HistoryRouteLoad.scheduleMessage(
            HistoryRouteLoad.Schedule.UNKNOWN);
        if (!unknownScheduleMsg.contains("分天状态暂无法读取") || !unknownScheduleMsg.contains("重试")
                || unknownScheduleMsg.contains("已保存分天"))
            throw new AssertionError("unknown schedule message: " + unknownScheduleMsg);
        cases++;
        check("scheduled message unchanged",
            "已保存分天安排，地图行程只读；调整顺序或地点请前往「分天安排」。",
            HistoryRouteLoad.scheduleMessage(HistoryRouteLoad.Schedule.SCHEDULED));
        check("unscheduled has no schedule message", null,
            HistoryRouteLoad.scheduleMessage(HistoryRouteLoad.Schedule.UNSCHEDULED));

        System.out.println("HistoryRouteLoadHostTest: " + cases + " cases passed");
    }

    private static void check(String name, Object expected, Object actual) {
        cases++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(name + ": expected <" + expected
                + "> but was <" + actual + ">");
    }
}
