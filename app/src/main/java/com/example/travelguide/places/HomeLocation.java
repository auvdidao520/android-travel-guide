package com.example.travelguide.places;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/** One foreground location fix on demand. No background service or saved location. */
final class HomeLocation {
    private static final long TIMEOUT_MS = 12_000;
    private static final long GPS_HEAD_START_MS = 5_000;

    interface Callback {
        void found(Location location, boolean precise);
        void unavailable(String message);
    }

    private final Context context;
    private final LocationManager manager;
    private final Handler main = new Handler(Looper.getMainLooper());
    private LocationListener listener;
    private Runnable timeout;
    private Runnable addFallback;

    HomeLocation(Context context) {
        this.context = context.getApplicationContext();
        manager = this.context.getSystemService(LocationManager.class);
    }

    boolean allowed() {
        return precise() || context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
            == PackageManager.PERMISSION_GRANTED;
    }

    private boolean precise() {
        return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            == PackageManager.PERMISSION_GRANTED;
    }

    void request(Callback callback) {
        cancel();
        if (!allowed()) {
            callback.unavailable("未授予定位权限。");
            return;
        }
        long requestedAt = SystemClock.elapsedRealtimeNanos();
        LocationListener next = new LocationListener() {
            @Override public void onLocationChanged(Location location) {
                if (listener != this) return;
                if (!allowed()) { // Permission revoked mid-request: fail fast, not at timeout.
                    cancel();
                    callback.unavailable("定位权限已撤销。");
                    return;
                }
                if (!usable(location, requestedAt)) return;
                boolean exact = precise() && location.hasAccuracy() && location.getAccuracy() <= 100;
                cancel();
                callback.found(location, exact);
            }
            // These methods were abstract through Android 10 (API 29).
            @Override public void onProviderEnabled(String provider) {}
            @Override public void onProviderDisabled(String provider) {}
            @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
        };
        listener = next;
        // Subscribe GPS whenever it is enabled, even with only
        // approximate permission (#724): Android fuzzifies the
        // delivered fix for coarse-only apps, so skipping GPS left
        // "定位不可用" when it was the only enabled source. The
        // result is still labelled approximate unless fine
        // permission is held (see `exact` above).
        boolean gps = subscribe(LocationManager.GPS_PROVIDER, next);
        addFallback = () -> {
            if (listener != next) return;
            boolean network = subscribe(LocationManager.NETWORK_PROVIDER, next);
            boolean fused = subscribe("fused", next);
            if (!gps && !network && !fused) {
                cancel();
                callback.unavailable("定位不可用，请检查系统定位或定位权限。");
            }
        };
        timeout = () -> {
            cancel();
            callback.unavailable("暂时取不到位置，请稍后再试。");
        };
        main.postDelayed(timeout, TIMEOUT_MS);
        // When allowed, give GPS a chance before accepting an alternate provider.
        if (gps) main.postDelayed(addFallback, GPS_HEAD_START_MS);
        else addFallback.run();
    }

    private boolean subscribe(String provider, LocationListener target) {
        try {
            if (manager == null || !manager.isProviderEnabled(provider)) return false;
            manager.requestLocationUpdates(provider, 0, 0, target, main.getLooper());
            return true;
        } catch (IllegalArgumentException | SecurityException unavailable) {
            return false;
        }
    }

    private static boolean usable(Location location, long requestedAt) {
        if (location == null || location.getElapsedRealtimeNanos() < requestedAt) return false;
        double lat = location.getLatitude(), lon = location.getLongitude();
        return Double.isFinite(lat) && Double.isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180;
    }

    void cancel() {
        if (timeout != null) main.removeCallbacks(timeout);
        if (addFallback != null) main.removeCallbacks(addFallback);
        timeout = addFallback = null;
        LocationListener old = listener;
        listener = null;
        if (old != null && manager != null) {
            try { manager.removeUpdates(old); }
            catch (SecurityException ignored) { /* Permission can be revoked while locating. */ }
        }
    }
}
