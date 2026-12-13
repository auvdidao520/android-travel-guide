package com.example.travelguide.places;

import java.time.LocalDate;

/**
 * Issue #814: the weekly opening-hours table is the durable fact; a
 * today-only value is a dated observation and must say which day it
 * was queried, so a saved place never passes yesterday's hours off
 * as today's.
 */
final class OpeningHoursHostTest {
    private static int assertions;

    public static void main(String[] args) {
        LocalDate friday = LocalDate.of(2026, 12, 11);
        String week = "周一至周五 08:30-17:30；周六 09:00-13:00";
        check(week.equals(OpeningHours.resolve("08:30-17:30", week, friday)),
            "weekly table wins over the search day's hours");
        check(week.equals(OpeningHours.resolve("", "  " + week + "  ", friday)),
            "weekly table alone is kept, trimmed");
        String dated = OpeningHours.resolve("08:30-17:30", "", friday);
        check(dated.contains("2026-12-11") && dated.contains("08:30-17:30"),
            "today-only hours carry the query date, got " + dated);
        check(OpeningHours.resolve("", "", friday).isEmpty(),
            "no hours stays empty");
        check(OpeningHours.resolve(null, null, friday).isEmpty(),
            "null hours stays empty");
        System.out.println("OpeningHoursHostTest: " + assertions + " assertions passed");
    }

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }
}
