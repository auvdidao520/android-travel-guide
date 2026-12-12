package com.example.travelguide.places;

/**
 * Page state of {@link PlacesActivity} that must survive activity
 * recreation (rotation, process death): the city and keyword in the
 * search boxes, the selected category, and whether the saved-marks
 * screen is showing. Pure Java so the restore rules and the query
 * generation gate can be host-tested without Android.
 *
 * <p>The box text is a draft, kept apart from the committed query: the
 * city/keyword/category of the last search the user actually submitted.
 * Recreation restores the draft into the boxes but may only re-run the
 * committed query; rotating must not turn unconfirmed edits into a
 * submission (issue #166).
 *
 * <p>Category is kept as its enum name; the activity maps it back to
 * {@code PoiSearch.Category} and falls back if the name is unknown.
 */
final class PlacesSearchState {
    static final String DEFAULT_CITY = "杭州";
    static final String DEFAULT_CATEGORY = "SIGHT";

    /** Draft: what the search boxes show, confirmed or not. */
    final String city;
    final String keyword;
    final String category;
    final boolean saved;

    /** Last submitted query; the only one recreation may re-run. */
    String committedCity;
    String committedKeyword;
    String committedCategory;

    private int generation;
    private boolean destroyed;
    private boolean loading;
    /** The last settled query failed; distinct from a successful empty result (#487). */
    private boolean failed;

    private PlacesSearchState(String city, String keyword, String category,
                              String committedCity, String committedKeyword,
                              String committedCategory, boolean saved) {
        this.city = city;
        this.keyword = keyword;
        this.category = category;
        this.committedCity = committedCity;
        this.committedKeyword = committedKeyword;
        this.committedCategory = committedCategory;
        this.saved = saved;
    }

    /**
     * First entry: default city, empty keyword, intent category if given.
     * {@code startSaved} is set by entries that promise the saved-marks
     * screen (the profile entries, issue #173); category and search
     * entries pass {@code false}. On recreation the restored
     * {@code saved} flag wins over this initial value, so switching to
     * search and then rotating does not bounce back to saved marks.
     * The automatic first search commits these values, so edits made
     * before any manual search stay a draft across rotation (#166).
     */
    static PlacesSearchState initial(String startCategory, boolean startSaved) {
        String category = startCategory == null || startCategory.trim().isEmpty()
            ? DEFAULT_CATEGORY : startCategory.trim();
        return new PlacesSearchState(DEFAULT_CITY, "", category,
            DEFAULT_CITY, "", category, startSaved);
    }

    static PlacesSearchState initial(String startCategory) {
        return initial(startCategory, false);
    }

    /**
     * Recreate from saved state. A saved empty string is a deliberate
     * clear and stays empty; only missing (null) fields fall back.
     * Missing committed fields (a bundle saved before they existed) fall
     * back to the fallback committed query, never to the draft: unknown
     * box text must not be promoted to a submission.
     */
    static PlacesSearchState restore(String city, String keyword, String category,
                                     String committedCity, String committedKeyword,
                                     String committedCategory, boolean saved,
                                     PlacesSearchState fallback) {
        return new PlacesSearchState(
            city != null ? city : fallback.city,
            keyword != null ? keyword : fallback.keyword,
            category != null && !category.trim().isEmpty() ? category.trim() : fallback.category,
            committedCity != null ? committedCity : fallback.committedCity,
            committedKeyword != null ? committedKeyword : fallback.committedKeyword,
            committedCategory != null && !committedCategory.trim().isEmpty()
                ? committedCategory.trim() : fallback.committedCategory,
            saved);
    }

    /** The user submitted a search; it becomes the query recreation re-runs. */
    void commit(String city, String keyword, String category) {
        committedCity = city == null ? "" : city;
        committedKeyword = keyword == null ? "" : keyword;
        committedCategory = category == null || category.trim().isEmpty()
            ? DEFAULT_CATEGORY : category.trim();
    }

    /** Start a query, superseding every earlier one; returns its token. */
    int beginQuery() {
        loading = true;
        failed = false;
        return ++generation;
    }

    /**
     * The query carrying {@code token} settled. {@code success} is
     * true only when results (possibly zero) actually rendered; a
     * search/saved-load failure, or a terminal state reached without
     * a response (no key/consent/city), settles as a failure so it
     * is never presented as a successful empty result (#487). A
     * superseded query settling does not settle the current one.
     */
    void finishQuery(int token, boolean success) {
        if (token != generation) return;
        loading = false;
        failed = !success;
    }

    /** Whether the last settled query failed (retry, do not plan from it). */
    boolean queryFailed() {
        return failed;
    }

    /**
     * Whether 从当前列表选地点排行程 may open. While a query is loading
     * the displayed list has already been cleared, so opening the
     * planner would claim there are no places to pick even though
     * results are on their way (issue #246), and after an explicit
     * failure the cleared list must not be passed off as a
     * successful empty result either (issue #487); only a settled
     * successful empty result may say there are no places to pick.
     */
    boolean plannerEntryEnabled() {
        return !loading && !failed;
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
