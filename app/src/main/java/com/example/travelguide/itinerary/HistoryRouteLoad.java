package com.example.travelguide.itinerary;

/**
 * Opening decision for the history map (issue #353), kept pure so it
 * is host-testable. A storage read failure before the trip itself was
 * read is not a route-less record: the coordinates may be intact and
 * a retry can succeed, so it must never be reported as
 * 「没有可编辑的坐标」. Only a successfully read record without a
 * route gets that message.
 */
final class HistoryRouteLoad {
    private HistoryRouteLoad() {}

    enum Outcome { SHOW_ROUTE, NO_COORDINATES, READ_FAILED }

    /**
     * @param readFailed the initial trip read threw before any route
     *                   was in hand
     * @param hasRoute   a route with coordinates was read (later
     *                   auxiliary reads failing keep the fail-closed
     *                   map rather than hiding it)
     */
    static Outcome decide(boolean readFailed, boolean hasRoute) {
        if (hasRoute) return Outcome.SHOW_ROUTE;
        return readFailed ? Outcome.READ_FAILED : Outcome.NO_COORDINATES;
    }

    /** Whether a saved day layout exists, as far as this read knows. */
    enum Schedule { SCHEDULED, UNSCHEDULED, UNKNOWN }

    /**
     * @param hasSchedule the stored day-layout flag, or null when
     *                    reading it failed: existence itself is then
     *                    unknown (issue #426), which is neither
     *                    "scheduled" nor "unscheduled". The page
     *                    stays safely read-only, but must not claim
     *                    a saved layout exists.
     */
    static Schedule schedule(Boolean hasSchedule) {
        if (hasSchedule == null) return Schedule.UNKNOWN;
        return hasSchedule ? Schedule.SCHEDULED : Schedule.UNSCHEDULED;
    }

    /** What to do with an unsaved-edit restore pair on this read. */
    enum DraftRestore { NONE, RESTORE, ALREADY_SAVED, HOLD_UNKNOWN, COMPARE_SCHEDULED, DROP_CONFLICT }

    static DraftRestore draftRestore(Schedule schedule, String stored,
            String pendingOriginal, String pendingDraft) {
        return draftRestore(schedule, stored, pendingOriginal, pendingDraft, true);
    }

    /**
     * Judge the restore pair against this read (issue #614). An
     * unreadable day-schedule state is unknown, not a confirmed
     * conflict: when the record version is unchanged the draft is
     * held read-only for a re-read that can confirm the trip is
     * still editable, instead of being dropped with a conflict
     * notice. A saved layout freezes editing; a valid draft is
     * still available for comparison, never as the scheduled route
     * (#821). A draft that already landed stays saved. An unreadable
     * draft can only wait while the schedule is unknown.
     */
    static DraftRestore draftRestore(Schedule schedule, String stored,
            String pendingOriginal, String pendingDraft,
            boolean draftParseable) {
        if (pendingDraft == null) return DraftRestore.NONE;
        if (pendingDraft.equals(stored)
                && !pendingDraft.equals(pendingOriginal))
            return DraftRestore.ALREADY_SAVED;
        if (schedule == Schedule.SCHEDULED)
            return stored != null && draftParseable && pendingOriginal != null
                && !pendingDraft.equals(pendingOriginal)
                ? DraftRestore.COMPARE_SCHEDULED : DraftRestore.DROP_CONFLICT;
        if (stored == null || !stored.equals(pendingOriginal))
            return DraftRestore.DROP_CONFLICT;
        if (schedule == Schedule.UNKNOWN) return DraftRestore.HOLD_UNKNOWN;
        if (!draftParseable)
            return DraftRestore.DROP_CONFLICT;
        return DraftRestore.RESTORE;
    }

    /**
     * A draft still waiting for its version or schedule check (#553,
     * #614) would also be lost on exit (#801). It is not the displayed
     * route yet, so it must not enable editing, saving or visit changes.
     */
    static boolean confirmDiscard(boolean dirty, String pendingOriginal, String pendingDraft) {
        return dirty || (pendingOriginal != null && pendingDraft != null
            && !pendingDraft.equals(pendingOriginal));
    }

    /** Status line for a schedule state; null when editing is open. */
    static String scheduleMessage(Schedule schedule) {
        switch (schedule) {
            case SCHEDULED:
                return "已保存分天安排，地图行程只读；调整顺序或地点请前往「分天安排」。";
            case UNKNOWN:
                return "分天状态暂无法读取，地图行程暂只读；请返回后重试。";
            default:
                return null;
        }
    }

    /** Status line for a non-showing outcome; null when the map shows. */
    static String message(Outcome outcome) {
        switch (outcome) {
            case READ_FAILED:
                return "暂时无法读取这份行程，请返回后重试。";
            case NO_COORDINATES:
                return "没有可编辑的坐标。原始行程仍可在历史页查看。";
            default:
                return null;
        }
    }
}
