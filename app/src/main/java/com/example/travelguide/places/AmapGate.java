package com.example.travelguide.places;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import com.amap.api.maps.AMap;
import com.amap.api.maps.MapsInitializer;

/**
 * Single gate for every AMap entry point (home panel, places search, places map):
 * consent storage, supported-ABI check, privacy policy URL, configured-key check
 * and map SDK privacy initialization live here only, so the three entries can
 * never disagree about whether consent was given or the SDK may start.
 */
public final class AmapGate {
    public static final String PRIVACY_URL =
        "https://lbs.amap.com/api/compliance-center/protocols/privacy";
    private static final String CONSENT_STORE = "travel_amap";
    private static final String CONSENT_KEY = "sdk_consent";
    private static final String API_KEY_META = "com.amap.api.v2.apikey";

    private AmapGate() { }

    public static boolean hasConsent(Context context) {
        return context.getSharedPreferences(CONSENT_STORE, Context.MODE_PRIVATE)
            .getBoolean(CONSENT_KEY, false);
    }

    public static void grantConsent(Context context) {
        context.getSharedPreferences(CONSENT_STORE, Context.MODE_PRIVATE)
            .edit().putBoolean(CONSENT_KEY, true).apply();
    }

    public static boolean supportsMapAbi() {
        String arch = System.getProperty("os.arch", "");
        return arch.startsWith("arm") || arch.equals("aarch64");
    }

    /** The configured AMap Android SDK key from the manifest, or "" when absent. */
    public static String apiKey(Context context) {
        try {
            ApplicationInfo info = context.getPackageManager()
                .getApplicationInfo(context.getPackageName(), PackageManager.GET_META_DATA);
            Object value = info.metaData == null ? null : info.metaData.get(API_KEY_META);
            return value == null ? "" : value.toString().trim();
        } catch (PackageManager.NameNotFoundException ignored) {
            return "";
        }
    }

    public static boolean hasConfiguredKey(Context context) {
        return !apiKey(context).isEmpty();
    }

    /** Use the SDK's native dark basemap, not an overlay on top of roads or attribution. */
    public static void useNightMap(AMap map) {
        map.setMapType(AMap.MAP_TYPE_NIGHT);
    }

    /** Must run after consent and before any MapView is created. */
    public static void initMapPrivacy(Context context) {
        MapsInitializer.updatePrivacyShow(context, true, true);
        MapsInitializer.updatePrivacyAgree(context, true);
    }
}
