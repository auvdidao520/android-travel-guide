package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;

import com.example.travelguide.accounts.AccountStore;
import com.example.travelguide.places.LocalTravelChecks;

import java.util.Arrays;
import java.util.List;

public final class ItineraryHistoryCheck extends Instrumentation {
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        char[] password = "LocalPreview2026".toCharArray();
        String suffix = Long.toString(System.nanoTime(), 36).replace("-", "a");
        String first = "demo" + suffix;
        String second = "other" + suffix;
        try {
            try (AccountStore accounts = new AccountStore(getTargetContext())) {
                require(accounts.getActiveAccount() == null, "expected fresh isolated app");
                try {
                    accounts.saveItinerary("未登录", "", "not saved", true);
                    throw new AssertionError("guest must not save");
                } catch (AccountStore.AccountException expected) {
                    require(accounts.listItineraries().isEmpty(), "guest history must be empty");
                }
                accounts.register(first, password, "测试旅伴");
                accounts.saveItinerary("测试种子", "半天", "09:00 测试地点", true);
            }
            try (AccountStore accounts = new AccountStore(getTargetContext())) {
                List<AccountStore.SavedItinerary> one = accounts.listItineraries();
                require(one.size() == 1 && one.get(0).demo && one.get(0).snapshot.equals("09:00 测试地点"),
                    "snapshot must survive reopen");
                AccountStore.Account alternative = accounts.register(second, password, "第二个测试账号");
                require(accounts.listItineraries().isEmpty(), "B must not see A history");
                accounts.saveItinerary("B", "", "B only", true);
                require(accounts.listItineraries().size() == 1, "B can read its own history");
                accounts.logout(alternative.id);
                require(accounts.listItineraries().isEmpty(), "signed-out history must be empty");
                AccountStore.Account original = accounts.login(first, password);
                require(accounts.listItineraries().size() == 1
                    && accounts.listItineraries().get(0).title.equals("测试种子"), "A must not see B history");
                accounts.logout(original.id);
            }
            try (DeviceItineraryStore guest = new DeviceItineraryStore(getTargetContext())) {
                require(guest.list().isEmpty(), "guest must not see legacy profiles");
                guest.save("guest route", "half day", "09:00 test", true);
            }
            try (DeviceItineraryStore guest = new DeviceItineraryStore(getTargetContext())) {
                require(guest.list().size() == 1 && guest.list().get(0).title.equals("guest route"),
                    "guest history must survive reload without signing in");
            }
            LocalTravelChecks.run(getTargetContext());
            report.putString("result", "PASS_GUEST_AND_LEGACY_HISTORY PASS_PIN_IMPORT_AND_PHOTO_NOTE PASS_NOTE_EXCHANGE");
            finish(Activity.RESULT_OK, report);
        } catch (Exception | AssertionError error) {
            report.putString("error", error.toString());
            finish(Activity.RESULT_CANCELED, report);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private static void require(boolean condition, String context) {
        if (!condition) throw new AssertionError(context);
    }
}
