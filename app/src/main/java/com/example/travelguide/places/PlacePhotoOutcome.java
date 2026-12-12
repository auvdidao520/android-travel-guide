package com.example.travelguide.places;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Whether a place-detail photo may be shown. Pure Java so the failure
 * classification can be host-tested without Android or the network.
 *
 * <p>Every non-photo outcome — a 404 or other non-200 response, a
 * non-image content type, an oversize download, or bytes that do not
 * decode — is {@link #UNAVAILABLE}: the detail must drop the blank
 * image frame and its 高德 source claim and say the photo is
 * unavailable, instead of leaving an empty frame still described as
 * the place's photo (issue #243). Only a decoded bitmap is
 * {@link #SHOW}.
 */
enum PlacePhotoOutcome {
    /** Response is an image; download and decode may proceed. */
    LOADABLE,
    /** Bytes decoded into a bitmap within the size cap; show it. */
    SHOW,
    /** No usable photo; remove the frame/source and say so. */
    UNAVAILABLE;

    static final int MAX_BYTES = 2_000_000;
    /** Fallback candidates tried per detail (#454), first included. */
    static final int MAX_CANDIDATES = 5;

    /**
     * The compliant photo candidates among {@code urls}, in order:
     * HTTPS on an Amap/Autonavi host only -- the same source rule the
     * search applied to the single photo before #454, now keeping
     * every candidate so a dead first photo can fall through to the
     * next. Duplicates collapse; the list is capped so a detail
     * never downloads unbounded fallbacks.
     */
    static List<String> candidates(Collection<String> urls) {
        LinkedHashSet<String> kept = new LinkedHashSet<>();
        if (urls != null) {
            for (String url : urls) {
                if (kept.size() >= MAX_CANDIDATES) break;
                String candidate = url == null ? "" : url.trim();
                if (candidate.isEmpty()) continue;
                URI uri;
                try { uri = new URI(candidate); }
                catch (Exception invalid) { continue; }
                String host = uri.getHost() == null ? ""
                    : uri.getHost().toLowerCase(Locale.ROOT);
                if ("https".equalsIgnoreCase(uri.getScheme())
                        && (host.equals("amap.com") || host.endsWith(".amap.com")
                            || host.equals("autonavi.com")
                            || host.endsWith(".autonavi.com")))
                    kept.add(candidate);
            }
        }
        return new ArrayList<>(kept);
    }

    static PlacePhotoOutcome ofResponse(int statusCode, String contentType) {
        // Media type/subtype are case-insensitive (RFC 9110
        // section 8.3.1, #455): "Image/JPEG" is the same image
        // response as "image/jpeg" and must reach the same size
        // and decode checks below; non-images stay unavailable.
        if (statusCode != 200 || contentType == null
                || !contentType.regionMatches(true, 0, "image/", 0, 6)) {
            return UNAVAILABLE;
        }
        return LOADABLE;
    }

    static PlacePhotoOutcome ofDecoded(int byteCount, boolean decoded) {
        if (!decoded || byteCount <= 0 || byteCount > MAX_BYTES) return UNAVAILABLE;
        return SHOW;
    }
}
