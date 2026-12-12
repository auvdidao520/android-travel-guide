package com.example.travelguide;

/**
 * Regression for issue #197: a phone JPEG whose pixels lie sideways and
 * rely on EXIF Orientation=6 displayed sideways as an avatar, because
 * BitmapFactory does not apply EXIF and the avatar path re-encoded the
 * raw pixels without the tag. The correction decision is shared with
 * the notes photo import, which already oriented JPEGs on its own.
 *
 * EXIF orientation values: 1 normal, 2 flip horizontal, 3 rotate 180,
 * 4 flip vertical, 5 transpose, 6 rotate 90 CW, 7 transverse,
 * 8 rotate 270 CW. Anything else (including a missing tag, read as
 * the normal default) must not rotate the image.
 */
public final class ImageOrientationHostTest {
    private static int cases;

    public static void main(String[] args) {
        // No tag / normal / unknown: pixels are already as displayed.
        check(0, 0, false, false);
        check(1, 0, false, false);
        check(9, 0, false, false);
        check(-1, 0, false, false);

        // The reported case: Orientation=6 corrects exactly once,
        // a quarter turn that swaps width and height.
        check(6, 90, false, true);
        check(8, -90, false, true);
        check(3, 180, false, false);

        // Mirrored orientations keep their flip.
        check(2, 0, true, false);
        check(4, 180, true, false);
        check(5, 90, true, true);
        check(7, -90, true, true);

        System.out.println("ImageOrientationHostTest: " + cases + " cases passed");
    }

    private static void check(int orientation, int degrees, boolean flip, boolean swaps) {
        ImageOrientation.Transform t = ImageOrientation.forExifOrientation(orientation);
        if (t.degrees() != degrees || t.flipHorizontal() != flip
                || t.swapsDimensions() != swaps || t.isIdentity() != (degrees == 0 && !flip)) {
            throw new AssertionError("orientation " + orientation + " -> " + t
                    + ", expected degrees=" + degrees + " flip=" + flip + " swaps=" + swaps);
        }
        cases++;
    }
}
