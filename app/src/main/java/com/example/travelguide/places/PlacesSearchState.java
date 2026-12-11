package com.example.travelguide.places;

/**
 * Page state of {@link PlacesActivity} that must survive activity
 * recreation (rotation, process death): the city and keyword in the
 * search boxes, the selected category, and whether the saved-marks
 * screen is showing. Pure Java so the restore rules and the query
 * generation gate can be host-tested without Android.
 *
 * <p>Category is kept as its enum name; the activity maps it back to
 * {@code PoiSearch.Category} and falls back if the name is unknown.
 */
final class PlacesSearchState {
    static final String DEFAULT_CITY = "杭州";
    static final String DEFAULT_CATEGORY = "SIGHT";

    final String city;
    final String keyword;
    final String category;
    final boolean saved;

    private int generation;
    private boolean destroyed;

    private PlacesSearchState(String city, String keyword, String category, boolean saved) {
        this.city = city;
        this.keyword = keyword;
        this.category = category;
        this.saved = saved;
    }

    /**
     * First entry: default city, empty keyword, intent category if given.
     * {@code startSaved} is set by entries that promise the saved-marks
     * screen (the profile "收藏地点" entries, issue #173); category and
     * search entries pass {@code false}. On recreation the restored
     * {@code saved} flag wins over this initial value, so switching to
     * search and then rotating does not bounce back to saved marks.
     */
    static PlacesSearchState initial(String startCategory, boolean startSaved) {
        String category = startCategory == null || startCategory.trim().isEmpty()
            ? DEFAULT_CATEGORY : startCategory.trim();
        return new PlacesSearchState(DEFAULT_CITY, "", category, startSaved);
    }

    /**
     * Recreate from saved state. A saved empty string is a deliberate
     * clear and stays empty; only missing (null) fields fall back.
     */
    static PlacesSearchState restore(String city, String keyword, String category,
                                     boolean saved, PlacesSearchState fallback) {
        return new PlacesSearchState(
            city != null ? city : fallback.city,
            keyword != null ? keyword : fallback.keyword,
            category != null && !category.trim().isEmpty() ? category.trim() : fallback.category,
            saved);
    }

    /** Start a query, superseding every earlier one; returns its token. */
    int beginQuery() {
        return ++generation;
    }

    /** Whether a response carrying {@code token} may still be rendered. */
    boolean accepts(int token) {
        return !destroyed && token == generation;
    }

    /** The owning activity instance is gone; reject all late responses. */
    void invalidate() {
        destroyed = true;
    }
}
