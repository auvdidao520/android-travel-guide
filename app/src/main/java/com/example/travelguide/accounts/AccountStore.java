package com.example.travelguide.accounts;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.AtomicFile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.example.travelguide.OrientedBitmap;
import com.example.travelguide.itinerary.ItineraryEntry;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Device-local accounts. Call database and image operations off the UI thread. */
public final class AccountStore extends SQLiteOpenHelper {
    private static final String DATABASE = "travel_accounts.db";
    private static final int KDF_ITERATIONS = 600_000;
    private static final int KEY_BITS = 256;
    private static final int MAX_AVATAR_PX = 512;
    private static final String[] PROFILE_COLUMNS = {"id", "username", "nickname"};
    private final Context context;
    private final SecureRandom random = new SecureRandom();

    public AccountStore(Context context) {
        this(context, DATABASE);
    }

    /** Separate database file, for instrumentation checks that must not touch real accounts. */
    public AccountStore(Context context, String databaseName) {
        super(context.getApplicationContext(), databaseName, null, 2);
        this.context = context.getApplicationContext();
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE accounts (id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + " username TEXT NOT NULL UNIQUE, nickname TEXT NOT NULL,"
                + " salt BLOB NOT NULL, password_hash BLOB NOT NULL,"
                + " iterations INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE active_session (slot INTEGER PRIMARY KEY CHECK(slot=1),"
                + " account_id INTEGER NOT NULL REFERENCES accounts(id) ON DELETE CASCADE)");
        createItineraryHistory(db);
    }

    private static void createItineraryHistory(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE itinerary_history (id INTEGER PRIMARY KEY AUTOINCREMENT,"
            + " account_id INTEGER NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,"
            + " title TEXT NOT NULL, preferences TEXT NOT NULL, snapshot TEXT NOT NULL,"
            + " is_demo INTEGER NOT NULL CHECK(is_demo IN (0,1)), created_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX itinerary_history_account ON itinerary_history(account_id, id DESC)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion == 1 && newVersion == 2) createItineraryHistory(db);
        else throw new IllegalStateException("No migration for " + oldVersion + " -> " + newVersion);
    }

    public long saveItinerary(String title, String preferences, String snapshot, boolean demo)
            throws AccountException {
        if (!ItineraryEntry.isValid(title, preferences, snapshot)) {
            throw new AccountException("行程内容不完整，暂时无法保存。");
        }
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try (Cursor c = db.rawQuery("SELECT account_id FROM active_session WHERE slot=1", null)) {
            if (!c.moveToFirst()) throw new AccountException("请先在「我的」登录，再保存行程。");
            long accountId = c.getLong(0);
            // Idempotent save: the same itinerary under the same account is
            // stored once, so repeated taps cannot pile up duplicate history.
            try (Cursor existing = db.query("itinerary_history", new String[]{"id"},
                    "account_id=? AND title=? AND preferences=? AND snapshot=? AND is_demo=?",
                    new String[]{Long.toString(accountId), title, preferences, snapshot,
                            demo ? "1" : "0"}, null, null, null)) {
                if (existing.moveToFirst()) {
                    db.setTransactionSuccessful();
                    return existing.getLong(0);
                }
            }
            ContentValues values = new ContentValues();
            values.put("account_id", accountId);
            values.put("title", title);
            values.put("preferences", preferences);
            values.put("snapshot", snapshot);
            values.put("is_demo", demo ? 1 : 0);
            values.put("created_at", System.currentTimeMillis());
            long id = db.insertOrThrow("itinerary_history", null, values);
            db.setTransactionSuccessful();
            return id;
        } finally {
            db.endTransaction();
        }
    }

    // Every legacy history read is scoped to the active account, so
    // paging can never cross into another account's rows (#351).
    private static final String LEGACY_SELECT = "SELECT id, title, preferences, snapshot, is_demo, created_at FROM itinerary_history WHERE account_id=(SELECT account_id FROM active_session WHERE slot=1)";

    /** Newest page of the active account's legacy trips. */
    public List<ItineraryEntry> listItineraries() {
        return legacyPage(LEGACY_SELECT + " ORDER BY id DESC LIMIT "
                + ItineraryEntry.HISTORY_LIMIT, null);
    }

    /**
     * The page of legacy trips older than {@code beforeId} (the oldest
     * trip already shown), newest first. Cursor (not offset) paging,
     * so the 61st trip stays reachable however many newer ones exist
     * (#351); guest history is a different database and unaffected.
     */
    public List<ItineraryEntry> listItinerariesBefore(long beforeId) {
        return legacyPage(LEGACY_SELECT + " AND id<? ORDER BY id DESC LIMIT "
                + ItineraryEntry.HISTORY_LIMIT,
                new String[]{Long.toString(beforeId)});
    }

    /**
     * Every legacy trip from {@code oldestId} (the oldest already
     * loaded) up to the newest: the interval the history page has
     * expanded to, re-read whole on refresh/recreation (#351).
     */
    public List<ItineraryEntry> listItinerariesFrom(long oldestId) {
        return legacyPage(LEGACY_SELECT + " AND id>=? ORDER BY id DESC",
                new String[]{Long.toString(oldestId)});
    }

    /** Exact legacy trip count of the active account, however many pages. */
    public int countItineraries() {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM itinerary_history"
                + " WHERE account_id=(SELECT account_id FROM active_session WHERE slot=1)",
                null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    /**
     * Legacy trips older than {@code beforeId} (the oldest already
     * shown): exactly what 「加载更早行程」 can still reach, so a newer
     * save meanwhile is never reported as an older remainder (#336).
     */
    public int countItinerariesBefore(long beforeId) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM itinerary_history"
                + " WHERE account_id=(SELECT account_id FROM active_session WHERE slot=1)"
                + " AND id<?",
                new String[]{Long.toString(beforeId)})) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    private List<ItineraryEntry> legacyPage(String sql, String[] args) {
        List<ItineraryEntry> items = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(sql, args)) {
            while (c.moveToNext())
                items.add(new ItineraryEntry(c.getLong(0), c.getString(1), c.getString(2),
                    c.getString(3), c.getInt(4) == 1, c.getLong(5)));
        }
        return items;
    }

    public Account getActiveAccount() {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT accounts.id, accounts.username, accounts.nickname FROM accounts"
                + " JOIN active_session ON active_session.account_id=accounts.id WHERE slot=1",
                null)) {
            return c.moveToFirst() ? readAccount(c) : null;
        }
    }

    public Account register(String rawUsername, char[] password, String rawNickname) throws AccountException {
        String username = normalizeUsername(rawUsername);
        validatePassword(password);
        // strip(), not trim(): an optional nickname of only
        // full-width spaces (U+3000) is invisible blank and falls
        // back to the username like ASCII spaces (#683).
        String nickname = rawNickname == null || rawNickname.strip().isEmpty()
                ? username : normalizeNickname(rawNickname);
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        byte[] hash = derive(password, salt, KDF_ITERATIONS);
        try {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                ContentValues values = new ContentValues();
                values.put("username", username);
                values.put("nickname", nickname);
                values.put("salt", salt);
                values.put("password_hash", hash);
                values.put("iterations", KDF_ITERATIONS);
                long id = db.insertWithOnConflict("accounts", null, values, SQLiteDatabase.CONFLICT_IGNORE);
                if (id == -1) {
                    throw new AccountException("该账号已存在。");
                }
                setSession(db, id);
                db.setTransactionSuccessful();
                return new Account(id, username, nickname);
            } finally {
                db.endTransaction();
            }
        } finally {
            Arrays.fill(hash, (byte) 0);
        }
    }

    public Account login(String rawUsername, char[] password) throws AccountException {
        String username = normalizeUsername(rawUsername);
        if (password == null || password.length == 0 || password.length > 128) {
            throw new AccountException("账号或密码不正确。");
        }
        Account account;
        byte[] salt;
        byte[] expected;
        int iterations;
        try (Cursor c = getReadableDatabase().query("accounts",
                new String[]{"id", "username", "nickname", "salt", "password_hash", "iterations"},
                "username=?", new String[]{username}, null, null, null)) {
            if (!c.moveToFirst()) {
                throw new AccountException("账号或密码不正确。");
            }
            account = readAccount(c);
            salt = c.getBlob(3);
            expected = c.getBlob(4);
            iterations = c.getInt(5);
        }
        byte[] actual = derive(password, salt, iterations);
        try {
            if (!MessageDigest.isEqual(expected, actual)) {
                throw new AccountException("账号或密码不正确。");
            }
        } finally {
            Arrays.fill(actual, (byte) 0);
            Arrays.fill(expected, (byte) 0);
        }
        setSession(getWritableDatabase(), account.id);
        return account;
    }

    public void logout(long expectedAccountId) throws AccountException {
        int count = getWritableDatabase().delete("active_session",
                "slot=1 AND account_id=?",
                new String[]{Long.toString(expectedAccountId)});
        // A stale page bound to an account that is no longer the
        // active session deletes nothing (#718): refuse instead of
        // reporting success while the current account stays signed
        // in. The other account's session is never touched.
        if (count != 1) {
            throw new AccountException("当前登录账号已变化，本次未退出登录。");
        }
    }

    public Account updateNickname(long expectedAccountId, String rawNickname) throws AccountException {
        String nickname = normalizeNickname(rawNickname);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues values = new ContentValues();
            values.put("nickname", nickname);
            int count = db.update("accounts", values,
                    "id=? AND id=(SELECT account_id FROM active_session WHERE slot=1)",
                    new String[]{Long.toString(expectedAccountId)});
            if (count != 1) {
                throw new AccountException("当前账号已切换，请重新打开个人资料。");
            }
            try (Cursor c = db.query("accounts", PROFILE_COLUMNS, "id=?",
                    new String[]{Long.toString(expectedAccountId)}, null, null, null)) {
                if (!c.moveToFirst()) {
                    throw new AccountException("找不到当前账号。");
                }
                Account updated = readAccount(c);
                db.setTransactionSuccessful();
                return updated;
            }
        } finally {
            db.endTransaction();
        }
    }

    public Bitmap loadAvatar(long expectedAccountId) throws IOException, AccountException {
        SQLiteDatabase db = getReadableDatabase();
        db.beginTransaction();
        try {
            requireActive(db, expectedAccountId);
            AtomicFile avatar = avatarFile(expectedAccountId);
            Bitmap result = null;
            try (InputStream stream = avatar.openRead()) {
                result = BitmapFactory.decodeStream(stream);
            } catch (java.io.FileNotFoundException noAvatar) {
                // New accounts do not have an avatar until the user picks one.
            }
            db.setTransactionSuccessful();
            return result;
        } finally {
            db.endTransaction();
        }
    }

    public void updateAvatar(long expectedAccountId, Uri image) throws AccountException, IOException {
        Bitmap bitmap = decodeAvatar(image);
        try {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                requireActive(db, expectedAccountId);
                File dir = avatarDirectory();
                if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
                    throw new IOException("Unable to create avatar directory");
                }
                // Encode first so the committed file can be
                // verified byte for byte below (#708).
                ByteArrayOutputStream encoded = new ByteArrayOutputStream();
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, encoded)) {
                    throw new IOException("Unable to encode avatar");
                }
                byte[] jpeg = encoded.toByteArray();
                AtomicFile file = avatarFile(expectedAccountId);
                FileOutputStream out = file.startWrite();
                try {
                    out.write(jpeg);
                    file.finishWrite(out);
                } catch (IOException | RuntimeException e) {
                    file.failWrite(out);
                    throw e;
                }
                // finishWrite returning is not proof the replace
                // landed: AOSP only logs a failed final rename,
                // leaving the old avatar in place (#708). Read the
                // committed file back and compare with the new
                // image itself -- an existing old avatar must not
                // count as this save succeeding. A mismatch (or no
                // file at all) keeps the old avatar and reports
                // the save as not updated so the user can retry.
                byte[] committed;
                try (InputStream stream = file.openRead()) {
                    ByteArrayOutputStream readBack = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = stream.read(buffer)) != -1) {
                        readBack.write(buffer, 0, count);
                        if (readBack.size() > jpeg.length) break;
                    }
                    committed = readBack.toByteArray();
                } catch (java.io.FileNotFoundException missing) {
                    throw new AccountException("头像未更新，请重试。");
                }
                if (!Arrays.equals(jpeg, committed)) {
                    throw new AccountException("头像未更新，请重试。");
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        } finally {
            bitmap.recycle();
        }
    }

    private Bitmap decodeAvatar(Uri uri) throws IOException, AccountException {
        if (uri == null || !"content".equals(uri.getScheme())) {
            throw new AccountException("请通过系统图片选择器选择头像。");
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream stream = openImage(uri)) {
            BitmapFactory.decodeStream(stream, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new AccountException("这不是可以读取的图片。");
        }
        int edge = Math.max(bounds.outWidth, bounds.outHeight);
        int sample = 1;
        while (edge / sample > 2 * MAX_AVATAR_PX) {
            sample *= 2;
        }
        BitmapFactory.Options decode = new BitmapFactory.Options();
        decode.inSampleSize = sample;
        Bitmap bmp;
        try (InputStream stream = openImage(uri)) {
            bmp = BitmapFactory.decodeStream(stream, null, decode);
        }
        if (bmp == null) {
            throw new AccountException("无法读取选中的图片。");
        }
        edge = Math.max(bmp.getWidth(), bmp.getHeight());
        if (edge > MAX_AVATAR_PX) {
            Bitmap resized = Bitmap.createScaledBitmap(bmp,
                    Math.max(1, (int) Math.round((double) bmp.getWidth() * MAX_AVATAR_PX / edge)),
                    Math.max(1, (int) Math.round((double) bmp.getHeight() * MAX_AVATAR_PX / edge)), true);
            if (resized != bmp) bmp.recycle();
            bmp = resized;
        }
        // BitmapFactory ignores EXIF orientation and the saved JPEG
        // carries no tag, so a sideways phone photo must be corrected
        // in the pixels before it is stored (#197), as notes import
        // already does for its photos.
        if (!"image/jpeg".equals(bounds.outMimeType)) return bmp;
        // Same close-failure guard as the notes import (#630):
        // orientation recycles bmp, so a provider stream failing
        // only on close() must not discard the corrected bitmap
        // and fall back to the recycled original. Failing to open
        // the EXIF stream still uses the decoded image as-is.
        Bitmap oriented = bmp;
        try {
            InputStream stream = openImage(uri);
            try {
                oriented = OrientedBitmap.fromJpeg(bmp, stream);
            } finally {
                try { stream.close(); }
                catch (IOException ignoredClose) { /* Corrected bitmap stands. */ }
            }
        } catch (IOException e) {
            return oriented;
        }
        return oriented;
    }

    private InputStream openImage(Uri uri) throws IOException {
        InputStream stream = context.getContentResolver().openInputStream(uri);
        if (stream == null) throw new IOException("Image provider returned no data");
        return stream;
    }

    private File avatarDirectory() { return new File(context.getFilesDir(), "account-avatars"); }

    private AtomicFile avatarFile(long accountId) {
        return new AtomicFile(new File(avatarDirectory(), accountId + ".jpg"));
    }

    private static void requireActive(SQLiteDatabase db, long accountId) throws AccountException {
        try (Cursor c = db.query("active_session", new String[]{"account_id"},
                "slot=1 AND account_id=?", new String[]{Long.toString(accountId)}, null, null, null)) {
            if (!c.moveToFirst()) {
                throw new AccountException("当前账号已切换，请重新打开个人资料。");
            }
        }
    }

    private static Account readAccount(Cursor c) {
        return new Account(c.getLong(0), c.getString(1), c.getString(2));
    }

    private static void setSession(SQLiteDatabase db, long id) {
        ContentValues values = new ContentValues();
        values.put("slot", 1);
        values.put("account_id", id);
        db.replaceOrThrow("active_session", null, values);
    }

    private static String normalizeUsername(String raw) throws AccountException {
        String username = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!username.matches("[a-z0-9][a-z0-9_.-]{2,31}")) {
            throw new AccountException("账号需要 3–32 位；以英文字母或数字开头，可用 . _ - 。");
        }
        return username;
    }

    private static String normalizeNickname(String raw) throws AccountException {
        // strip() so an all-full-width-space nickname (U+3000) is
        // rejected as blank, not saved as an invisible name (#683).
        String nickname = raw == null ? "" : raw.strip();
        if (nickname.isEmpty() || nickname.codePointCount(0, nickname.length()) > 24) {
            throw new AccountException("昵称需要 1–24 个字符。");
        }
        return nickname;
    }

    private static void validatePassword(char[] password) throws AccountException {
        if (password == null || password.length < 8 || password.length > 128) {
            throw new AccountException("密码需要 8–128 位。");
        }
    }

    private static byte[] derive(char[] password, byte[] salt, int count) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, count, KEY_BITS);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Password hashing unavailable", e);
        } finally {
            spec.clearPassword();
        }
    }

    public static final class Account {
        public final long id;
        public final String username;
        public final String nickname;

        private Account(long id, String username, String nickname) {
            this.id = id;
            this.username = username;
            this.nickname = nickname;
        }
    }

    public static final class AccountException extends Exception {
        AccountException(String message) { super(message); }
    }
}
