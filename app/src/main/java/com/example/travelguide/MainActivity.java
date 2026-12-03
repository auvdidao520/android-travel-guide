package com.example.travelguide;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.example.travelguide.accounts.AccountActivity;
import com.example.travelguide.accounts.AccountStore;
import com.example.travelguide.places.PlacesActivity;
import com.example.travelguide.itinerary.ItineraryActivity;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private final ExecutorService accountLookup = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView page = new ScrollView(this);
        page.setBackgroundColor(0xfff4f6f7);
        page.setFillViewport(true);
        page.setClipToPadding(false);
        if (Build.VERSION.SDK_INT >= 30) {
            page.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(32), dp(24), dp(24));
        page.addView(content);

        content.addView(text(R.string.app_name, 32, 0xff172b25, true));
        content.addView(text(R.string.home_subtitle, 16, 0xff425450, false));
        LinearLayout places = addSection(content, R.string.home_map_title, R.string.home_map_description);
        places.setFocusable(true);
        places.setOnClickListener(view -> openPlaces(places));
        LinearLayout itinerary = addSection(content, R.string.home_trips_title, R.string.home_trips_description);
        itinerary.setFocusable(true);
        itinerary.setOnClickListener(view -> startActivity(new Intent(this, ItineraryActivity.class)));
        LinearLayout account = addSection(content, R.string.home_account_title, R.string.home_account_description);
        account.setFocusable(true);
        account.setOnClickListener(view -> startActivity(new Intent(this, AccountActivity.class)));
        setContentView(page);
    }

    private void openPlaces(View entry) {
        entry.setEnabled(false);
        accountLookup.execute(() -> {
            try (AccountStore accounts = new AccountStore(this)) {
                AccountStore.Account active = accounts.getActiveAccount();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    entry.setEnabled(true);
                    if (active == null) {
                        Toast.makeText(this, R.string.places_require_account, Toast.LENGTH_SHORT).show();
                        startActivity(new Intent(this, AccountActivity.class));
                        return;
                    }
                    startActivity(new Intent(this, PlacesActivity.class)
                        .putExtra(PlacesActivity.EXTRA_ACCOUNT_ID, Long.toString(active.id)));
                });
            } catch (RuntimeException error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    entry.setEnabled(true);
                    Toast.makeText(this, R.string.places_account_error, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    @Override
    protected void onDestroy() {
        accountLookup.shutdownNow();
        super.onDestroy();
    }

    private LinearLayout addSection(LinearLayout content, int title, int description) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(dp(16), dp(14), dp(16), dp(14));

        GradientDrawable surface = new GradientDrawable();
        surface.setColor(Color.WHITE);
        surface.setCornerRadius(dp(16));
        section.setBackground(surface);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(16);
        content.addView(section, params);
        section.addView(text(title, 18, 0xff172b25, true));
        section.addView(text(description, 15, 0xff425450, false));
        return section;
    }

    private TextView text(int string, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(string);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) {
            view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        return view;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
