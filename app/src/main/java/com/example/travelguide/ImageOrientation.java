package com.example.travelguide;

/**
 * How EXIF orientation must be applied to decoded pixels. Pure Java so
 * the mapping can be host-tested without Android; {@link OrientedBitmap}
 * applies it to a Bitmap.
 *
 * <p>BitmapFactory decodes raw pixels and ignores the EXIF orientation
 * tag, so a sideways phone JPEG (Orientation=6) stays sideways once
 * re-encoded without the tag (issue #197). The correction is a
 * clockwise rotation plus an optional horizontal flip applied after
 * it, which covers all eight EXIF orientations, mirrored ones
 * included. A missing or unknown tag is identity: no extra rotation.
 */
public final class ImageOrientation {
    private ImageOrientation() { }

    /** Clockwise degrees, then an optional horizontal flip. */
    public record Transform(int degrees, boolean flipHorizontal) {
        public boolean isIdentity() {
            return degrees == 0 && !flipHorizontal;
        }

        /** Whether applying this transform swaps width and height. */
        public boolean swapsDimensions() {
            return degrees == 90 || degrees == -90;
        }
    }

    // Values mirror android.media.ExifInterface ORIENTATION_* constants.
    public static Transform forExifOrientation(int orientation) {
        return switch (orientation) {
            case 2 -> new Transform(0, true);    // ORIENTATION_FLIP_HORIZONTAL
            case 3 -> new Transform(180, false); // ORIENTATION_ROTATE_180
            case 4 -> new Transform(180, true);  // ORIENTATION_FLIP_VERTICAL
            case 5 -> new Transform(90, true);   // ORIENTATION_TRANSPOSE
            case 6 -> new Transform(90, false);  // ORIENTATION_ROTATE_90
            case 7 -> new Transform(-90, true);  // ORIENTATION_TRANSVERSE
            case 8 -> new Transform(-90, false); // ORIENTATION_ROTATE_270
            default -> new Transform(0, false);  // NORMAL, UNDEFINED, unknown
        };
    }
}
