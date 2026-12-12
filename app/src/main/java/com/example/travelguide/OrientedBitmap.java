package com.example.travelguide;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.media.ExifInterface;

import java.io.IOException;
import java.io.InputStream;

/**
 * Applies a JPEG's EXIF orientation to its decoded pixels, shared by
 * the avatar picker and the notes photo import. BitmapFactory does
 * not do this itself, and re-encoding drops the tag, so the pixels
 * must carry the correction before saving (issue #197). The caller
 * owns {@code jpeg} and closes it; an unreadable tag leaves the
 * decoded image as-is rather than failing the import.
 */
public final class OrientedBitmap {
    private OrientedBitmap() { }

    public static Bitmap fromJpeg(Bitmap source, InputStream jpeg) {
        int orientation;
        try {
            orientation = new ExifInterface(jpeg).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException | RuntimeException e) {
            return source; // The decoded image is usable even without EXIF.
        }
        ImageOrientation.Transform transform =
                ImageOrientation.forExifOrientation(orientation);
        if (transform.isIdentity()) return source;
        Matrix matrix = new Matrix();
        matrix.setRotate(transform.degrees());
        if (transform.flipHorizontal()) matrix.postScale(-1, 1);
        Bitmap corrected = Bitmap.createBitmap(source, 0, 0,
                source.getWidth(), source.getHeight(), matrix, true);
        if (corrected != source) source.recycle();
        return corrected;
    }
}
