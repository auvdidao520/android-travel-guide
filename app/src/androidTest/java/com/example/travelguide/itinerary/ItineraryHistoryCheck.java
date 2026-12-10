package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;

import com.example.travelguide.accounts.AccountStore;
import com.example.travelguide.places.LocalTravelChecks;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.List;

/**
 * History isolation check. Runs against its own throwaway database, deleted
 * before and after, so it is rerunnable on any device and never touches real
 * accounts or leaves a logged-in test account behind.
 *
 * Passing -e seed_username/-e seed_password instead explicitly registers (or
 * logs into) that account in the real database; CI uses this to establish the
 * login its UI flow needs, rather than relying on this check's side effects.
 */
public final class ItineraryHistoryCheck extends Instrumentation {
    private static final String TEST_DATABASE = "travel_accounts_history_check.db";
    private static final String GUEST_TEST_DATABASE = "device_itineraries_history_check.db";
    private Bundle arguments;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        arguments = args;
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            String seedUser = arguments == null ? null : arguments.getString("seed_username");
            if (seedUser != null) {
                seedLogin(seedUser, arguments.getString("seed_password", ""));
                report.putString("result", "PASS_SEED_LOGIN");
            } else {
                checkIsolation();
                report.putString("result", "PASS_HISTORY_ISOLATION PASS_PIN_IMPORT_AND_PHOTO_NOTE PASS_NOTE_EXCHANGE");
            }
            finish(Activity.RESULT_OK, report);
        } catch (Exception | AssertionError error) {
            report.putString("error", error.toString());
            finish(Activity.RESULT_CANCELED, report);
        }
    }

    private void seedLogin(String username, String password) throws Exception {
        char[] secret = password.toCharArray();
        try (AccountStore accounts = new AccountStore(getTargetContext())) {
            try {
                accounts.register(username, secret, "CI 预览");
            } catch (AccountStore.AccountException exists) {
                accounts.login(username, secret);
            }
        } finally {
            Arrays.fill(secret, '\0');
        }
    }

    private void checkIsolation() throws Exception {
        Context context = getTargetContext();
        context.deleteDatabase(TEST_DATABASE);
        char[] password = randomPassword();
        String suffix = Long.toString(System.nanoTime(), 36).replace("-", "a");
        String first = "demo" + suffix;
        String second = "other" + suffix;
        try {
            try (AccountStore accounts = new AccountStore(context, TEST_DATABASE)) {
                require(accounts.getActiveAccount() == null, "test database must start signed out");
                try {
                    accounts.saveItinerary("未登录", "", "not saved", true);
                    throw new AssertionError("guest must not save");
                } catch (AccountStore.AccountException expected) {
                    require(accounts.listItineraries().isEmpty(), "guest history must be empty");
                }
                accounts.register(first, password, "测试旅伴");
                accounts.saveItinerary("测试种子", "半天", "09:00 测试地点", true);
                accounts.saveItinerary("测试种子", "半天", "09:00 测试地点", true);
                require(accounts.listItineraries().size() == 1,
                    "saving the same itinerary twice must not duplicate history");
            }
            try (AccountStore accounts = new AccountStore(context, TEST_DATABASE)) {
                List<ItineraryEntry> one = accounts.listItineraries();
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
            context.deleteDatabase(GUEST_TEST_DATABASE);
            try (DeviceItineraryStore guest = new DeviceItineraryStore(context, GUEST_TEST_DATABASE)) {
                require(guest.list().isEmpty(), "guest must not see legacy profiles");
                guest.save("guest route", "half day", "09:00 test", true);
            }
            try (DeviceItineraryStore guest = new DeviceItineraryStore(context, GUEST_TEST_DATABASE)) {
                require(guest.list().size() == 1 && guest.list().get(0).title.equals("guest route"),
                    "guest history must survive reload without signing in");
            } finally {
                context.deleteDatabase(GUEST_TEST_DATABASE);
            }
            LocalTravelChecks.run(context);
        } finally {
            Arrays.fill(password, '\0');
            context.deleteDatabase(TEST_DATABASE);
        }
    }

    private static char[] randomPassword() {
        String alphabet = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKMNPQRSTUVWXYZ23456789";
        SecureRandom random = new SecureRandom();
        char[] password = new char[20];
        for (int i = 0; i < password.length; i++)
            password[i] = alphabet.charAt(random.nextInt(alphabet.length()));
        return password;
    }

    private static void require(boolean condition, String context) {
        if (!condition) throw new AssertionError(context);
    }
}
