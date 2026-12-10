package com.example.travelguide.places;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

/**
 * Single gate for every in-app AMap surface: configured key, supported ABI and
 * the user's SDK consent. All map pages must ask here so the consent store,
 * key metadata name and ABI range cannot drift between pages.
 */
public final class AMapGate {
    public static final String API_KEY_META = "com.amap.api.v2.apikey";
    private static final String CONSENT_STORE = "travel_amap";
    private static final String CONSENT_KEY = "sdk_consent";

    private AMapGate() {}

    public static boolean hasConfiguredKey(Context context) {
        try {
            ApplicationInfo info = context.getPackageManager().getApplicationInfo(
                context.getPackageName(), PackageManager.GET_META_DATA);
            String key = info.metaData == null ? null : info.metaData.getString(API_KEY_META);
            return key != null && !key.trim().isEmpty();
        } catch (PackageManager.NameNotFoundException ignored) {
            return false;
        }
    }

    public static boolean supportsMapAbi() {
        String arch = System.getProperty("os.arch", "");
        return arch.startsWith("arm") || arch.equals("aarch64");
    }

    public static boolean hasConsent(Context context) {
        return context.getSharedPreferences(CONSENT_STORE, Context.MODE_PRIVATE)
            .getBoolean(CONSENT_KEY, false);
    }

    public static void grantConsent(Context context) {
        context.getSharedPreferences(CONSENT_STORE, Context.MODE_PRIVATE)
            .edit().putBoolean(CONSENT_KEY, true).apply();
    }
}
