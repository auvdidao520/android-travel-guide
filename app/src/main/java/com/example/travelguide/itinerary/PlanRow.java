package com.example.travelguide.itinerary;

/**
 * One displayed itinerary row. The kind comes from the draft structure that
 * produced the row (a stop, a leg, or a note), never from the text: a place
 * may legally be named 「建议从南门进」 or 「提示：南门集合」 and must still
 * render as a numbered stop (#113), while real transport suggestions and
 * tips stay unnumbered detail rows.
 */
record PlanRow(Kind kind, String text) {
    enum Kind { STOP, TRANSPORT, TIP }

    static PlanRow stop(String text) { return new PlanRow(Kind.STOP, text); }
    static PlanRow transport(String text) { return new PlanRow(Kind.TRANSPORT, text); }
    static PlanRow tip(String text) { return new PlanRow(Kind.TIP, text); }

    boolean numbered() { return kind == Kind.STOP; }

    // Saved-state form: a control-char marker plus a kind code, so the kind
    // survives recreation without ever being re-derived from the text.
    String encode() {
        char code = switch (kind) {
            case STOP -> 'S';
            case TRANSPORT -> 'R';
            case TIP -> 'N';
        };
        return "\u0001" + code + text;
    }

    static PlanRow decode(String stored) {
        if (stored.length() >= 2 && stored.charAt(0) == '\u0001') {
            String text = stored.substring(2);
            return switch (stored.charAt(1)) {
                case 'S' -> stop(text);
                case 'R' -> transport(text);
                case 'N' -> tip(text);
                default -> stop(text);
            };
        }
        // Rows saved before kinds existed carry no marker; only those fall
        // back to the old prefix reading, exactly as they rendered then.
        if (stored.startsWith("建议")) return transport(stored);
        if (stored.startsWith("提示：")) return tip(stored);
        return stop(stored);
    }
}
