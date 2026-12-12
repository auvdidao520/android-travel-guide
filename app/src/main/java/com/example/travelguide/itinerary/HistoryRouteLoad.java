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
