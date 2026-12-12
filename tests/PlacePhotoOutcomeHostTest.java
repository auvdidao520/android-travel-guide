package com.example.travelguide.places;

/**
 * Regression for issue #243: a place-detail photo whose thumbnail URL
 * answered 404 (or a non-image type) left a blank image frame labelled
 * as the place's photo with a 高德 source line. Every failure outcome
 * must be classified unavailable so the detail can drop the frame and
 * source claim and say the photo is unavailable instead.
 */
public final class PlacePhotoOutcomeHostTest {
    private static int cases;

    public static void main(String[] args) {
        // The reported case: 404, whatever the body type.
        equal(PlacePhotoOutcome.UNAVAILABLE,
            PlacePhotoOutcome.ofResponse(404, "image/jpeg"));
        equal(PlacePhotoOutcome.UNAVAILABLE,
            PlacePhotoOutcome.ofResponse(404, "text/html"));
        equal(PlacePhotoOutcome.UNAVAILABLE,
            PlacePhotoOutcome.ofResponse(500, "image/png"));
        cases++;

        // 200 but not an image (or no type at all) is not a photo.
        equal(PlacePhotoOutcome.UNAVAILABLE,
            PlacePhotoOutcome.ofResponse(200, "text/html"));
        equal(PlacePhotoOutcome.UNAVAILABLE,
            PlacePhotoOutcome.ofResponse(200, null));
        cases++;

        // A real image response may proceed to download/decode.
        equal(PlacePhotoOutcome.LOADABLE,
            PlacePhotoOutcome.ofResponse(200, "image/jpeg"));
        equal(PlacePhotoOutcome.LOADABLE,
            PlacePhotoOutcome.ofResponse(200, "image/png; charset=binary"));
        // Issue #455: media type/subtype are case-insensitive
        // (RFC 9110 section 8.3.1); the same JPEG spelled
        // "Image/JPEG" must reach the same decode checks, while a
        // non-image type stays unavailable in any case.
        equal(PlacePhotoOutcome.LOADABLE,
            PlacePhotoOutcome.ofResponse(200, "Image/JPEG"));
        equal(PlacePhotoOutcome.LOADABLE,
            PlacePhotoOutcome.ofResponse(200, "IMAGE/PNG; charset=binary"));
        equal(PlacePhotoOutcome.UNAVAILABLE,
            PlacePhotoOutcome.ofResponse(200, "Text/HTML"));
        cases++;

        // Downloaded bytes still have to decode within the size cap:
        // oversize, empty, and undecodable payloads are unavailable,
        // a decoded bitmap is shown.
        equal(PlacePhotoOutcome.UNAVAILABLE,
            PlacePhotoOutcome.ofDecoded(2_000_001, true));
        equal(PlacePhotoOutcome.UNAVAILABLE,
            PlacePhotoOutcome.ofDecoded(0, false));
        equal(PlacePhotoOutcome.UNAVAILABLE,
            PlacePhotoOutcome.ofDecoded(1234, false));
        equal(PlacePhotoOutcome.SHOW,
            PlacePhotoOutcome.ofDecoded(1234, true));
        cases++;

        System.out.println("PlacePhotoOutcomeHostTest: " + cases + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
