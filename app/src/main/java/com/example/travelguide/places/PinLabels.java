package com.example.travelguide.places;

/**
 * Chooser labels for notebook pin candidates, kept pure for host
 * tests. A unique name stays plain; a duplicate name gains its
 * address (coordinates when no address is saved) so two branches
 * never render identically (#264). The pin id is untouched, so
 * selection still saves the chosen place itself.
 */
final class PinLabels {
    private PinLabels() {}

    static String candidate(String placeName, String placeAddress,
                            double latitude, double longitude, boolean duplicateName) {
        String name = placeName == null ? null : placeName.trim();
        if (!duplicateName || name == null || name.isEmpty()) return pin(placeName);
        String detail = placeAddress == null ? "" : placeAddress.trim();
        if (detail.isEmpty()) detail = String.format(java.util.Locale.US,
            "%.5f, %.5f", latitude, longitude);
        String suffix = " · " + detail;
        if (suffix.length() > 119) {
            // The distinguishing part of a long address is its tail
            // (door number), but pin() caps from the end, so two
            // branches sharing a prefix rendered identically (#462).
            // Keep the tail plus coordinates instead of the head.
            String tail = detail.substring(detail.length() - 80);
            if (Character.isLowSurrogate(tail.charAt(0))) tail = tail.substring(1);
            detail = "…" + tail + " · " + String.format(java.util.Locale.US,
                "%.5f, %.5f", latitude, longitude);
            suffix = " · " + detail;
        }
        if (name.length() + suffix.length() > 120) {
            int keep = Math.max(1, 120 - suffix.length());
            int end = Math.min(keep, name.length());
            // Keep whole characters (#359): a cut between an emoji's
            // two UTF-16 units would leave an illegal half-character
            // mid-label once the suffix is appended, pin validation
            // would reject it, and this valid place would vanish
            // from the chooser. Drop the split character instead.
            if (end > 0 && end < name.length()
                    && Character.isHighSurrogate(name.charAt(end - 1))) end--;
            name = name.substring(0, end).trim();
        }
        return pin(name + suffix);
    }

    /** Pin labels are capped at 120 chars; a longer POI name is truncated, not dropped. */
    static String pin(String name) {
        if (name == null) return null;
        String label = name.trim();
        if (label.length() <= 120) return label;
        int end = 120;
        if (Character.isHighSurrogate(label.charAt(end - 1))) end--;
        return label.substring(0, end).trim();
    }
}
