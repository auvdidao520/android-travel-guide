package com.example.travelguide.places;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Recent place searches kept on this device (#723). An entry is the
 * whole search that was submitted — city, category and keyword — so
 * tapping it re-runs that search instead of sending its keyword
 * under whatever city/category happen to be selected now. The same
 * keyword searched in two cities (or categories) is two entries.
 *
 * <p>Entries written before #723 hold only a keyword. They parse as
 * incomplete entries: the page may fill the keyword box from one,
 * but must not fire a search, because the original city/category
 * were never recorded.
 */
final class SearchHistory {
    static final int MAX_ENTRIES = 8;

    static final class Entry {
        final String city;
        /** PoiSearch.Category name, or "" for a legacy keyword-only entry. */
        final String category;
        final String keyword;

        Entry(String city, String category, String keyword) {
            this.city = clean(city);
            this.category = clean(category);
            this.keyword = clean(keyword);
        }

        boolean complete() {
            return !city.isEmpty() && !category.isEmpty() && !keyword.isEmpty();
        }

        /** What the entry chip shows, so same-keyword entries differ visibly. */
        String label(String categoryLabel) {
            if (!complete()) return keyword + "（仅关键词）";
            return keyword + " · " + city + " · " + categoryLabel;
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Entry)) return false;
            Entry that = (Entry) other;
            return city.equals(that.city) && category.equals(that.category)
                && keyword.equals(that.keyword);
        }

        @Override public int hashCode() {
            return Objects.hash(city, category, keyword);
        }
    }

    private SearchHistory() {}

    static List<Entry> parse(String raw) {
        List<Entry> entries = new ArrayList<>();
        if (raw == null) return entries;
        for (String line : raw.split("\n")) {
            Entry entry = parseLine(line);
            if (entry == null || entries.contains(entry)) continue;
            entries.add(entry);
            if (entries.size() >= MAX_ENTRIES) break;
        }
        return entries;
    }

    private static Entry parseLine(String line) {
        if (line == null) return null;
        String[] parts = line.split("\t", -1);
        if (parts.length == 3) {
            Entry entry = new Entry(parts[0], parts[1], parts[2]);
            if (entry.complete()) return entry;
            // A damaged triple keeps only its keyword, like a legacy
            // entry: never guess the missing city/category.
            return entry.keyword.isEmpty() ? null
                : new Entry("", "", entry.keyword);
        }
        String keyword = clean(line);
        return keyword.isEmpty() ? null : new Entry("", "", keyword);
    }

    /** Newest first; re-searching the same triple moves it to the front. */
    static List<Entry> record(List<Entry> existing, Entry entry) {
        List<Entry> next = new ArrayList<>();
        if (entry != null && !entry.keyword.isEmpty()) next.add(entry);
        if (existing != null) {
            for (Entry prior : existing) {
                if (prior == null || next.contains(prior)) continue;
                next.add(prior);
                if (next.size() >= MAX_ENTRIES) break;
            }
        }
        return next;
    }

    static String encode(List<Entry> entries) {
        List<String> lines = new ArrayList<>();
        if (entries != null) {
            for (Entry entry : entries) {
                if (entry == null || entry.keyword.isEmpty()) continue;
                lines.add(entry.complete()
                    ? entry.city + "\t" + entry.category + "\t" + entry.keyword
                    : entry.keyword);
                if (lines.size() >= MAX_ENTRIES) break;
            }
        }
        return String.join("\n", lines);
    }

    private static String clean(String value) {
        if (value == null) return "";
        // strip(), not trim(): a field of only full-width spaces
        // (U+3000) is blank too (#717), so a legacy blank entry
        // never reads back and no invisible entry is recorded.
        return value.replace('\t', ' ').replace('\n', ' ')
            .replace('\r', ' ').strip();
    }
}
