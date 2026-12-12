package com.example.travelguide.places;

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
