package com.example.travelguide.accounts;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import com.example.travelguide.ui.TravelUi;
import com.example.travelguide.itinerary.ItineraryHistoryActivity;
import com.example.travelguide.places.PlacesActivity;

import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Owns the local sign-in and profile screens. No storage permission is required. */
public final class AccountActivity extends Activity {
    private static final String TAG = "TravelAccount";
    private static final int CHOOSE_AVATAR = 207;
    private static final String CHOOSER_ACCOUNT = "chooser_account";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private AccountStore store;
    private LinearLayout page;
    private long chooserAccount = -1;
    private boolean busy;
    private boolean showingGuest;

    @Override public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        store = new AccountStore(this);
        if (savedState != null) {
            chooserAccount = savedState.getLong(CHOOSER_ACCOUNT, -1);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(24), dp(24), dp(24), dp(32));
        scroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout root = TravelUi.column(this);
        TravelUi.inset(this, root);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(TravelUi.tabs(this, TravelUi.Tab.ME));
        setContentView(root);
        setTitle("我的账户");
        addText("我的账户", 24);
        page.addView(new ProgressBar(this), new LinearLayout.LayoutParams(dp(36), dp(36)));
        submit(() -> {}, null);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putLong(CHOOSER_ACCOUNT, chooserAccount);
        super.onSaveInstanceState(out);
    }

    @Override protected void onDestroy() {
        io.execute(store::close);
        io.shutdown();
        super.onDestroy();
    }

    private void showGuest(boolean registration) {
        showingGuest = true;
        page.removeAllViews();
        addText(registration ? "注册本机账号" : "登录本机账号", 24);
        EditText username = field("账号（字母或数字开头）",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 32);
        EditText password = field("密码",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 128);
        EditText nickname = registration
                ? field("昵称（可选）", InputType.TYPE_CLASS_TEXT, 48) : null;

        addButton(registration ? "注册并登录" : "登录", v -> {
            if (busy) return;
            String userInput = username.getText().toString();
            Editable passwordText = password.getText();
            char[] passwordInput = new char[passwordText.length()];
            passwordText.getChars(0, passwordText.length(), passwordInput, 0);
            final String nickInput = nickname == null ? null : nickname.getText().toString();
            passwordText.clear();
            submit(() -> {
                try {
                    if (registration) {
                        store.register(userInput, passwordInput, nickInput);
                    } else {
                        store.login(userInput, passwordInput);
                    }
                } finally {
                    Arrays.fill(passwordInput, '\0');
                }
            }, null);
        });
        addButton(registration ? "返回登录" : "还没有账号？注册", v -> {
            if (!busy) showGuest(!registration);
        });
    }

    private void showProfile(AccountStore.Account account, Bitmap avatar) {
        showingGuest = false;
        page.removeAllViews();
        addText("我的", 31);
        addButton("旧版账号行程", v -> startActivity(new Intent(this, ItineraryHistoryActivity.class)
            .putExtra(ItineraryHistoryActivity.LEGACY_ACCOUNT, true)));
        addButton("旧版地图标记", v -> startActivity(new Intent(this, PlacesActivity.class)
            .putExtra(PlacesActivity.EXTRA_ACCOUNT_ID, Long.toString(account.id))));
        addText("个人资料", 20);
        if (avatar != null) {
            ImageView image = new ImageView(this);
            image.setContentDescription("账号头像");
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImageBitmap(avatar);
            page.addView(image, new LinearLayout.LayoutParams(dp(104), dp(104)));
        } else {
            addText("尚未设置头像", 16);
        }
        addButton("选择头像", v -> pickAvatar(account.id));
        addText("账号：" + account.username, 16);
        EditText nickname = field("昵称", InputType.TYPE_CLASS_TEXT, 48);
        nickname.setText(account.nickname);
        addButton("保存昵称", v -> {
            String input = nickname.getText().toString();
            submit(() -> store.updateNickname(account.id, input), "昵称已保存。");
        });
        addButton("退出登录", v -> submit(() -> store.logout(account.id), "已退出登录。"));
    }

    private void pickAvatar(long accountId) {
        if (busy) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*");
        chooserAccount = accountId;
        try {
            startActivityForResult(intent, CHOOSE_AVATAR);
        } catch (ActivityNotFoundException unsupported) {
            chooserAccount = -1;
            showToast("当前设备没有可用的图片选择器。");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != CHOOSE_AVATAR) return;
        long accountId = chooserAccount;
        chooserAccount = -1;
        if (result != RESULT_OK || data == null || accountId < 0) return;
        Uri uri = data.getData();
        if (uri != null) {
            // A recreated activity is already refreshing; enqueue the result behind that refresh.
            enqueue(() -> store.updateAvatar(accountId, uri), "头像已保存。");
        }
    }

    private void submit(Work work, String successMessage) {
        if (busy) return;
        enqueue(work, successMessage);
    }

    private int pending;

    private void enqueue(Work work, String successMessage) {
        pending++;
        busy = true;
        setControlsEnabled(false);
        io.execute(() -> {
            String failure = null;
            AccountStore.Account account = null;
            Bitmap avatar = null;
            try {
                work.run();
            } catch (AccountStore.AccountException e) {
                failure = e.getMessage();
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "Account operation failed", e);
                failure = "操作失败，请重试。";
            }
            try {
                account = store.getActiveAccount();
                if (account != null) avatar = store.loadAvatar(account.id);
            } catch (IOException | AccountStore.AccountException | RuntimeException e) {
                Log.w(TAG, "Could not refresh local profile", e);
                if (failure == null) failure = "暂时无法读取个人资料，请重试。";
            }
            AccountStore.Account current = account;
            Bitmap currentAvatar = avatar;
            String error = failure;
            runOnUiThread(() -> {
                pending--;
                if (isDestroyed() || isFinishing()) {
                    if (currentAvatar != null) currentAvatar.recycle();
                    return;
                }
                if (current != null) {
                    showProfile(current, currentAvatar);
                } else if (error == null || !showingGuest) {
                    // Keep registration fields when a validation error occurs.
                    showGuest(false);
                }
                busy = pending > 0;
                setControlsEnabled(!busy);
                if (error != null) showToast(error);
                else if (successMessage != null) showToast(successMessage);
            });
        });
    }

    private void setControlsEnabled(boolean enabled) {
        for (int i = 0; i < page.getChildCount(); i++) {
            View child = page.getChildAt(i);
            if (child instanceof Button || child instanceof EditText) child.setEnabled(enabled);
        }
    }

    private EditText field(String hint, int inputType, int limit) {
        EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setHint(hint);
        edit.setInputType(inputType);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        page.addView(edit, row());
        return edit;
    }

    private void addText(String value, int size) {
        TextView text = new TextView(this);
        text.setTextSize(size);
        text.setText(value);
        page.addView(text, row());
    }

    private void addButton(String label, View.OnClickListener handler) {
        Button button = new Button(this);
        button.setText(label);
        TravelUi.soften(this, button, TravelUi.WHITE, TravelUi.BLUE, 14);
        button.setOnClickListener(handler);
        page.addView(button, row());
    }

    private LinearLayout.LayoutParams row() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(8);
        return params;
    }

    private void showToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private interface Work {
        void run() throws AccountStore.AccountException, IOException;
    }
}
