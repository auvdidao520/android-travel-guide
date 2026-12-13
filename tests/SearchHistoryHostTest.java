package com.example.travelguide.places;

import java.util.List;

/**
 * Regression for issue #723: recent searches kept only the keyword,
 * so tapping one re-ran it under the current city/category. Entries
 * now keep the whole submitted search; legacy keyword-only entries
 * stay incomplete and can never pose as a full search.
 */
public final class SearchHistoryHostTest {
    private static int cases;

    public static void main(String[] args) {
        // The submitted search round-trips whole: 苏州 / 餐饮 / 平江路.
        var suzhouFood = new SearchHistory.Entry("苏州", "FOOD", "平江路");
        var parsed = SearchHistory.parse(SearchHistory.encode(List.of(suzhouFood)));
        check(parsed.equals(List.of(suzhouFood)) && parsed.get(0).complete(),
            "issue 723: city, category and keyword survive storage");
        check(parsed.get(0).label("餐饮").equals("平江路 · 苏州 · 餐饮"),
            "issue 723: entry label names its city and category");

        // Same keyword, different city/category: two distinct entries.
        var hangzhouSight = new SearchHistory.Entry("杭州", "SIGHT", "平江路");
        var both = SearchHistory.record(List.of(suzhouFood), hangzhouSight);
        check(both.equals(List.of(hangzhouSight, suzhouFood)),
            "issue 723: same keyword in another city is its own entry");
        check(!both.get(0).label("景点").equals(both.get(1).label("餐饮")),
            "issue 723: same-keyword entries read differently");

        // Re-searching the identical triple moves it to the front once.
        var again = SearchHistory.record(both, suzhouFood);
        check(again.equals(List.of(suzhouFood, hangzhouSight)),
            "issue 723: identical search dedupes to the front");

        // Legacy keyword-only history parses incomplete, labelled as such.
        var legacy = SearchHistory.parse("平江路\n西湖");
        check(legacy.size() == 2 && !legacy.get(0).complete()
                && legacy.get(0).keyword.equals("平江路")
                && legacy.get(0).label("景点").equals("平江路（仅关键词）"),
            "issue 723: legacy entry is keyword-only, never a full search");

        // A damaged triple degrades to keyword-only instead of guessing.
        var damaged = SearchHistory.parse("\tFOOD\t平江路");
        check(damaged.size() == 1 && !damaged.get(0).complete()
                && damaged.get(0).keyword.equals("平江路"),
            "issue 723: damaged entry keeps only its keyword");

        // Tabs/newlines typed into a field cannot forge extra entries.
        var forged = new SearchHistory.Entry("苏\t州", "FOOD", "平江路\n西湖");
        var roundTrip = SearchHistory.parse(SearchHistory.encode(List.of(forged)));
        check(roundTrip.size() == 1 && roundTrip.get(0).complete()
                && roundTrip.get(0).keyword.equals("平江路 西湖"),
            "issue 723: separators in fields are flattened");

        // Cap and blank handling match the old list's bounds.
        List<SearchHistory.Entry> many = List.of();
        for (int i = 0; i < 10; i++)
            many = SearchHistory.record(many,
                new SearchHistory.Entry("杭州", "SIGHT", "词" + i));
        check(many.size() == SearchHistory.MAX_ENTRIES
                && many.get(0).keyword.equals("词9"),
            "issue 723: history keeps the newest 8");
        check(SearchHistory.parse(null).isEmpty()
                && SearchHistory.parse("\n \n").isEmpty(),
            "issue 723: empty storage is empty history");

        // Full-width blank is blank (#717): never an invisible entry.
        check(SearchHistory.parse("\u3000\n西湖").size() == 1
                && !new SearchHistory.Entry("杭州", "SIGHT", "\u3000").complete(),
            "issue 723/717: full-width blank entry never reads back");

        System.out.println("PASS_SEARCH_HISTORY " + cases + " cases");
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        cases++;
    }
}
