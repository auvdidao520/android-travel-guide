package com.example.travelguide.itinerary;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** One ordered partition of existing, immutable route stop IDs. No per-day arrival estimates. */
final class ItineraryDays {
    /** Picker result and day title share this label; the year always
     *  shows so same month/day in different years never look alike (#265). */
    static String dateLabel(LocalDate date) {
        return date.getYear() + "年" + date.getMonthValue() + "月"
            + date.getDayOfMonth() + "日";
    }

    /** Public date range: form, model, exchange file and the date
     *  picker all share these bounds (#446). */
    static final int MIN_YEAR = 1900;
    static final int MAX_YEAR = 2200;

    /** DatePicker min/max millis for the model range, computed in
     *  the picker's own zone so 1900-01-01 and 2200-12-31 are
     *  pickable everywhere -- the system default cap is 2100, which
     *  hid 2101-2200 although those dates save and round-trip. */
    static long pickerMinMillis(ZoneId zone) {
        return LocalDate.of(MIN_YEAR, 1, 1).atStartOfDay(zone)
            .toInstant().toEpochMilli();
    }

    static long pickerMaxMillis(ZoneId zone) {
        return LocalDate.of(MAX_YEAR, 12, 31).atStartOfDay(zone)
            .toInstant().toEpochMilli();
    }

    static final int MAX_DAYS = 7;
    static final int MAX_NAME = 40;
    private static final int MAX_BYTES = 8192;
    final List<Day> days;

    static final class Day {
        final String name;
        final LocalDate date;
        final List<String> stopIds;
        // Draft-only identity in the exact saved layout that was opened.
        // New days and plain (stored/exported) layouts carry no identity.
        final int originalIndex;

        Day(String name, LocalDate date, List<String> stopIds) {
            this(name, date, stopIds, -1);
        }

        private Day(String name, LocalDate date, List<String> stopIds, int originalIndex) {
            // strip(), not trim(): full-width spaces (U+3000 from a
            // Chinese IME) are blank too. trim() misses them, so an
            // invisible name saved as a real layout and locked the
            // route read-only (issue #656), mirroring NoteRules.
            String trimmed = name == null ? "" : name.strip();
            if (trimmed.isEmpty() || trimmed.length() > MAX_NAME || !validName(trimmed)
                    || (date != null && (date.getYear() < MIN_YEAR || date.getYear() > MAX_YEAR)))
                throw new IllegalArgumentException("Invalid day metadata");
            this.name = trimmed;
            this.date = date;
            this.stopIds = Collections.unmodifiableList(new ArrayList<>(stopIds));
            this.originalIndex = originalIndex;
        }
    }

    /**
     * Unconfirmed edit-day dialog input (#357): which day (or -1 for
     * a new one), the name as typed so far, and the picked date.
     * Kept apart from the applied draft so recreation can reopen the
     * same form without applying or saving anything; only the
     * dialog's confirm turns it into a {@link Day}. A blank name is
     * a legitimate in-progress state, validated on confirm as before.
     */
    static final class DayEditDraft {
        final int index;
        final String name;
        final LocalDate date;

        DayEditDraft(int index, String name, LocalDate date) {
            if (index < -1 || name == null || name.length() > MAX_NAME
                    || (date != null && (date.getYear() < MIN_YEAR || date.getYear() > MAX_YEAR)))
                throw new IllegalArgumentException("Invalid day edit draft");
            this.index = index;
            this.name = name;
            this.date = date;
        }

        /** index;epochDay-or-empty;nameLength;name -- length-prefixed
         *  so any typed name round-trips verbatim. */
        String encode() {
            return index + ";" + (date == null ? "" : date.toEpochDay())
                + ";" + name.length() + ";" + name;
        }

        /** Null for absent/corrupt saved state: reopen nothing. */
        static DayEditDraft decode(String encoded) {
            if (encoded == null) return null;
            try {
                int first = encoded.indexOf(';');
                int second = first < 0 ? -1 : encoded.indexOf(';', first + 1);
                int third = second < 0 ? -1 : encoded.indexOf(';', second + 1);
                if (third < 0) return null;
                int index = Integer.parseInt(encoded.substring(0, first));
                String epoch = encoded.substring(first + 1, second);
                int length = Integer.parseInt(encoded.substring(second + 1, third));
                String name = encoded.substring(third + 1);
                if (name.length() != length) return null;
                LocalDate date = epoch.isEmpty() ? null
                    : LocalDate.ofEpochDay(Long.parseLong(epoch));
                return new DayEditDraft(index, name, date);
            } catch (RuntimeException corrupt) {
                return null;
            }
        }
    }

    private ItineraryDays(List<Day> days, ItineraryRoute route) {
        if (days.isEmpty() || days.size() > MAX_DAYS) throw new IllegalArgumentException("Day count");
        List<String> expected = new ArrayList<>();
        for (ItineraryRoute.Stop stop : route.stops()) expected.add(stop.id);
        Set<String> all = new HashSet<>();
        LocalDate last = null;
        for (Day day : days) {
            if (day.date != null) {
                if (last != null && !day.date.isAfter(last)) throw new IllegalArgumentException("Date order");
                last = day.date;
            }
            int lastIndex = -1;
            for (String id : day.stopIds) {
                int index = expected.indexOf(id);
                if (index <= lastIndex || !all.add(id)) throw new IllegalArgumentException("Invalid stop partition");
                lastIndex = index;
            }
        }
        if (all.size() != expected.size()) throw new IllegalArgumentException("Missing stop");
        this.days = Collections.unmodifiableList(new ArrayList<>(days));
    }

    static ItineraryDays initial(ItineraryRoute route) {
        List<String> ids = new ArrayList<>();
        for (ItineraryRoute.Stop stop : route.stops()) ids.add(stop.id);
        return new ItineraryDays(Collections.singletonList(new Day("第 1 天", null, ids)), route);
    }

    ItineraryDays beginEdit(ItineraryRoute route) {
        int[] origins = new int[days.size()];
        for (int i = 0; i < origins.length; i++) origins[i] = i;
        return withEditOrigins(route, origins, days.size());
    }

    // Only Android's transient draft state carries this small array, and
    // only when its original route and layout tokens both still match.
    int[] editOrigins() {
        return days.stream().mapToInt(day -> day.originalIndex).toArray();
    }

    ItineraryDays withEditOrigins(ItineraryRoute route, int[] origins, int originalSize) {
        boolean valid = origins != null && origins.length == days.size();
        int previous = -1;
        boolean appended = false;
        if (valid) for (int origin : origins) {
            if (origin == -1) {
                appended = true;
                continue;
            }
            if (appended || origin <= previous || origin >= originalSize) {
                valid = false;
                break;
            }
            previous = origin;
        }
        List<Day> next = new ArrayList<>();
        for (int i = 0; i < days.size(); i++) {
            Day day = days.get(i);
            next.add(new Day(day.name, day.date, day.stopIds, valid ? origins[i] : -1));
        }
        return new ItineraryDays(next, route);
    }

    // Restore is not a series of manual moves/removals. A visited stop
    // can only stay in its own day if this is the first non-empty day of
    // the original schedule; never claim the identity of a merged day.
    ItineraryDays originalSingleDraft(ItineraryRoute route) {
        for (int i = 0; i < days.size(); i++) {
            if (!days.get(i).stopIds.isEmpty())
                return initial(route).withEditOrigins(route, new int[]{i}, days.size());
        }
        return initial(route);
    }

    /**
     * A date the picker may suggest for day {@code index} (size means a
     * day being appended) that this layout can actually save: strictly
     * after the previous dated day and strictly before the next dated
     * day (#334). Use the picker's fallback only when there are no
     * dated neighbours. The edited day's own date may have just been
     * cleared in the form, so it never counts as a neighbour (#847).
     * A real gap or year-range conflict still returns null.
     */
    LocalDate suggestedDate(int index, LocalDate fallback) {
        LocalDate previous = null, next = null;
        for (int i = 0; i < days.size(); i++) {
            LocalDate date = days.get(i).date;
            if (date == null || i == index) continue;
            if (i < index) previous = date;
            else if (next == null) next = date;
        }
        LocalDate candidate = previous != null ? previous.plusDays(1)
            : next != null ? next.minusDays(1) : fallback;
        if (candidate == null) return null;
        if (next != null && !candidate.isBefore(next)) return null;
        if (candidate.getYear() < MIN_YEAR || candidate.getYear() > MAX_YEAR) return null;
        return candidate;
    }

    /**
     * Default name for a new day (#721): the smallest 第 N 天 no
     * existing day already uses. Count+1 collided after an empty
     * middle day was removed (第 1/3 天 plus a new 第 3 天), leaving
     * two different days under one switcher label. A handwritten
     * 第 N 天 is avoided the same way and never renamed.
     */
    String defaultName() {
        Set<String> used = new HashSet<>();
        for (Day day : days) used.add(day.name);
        for (int number = 1; ; number++) {
            String candidate = "第 " + number + " 天";
            if (!used.contains(candidate)) return candidate;
        }
    }

    ItineraryDays add(String name, LocalDate date, ItineraryRoute route) {
        List<Day> next = new ArrayList<>(days);
        next.add(new Day(name, date, Collections.emptyList()));
        return new ItineraryDays(next, route);
    }

    ItineraryDays rename(int index, String name, LocalDate date, ItineraryRoute route) {
        List<Day> next = new ArrayList<>(days);
        next.set(index, new Day(name, date, days.get(index).stopIds, days.get(index).originalIndex));
        return new ItineraryDays(next, route);
    }

    ItineraryDays removeEmpty(int index, ItineraryRoute route) {
        if (days.size() <= 1 || !days.get(index).stopIds.isEmpty())
            throw new IllegalArgumentException("Only remove an empty extra day");
        List<Day> next = new ArrayList<>(days);
        next.remove(index);
        return new ItineraryDays(next, route);
    }

    /**
     * Every stop in schedule order: day 1's stops in their order, then
     * day 2's, and so on. This — not the original route order — decides
     * which unvisited stop is next once a layout is saved (#164).
     */
    List<ItineraryRoute.Stop> orderedStops(ItineraryRoute route) {
        List<ItineraryRoute.Stop> ordered = new ArrayList<>();
        for (Day day : days) {
            for (String id : day.stopIds) {
                for (ItineraryRoute.Stop stop : route.stops()) {
                    if (stop.id.equals(id)) ordered.add(stop);
                }
            }
        }
        return Collections.unmodifiableList(ordered);
    }

    /**
     * Row order for the history timeline (#423): with a saved layout
     * the rows group same-day stops together (day 1's stops, then
     * day 2's), so a same-day leg arrow under a stop points at the
     * row below it instead of sitting beside a next-day stop in the
     * original route order. Without a layout the route order stands.
     * The route itself and visit progress are untouched.
     */
    static List<ItineraryRoute.Stop> timelineOrder(
            ItineraryRoute route, ItineraryDays days) {
        return days == null ? route.stops() : days.orderedStops(route);
    }

    /**
     * Whether the timeline connector may join two displayed
     * neighbours (#423): only same-day stops get the straight
     * vertical line; a day boundary breaks it. No layout keeps the
     * plain route connector.
     */
    static boolean connectorAfter(ItineraryDays days, String fromId, String toId) {
        if (days == null) return true;
        int from = days.dayOf(fromId);
        return from >= 0 && from == days.dayOf(toId);
    }

    /**
     * Display label per stop id for map pins and timeline nodes
     * (#356). With a saved multi-day layout the label is
     * day-within-day ("1-2" = day 1, second stop) in the layout's
     * order, never the original route position: numbering by route
     * order sent the reader to a next-day stop before finishing
     * today. No layout or a single day keeps plain sequence numbers.
     * A layout that exists but could not be read claims no number
     * ("?") instead of falling back to route order.
     */
    static java.util.Map<String, String> stopLabels(
            ItineraryRoute route, ItineraryDays days, boolean layoutUnknown) {
        java.util.Map<String, String> labels = new java.util.LinkedHashMap<>();
        if (layoutUnknown) {
            for (ItineraryRoute.Stop stop : route.stops()) labels.put(stop.id, "?");
        } else if (days == null || days.days.size() <= 1) {
            int number = 0;
            for (ItineraryRoute.Stop stop : route.stops())
                labels.put(stop.id, Integer.toString(++number));
        } else {
            for (int day = 0; day < days.days.size(); day++) {
                List<String> ids = days.days.get(day).stopIds;
                for (int within = 0; within < ids.size(); within++)
                    labels.put(ids.get(within), (day + 1) + "-" + (within + 1));
            }
        }
        return java.util.Collections.unmodifiableMap(labels);
    }

    int dayOf(String id) {
        for (int i = 0; i < days.size(); i++) if (days.get(i).stopIds.contains(id)) return i;
        return -1;
    }

    ItineraryDays move(String stop, int target, ItineraryRoute route) {
        int current = dayOf(stop);
        if (current < 0 || target < 0 || target >= days.size()) throw new IllegalArgumentException("No such stop/day");
        if (current == target) return this;
        List<Day> next = new ArrayList<>(days);
        Day source = days.get(current), destination = days.get(target);
        List<String> remaining = new ArrayList<>(source.stopIds), added = new ArrayList<>();
        remaining.remove(stop);
        for (ItineraryRoute.Stop point : route.stops()) {
            if (point.id.equals(stop) || destination.stopIds.contains(point.id)) added.add(point.id);
        }
        next.set(current, new Day(source.name, source.date, remaining, source.originalIndex));
        next.set(target, new Day(destination.name, destination.date, added, destination.originalIndex));
        return new ItineraryDays(next, route);
    }

    /** A removed day cannot be inferred from the final list's positions (#860). */
    boolean keepsEditedVisited(ItineraryDays original, Set<String> visited) {
        for (String id : visited) {
            int before = original.dayOf(id), after = dayOf(id);
            if (before >= 0 && (after < 0 || days.get(after).originalIndex != before)) return false;
        }
        return keepsVisited(original, visited);
    }

    boolean keepsVisited(ItineraryDays original, Set<String> visited) {
        return keepsVisited(original, visited, true);
    }

    /**
     * Restoring the single day is one jump with no draft step that
     * first empties an earlier day, so it may not borrow the
     * emptied-in-this-draft explanation below (#712): only a day
     * that was already empty may disappear before a visited stop
     * (#165), even when the visited day carries the single day's
     * name.
     */
    boolean keepsVisitedOnRestore(ItineraryDays original, Set<String> visited) {
        return keepsVisited(original, visited, false);
    }

    private boolean keepsVisited(ItineraryDays original, Set<String> visited,
                                 boolean allowEmptiedShift) {
        for (String id : visited) {
            int before = original.dayOf(id), after = dayOf(id);
            if (before < 0) continue;
            if (after < 0) return false;
            Day was = original.days.get(before), now = days.get(after);
            if (!java.util.Objects.equals(was.date, now.date)) return false;
            if (after == before) continue;
            // Removing a day before the visited one shifts its index without
            // moving the stop. Only days holding no visited stop can disappear
            // (empty, or emptied of unvisited stops), so the shift must be
            // explained by such days. A preserved date pins the visited
            // day's identity by itself: removing a blank day before it,
            // renaming it and appending a new blank day restores the day
            // count without moving the stop or changing its date (#365),
            // and a genuine move into an earlier dated day already fails
            // the date check above at the step it is attempted. Without a
            // date the name is the only identity pin. A day emptied
            // of its unvisited stops earlier in the same draft and
            // then removed (#712) explains the shift too, but only
            // while that pin holds uniquely: the visited day keeps
            // its name, no earlier day shared that name, and a day
            // is actually gone (renaming it, or appending a day that
            // restores the count, could equally describe the visited
            // stop landing in a renamed earlier day). Without that
            // pin only truly empty days may explain the shift: a
            // non-empty earlier day vanishing otherwise means the
            // visited stop was merged into another day (e.g.
            // restoring the single day), not merely re-indexed.
            // Anything else is the stop landing in a different day.
            int removable = 0, empty = 0;
            boolean nameSharedEarlier = false;
            for (int i = 0; i < before; i++) {
                if (original.days.get(i).stopIds.stream().noneMatch(visited::contains)) removable++;
                if (original.days.get(i).stopIds.isEmpty()) empty++;
                if (original.days.get(i).name.equals(was.name)) nameSharedEarlier = true;
            }
            boolean emptiedShiftPinned = allowEmptiedShift
                && now.name.equals(was.name) && !nameSharedEarlier
                && days.size() < original.days.size();
            if (after > before || before - after > removable
                    || (was.date == null && before - after > empty
                        && !emptiedShiftPinned)
                    || (was.date == null && days.size() >= original.days.size()
                        && !now.name.equals(was.name))) return false;
        }
        return true;
    }

    /**
     * What the store holds for this layout, and the version token a
     * later save is checked against: the layout JSON, except the
     * untouched single day, which has no row at all (null). One
     * definition for the write path and for advancing the page's
     * token after a commit whose read-back failed (#196).
     */
    String storedJson(ItineraryRoute route) {
        String payload = json();
        return payload.equals(initial(route).json()) ? null : payload;
    }

    String json() {
        JSONArray value = new JSONArray();
        try {
            for (Day day : days) {
                value.put(new JSONObject().put("name", day.name)
                    .put("date", day.date == null ? JSONObject.NULL : day.date.toString())
                    .put("stops", new JSONArray(day.stopIds)));
            }
            return value.toString();
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static ItineraryDays parse(String json, ItineraryRoute route) {
        if (json == null || route == null || json.length() > MAX_BYTES) return null;
        try {
            JSONArray parsed = new JSONArray(json);
            List<Day> days = new ArrayList<>();
            for (int i = 0; i < parsed.length(); i++) {
                JSONObject item = parsed.getJSONObject(i);
                if (item.length() != 3 || !(item.get("name") instanceof String)) return null;
                Object day = item.get("date");
                if (day != JSONObject.NULL && !(day instanceof String)) return null;
                JSONArray stops = item.getJSONArray("stops");
                List<String> ids = new ArrayList<>();
                for (int j = 0; j < stops.length(); j++) {
                    Object id = stops.get(j);
                    if (!(id instanceof String)) return null;
                    ids.add((String) id);
                }
                days.add(new Day(item.getString("name"), day == JSONObject.NULL ? null : LocalDate.parse((String) day), ids));
            }
            return new ItineraryDays(days, route);
        } catch (JSONException invalid) {
            return null;
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private static boolean validName(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isISOControl(c) || Character.isLowSurrogate(c)) return false;
            if (Character.isHighSurrogate(c) && (++i == text.length() || !Character.isLowSurrogate(text.charAt(i))))
                return false;
        }
        return true;
    }
}
