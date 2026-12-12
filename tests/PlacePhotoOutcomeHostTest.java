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

        // Issue #454: every compliant candidate is kept in order, so
        // a 404 on the first photo can fall through to the second.
        // The source filter is not relaxed: plain http, look-alike
        // hosts, and host-suffix tricks are dropped, duplicates
        // collapse, and the list is capped.
        java.util.List<String> kept = PlacePhotoOutcome.candidates(
            java.util.Arrays.asList(
                "https://store.is.autonavi.com/showpic/1.jpg",
                "http://store.is.autonavi.com/showpic/2.jpg",
                "https://amap.com.evil.example/3.jpg",
                "https://evilamap.com/4.jpg",
                "https://aos-comment.amap.com/5.jpg",
                "https://store.is.autonavi.com/showpic/1.jpg",
                null, "  ", "not a url"));
        equal(java.util.Arrays.asList(
                "https://store.is.autonavi.com/showpic/1.jpg",
                "https://aos-comment.amap.com/5.jpg"), kept);
        cases++;

        java.util.List<String> many = new java.util.ArrayList<>();
        for (int i = 0; i < 9; i++)
            many.add("https://aos-comment.amap.com/" + i + ".jpg");
        equal(PlacePhotoOutcome.MAX_CANDIDATES,
            PlacePhotoOutcome.candidates(many).size());
        equal(0, PlacePhotoOutcome.candidates(null).size());
        cases++;

        System.out.println("PlacePhotoOutcomeHostTest: " + cases + " cases passed");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
