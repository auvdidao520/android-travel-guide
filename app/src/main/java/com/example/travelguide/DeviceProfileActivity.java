package com.example.travelguide;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;

import com.example.travelguide.accounts.AccountActivity;
import com.example.travelguide.itinerary.ItineraryHistoryActivity;
import com.example.travelguide.ui.TravelUi;

public final class DeviceProfileActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        LinearLayout body = TravelUi.column(this);
        body.setPadding(dp(22), dp(18), dp(22), dp(18));
        body.addView(TravelUi.text(this, "我的", 32, TravelUi.INK, true));
        add(body, "历史行程", ItineraryHistoryActivity.class, 10);
        add(body, "旧版账号资料", AccountActivity.class, 7);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(TravelUi.tabs(this, TravelUi.Tab.ME));
        setContentView(root);
    }

    private void add(LinearLayout body, String name, Class<? extends Activity> screen, int gap) {
        Button button = new Button(this);
        button.setText(name);
        TravelUi.soften(this, button, TravelUi.WHITE, TravelUi.BLUE, 16);
        button.setOnClickListener(v -> startActivity(new Intent(this, screen)));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(gap);
        body.addView(button, p);
    }
    private int dp(int n) { return TravelUi.dp(this, n); }
}
