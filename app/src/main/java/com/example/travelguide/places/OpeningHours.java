package com.example.travelguide.places;

import java.time.LocalDate;

/**
 * Which opening-hours text a place keeps (#814). Amap returns the
 * search day's hours and a weekly table as separate fields: the
 * weekly table is the durable fact and wins whenever present. A
 * today-only value is a dated observation, so it is stored with its
 * query date -- a saved place must never pass yesterday's hours off
 * as today's, online or off. Pure for host tests.
 */
final class OpeningHours {
    private OpeningHours() {}

    static String resolve(String today, String week, LocalDate queriedOn) {
        String weekly = week == null ? "" : week.trim();
        if (!weekly.isEmpty()) return weekly;
        String daily = today == null ? "" : today.trim();
        if (daily.isEmpty()) return "";
        return queriedOn == null ? daily : queriedOn + " 查询：" + daily;
    }
}
