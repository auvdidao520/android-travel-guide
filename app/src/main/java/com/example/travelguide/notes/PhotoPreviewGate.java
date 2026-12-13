package com.example.travelguide.notes;

/**
 * Owns the single full-photo preview a note may have loading or
 * showing. Pure Java so the de-duplication rules can be host-tested
 * without Android.
 *
 * <p>Loading the full image is asynchronous; without this gate a
 * second tap on the same thumbnail during the load queued another
 * load and each result opened its own dialog, so closing once still
 * left an identical preview (issue #344). The gate is taken at tap
 * time and released when the dialog is dismissed or the load fails,
 * after which the same photo can be opened again.
 */
final class PhotoPreviewGate {
    private String current;

    /** Take the preview for {@code photoId}; false if one is active. */
    boolean tryBegin(String photoId) {
        if (photoId == null || photoId.trim().isEmpty() || current != null) return false;
        current = photoId;
        return true;
    }

    /**
     * The photo whose preview is loading or showing, or null. Saved
     * across recreation (#704) as an id only -- never the bitmap --
     * so the recreated page reopens the same preview; a dismissed
     * or failed preview has already released the gate and is not
     * reopened.
     */
    String current() { return current; }

    /**
     * Release the preview for {@code photoId} (dismissed or failed).
     * A stale finish for another photo never frees the active one.
     */
    void finish(String photoId) {
        if (current != null && current.equals(photoId)) current = null;
    }
}
