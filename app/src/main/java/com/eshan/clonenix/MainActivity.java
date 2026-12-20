package com.eshan.clonenix;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Clonenix — old-style app cloner.
 * Pick an app, get a side-by-side copy with its own data/login.
 * Original code. Clone signing uses apksig (Apache-2.0, AOSP).
 */
public class MainActivity extends Activity {

    private static final String SWITCH_URL =
            "https://raw.githubusercontent.com/Eshanxx2/Clonenix/main/switch.json";
    private static final String VERSION = "1.2.0";
    private static final int REQ_PICK_APK = 42;
    private static final int REQ_PICK_ICON = 43;
    private static final int REQ_UNLOCK = 44;
    private static final int REQ_BACKUP = 45;
    private static final int REQ_RESTORE = 46;
    private static final int REQ_EXPORT = 47;

    // Theme (v1.2.0): dark/light + accent colour, chosen in Settings.
    private int BG = Color.parseColor("#0C0F13");
    private int CARD = Color.parseColor("#171C22");
    private int INK = Color.parseColor("#F4F7F5");
    private int MUTED = Color.parseColor("#9AA7A0");
    private int ACCENT = Color.parseColor("#A3E635");
    private int TEAL = Color.parseColor("#2DD4BF");
    private static final int DANGER = Color.parseColor("#E5484D");
    private static final String[] ACCENT_DARK = {
            "#A3E635", "#2DD4BF", "#60A5FA", "#C084FC", "#FB923C", "#F472B6"};
    private static final String[] ACCENT_LIGHT = {
            "#65A30D", "#0D9488", "#2563EB", "#9333EA", "#EA580C", "#DB2777"};
    private static final String[] ACCENT_NAMES_BN = {
            "সবুজ", "টিল", "নীল", "বেগুনি", "কমলা", "গোলাপি"};
    private static final String[] ACCENT_NAMES_EN = {
            "Green", "Teal", "Blue", "Purple", "Orange", "Pink"};

    /** Bangla/English UI language (v1.2.0 toggle in header + Settings). */
    private boolean english() {
        return prefs().getBoolean("lang_en", false);
    }
    private String L(String bn, String en) {
        return english() ? en : bn;
    }

    private void applyTheme() {
        boolean dark = prefs().getBoolean("theme_dark", true);
        int accent = prefs().getInt("theme_accent", 1);
        if (accent < 0 || accent >= ACCENT_DARK.length) accent = 0;
        if (dark) {
            // Teal-Violet Dark (chosen theme): deep charcoal base.
            BG = Color.parseColor("#141414");
            CARD = Color.parseColor("#1E1E1E");
            INK = Color.parseColor("#F5F5F5");
            MUTED = Color.parseColor("#A3A3A3");
            ACCENT = Color.parseColor(ACCENT_DARK[accent]);
            TEAL = Color.parseColor("#2DD4BF");
        } else {
            BG = Color.parseColor("#F5F3FF");
            CARD = Color.parseColor("#FFFFFF");
            INK = Color.parseColor("#1E1B33");
            MUTED = Color.parseColor("#6B6890");
            ACCENT = Color.parseColor(ACCENT_LIGHT[accent]);
            TEAL = Color.parseColor("#0D9488");
        }
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout root;
    private ListView listView;
    private TextView statusView;
    private AppAdapter adapter;
    private final List<AppItem> allApps = new ArrayList<>();
    private volatile boolean cloning = false;
    private volatile boolean cancelClone = false;
    private ProgressDialog progressDialog;
    private String pendingClonePkg;
    private String pendingCloneLabel;
    private String pendingOrigPkg;
    private String pendingCustomName;
    private boolean showingClones = false;
    private int sortMode = 0; // 0 name, 1 size desc, 2 size asc, 3 clones first
    private Button clonesBtn;
    private Button sortBtn;
    private Button batchBtn;
    private TextView navApps;
    private TextView navClones;
    private Button favBtn;
    private EditText searchBox;
    // v1.2.0 feature state
    private boolean showingFavs = false;
    private boolean batchMode = false;
    private final Set<String> batchSelected = new HashSet<>();
    private final List<AppItem> batchQueue = new ArrayList<>();
    private byte[] pendingIconPng;
    private boolean pendingNameApplied;
    private int pendingIconStatus;
    private Runnable afterInstall;
    private Bitmap dialogIconBitmap;
    private ImageView dialogIconPreview;
    private EditText dialogNameBox;
    private String pendingUnlockPkg;
    private final List<RestoreItem> restoreQueue = new ArrayList<>();
    private File pendingExportFile;
    private boolean decoyUnlocked = false;
    private boolean pendingAutoShortcut;
    private boolean pendingHidden;
    private String pendingLaunchClass = "";
    private long pendingOrigVersion;

    private static final class RestoreItem {
        String pkg, label, origPkg, customName;
        List<File> files;
    }

    private static final class AppItem {
        String label, pkg;
        long size;
        int splits;
        Drawable icon;
        boolean isClone;
        long versionCode;
        long storageTotal = -1; // app+data+cache when permission allows
        long storageData = -1;
        boolean updateAvailable;
        String origPkg = "";
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            if (decoyEnabled() && !decoyUnlocked) {
                showCalculator();
            } else {
                buildUi();
                checkRemoteSwitch();
                handleOpenIntent(getIntent());
            }
        } catch (Throwable t) {
            Toast.makeText(this, "Clonenix খুলতে সমস্যা হয়েছে / Couldn't open Clonenix", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Reflect installs/uninstalls done outside the app.
        if (!allApps.isEmpty() && !cloning
                && (!decoyEnabled() || decoyUnlocked)
                && !prefs().getBoolean("remote_disabled", false)) {
            loadApps();
        }
        CloneWidgetProvider.updateAll(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (!decoyEnabled() || decoyUnlocked) {
            handleOpenIntent(intent);
        }
    }

    /** Widget / shortcut entry: open a clone (respecting its lock). */
    private void handleOpenIntent(Intent intent) {
        if (intent == null) return;
        String pkg = intent.getStringExtra("open_pkg");
        if (pkg == null || pkg.isEmpty()) return;
        intent.removeExtra("open_pkg");
        AppItem found = null;
        for (AppItem it : allApps) {
            if (it.pkg.equals(pkg)) { found = it; break; }
        }
        if (found != null) {
            openClone(found);
        } else if (isLocked(pkg)) {
            AppItem tmp = new AppItem();
            tmp.pkg = pkg;
            tmp.label = pkg;
            tmp.isClone = true;
            openClone(tmp);
        } else {
            openApp(pkg);
        }
    }

    @Override
    protected void onDestroy() {
        if (InstallReceiver.listener != null) InstallReceiver.listener = null;
        super.onDestroy();
    }

    // ------------------------------------------------------------ UI

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView text(String s, int sizeSp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private GradientDrawable glassCard() {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                prefs().getBoolean("theme_dark", true)
                        ? new int[]{Color.parseColor("#232323"),
                                Color.parseColor("#1A1A1A")}
                        : new int[]{Color.parseColor("#FFFFFF"),
                                Color.parseColor("#F3EFFF")});
        g.setCornerRadius(dp(20));
        g.setStroke(dp(1), prefs().getBoolean("theme_dark", true)
                ? Color.parseColor("#2A3F3D")
                : Color.parseColor("#CCFBF1"));
        return g;
    }

    private GradientDrawable gradientBg() {
        if (!prefs().getBoolean("theme_dark", true)) {
            GradientDrawable g = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{Color.parseColor("#F5F3FF"),
                            Color.parseColor("#FDF2F8")});
            return g;
        }
        return new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#141414"),
                        Color.parseColor("#101010"),
                        Color.parseColor("#17141F")});
    }

    private GradientDrawable gradientAccent() {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                // Teal-to-violet gradient accent.
                new int[]{Color.parseColor("#14B8A6"),
                        Color.parseColor("#8B5CF6")});
        g.setCornerRadius(dp(18));
        return g;
    }

    private TextView navItem(String label, boolean selected) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(4), dp(10), dp(4), dp(10));
        t.setTextColor(selected ? Color.WHITE : MUTED);
        t.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        if (selected) t.setBackground(gradientAccent());
        return t;
    }

    private void buildUi() {
        applyTheme();
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(gradientBg());
        root.setPadding(dp(18), dp(20), dp(18), dp(10));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("👥 Clonenix", 30, INK, true);
        titleCol.addView(title);
        TextView sub = text(L("যেকোনো app-এর দ্বিতীয় copy — আলাদা account, আলাদা data",
                "A second copy of any app — separate account, separate data"),
                13, MUTED, false);
        titleCol.addView(sub);
        header.addView(titleCol, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button langBtn = smallBtn(english() ? "🌐 বাংলা" : "🌐 English");
        langBtn.setOnClickListener(v -> {
            prefs().edit().putBoolean("lang_en", !english()).apply();
            buildUi();
            loadApps();
        });
        header.addView(langBtn);
        root.addView(header);

        EditText search = new EditText(this);
        searchBox = search;
        search.setHint(L("🔍  App খুঁজো…", "🔍  Search apps…"));
        search.setHintTextColor(MUTED);
        search.setTextColor(INK);
        search.setTextSize(16);
        search.setSingleLine(true);
        search.setBackground(glassCard());
        search.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.setMargins(0, dp(16), 0, 0);
        root.addView(search, searchLp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(12), 0, 0);
        Button apkBtn = smallBtn(L("📦 APK clone", "📦 APK clone"));
        apkBtn.setOnClickListener(v -> pickApkFile());
        batchBtn = smallBtn(L("☑️ একসাথে", "☑️ Batch"));
        batchBtn.setOnClickListener(v -> onBatchButton());
        favBtn = smallBtn(L("⭐ Favorite", "⭐ Favourites"));
        favBtn.setOnClickListener(v -> {
            showingFavs = !showingFavs;
            refreshList();
        });
        sortBtn = smallBtn(L("⇅ নাম", "⇅ Name"));
        sortBtn.setOnClickListener(v -> {
            sortMode = (sortMode + 1) % 4;
            refreshList();
        });
        Button[] chips = {apkBtn, batchBtn, favBtn, sortBtn};
        for (int i = 0; i < chips.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.setMargins(dp(8), 0, 0, 0);
            btnRow.addView(chips[i], lp);
        }
        root.addView(btnRow);

        statusView = text(L("App list লোড হচ্ছে…", "Loading app list…"),
                13, MUTED, false);
        statusView.setPadding(dp(2), dp(12), dp(2), dp(6));
        root.addView(statusView);

        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(dp(10));
        adapter = new AppAdapter();
        listView.setAdapter(adapter);
        root.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom navigation: Apps / My Clones / History / Settings
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackground(glassCard());
        nav.setPadding(dp(6), dp(6), dp(6), dp(6));
        LinearLayout.LayoutParams navLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        navLp.setMargins(0, dp(10), 0, 0);
        navApps = navItem(L("📱\nApps", "📱\nApps"), !showingClones);
        navApps.setOnClickListener(v -> {
            showingClones = false;
            buildUi();
            refreshList();
        });
        navClones = navItem(L("👥\nআমার Clone", "👥\nMy Clones"), showingClones);
        navClones.setOnClickListener(v -> {
            showingClones = true;
            buildUi();
            refreshList();
        });
        TextView navHistory = navItem(L("🕘\nHistory", "🕘\nHistory"), false);
        navHistory.setOnClickListener(v -> showHistory());
        TextView navSettings = navItem(L("⚙️\nSettings", "⚙️\nSettings"), false);
        navSettings.setOnClickListener(v -> showSettings());
        TextView[] navItems = {navApps, navClones, navHistory, navSettings};
        for (TextView item : navItems) {
            nav.addView(item, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(nav, navLp);

        TextView foot = text("Clonenix v" + VERSION + " • "
                + L("Clone-এ Play Store update আসবে না",
                        "Clones don't get Play Store updates"),
                11, MUTED, false);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, dp(8), 0, dp(2));
        root.addView(foot);

        setContentView(root);

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                adapter.filter(s.toString());
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        listView.setOnItemClickListener((parent, view, pos, id) -> {
            try {
                AppItem item = adapter.getItem(pos);
                if (item == null) return;
                if (batchMode) {
                    if (item.isClone) {
                        Toast.makeText(this, L("Clone আবার clone করা যাবে না",
                                "A clone can't be cloned again"),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (batchSelected.contains(item.pkg)) {
                        batchSelected.remove(item.pkg);
                    } else {
                        batchSelected.add(item.pkg);
                    }
                    refreshList();
                } else if (item.isClone) {
                    showCloneActions(item);
                } else {
                    showCloneDialog(item);
                }
            } catch (Throwable ignored) {}
        });
        listView.setOnItemLongClickListener((parent, view, pos, id) -> {
            try {
                AppItem item = adapter.getItem(pos);
                if (item != null) showAppActions(item);
            } catch (Throwable ignored) {}
            return true;
        });
        refreshList();
    }

    private Button smallBtn(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(12);
        b.setTextColor(INK);
        b.setAllCaps(false);
        b.setBackground(glassCard());
        b.setPadding(dp(6), dp(10), dp(6), dp(10));
        return b;
    }

    private Set<String> favPkgs() {
        return new HashSet<>(prefs().getStringSet("fav_pkgs", new HashSet<>()));
    }

    private boolean isFav(String pkg) {
        return favPkgs().contains(pkg);
    }

    private void toggleFav(AppItem item) {
        Set<String> favs = favPkgs();
        if (favs.contains(item.pkg)) favs.remove(item.pkg);
        else favs.add(item.pkg);
        prefs().edit().putStringSet("fav_pkgs", favs).apply();
        refreshList();
    }

    private void refreshList() {
        if (adapter == null) return;
        adapter.filter(searchBox == null ? "" : searchBox.getText().toString());
        int cloneCount = 0;
        long cloneStorage = 0;
        int updates = 0;
        for (AppItem it : allApps) {
            if (it.isClone) {
                cloneCount++;
                cloneStorage += it.storageTotal > 0 ? it.storageTotal : it.size;
                if (it.updateAvailable) updates++;
            }
        }
        if (navClones != null) {
            navClones.setText(L("👥\nআমার Clone", "👥\nMy Clones")
                    + (cloneCount > 0 ? " (" + cloneCount + ")" : "")
                    + (updates > 0 ? " ⬆️" + updates : ""));
        }
        if (sortBtn != null) {
            sortBtn.setText(sortMode == 0 ? L("⇅ নাম", "⇅ Name")
                    : sortMode == 1 ? L("⇅ বড় আগে", "⇅ Largest")
                    : sortMode == 2 ? L("⇅ ছোট আগে", "⇅ Smallest")
                    : L("⇅ Clone আগে", "⇅ Clones"));
        }
        if (batchBtn != null) {
            batchBtn.setText(batchMode
                    ? (batchSelected.isEmpty()
                            ? L("☑️ বেছে নাও…", "☑️ Pick…")
                            : L("▶️ Clone (", "▶️ Clone (")
                                    + batchSelected.size() + ")")
                    : L("☑️ একসাথে", "☑️ Batch"));
            batchBtn.setTextColor(batchMode ? ACCENT : INK);
        }
        if (favBtn != null) {
            favBtn.setTextColor(showingFavs ? ACCENT : INK);
        }
        if (statusView != null && !allApps.isEmpty()) {
            long free = freeBytes(getCacheDir());
            if (batchMode) {
                statusView.setText(L(
                        "যে app-গুলো clone করবে বেছে নাও (" + batchSelected.size()
                                + "টা বাছা হয়েছে), তারপর উপরে Clone করো চাপো",
                        "Pick the apps to clone (" + batchSelected.size()
                                + " selected), then tap Clone above"));
            } else if (showingClones) {
                statusView.setText(cloneCount
                        + L("টা clone • মোট জায়গা ", " clones • total storage ")
                        + fmtSize(cloneStorage)
                        + (updates > 0
                                ? L(" • ⬆️ " + updates + "টার update আছে",
                                        " • ⬆️ " + updates + " update(s) available")
                                : "")
                        + L(" — tap করলে খোলা/lock/update/uninstall",
                                " — tap to open/lock/update/uninstall"));
            } else {
                statusView.setText(allApps.size()
                        + L("টা app — যেটা clone করবে সেটায় tap করো",
                                " apps — tap one to clone it")
                        + (free > 0
                                ? L(" • খালি জায়গা ", " • free ") + fmtSize(free)
                                : ""));
            }
        }
    }

    /** How many clones of this original app already exist. */
    private int countClonesOf(String origPkg, String label) {
        int n = 0;
        for (String key : prefs().getAll().keySet()) {
            if (!key.startsWith("clonemeta:")) continue;
            String meta = prefs().getString(key, "");
            String[] parts = meta.split("\n", -1);
            if (parts.length > 0 && parts[0].equals(origPkg)) n++;
        }
        if (n == 0) { // clones made by v1.0.x have no meta; match by label
            for (AppItem it : allApps) {
                if (it.isClone && it.label.equals(label)) n++;
            }
        }
        return n;
    }

    private String cloneCustomName(String clonePkg) {
        String meta = prefs().getString("clonemeta:" + clonePkg, "");
        String[] parts = meta.split("\n", -1);
        return parts.length > 2 ? parts[2] : "";
    }

    private void showDisabled(String msg) {
        root.removeAllViews();
        TextView t = text(L("⛔ Clonenix বন্ধ আছে", "⛔ Clonenix is turned off"), 22, INK, true);
        t.setPadding(0, dp(40), 0, dp(10));
        root.addView(t);
        root.addView(text(msg == null || msg.isEmpty()
                ? L("এই app-টা আপাতত বন্ধ রাখা হয়েছে।",
                        "This app is turned off for now.") : msg, 15, MUTED, false));
    }

    // -------------------------------------------------- remote switch

    private SharedPreferences prefs() {
        return getSharedPreferences("clonenix", MODE_PRIVATE);
    }

    private void checkRemoteSwitch() {
        boolean cachedDisabled = prefs().getBoolean("remote_disabled", false);
        if (cachedDisabled) {
            showDisabled(prefs().getString("remote_message", ""));
            // still re-check below in case it was turned back on
        } else {
            loadApps();
        }
        new Thread(() -> {
            Boolean enabled = null;
            String msg = "";
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(SWITCH_URL).openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(6000);
                StringBuilder body = new StringBuilder();
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0 && body.length() < 65536) {
                        body.append(new String(buf, 0, n, "UTF-8"));
                    }
                }
                c.disconnect();
                String compact = body.toString().replaceAll("\\s+", "");
                if (compact.contains("\"enabled\":false")) enabled = false;
                else if (compact.contains("\"enabled\":true")) enabled = true;
                Matcher m = Pattern.compile("\"message\"\\s*:\\s*\"([^\"]*)\"")
                        .matcher(body.toString());
                if (m.find()) msg = m.group(1);
            } catch (Exception ignored) {
                // fail open: offline must never lock the app
            }
            if (enabled == null) return;
            final boolean en = enabled;
            final String fm = msg;
            ui.post(() -> {
                prefs().edit().putBoolean("remote_disabled", !en)
                        .putString("remote_message", fm).apply();
                if (!en) {
                    showDisabled(fm);
                } else if (cachedDisabled) {
                    buildUi();
                    loadApps();
                }
            });
        }).start();
    }

    // ------------------------------------------------------ app list

    private void loadApps() {
        new Thread(() -> {
            List<AppItem> items = new ArrayList<>();
            try {
                PackageManager pm = getPackageManager();
                List<android.content.pm.PackageInfo> infos =
                        pm.getInstalledPackages(0);
                android.app.usage.StorageStatsManager ssm = null;
                try {
                    ssm = (android.app.usage.StorageStatsManager)
                            getSystemService(Context.STORAGE_STATS_SERVICE);
                } catch (Throwable ignored) {}
                java.util.Map<String, Long> versionByPkg =
                        new java.util.HashMap<>();
                for (android.content.pm.PackageInfo pi : infos) {
                    versionByPkg.put(pi.packageName, pi.getLongVersionCode());
                }
                for (android.content.pm.PackageInfo pi : infos) {
                    try {
                        ApplicationInfo ai = pi.applicationInfo;
                        if (ai == null) continue;
                        if (ai.packageName.equals(getPackageName())) continue;
                        boolean system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                                && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                        if (system) continue;
                        AppItem it = new AppItem();
                        it.pkg = ai.packageName;
                        CharSequence label = pm.getApplicationLabel(ai);
                        it.label = label == null ? ai.packageName : label.toString();
                        it.splits = ai.splitSourceDirs == null ? 0 : ai.splitSourceDirs.length;
                        long size = fileSize(ai.sourceDir);
                        if (ai.splitSourceDirs != null) {
                            for (String sp : ai.splitSourceDirs) size += fileSize(sp);
                        }
                        it.size = size;
                        it.versionCode = pi.getLongVersionCode();
                        it.isClone = prefs().contains("clone:" + ai.packageName);
                        if (it.isClone) {
                            String meta = prefs().getString(
                                    "clonemeta:" + ai.packageName, "");
                            String[] parts = meta.split("\n", -1);
                            it.origPkg = parts.length > 0 ? parts[0] : "";
                            Long origVersion = versionByPkg.get(it.origPkg);
                            // Update checker: original app is newer than
                            // the version this clone was made from.
                            it.updateAvailable = origVersion != null
                                    && origVersion > it.versionCode;
                            if (ssm != null) {
                                try {
                                    android.app.usage.StorageStats stats =
                                            ssm.queryStatsForPackage(
                                                    android.os.storage.StorageManager
                                                            .UUID_DEFAULT,
                                                    ai.packageName,
                                                    android.os.Process
                                                            .myUserHandle());
                                    it.storageData = stats.getDataBytes();
                                    it.storageTotal = stats.getAppBytes()
                                            + stats.getDataBytes()
                                            + stats.getCacheBytes();
                                } catch (Throwable noPermission) {
                                    // Needs usage-access permission; APK
                                    // size is shown instead (Settings can
                                    // grant it for exact data size).
                                    it.storageTotal = -1;
                                }
                            }
                        }
                        try { it.icon = pm.getApplicationIcon(ai); }
                        catch (Throwable ignored) {}
                        items.add(it);
                    } catch (Throwable ignored) {}
                }
                Collections.sort(items, (a, b) ->
                        a.label.compareToIgnoreCase(b.label));
            } catch (Throwable ignored) {}
            ui.post(() -> {
                allApps.clear();
                allApps.addAll(items);
                refreshList();
            });
        }).start();
    }

    private long fileSize(String path) {
        try { return path == null ? 0 : new File(path).length(); }
        catch (Throwable t) { return 0; }
    }

    private String fmtSize(long bytes) {
        if (bytes <= 0) return "?";
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1024) return String.format(Locale.US, "%.1f GB", mb / 1024);
        if (mb >= 1) return String.format(Locale.US, "%.0f MB", mb);
        return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
    }

    private final class AppAdapter extends BaseAdapter {
        private final List<AppItem> shown = new ArrayList<>();

        void filter(String q) {
            shown.clear();
            String needle = q == null ? "" : q.trim().toLowerCase(Locale.US);
            for (AppItem it : allApps) {
                if (showingClones && !it.isClone) continue;
                if (showingFavs && !isFav(it.pkg)) continue;
                if (needle.isEmpty()
                        || it.label.toLowerCase(Locale.US).contains(needle)
                        || it.pkg.toLowerCase(Locale.US).contains(needle)) {
                    shown.add(it);
                }
            }
            if (sortMode == 1) {
                Collections.sort(shown, (a, b) -> Long.compare(b.size, a.size));
            } else if (sortMode == 2) {
                Collections.sort(shown, (a, b) -> Long.compare(a.size, b.size));
            } else if (sortMode == 3) {
                Collections.sort(shown, (a, b) -> {
                    if (a.isClone != b.isClone) return a.isClone ? -1 : 1;
                    return a.label.compareToIgnoreCase(b.label);
                });
            } else {
                Collections.sort(shown, (a, b) ->
                        a.label.compareToIgnoreCase(b.label));
            }
            // Favourite/pinned apps always stay on top.
            Collections.sort(shown, (a, b) -> {
                boolean fa = isFav(a.pkg), fb = isFav(b.pkg);
                return fa == fb ? 0 : (fa ? -1 : 1);
            });
            notifyDataSetChanged();
        }

        @Override public int getCount() { return shown.size(); }
        @Override public AppItem getItem(int pos) {
            return pos >= 0 && pos < shown.size() ? shown.get(pos) : null;
        }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            LinearLayout row;
            ImageView icon;
            TextView name, meta, arrow;
            if (convert instanceof LinearLayout) {
                row = (LinearLayout) convert;
                icon = (ImageView) row.getChildAt(0);
                LinearLayout col = (LinearLayout) row.getChildAt(1);
                name = (TextView) col.getChildAt(0);
                meta = (TextView) col.getChildAt(1);
                arrow = (TextView) row.getChildAt(2);
            } else {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(glassCard());
                row.setPadding(dp(14), dp(12), dp(14), dp(12));
                icon = new ImageView(MainActivity.this);
                row.addView(icon, new LinearLayout.LayoutParams(dp(52), dp(52)));
                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(dp(12), 0, 0, 0);
                name = text("", 17, INK, true);
                meta = text("", 12, MUTED, false);
                col.addView(name);
                col.addView(meta);
                row.addView(col, new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                arrow = text("Clone ›", 13, ACCENT, true);
                row.addView(arrow);
            }
            AppItem it = getItem(pos);
            if (it != null) {
                icon.setImageDrawable(it.icon);
                String custom = it.isClone ? cloneCustomName(it.pkg) : "";
                String shownName = custom.isEmpty() ? it.label : custom;
                name.setText((isFav(it.pkg) ? "⭐ " : "") + shownName
                        + (it.isClone ? "  (clone)" : "")
                        + (it.isClone && isLocked(it.pkg) ? "  🔒" : "")
                        + (it.updateAvailable ? "  ⬆️" : ""));
                String metaText = it.pkg + " • " + fmtSize(it.size)
                        + (it.splits > 0
                                ? " • " + (it.splits + 1)
                                        + L("টা অংশ (split)", " parts (split)")
                                : "");
                if (it.isClone) {
                    metaText += it.storageTotal > 0
                            ? L(" • 💾 মোট ", " • 💾 total ")
                                    + fmtSize(it.storageTotal)
                                    + (it.storageData > 0
                                            ? L(" (data ", " (data ")
                                                    + fmtSize(it.storageData) + ")"
                                            : "")
                            : L(" • 💾 APK ", " • 💾 APK ") + fmtSize(it.size);
                    if (it.updateAvailable) {
                        metaText += L(" • ⬆️ আসল app update হয়েছে",
                                " • ⬆️ original app updated");
                    }
                }
                meta.setText(metaText);
                if (batchMode && !it.isClone) {
                    boolean sel = batchSelected.contains(it.pkg);
                    arrow.setText(sel ? "☑️" : "☐");
                    arrow.setTextColor(sel ? ACCENT : MUTED);
                } else {
                    arrow.setText(it.isClone
                            ? L("খোলো ›", "Open ›") : "Clone ›");
                    arrow.setTextColor(it.isClone ? TEAL : ACCENT);
                }
            }
            return row;
        }
    }

    // ------------------------------------------------------ cloning

    /** Name + icon picker block shared by clone dialogs (v1.2.0). */
    private LinearLayout buildNameIconBlock(String defaultName, Drawable origIcon) {
        dialogIconBitmap = null;
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);

        TextView nameLbl = text(L("Clone-এর নিজের নাম:", "Clone's own name:"),
                13, MUTED, true);
        wrap.addView(nameLbl);
        dialogNameBox = new EditText(this);
        dialogNameBox.setText(defaultName);
        dialogNameBox.setSelectAllOnFocus(true);
        dialogNameBox.setSingleLine(true);
        dialogNameBox.setHint(L("Clone-এর নাম", "Clone name"));
        wrap.addView(dialogNameBox);

        TextView iconLbl = text(L("Clone-এর নিজের icon:", "Clone's own icon:"),
                13, MUTED, true);
        iconLbl.setPadding(0, dp(10), 0, dp(4));
        wrap.addView(iconLbl);
        LinearLayout iconRow = new LinearLayout(this);
        iconRow.setOrientation(LinearLayout.HORIZONTAL);
        iconRow.setGravity(Gravity.CENTER_VERTICAL);
        dialogIconPreview = new ImageView(this);
        dialogIconPreview.setImageDrawable(origIcon);
        iconRow.addView(dialogIconPreview,
                new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout iconBtns = new LinearLayout(this);
        iconBtns.setOrientation(LinearLayout.VERTICAL);
        iconBtns.setPadding(dp(12), 0, 0, 0);
        Button galleryBtn = smallBtn(L("🖼️ Gallery থেকে ছবি", "🖼️ Photo from gallery"));
        galleryBtn.setOnClickListener(v -> pickIconImage());
        Button presetBtn = smallBtn(L("🎨 রঙ / অক্ষর / emoji icon",
                "🎨 Colour / letter / emoji icon"));
        presetBtn.setOnClickListener(v -> showPresetIcons());
        Button origBtn = smallBtn(L("↩️ আসল icon-ই থাক", "↩️ Keep original icon"));
        origBtn.setOnClickListener(v -> {
            dialogIconBitmap = null;
            dialogIconPreview.setImageDrawable(origIcon);
        });
        iconBtns.addView(galleryBtn);
        iconBtns.addView(presetBtn);
        iconBtns.addView(origBtn);
        iconRow.addView(iconBtns, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        wrap.addView(iconRow);
        return wrap;
    }

    private android.widget.CheckBox addCheck(LinearLayout wrap, String label,
                                             boolean checked) {
        android.widget.CheckBox cb = new android.widget.CheckBox(this);
        cb.setText(label);
        cb.setChecked(checked);
        wrap.addView(cb);
        return cb;
    }

    private void showCloneDialog(AppItem item) {
        if (cloning) {
            Toast.makeText(this, L("একটা clone চলছে, একটু অপেক্ষা করো",
                    "A clone is in progress, please wait"), Toast.LENGTH_SHORT).show();
            return;
        }
        int existing = countClonesOf(item.pkg, item.label);
        String msg = item.label + "\n" + item.pkg + " • " + fmtSize(item.size)
                + (item.splits > 0
                        ? " • split app (" + (item.splits + 1)
                                + L("টা অংশ)", " parts)") : "")
                + (existing > 0
                        ? L("\n\nএই app-এর আগেই " + existing + "টা clone আছে — "
                                        + "এটা হবে Clone " + (existing + 1),
                                "\n\nThis app already has " + existing
                                        + " clone(s) — this will be Clone "
                                        + (existing + 1))
                        : "")
                + L("\n\nClone-টা পাশাপাশি install হবে, নিজের আলাদা data/login নিয়ে।"
                                + " নিচে clone-এর নিজের নাম আর icon বেছে নাও —"
                                + " home screen-এ ওই নাম/icon-ই দেখাবে।",
                        "\n\nThe clone installs side-by-side with its own data/login."
                                + " Choose its own name and icon below — that's what"
                                + " the home screen will show.")
                + L("\n\n⚠️ জেনে রাখো:"
                                + "\n• Clone-এ Play Store থেকে update আসবে না"
                                + "\n• কিছু app-এ Google login / Play Integrity কাজ নাও"
                                + " করতে পারে (banking app-এ সাধারণত clone চলে না)",
                        "\n\n⚠️ Please note:"
                                + "\n• Clones don't get Play Store updates"
                                + "\n• Google login / Play Integrity may not work in"
                                + " some clones (banking apps usually refuse)");
        LinearLayout wrap = buildNameIconBlock(
                item.label + " " + (existing + 2), item.icon);
        android.widget.CheckBox hideCb = addCheck(wrap,
                L("🙈 Launcher থেকে লুকাও (শুধু Clonenix থেকে খুলবে)",
                        "🙈 Hide from launcher (open only from Clonenix)"), false);
        android.widget.CheckBox shortcutCb = addCheck(wrap,
                L("📌 Clone হলেই home screen shortcut বানাও",
                        "📌 Make a home-screen shortcut after cloning"), true);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(wrap);
        new AlertDialog.Builder(this)
                .setTitle(existing > 0
                        ? L("👥 আরেকটা clone করবে?", "👥 Make another clone?")
                        : L("👥 Clone করবে?", "👥 Clone this app?"))
                .setMessage(msg)
                .setView(scroll)
                .setPositiveButton(L("Clone করো", "Clone"), (d, w) -> {
                    String custom = dialogNameBox.getText().toString().trim();
                    byte[] iconPng = dialogIconBitmap == null ? null
                            : bitmapToPng(dialogIconBitmap);
                    startClone(item, custom, iconPng,
                            hideCb.isChecked(), shortcutCb.isChecked());
                })
                .setNegativeButton(L("বাদ দাও", "Cancel"), null)
                .show();
    }

    /** Actions for an existing clone. */
    private void showCloneActions(AppItem item) {
        String custom = cloneCustomName(item.pkg);
        String title = custom.isEmpty() ? item.label + " (clone)" : custom;
        List<String> options = new ArrayList<>();
        options.add(L("▶️ Clone খোলো", "▶️ Open clone"));
        if (item.updateAvailable) {
            options.add(L("⬆️ Clone update করো (আসল app নতুন হয়েছে)",
                    "⬆️ Update clone (original app changed)"));
        }
        options.add(isLocked(item.pkg)
                ? L("🔓 Clone lock খোলো", "🔓 Remove clone lock")
                : L("🔒 Clone lock বসাও (PIN/fingerprint)",
                        "🔒 Set clone lock (PIN/fingerprint)"));
        options.add(L("📌 Home screen-এ shortcut বানাও",
                "📌 Make home-screen shortcut"));
        options.add(isFav(item.pkg)
                ? L("⭐ Favorite থেকে সরাও", "⭐ Remove from favourites")
                : L("⭐ Favorite-এ pin করো", "⭐ Pin to favourites"));
        options.add(L("🔐 Permission তালিকা দেখো", "🔐 View permissions"));
        options.add(L("📤 Clone APK export/share করো", "📤 Export/share clone APK"));
        options.add(L("ℹ️ App info", "ℹ️ App info"));
        options.add(L("🗑️ Clone uninstall করো", "🗑️ Uninstall clone"));
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(options.toArray(new String[0]), (d, w) -> {
                    try {
                        String chosen = options.get(w);
                        if (chosen.startsWith("▶️")) openClone(item);
                        else if (chosen.startsWith("⬆️")) updateClone(item);
                        else if (chosen.startsWith("🔓") || chosen.startsWith("🔒")) {
                            toggleCloneLock(item);
                        } else if (chosen.startsWith("📌")) askShortcutName(item);
                        else if (chosen.startsWith("⭐")) toggleFav(item);
                        else if (chosen.startsWith("🔐")) showPermissions(item);
                        else if (chosen.startsWith("📤")) exportCloneApk(item);
                        else if (chosen.startsWith("ℹ️")) openAppInfo(item.pkg);
                        else if (chosen.startsWith("🗑️")) uninstallApp(item);
                    } catch (Throwable t) {
                        Toast.makeText(this, L("কাজটা করা গেল না",
                                "That didn't work"), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(L("বাদ দাও", "Cancel"), null)
                .show();
    }

    /** Long-press actions for any app. */
    private void showAppActions(AppItem item) {
        if (item.isClone) {
            showCloneActions(item);
            return;
        }
        String[] options = {
                L("👥 Clone করো", "👥 Clone"),
                L("▶️ খোলো", "▶️ Open"),
                isFav(item.pkg)
                        ? L("⭐ Favorite থেকে সরাও", "⭐ Remove from favourites")
                        : L("⭐ Favorite-এ pin করো", "⭐ Pin to favourites"),
                L("🔐 Permission তালিকা দেখো", "🔐 View permissions"),
                L("ℹ️ App info", "ℹ️ App info")};
        new AlertDialog.Builder(this)
                .setTitle(item.label)
                .setItems(options, (d, w) -> {
                    try {
                        if (w == 0) showCloneDialog(item);
                        else if (w == 1) openApp(item.pkg);
                        else if (w == 2) toggleFav(item);
                        else if (w == 3) showPermissions(item);
                        else openAppInfo(item.pkg);
                    } catch (Throwable t) {
                        Toast.makeText(this, L("কাজটা করা গেল না",
                                "That didn't work"), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(L("বাদ দাও", "Cancel"), null)
                .show();
    }

    private void openApp(String pkg) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch != null) {
            startActivity(launch);
            return;
        }
        // Hidden clone: no launcher entry — open by explicit component
        // recorded when the clone was made.
        String meta = prefs().getString("clonemeta:" + pkg, "");
        String[] parts = meta.split("\n", -1);
        String cls = parts.length > 5 ? parts[5] : "";
        if (!cls.isEmpty()) {
            try {
                Intent i = new Intent(Intent.ACTION_MAIN);
                i.setComponent(new android.content.ComponentName(pkg, cls));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            } catch (Throwable ignored) {}
        }
        Toast.makeText(this, L("App-টা home screen থেকে খোলো",
                "Open it from the home screen"), Toast.LENGTH_SHORT).show();
    }

    private void openAppInfo(String pkg) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + pkg));
        startActivity(i);
    }

    private void uninstallApp(AppItem item) {
        new AlertDialog.Builder(this)
                .setTitle(L("🗑️ Uninstall করবে?", "🗑️ Uninstall?"))
                .setMessage(item.label + L(" clone-টা মুছে যাবে, ওর data-ও যাবে। "
                                + "আসল app-এর কিছু হবে না।",
                        " clone will be removed with its data. The original app is untouched."))
                .setPositiveButton("Uninstall", (d, w) -> {
                    try {
                        Intent i = new Intent(Intent.ACTION_DELETE,
                                Uri.parse("package:" + item.pkg));
                        startActivity(i);
                    } catch (Throwable t) {
                        Toast.makeText(this, L("Uninstall খোলা গেল না",
                                "Couldn't open uninstall"),
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("বাদ দাও", null)
                .show();
    }

    private void askShortcutName(AppItem item) {
        String custom = cloneCustomName(item.pkg);
        EditText nameBox = new EditText(this);
        nameBox.setText(custom.isEmpty() ? item.label + " 2" : custom);
        nameBox.setSelectAllOnFocus(true);
        nameBox.setSingleLine(true);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(nameBox);
        new AlertDialog.Builder(this)
                .setTitle(L("📌 Shortcut-এর নাম", "📌 Shortcut name"))
                .setMessage(L("Home screen-এ এই নামেই clone-টা দেখাবে, "
                                + "আসল app থেকে আলাদা করে চেনা যাবে।",
                        "The clone will show on the home screen with this name."))
                .setView(wrap)
                .setPositiveButton(L("Shortcut বানাও", "Make shortcut"), (d, w) ->
                        pinShortcut(item.pkg, item.label,
                                nameBox.getText().toString().trim()))
                .setNegativeButton(L("বাদ দাও", "Cancel"), null)
                .show();
    }

    private void pinShortcut(String pkg, String label, String customName) {
        try {
            String name = customName == null || customName.isEmpty()
                    ? label + " 2" : customName;
            // Remember the chosen name for the My Clones list too,
            // preserving version/launch-class fields of the meta.
            String meta = prefs().getString("clonemeta:" + pkg, "");
            String[] parts = meta.split("\n", -1);
            String[] keep = new String[6];
            for (int i = 0; i < keep.length; i++) {
                keep[i] = i < parts.length ? parts[i] : "";
            }
            keep[1] = label;
            keep[2] = name;
            if (keep[3].isEmpty()) keep[3] = "" + System.currentTimeMillis();
            prefs().edit().putString("clonemeta:" + pkg,
                    String.join("\n", keep)).apply();
            refreshList();
            ShortcutManager sm = getSystemService(ShortcutManager.class);
            Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (sm == null || launch == null || !sm.isRequestPinShortcutSupported()) {
                Toast.makeText(this, "এই launcher-এ shortcut বানানো যাচ্ছে না",
                        Toast.LENGTH_LONG).show();
                return;
            }
            launch.setAction(Intent.ACTION_MAIN);
            ShortcutInfo.Builder b = new ShortcutInfo.Builder(this, "clone-" + pkg)
                    .setShortLabel(name)
                    .setLongLabel(name)
                    .setIntent(launch);
            try {
                Bitmap bmp = savedCloneIcon(pkg);
                if (bmp == null) {
                    Drawable d = getPackageManager().getApplicationIcon(pkg);
                    bmp = drawableToBitmap(d);
                }
                if (bmp != null) b.setIcon(Icon.createWithBitmap(bmp));
            } catch (Throwable ignored) {}
            boolean ok = sm.requestPinShortcut(b.build(), null);
            Toast.makeText(this, ok
                    ? L("Shortcut বানানোর confirm চাইবে — Allow করো",
                            "Confirm the shortcut when asked")
                    : L("Shortcut বানানো গেল না", "Couldn't make the shortcut"),
                    Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Shortcut বানানো গেল না", Toast.LENGTH_SHORT).show();
        }
    }

    private Bitmap drawableToBitmap(Drawable d) {
        try {
            int w = Math.max(1, d.getIntrinsicWidth());
            int h = Math.max(1, d.getIntrinsicHeight());
            if (w > 512) w = 512;
            if (h > 512) h = 512;
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            d.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
            d.draw(canvas);
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------- clone from APK

    private void pickApkFile() {
        if (cloning) {
            Toast.makeText(this, L("একটা clone চলছে, একটু অপেক্ষা করো",
                    "A clone is in progress, please wait"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "application/vnd.android.package-archive",
                    "application/octet-stream"});
            startActivityForResult(i, REQ_PICK_APK);
        } catch (Throwable t) {
            Toast.makeText(this, L("File picker খোলা গেল না",
                    "Couldn't open the file picker"),
                    Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_ICON) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                onIconImagePicked(data.getData());
            }
            return;
        }
        if (requestCode == REQ_UNLOCK) {
            if (resultCode == RESULT_OK && pendingUnlockPkg != null) {
                String pkg = pendingUnlockPkg;
                pendingUnlockPkg = null;
                openApp(pkg);
            }
            return;
        }
        if (requestCode == REQ_BACKUP) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                writeBackup(data.getData());
            }
            return;
        }
        if (requestCode == REQ_RESTORE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                readRestore(data.getData());
            }
            return;
        }
        if (requestCode == REQ_EXPORT) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null
                    && pendingExportFile != null) {
                copyFileToUri(pendingExportFile, data.getData());
            }
            return;
        }
        if (requestCode != REQ_PICK_APK || resultCode != RESULT_OK
                || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        Toast.makeText(this, L("APK পড়ছি…", "Reading APK…"), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                File dir = new File(getCacheDir(), "import");
                deleteRecursively(dir);
                if (!dir.mkdirs()) throw new Exception("folder");
                File apk = new File(dir, "import.apk");
                long copied = 0;
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(apk)) {
                    if (in == null) throw new Exception("read");
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        copied += n;
                        if (copied > 2L * 1024 * 1024 * 1024) {
                            throw new Exception("too big");
                        }
                    }
                }
                android.content.pm.PackageInfo pi = getPackageManager()
                        .getPackageArchiveInfo(apk.getAbsolutePath(), 0);
                if (pi == null || pi.applicationInfo == null) {
                    throw new Exception("not apk");
                }
                pi.applicationInfo.sourceDir = apk.getAbsolutePath();
                pi.applicationInfo.publicSourceDir = apk.getAbsolutePath();
                CharSequence lbl = getPackageManager()
                        .getApplicationLabel(pi.applicationInfo);
                final String label = lbl == null ? pi.packageName : lbl.toString();
                final String pkg = pi.packageName;
                final long size = apk.length();
                ui.post(() -> showApkCloneDialog(apk, pkg, label, size));
            } catch (Throwable t) {
                ui.post(() -> showError(L("এই ফাইলটা APK হিসেবে পড়া গেল না। "
                                + "ঠিক .apk ফাইল বেছে নাও।",
                        "Couldn't read this file as an APK. Pick a proper .apk file.")));
            }
        }).start();
    }

    private void showApkCloneDialog(File apk, String pkg, String label, long size) {
        if (pkg.equals(getPackageName())) {
            showError(L("এটা Clonenix-এর নিজের APK — এটা clone করার দরকার নেই।",
                    "This is Clonenix's own APK — no need to clone it."));
            return;
        }
        int existing = countClonesOf(pkg, label);
        Drawable origIcon = null;
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            if (pi != null && pi.applicationInfo != null) {
                pi.applicationInfo.sourceDir = apk.getAbsolutePath();
                pi.applicationInfo.publicSourceDir = apk.getAbsolutePath();
                origIcon = getPackageManager()
                        .getApplicationIcon(pi.applicationInfo);
            }
        } catch (Throwable ignored) {}
        LinearLayout wrap = buildNameIconBlock(
                label + " " + (existing + 2), origIcon);
        android.widget.CheckBox hideCb = addCheck(wrap,
                L("🙈 Launcher থেকে লুকাও (শুধু Clonenix থেকে খুলবে)",
                        "🙈 Hide from launcher (open only from Clonenix)"), false);
        android.widget.CheckBox shortcutCb = addCheck(wrap,
                L("📌 Clone হলেই home screen shortcut বানাও",
                        "📌 Make a home-screen shortcut after cloning"), true);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(wrap);
        new AlertDialog.Builder(this)
                .setTitle(L("📦 APK থেকে clone?", "📦 Clone from APK?"))
                .setMessage(label + "\n" + pkg + " • " + fmtSize(size)
                        + (isInstalled(pkg)
                                ? L("\n\nআসল app-টা ফোনে আছে — clone পাশাপাশি বসবে।",
                                        "\n\nThe original app is installed — the clone will sit beside it.")
                                : L("\n\nআসল app ফোনে নেই — শুধু clone-টাই install হবে।",
                                        "\n\nThe original app isn't installed — only the clone will be installed."))
                        + L("\n\n⚠️ Split (.apks/.xapk) app হলে একটা APK দিয়ে "
                                        + "install নাও হতে পারে; সেক্ষেত্রে আসল app install করে "
                                        + "list থেকে clone করো।",
                                "\n\n⚠️ For split (.apks/.xapk) apps a single APK may not"
                                        + " install; install the original first and clone from the list."))
                .setView(scroll)
                .setPositiveButton(L("Clone করো", "Clone"), (d, w) -> {
                    List<File> sources = new ArrayList<>();
                    sources.add(apk);
                    byte[] iconPng = dialogIconBitmap == null ? null
                            : bitmapToPng(dialogIconBitmap);
                    startCloneInternal(pkg, label,
                            dialogNameBox.getText().toString().trim(), sources,
                            iconPng, hideCb.isChecked(),
                            shortcutCb.isChecked(), null);
                })
                .setNegativeButton(L("বাদ দাও", "Cancel"), null)
                .show();
    }

    private void startClone(AppItem item, String customName, byte[] iconPng,
                            boolean hide, boolean autoShortcut) {
        // Resolve installed APK + splits, then run the shared engine path.
        List<File> sources = new ArrayList<>();
        try {
            ApplicationInfo ai = getPackageManager()
                    .getApplicationInfo(item.pkg, 0);
            sources.add(new File(ai.sourceDir));
            if (ai.splitSourceDirs != null) {
                for (String sp : ai.splitSourceDirs) sources.add(new File(sp));
            }
        } catch (Throwable t) {
            showError(L("App-এর ফাইল পাওয়া যাচ্ছে না — list refresh করে আবার চেষ্টা করো।",
                    "Couldn't find the app's files — refresh the list and try again."));
            return;
        }
        startCloneInternal(item.pkg, item.label, customName, sources,
                iconPng, hide, autoShortcut, null);
    }

    private void startCloneInternal(final String origPkg, final String label,
                                    final String customName,
                                    final List<File> sources,
                                    final byte[] iconPng, final boolean hide,
                                    final boolean autoShortcut,
                                    final String forcedPkg) {
        if (cloning) {
            Toast.makeText(this, L("একটা clone চলছে, একটু অপেক্ষা করো",
                    "A clone is in progress, please wait"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        // Install permission first, so we never build a clone we cannot install.
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this)
                    .setTitle(L("Install permission লাগবে",
                            "Install permission needed"))
                    .setMessage(L("Clone install করতে Clonenix-কে \"Install unknown apps\" "
                                    + "permission দিতে হবে। Settings-এ গিয়ে Allow করো, "
                                    + "তারপর আবার Clone চাপো।",
                            "Clonenix needs the \"Install unknown apps\" permission "
                                    + "to install clones. Allow it in Settings, then tap Clone again."))
                    .setPositiveButton(L("Settings খোলো", "Open Settings"), (d, w) -> {
                        try {
                            Intent i = new Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + getPackageName()));
                            startActivity(i);
                        } catch (Throwable t) {
                            Toast.makeText(this, "Settings খোলা গেল না",
                                    Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNegativeButton(L("পরে", "Later"), null)
                    .show();
            return;
        }

        cloning = true;
        cancelClone = false;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        progressDialog = new ProgressDialog(this);
        progressDialog.setTitle(label + L(" clone হচ্ছে…", " is cloning…"));
        progressDialog.setMessage(L("শুরু হচ্ছে…", "Starting…"));
        progressDialog.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progressDialog.setMax(100);
        progressDialog.setCancelable(false);
        progressDialog.setButton(AlertDialog.BUTTON_NEGATIVE,
                L("বাতিল করো", "Cancel"),
                (d, w) -> cancelClone = true);
        progressDialog.show();

        new Thread(() -> {
            String error = null;
            List<File> signedFiles = new ArrayList<>();
            String newPkg = null;
            try {
                long total = 0;
                for (File f : sources) {
                    if (!f.isFile()) throw new CloneEngine.CloneException(
                            "App-এর ফাইল পাওয়া যাচ্ছে না: " + f.getName());
                    total += f.length();
                }
                // Storage check: patched + signed copies plus install room.
                long free = freeBytes(getCacheDir());
                if (free > 0 && free < total * 2 + 50L * 1024 * 1024) {
                    throw new CloneEngine.CloneException(
                            "ফোনে জায়গা কম — কমপক্ষে " + fmtSize(total * 2)
                                    + " খালি জায়গা লাগবে");
                }

                CloneEngine.CloneKey key = CloneEngine.loadOrCreateKey(
                        new File(getFilesDir(), "keys"));
                List<String> candidates = forcedPkg != null
                        ? java.util.Collections.singletonList(forcedPkg)
                        : CloneEngine.candidatePackages(origPkg, 60);
                CloneEngine.CloneOptions options =
                        new CloneEngine.CloneOptions();
                options.newLabel = customName;
                options.iconPng = iconPng;
                options.hideFromLauncher = hide;
                CloneEngine.CloneException lastRetry = null;

                for (String cand : candidates) {
                    if (forcedPkg == null && isInstalled(cand)) continue;
                    if (cancelClone) throw new CloneEngine.CloneException("বাতিল করা হয়েছে");
                    File dir = new File(getCacheDir(), "clones/" + cand);
                    deleteRecursively(dir);
                    if (!dir.mkdirs()) throw new CloneEngine.CloneException(
                            "কাজের ফোল্ডার তৈরি করা গেল না");
                    try {
                        String[][] sets = null;
                        List<File> outs = new ArrayList<>();
                        for (int i = 0; i < sources.size(); i++) {
                            if (cancelClone) throw new CloneEngine.CloneException(
                                    "বাতিল করা হয়েছে");
                            File src = sources.get(i);
                            int pctFrom = 5 + (int) (70.0 * i / sources.size());
                            int pctTo = 5 + (int) (70.0 * (i + 1) / sources.size());
                            File unsigned = new File(dir, "part" + i + "-unsigned.apk");
                            final int partNo = i + 1;
                            CloneEngine.CloneOutcome oc =
                                    CloneEngine.cloneOneApk(src, unsigned,
                                            origPkg, cand, sets, options,
                                            (pct, stage) -> showProgress(pct,
                                                    stage + " (" + partNo + "/"
                                                            + sources.size() + ")"),
                                            pctFrom, pctTo);
                            sets = oc.sets;
                            if (i == 0) {
                                pendingNameApplied = oc.nameApplied;
                                pendingIconStatus = oc.iconStatus;
                                pendingHidden = oc.hiddenApplied;
                            }
                            showProgress(pctTo, L("Sign হচ্ছে…", "Signing…"));
                            File signed = new File(dir, "part" + i + ".apk");
                            CloneEngine.signApk(unsigned, signed, key);
                            unsigned.delete();
                            outs.add(signed);
                        }
                        signedFiles = outs;
                        newPkg = cand;
                        break;
                    } catch (CloneEngine.CloneException ce) {
                        deleteRecursively(dir);
                        if (ce.retryable()) { lastRetry = ce; continue; }
                        throw ce;
                    }
                }
                if (newPkg == null) {
                    throw new CloneEngine.CloneException(lastRetry != null
                            ? "এই app-টা clone করা যাচ্ছে না (" + lastRetry.getMessage() + ")"
                            : "Clone-এর জন্য খালি package name পাওয়া গেল না");
                }
                showProgress(85, L("Install-এর জন্য তৈরি…",
                        "Preparing install…"));
                pendingClonePkg = newPkg;
                pendingCloneLabel = label;
                pendingOrigPkg = origPkg;
                pendingCustomName = customName;
                pendingIconPng = iconPng;
                pendingAutoShortcut = autoShortcut;
                pendingLaunchClass = "";
                pendingOrigVersion = 0;
                try {
                    Intent li = getPackageManager()
                            .getLaunchIntentForPackage(origPkg);
                    if (li != null && li.getComponent() != null) {
                        pendingLaunchClass = li.getComponent().getClassName();
                    }
                    pendingOrigVersion = getPackageManager()
                            .getPackageInfo(origPkg, 0).getLongVersionCode();
                } catch (Throwable ignored) {}
                installSession(signedFiles, newPkg);
                // Result arrives via InstallReceiver; keep dialog until then.
                showProgress(95, L("Install confirm করো…",
                        "Confirm the install…"));
                return;
            } catch (CloneEngine.CloneException ce) {
                // Always show the real underlying cause, so a failure
                // screenshot is enough to diagnose it.
                error = ce.getMessage();
                if (ce.getCause() != null
                        && !error.contains(ce.getCause().getClass().getSimpleName())) {
                    error += "\n\n(" + CloneEngine.describe(ce.getCause()) + ")";
                }
            } catch (OutOfMemoryError oom) {
                error = "মেমরি কম — app-টা অনেক বড়। অন্য app বন্ধ করে আবার চেষ্টা করো";
            } catch (Throwable t) {
                error = "Clone করা গেল না\n\n(" + CloneEngine.describe(t) + ")";
            }
            final String err = error;
            ui.post(() -> {
                finishCloning();
                if (err != null && !err.equals("বাতিল করা হয়েছে")) {
                    if (afterInstall != null) {
                        // Batch/restore: note the failure, keep going.
                        Toast.makeText(this, label + ": " + err,
                                Toast.LENGTH_LONG).show();
                    } else {
                        showError(err);
                    }
                } else if (err != null) {
                    Toast.makeText(this, L("Clone বাতিল হয়েছে",
                            "Clone cancelled"), Toast.LENGTH_SHORT).show();
                }
                runAfterInstall();
            });
        }).start();
    }

    private void showProgress(int pct, String stage) {
        ui.post(() -> {
            if (progressDialog != null && progressDialog.isShowing()) {
                progressDialog.setProgress(Math.max(0, Math.min(100, pct)));
                progressDialog.setMessage(stage);
            }
        });
    }

    private void finishCloning() {
        cloning = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (progressDialog != null) {
            try { progressDialog.dismiss(); } catch (Throwable ignored) {}
            progressDialog = null;
        }
    }

    private void showError(String msg) {
        try {
            new AlertDialog.Builder(this)
                    .setTitle(L("⚠️ Clone হয়নি", "⚠️ Clone failed"))
                    .setMessage(msg)
                    .setPositiveButton("ঠিক আছে", null)
                    .show();
        } catch (Throwable ignored) {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        }
    }

    private boolean isInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private long freeBytes(File dir) {
        try {
            StatFs fs = new StatFs(dir.getAbsolutePath());
            return fs.getAvailableBytes();
        } catch (Throwable t) {
            return -1;
        }
    }

    private void deleteRecursively(File f) {
        try {
            if (f.isDirectory()) {
                File[] kids = f.listFiles();
                if (kids != null) for (File k : kids) deleteRecursively(k);
            }
            f.delete();
        } catch (Throwable ignored) {}
    }

    // ------------------------------------------------------ install

    private void installSession(List<File> apks, String newPkg) throws Exception {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        long total = 0;
        for (File f : apks) total += f.length();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setSize(total);
        params.setAppPackageName(newPkg);
        int sessionId = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(sessionId);
        try {
            byte[] buf = new byte[1 << 16];
            for (int i = 0; i < apks.size(); i++) {
                File f = apks.get(i);
                try (OutputStream out = session.openWrite(
                        "part" + i + ".apk", 0, f.length());
                     InputStream in = new FileInputStream(f)) {
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    session.fsync(out);
                }
            }
            InstallReceiver.listener = (status, message, pkg) -> ui.post(() -> {
                finishCloning();
                if (status == PackageInstaller.STATUS_SUCCESS) {
                    String[] meta = new String[6];
                    meta[0] = pendingOrigPkg == null ? "" : pendingOrigPkg;
                    meta[1] = pendingCloneLabel == null ? "" : pendingCloneLabel;
                    meta[2] = pendingCustomName == null ? "" : pendingCustomName;
                    meta[3] = "" + System.currentTimeMillis();
                    meta[4] = "" + pendingOrigVersion;
                    meta[5] = pendingLaunchClass == null ? "" : pendingLaunchClass;
                    prefs().edit()
                            .putString("clone:" + pendingClonePkg,
                                    pendingCloneLabel)
                            .putString("clonemeta:" + pendingClonePkg,
                                    String.join("\n", meta))
                            .apply();
                    if (pendingIconPng != null) {
                        saveCloneIcon(pendingClonePkg, pendingIconPng);
                    }
                    addHistory(pendingCloneLabel, pendingCustomName,
                            pendingClonePkg);
                    loadApps();
                    CloneWidgetProvider.updateAll(this);
                    boolean queueMore = afterInstall != null;
                    if (!queueMore) {
                        showCloneSuccess();
                        if (pendingAutoShortcut && pendingClonePkg != null) {
                            String custom = pendingCustomName == null
                                    || pendingCustomName.isEmpty()
                                    ? pendingCloneLabel + " 2"
                                    : pendingCustomName;
                            pinShortcut(pendingClonePkg, pendingCloneLabel,
                                    custom);
                        }
                    }
                } else if (status
                        == PackageInstaller.STATUS_FAILURE_ABORTED) {
                    Toast.makeText(this, L("Install বাতিল হয়েছে",
                            "Install cancelled"), Toast.LENGTH_SHORT).show();
                } else {
                    if (afterInstall != null) {
                        Toast.makeText(this,
                                installErrorText(status, message),
                                Toast.LENGTH_LONG).show();
                    } else {
                        showError(installErrorText(status, message));
                    }
                }
                runAfterInstall();
            });
            Intent intent = new Intent(this, InstallReceiver.class);
            intent.setAction("com.eshan.clonenix.INSTALL_STATUS");
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pi = PendingIntent.getBroadcast(
                    this, sessionId, intent, flags);
            session.commit(pi.getIntentSender());
        } catch (Exception e) {
            try { session.abandon(); } catch (Throwable ignored) {}
            throw e;
        } finally {
            try { session.close(); } catch (Throwable ignored) {}
        }
    }

    private String installErrorText(int status, String message) {
        String base;
        switch (status) {
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                base = "ফোনে জায়গা কম, install হয়নি। কিছু জায়গা খালি করে আবার চেষ্টা করো";
                break;
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                base = "একই clone আগেই install আছে বা signature মিলছে না";
                break;
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                base = "এই clone-টা এই ফোনের সাথে মিলছে না";
                break;
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                base = "System install আটকে দিয়েছে (permission / Play Protect দেখো)";
                break;
            case PackageInstaller.STATUS_FAILURE_INVALID:
                base = "Clone ফাইলটা system গ্রহণ করেনি — এই app হয়তো clone করা যায় না";
                break;
            default:
                base = "Install হয়নি";
                break;
        }
        return message == null || message.isEmpty()
                ? base : base + "\n\n(" + message + ")";
    }

    private void showCloneSuccess() {
        String label = pendingCloneLabel == null ? "App" : pendingCloneLabel;
        String custom = pendingCustomName == null || pendingCustomName.isEmpty()
                ? label + " 2" : pendingCustomName;
        final String pkg = pendingClonePkg;
        StringBuilder msg = new StringBuilder();
        msg.append(custom).append(L(" install হয়ে গেছে।",
                " has been installed."));
        if (pendingNameApplied) {
            msg.append(L("\n✅ Clone-এর নিজের নাম: ", "\n✅ Clone's own name: "))
                    .append(custom);
        }
        if (pendingIconStatus == 1) {
            msg.append(L("\n✅ Clone-এর নিজের icon বসেছে।",
                    "\n✅ Clone's own icon is set."));
        } else if (pendingIconStatus == 2) {
            msg.append(L("\n⚠️ Icon আংশিক বদলেছে (আসল icon ফাইল বদলানো হয়েছে;"
                            + " কিছু launcher-এ আসলটাই দেখাতে পারে)।",
                    "\n⚠️ Icon partly changed (original icon files replaced;"
                            + " some launchers may still show the original)."));
        } else if (pendingIconStatus == 3) {
            msg.append(L("\n⚠️ Icon বদলানো যায়নি, আসল icon-ই আছে।",
                    "\n⚠️ Icon couldn't be changed; original icon kept."));
        }
        if (pendingHidden) {
            msg.append(L("\n🙈 Clone launcher-এ দেখাবে না — Clonenix-এর"
                            + " \"আমার Clone\" থেকে খোলো। (Settings > Apps-এ"
                            + " অবশ্য দেখা যাবে, সেটা লুকানো যায় না।)",
                    "\n🙈 The clone won't show in the launcher — open it from"
                            + " My Clones in Clonenix. (It still appears in"
                            + " Settings > Apps; that can't be hidden.)"));
        }
        msg.append(L("\nনতুনটায় আলাদা account দিয়ে login করো।",
                "\nLog in with a separate account in the new copy."));
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(L("✅ Clone তৈরি!", "✅ Clone created!"))
                .setMessage(msg.toString())
                .setNegativeButton(L("ঠিক আছে", "OK"), null);
        if (pkg != null) {
            b.setPositiveButton(L("Clone খোলো", "Open clone"),
                    (d, w) -> openApp(pkg));
            if (!pendingAutoShortcut) {
                b.setNeutralButton(L("📌 Shortcut বানাও", "📌 Make shortcut"),
                        (d, w) -> pinShortcut(pkg, label, custom));
            }
        }
        b.show();
    }

    // ------------------------------------------------ v1.2.0 features

    private void runAfterInstall() {
        Runnable r = afterInstall;
        afterInstall = null;
        if (r != null) {
            ui.postDelayed(r, 700);
        }
    }

    // ---- batch clone ----
    private void onBatchButton() {
        if (cloning) {
            Toast.makeText(this, L("একটা clone চলছে, একটু অপেক্ষা করো",
                    "A clone is in progress, please wait"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (!batchMode) {
            batchMode = true;
            batchSelected.clear();
            refreshList();
            return;
        }
        if (batchSelected.isEmpty()) {
            batchMode = false;
            refreshList();
            return;
        }
        batchQueue.clear();
        for (AppItem it : allApps) {
            if (batchSelected.contains(it.pkg) && !it.isClone) {
                batchQueue.add(it);
            }
        }
        batchMode = false;
        batchSelected.clear();
        refreshList();
        if (!batchQueue.isEmpty()) {
            Toast.makeText(this, L(batchQueue.size() + "টা app একে একে clone হবে",
                    batchQueue.size() + " apps will be cloned one by one"),
                    Toast.LENGTH_LONG).show();
            startNextBatch();
        }
    }

    private void startNextBatch() {
        if (batchQueue.isEmpty()) {
            Toast.makeText(this, L("✅ Batch clone শেষ",
                    "✅ Batch cloning finished"), Toast.LENGTH_LONG).show();
            loadApps();
            return;
        }
        AppItem item = batchQueue.remove(0);
        afterInstall = this::startNextBatch;
        int existing = countClonesOf(item.pkg, item.label);
        startClone(item, item.label + " " + (existing + 2), null, false, false);
        if (!cloning) {
            // Could not start (e.g. install permission dialog): stop queue.
            afterInstall = null;
            batchQueue.clear();
        }
    }

    // ---- clone update checker action ----
    private void updateClone(AppItem clone) {
        if (cloning) return;
        AppItem orig = null;
        for (AppItem it : allApps) {
            if (it.pkg.equals(clone.origPkg)) { orig = it; break; }
        }
        if (orig == null) {
            showError(L("আসল app-টা ফোনে পাওয়া যাচ্ছে না, তাই update করা যাচ্ছে না।",
                    "The original app isn't on this phone, so the clone can't be updated."));
            return;
        }
        List<File> sources = new ArrayList<>();
        try {
            ApplicationInfo ai = getPackageManager()
                    .getApplicationInfo(orig.pkg, 0);
            sources.add(new File(ai.sourceDir));
            if (ai.splitSourceDirs != null) {
                for (String sp : ai.splitSourceDirs) sources.add(new File(sp));
            }
        } catch (Throwable t) {
            showError(L("আসল app-এর ফাইল পাওয়া যাচ্ছে না।",
                    "Couldn't find the original app's files."));
            return;
        }
        String custom = cloneCustomName(clone.pkg);
        String name = custom.isEmpty() ? clone.label : custom;
        byte[] iconPng = null;
        Bitmap saved = savedCloneIcon(clone.pkg);
        if (saved != null) iconPng = bitmapToPng(saved);
        // Same clone package + same signing key = installs over the old
        // clone and keeps its data/login.
        startCloneInternal(orig.pkg, orig.label, name, sources, iconPng,
                false, false, clone.pkg);
    }

    // ---- clone icon: gallery / preset ----
    private void pickIconImage() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, REQ_PICK_ICON);
        } catch (Throwable t) {
            Toast.makeText(this, L("Gallery খোলা গেল না",
                    "Couldn't open the gallery"), Toast.LENGTH_SHORT).show();
        }
    }

    private void onIconImagePicked(Uri uri) {
        new Thread(() -> {
            try {
                Bitmap raw;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    raw = BitmapFactory.decodeStream(in);
                }
                if (raw == null) throw new Exception("decode");
                Bitmap square = centerCropSquare(raw, 512);
                Bitmap rounded = roundedBitmap(square, 90);
                ui.post(() -> {
                    dialogIconBitmap = rounded;
                    if (dialogIconPreview != null) {
                        dialogIconPreview.setImageBitmap(rounded);
                    }
                });
            } catch (Throwable t) {
                ui.post(() -> Toast.makeText(this,
                        L("ছবিটা পড়া গেল না, অন্য ছবি বেছে নাও",
                                "Couldn't read that image, pick another"),
                        Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private Bitmap centerCropSquare(Bitmap src, int size) {
        int side = Math.min(src.getWidth(), src.getHeight());
        int x = (src.getWidth() - side) / 2;
        int y = (src.getHeight() - side) / 2;
        Bitmap cropped = Bitmap.createBitmap(src, x, y, side, side);
        return Bitmap.createScaledBitmap(cropped, size, size, true);
    }

    private Bitmap roundedBitmap(Bitmap src, int radius) {
        Bitmap out = Bitmap.createBitmap(src.getWidth(), src.getHeight(),
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        android.graphics.Path path = new android.graphics.Path();
        path.addRoundRect(new RectF(0, 0, src.getWidth(), src.getHeight()),
                radius, radius, android.graphics.Path.Direction.CW);
        canvas.clipPath(path);
        canvas.drawBitmap(src, 0, 0, paint);
        return out;
    }

    private byte[] bitmapToPng(Bitmap bmp) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.PNG, 100, bos);
        return bos.toByteArray();
    }

    private void showPresetIcons() {
        String name = dialogNameBox == null ? ""
                : dialogNameBox.getText().toString().trim();
        String letter = name.isEmpty() ? "C"
                : name.substring(0, 1).toUpperCase(Locale.US);
        int[] colors = {0xFF65A30D, 0xFF0D9488, 0xFF2563EB, 0xFF9333EA,
                0xFFEA580C, 0xFFDB2777, 0xFF111827, 0xFFB91C1C};
        String[] emojis = {"📱", "💬", "🎮", "📸", "🎵", "⭐", "❤️", "🔥"};
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(16), dp(8), dp(16), dp(8));
        wrap.addView(text(L("রঙ + অক্ষর (" + letter + "):",
                "Colour + letter (" + letter + "):"), 13, MUTED, true));
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        for (int color : colors) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(makePresetIcon(color, letter));
            iv.setPadding(dp(4), dp(4), dp(4), dp(4));
            iv.setOnClickListener(v -> {
                dialogIconBitmap = makePresetIcon(color, letter);
                if (dialogIconPreview != null) {
                    dialogIconPreview.setImageBitmap(dialogIconBitmap);
                }
                Toast.makeText(this, L("Icon বাছা হয়েছে",
                        "Icon selected"), Toast.LENGTH_SHORT).show();
            });
            row1.addView(iv, new LinearLayout.LayoutParams(dp(40), dp(40)));
        }
        wrap.addView(row1);
        wrap.addView(text(L("Emoji icon:", "Emoji icon:"), 13, MUTED, true));
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < emojis.length; i++) {
            String emoji = emojis[i];
            int color = colors[i % colors.length];
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(makePresetIcon(color, emoji));
            iv.setPadding(dp(4), dp(4), dp(4), dp(4));
            iv.setOnClickListener(v -> {
                dialogIconBitmap = makePresetIcon(color, emoji);
                if (dialogIconPreview != null) {
                    dialogIconPreview.setImageBitmap(dialogIconBitmap);
                }
                Toast.makeText(this, L("Icon বাছা হয়েছে",
                        "Icon selected"), Toast.LENGTH_SHORT).show();
            });
            row2.addView(iv, new LinearLayout.LayoutParams(dp(40), dp(40)));
        }
        wrap.addView(row2);
        new AlertDialog.Builder(this)
                .setTitle(L("🎨 Icon বেছে নাও", "🎨 Pick an icon"))
                .setView(wrap)
                .setPositiveButton(L("ঠিক আছে", "Done"), null)
                .show();
    }

    private Bitmap makePresetIcon(int color, String text) {
        int size = 512;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(color);
        canvas.drawRoundRect(new RectF(0, 0, size, size), 90, 90, bg);
        Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
        fg.setColor(Color.WHITE);
        fg.setTextAlign(Paint.Align.CENTER);
        fg.setTypeface(Typeface.DEFAULT_BOLD);
        fg.setTextSize(text.length() > 1 ? 230 : 280);
        Paint.FontMetrics fm = fg.getFontMetrics();
        float y = size / 2f - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(text, size / 2f, y, fg);
        return bmp;
    }

    private void saveCloneIcon(String pkg, byte[] png) {
        try {
            File dir = new File(getFilesDir(), "icons");
            if (!dir.isDirectory()) dir.mkdirs();
            try (FileOutputStream out = new FileOutputStream(
                    new File(dir, pkg + ".png"))) {
                out.write(png);
            }
        } catch (Throwable ignored) {}
    }

    private Bitmap savedCloneIcon(String pkg) {
        try {
            File f = new File(getFilesDir(), "icons/" + pkg + ".png");
            if (f.isFile()) return BitmapFactory.decodeFile(f.getAbsolutePath());
        } catch (Throwable ignored) {}
        return null;
    }

    // ---- clone lock (PIN / device fingerprint) ----
    private boolean isLocked(String pkg) {
        return prefs().contains("lock:" + pkg);
    }

    private String hashPin(String pin, String salt) {
        try {
            java.security.MessageDigest md =
                    java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((salt + ":" + pin)
                    .getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private boolean checkPin(String pkg, String pin) {
        String stored = prefs().getString("lock:" + pkg, "");
        String[] parts = stored.split(":", -1);
        return parts.length == 2 && hashPin(pin, parts[0]).equals(parts[1]);
    }

    private void toggleCloneLock(AppItem item) {
        if (isLocked(item.pkg)) {
            askPin(L("🔓 Lock খুলতে PIN দাও", "🔓 Enter PIN to remove lock"),
                    pin -> {
                        if (checkPin(item.pkg, pin)) {
                            prefs().edit().remove("lock:" + item.pkg).apply();
                            Toast.makeText(this, L("Lock খোলা হয়েছে",
                                    "Lock removed"), Toast.LENGTH_SHORT).show();
                            refreshList();
                        } else {
                            Toast.makeText(this, L("PIN ভুল",
                                    "Wrong PIN"), Toast.LENGTH_SHORT).show();
                        }
                    });
        } else {
            askPin(L("🔒 Clone-এর জন্য নতুন PIN বসাও (কমপক্ষে ৪ সংখ্যা)",
                            "🔒 Set a new PIN for this clone (at least 4 digits)"),
                    pin -> {
                        if (pin.length() < 4) {
                            Toast.makeText(this, L("PIN কমপক্ষে ৪ সংখ্যার হতে হবে",
                                    "PIN must be at least 4 digits"),
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        askPin(L("আবার একই PIN দাও", "Enter the same PIN again"),
                                pin2 -> {
                                    if (!pin.equals(pin2)) {
                                        Toast.makeText(this, L("দুই PIN মিলল না",
                                                "PINs don't match"),
                                                Toast.LENGTH_SHORT).show();
                                        return;
                                    }
                                    String salt = "" + System.nanoTime()
                                            + Math.random();
                                    prefs().edit().putString("lock:" + item.pkg,
                                            salt + ":" + hashPin(pin, salt))
                                            .apply();
                                    Toast.makeText(this,
                                            L("🔒 Lock বসেছে। Clonenix থেকে খুলতে PIN/fingerprint লাগবে।"
                                                            + " (Home screen shortcut/launcher থেকে সরাসরি খুললে"
                                                            + " এই lock কাজ করবে না — Android অন্য app-এর ভেতরে"
                                                            + " lock বসাতে দেয় না।)",
                                                    "🔒 Lock set. Opening from Clonenix will ask for"
                                                            + " PIN/fingerprint. (Opening directly from the"
                                                            + " launcher/shortcut bypasses it — Android doesn't"
                                                            + " let one app lock inside another.)"),
                                            Toast.LENGTH_LONG).show();
                                    refreshList();
                                });
                    });
        }
    }

    private interface PinCallback { void onPin(String pin); }

    private void askPin(String title, PinCallback callback) {
        EditText pinBox = new EditText(this);
        pinBox.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pinBox.setHint("PIN");
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(pinBox);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(wrap)
                .setPositiveButton(L("ঠিক আছে", "OK"), (d, w) ->
                        callback.onPin(pinBox.getText().toString().trim()))
                .setNegativeButton(L("বাদ দাও", "Cancel"), null)
                .show();
    }

    /** Open a clone, asking PIN/fingerprint first when locked. */
    private void openClone(AppItem item) {
        if (!isLocked(item.pkg)) {
            openApp(item.pkg);
            return;
        }
        EditText pinBox = new EditText(this);
        pinBox.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pinBox.setHint("PIN");
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(pinBox);
        new AlertDialog.Builder(this)
                .setTitle(L("🔒 Clone lock করা আছে", "🔒 This clone is locked"))
                .setMessage(L("PIN দাও, অথবা fingerprint / ফোনের PIN ব্যবহার করো।",
                        "Enter the PIN, or use fingerprint / phone PIN."))
                .setView(wrap)
                .setPositiveButton(L("খোলো", "Open"), (d, w) -> {
                    if (checkPin(item.pkg,
                            pinBox.getText().toString().trim())) {
                        openApp(item.pkg);
                    } else {
                        Toast.makeText(this, L("PIN ভুল", "Wrong PIN"),
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton(L("👆 Fingerprint", "👆 Fingerprint"),
                        (d, w) -> unlockWithDeviceCredential(item.pkg))
                .setNegativeButton(L("বাদ দাও", "Cancel"), null)
                .show();
    }

    private void unlockWithDeviceCredential(String pkg) {
        try {
            KeyguardManager km = (KeyguardManager)
                    getSystemService(Context.KEYGUARD_SERVICE);
            if (km == null || !km.isDeviceSecure()) {
                Toast.makeText(this, L("ফোনে fingerprint/PIN lock বসানো নেই",
                        "No fingerprint/PIN lock is set on this phone"),
                        Toast.LENGTH_LONG).show();
                return;
            }
            Intent i = km.createConfirmDeviceCredentialIntent(
                    L("Clone খুলতে যাচাই করো", "Verify to open the clone"),
                    L("Fingerprint বা ফোনের PIN দাও",
                            "Use fingerprint or phone PIN"));
            if (i == null) {
                Toast.makeText(this, L("যাচাই খোলা গেল না",
                        "Couldn't open verification"), Toast.LENGTH_SHORT).show();
                return;
            }
            pendingUnlockPkg = pkg;
            startActivityForResult(i, REQ_UNLOCK);
        } catch (Throwable t) {
            Toast.makeText(this, L("যাচাই খোলা গেল না",
                    "Couldn't open verification"), Toast.LENGTH_SHORT).show();
        }
    }

    // ---- permission viewer ----
    private void showPermissions(AppItem item) {
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            try {
                android.content.pm.PackageInfo pi = getPackageManager()
                        .getPackageInfo(item.pkg,
                                PackageManager.GET_PERMISSIONS);
                String[] perms = pi.requestedPermissions;
                int[] flags = pi.requestedPermissionsFlags;
                if (perms == null || perms.length == 0) {
                    sb.append(L("কোনো permission চায় না।",
                            "It requests no permissions."));
                } else {
                    for (int i = 0; i < perms.length; i++) {
                        boolean granted = flags != null && i < flags.length
                                && (flags[i] & android.content.pm.PackageInfo
                                        .REQUESTED_PERMISSION_GRANTED) != 0;
                        sb.append(granted ? "✅ " : "⬜ ")
                                .append(friendlyPermission(perms[i]))
                                .append("\n");
                    }
                    sb.append(L("\n✅ = দেওয়া আছে, ⬜ = দেওয়া নেই",
                            "\n✅ = granted, ⬜ = not granted"));
                }
            } catch (Throwable t) {
                sb.append(L("Permission পড়া গেল না।",
                        "Couldn't read permissions."));
            }
            String text = sb.toString();
            ui.post(() -> new AlertDialog.Builder(this)
                    .setTitle(L("🔐 Permission — ", "🔐 Permissions — ")
                            + item.label)
                    .setMessage(text)
                    .setPositiveButton(L("ঠিক আছে", "OK"), null)
                    .show());
        }).start();
    }

    private String friendlyPermission(String perm) {
        String name = perm.substring(perm.lastIndexOf('.') + 1);
        switch (name) {
            case "CAMERA": return L("📷 ক্যামেরা (CAMERA)", "📷 Camera (CAMERA)");
            case "RECORD_AUDIO": return L("🎤 মাইক্রোফোন (RECORD_AUDIO)",
                    "🎤 Microphone (RECORD_AUDIO)");
            case "ACCESS_FINE_LOCATION": case "ACCESS_COARSE_LOCATION":
                return L("📍 লোকেশন (" + name + ")", "📍 Location (" + name + ")");
            case "READ_CONTACTS": case "WRITE_CONTACTS":
                return L("👤 Contacts (" + name + ")", "👤 Contacts (" + name + ")");
            case "READ_EXTERNAL_STORAGE": case "WRITE_EXTERNAL_STORAGE":
            case "READ_MEDIA_IMAGES": case "READ_MEDIA_VIDEO":
            case "READ_MEDIA_AUDIO":
                return L("🖼️ ছবি/ফাইল (" + name + ")", "🖼️ Photos/files (" + name + ")");
            case "POST_NOTIFICATIONS":
                return L("🔔 Notification (POST_NOTIFICATIONS)",
                        "🔔 Notifications (POST_NOTIFICATIONS)");
            case "INTERNET": return L("🌐 Internet (INTERNET)",
                    "🌐 Internet (INTERNET)");
            case "CALL_PHONE": case "READ_PHONE_STATE":
                return L("📞 ফোন (" + name + ")", "📞 Phone (" + name + ")");
            case "SEND_SMS": case "READ_SMS": case "RECEIVE_SMS":
                return L("💬 SMS (" + name + ")", "💬 SMS (" + name + ")");
            default: return name;
        }
    }

    // ---- clone APK export/share ----
    private void exportCloneApk(AppItem item) {
        String[] options = {
                L("💾 Storage-এ save করো", "💾 Save to storage"),
                L("📤 Share করো", "📤 Share")};
        new AlertDialog.Builder(this)
                .setTitle(L("📤 Clone APK export", "📤 Export clone APK"))
                .setItems(options, (d, w) -> prepareExport(item, w == 1))
                .setNegativeButton(L("বাদ দাও", "Cancel"), null)
                .show();
    }

    private void prepareExport(AppItem item, boolean share) {
        Toast.makeText(this, L("APK তৈরি হচ্ছে…", "Preparing APK…"),
                Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                ApplicationInfo ai = getPackageManager()
                        .getApplicationInfo(item.pkg, 0);
                List<File> parts = new ArrayList<>();
                parts.add(new File(ai.sourceDir));
                if (ai.splitSourceDirs != null) {
                    for (String sp : ai.splitSourceDirs) parts.add(new File(sp));
                }
                File dir = new File(getCacheDir(), "export");
                deleteRecursively(dir);
                if (!dir.mkdirs()) throw new Exception("folder");
                String custom = cloneCustomName(item.pkg);
                String baseName = (custom.isEmpty() ? item.label : custom)
                        .replaceAll("[^A-Za-z0-9 _-]", "").trim();
                if (baseName.isEmpty()) baseName = "clone";
                File outFile;
                if (parts.size() == 1) {
                    outFile = new File(dir, baseName + ".apk");
                    copyFile(parts.get(0), outFile);
                } else {
                    outFile = new File(dir, baseName + "-split-apks.zip");
                    try (ZipOutputStream zos = new ZipOutputStream(
                            new FileOutputStream(outFile))) {
                        for (int i = 0; i < parts.size(); i++) {
                            zos.putNextEntry(new ZipEntry(
                                    "part" + i + ".apk"));
                            try (InputStream in = new FileInputStream(parts.get(i))) {
                                byte[] buf = new byte[1 << 16];
                                int n;
                                while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
                            }
                            zos.closeEntry();
                        }
                    }
                }
                final File exportFile = outFile;
                ui.post(() -> {
                    if (share) {
                        shareExportFile(exportFile);
                    } else {
                        pendingExportFile = exportFile;
                        try {
                            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                            i.addCategory(Intent.CATEGORY_OPENABLE);
                            i.setType(exportFile.getName().endsWith(".zip")
                                    ? "application/zip"
                                    : "application/vnd.android.package-archive");
                            i.putExtra(Intent.EXTRA_TITLE, exportFile.getName());
                            startActivityForResult(i, REQ_EXPORT);
                        } catch (Throwable t) {
                            Toast.makeText(this, L("Save খোলা গেল না",
                                    "Couldn't open save"), Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            } catch (Throwable t) {
                ui.post(() -> showError(L("APK export করা গেল না ("
                                + CloneEngine.describe(t) + ")",
                        "Couldn't export the APK ("
                                + CloneEngine.describe(t) + ")")));
            }
        }).start();
    }

    private void shareExportFile(File file) {
        try {
            Uri uri = Uri.parse("content://com.eshan.clonenix.export/"
                    + Uri.encode(file.getName()));
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(file.getName().endsWith(".zip") ? "application/zip"
                    : "application/vnd.android.package-archive");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i,
                    L("Clone APK share করো", "Share clone APK")));
        } catch (Throwable t) {
            Toast.makeText(this, L("Share খোলা গেল না",
                    "Couldn't open share"), Toast.LENGTH_SHORT).show();
        }
    }

    private void copyFile(File from, File to) throws Exception {
        try (InputStream in = new FileInputStream(from);
             OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private void copyFileToUri(File from, Uri uri) {
        new Thread(() -> {
            boolean ok = true;
            try (InputStream in = new FileInputStream(from);
                 OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new Exception("open");
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } catch (Throwable t) {
                ok = false;
            }
            boolean done = ok;
            ui.post(() -> Toast.makeText(this, done
                            ? L("✅ APK save হয়েছে", "✅ APK saved")
                            : L("Save করা গেল না", "Couldn't save"),
                    Toast.LENGTH_LONG).show());
        }).start();
    }


    // ---- history ----
    private void addHistory(String origLabel, String customName, String pkg) {
        try {
            String line = System.currentTimeMillis() + "|"
                    + (origLabel == null ? "" : origLabel.replace("|", " "))
                    + "|" + (customName == null ? "" : customName.replace("|", " "))
                    + "|" + pkg;
            String old = prefs().getString("clone_history", "");
            String updated = old.isEmpty() ? line : line + "\n" + old;
            String[] lines = updated.split("\n");
            if (lines.length > 100) {
                updated = String.join("\n",
                        java.util.Arrays.copyOf(lines, 100));
            }
            prefs().edit().putString("clone_history", updated).apply();
        } catch (Throwable ignored) {}
    }

    private void showHistory() {
        String hist = prefs().getString("clone_history", "");
        StringBuilder sb = new StringBuilder();
        if (hist.isEmpty()) {
            // Fall back to clone meta times for clones made before v1.2.0.
            for (AppItem it : allApps) {
                if (!it.isClone) continue;
                String meta = prefs().getString("clonemeta:" + it.pkg, "");
                String[] parts = meta.split("\n", -1);
                long when = 0;
                try {
                    when = parts.length > 3 ? Long.parseLong(parts[3]) : 0;
                } catch (Throwable ignored) {}
                sb.append(when > 0 ? formatDate(when) : "—")
                        .append("  ").append(it.label)
                        .append(" → ").append(cloneCustomName(it.pkg))
                        .append("\n");
            }
            if (sb.length() == 0) {
                sb.append(L("এখনো কোনো clone করা হয়নি।",
                        "No clones made yet."));
            }
        } else {
            for (String line : hist.split("\n")) {
                String[] p = line.split("\\|", -1);
                if (p.length < 4) continue;
                long when = 0;
                try { when = Long.parseLong(p[0]); } catch (Throwable ignored) {}
                sb.append(formatDate(when)).append("  ")
                        .append(p[1]).append(" → ").append(p[2])
                        .append("\n");
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(L("🕘 Clone history", "🕘 Clone history"))
                .setMessage(sb.toString().trim())
                .setPositiveButton(L("ঠিক আছে", "OK"), null)
                .show();
    }

    private String formatDate(long millis) {
        return new java.text.SimpleDateFormat("dd MMM yyyy, hh:mm a",
                Locale.US).format(new java.util.Date(millis));
    }

    // ---- force-stop all clones (as far as Android allows) ----
    private void forceStopAllClones() {
        List<AppItem> clones = new ArrayList<>();
        for (AppItem it : allApps) if (it.isClone) clones.add(it);
        if (clones.isEmpty()) {
            Toast.makeText(this, L("কোনো clone নেই", "No clones yet"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        android.app.ActivityManager am = (android.app.ActivityManager)
                getSystemService(Context.ACTIVITY_SERVICE);
        int killed = 0;
        if (am != null) {
            for (AppItem it : clones) {
                try {
                    am.killBackgroundProcesses(it.pkg);
                    killed++;
                } catch (Throwable ignored) {}
            }
        }
        String[] names = new String[clones.size()];
        for (int i = 0; i < clones.size(); i++) {
            String custom = cloneCustomName(clones.get(i).pkg);
            names[i] = "⚙️ " + (custom.isEmpty()
                    ? clones.get(i).label : custom)
                    + L(" — App info খুলে Force stop করো",
                            " — open App info to Force stop");
        }
        new AlertDialog.Builder(this)
                .setTitle(L("⏹️ সব clone বন্ধ", "⏹️ Stop all clones"))
                .setMessage(L(killed + "টা clone-এর background process বন্ধ করা হয়েছে।"
                                + "\n\nপুরোপুরি Force stop Android অন্য app-কে করতে দেয় না"
                                + " (system permission লাগে)। নিচে যেকোনোটায় tap করে"
                                + " App info থেকে Force stop চাপলেই পুরোপুরি বন্ধ হবে।",
                        "Background processes of " + killed + " clone(s) were killed."
                                + "\n\nA full Force stop needs system permission Android"
                                + " doesn't give other apps. Tap any clone below and press"
                                + " Force stop in App info to stop it completely."))
                .setItems(names, (d, w) -> openAppInfo(clones.get(w).pkg))
                .setNegativeButton(L("ঠিক আছে", "OK"), null)
                .show();
    }

    // ---- backup / restore ----
    private void startBackup() {
        try {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/zip");
            i.putExtra(Intent.EXTRA_TITLE, "clonenix-backup.zip");
            startActivityForResult(i, REQ_BACKUP);
        } catch (Throwable t) {
            Toast.makeText(this, L("Backup খোলা গেল না",
                    "Couldn't start backup"), Toast.LENGTH_SHORT).show();
        }
    }

    private void writeBackup(Uri uri) {
        Toast.makeText(this, L("Backup হচ্ছে…", "Backing up…"),
                Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String error = null;
            try {
                JSONObject root = new JSONObject();
                root.put("app", "Clonenix");
                root.put("version", VERSION);
                root.put("lang_en", english());
                root.put("theme_dark", prefs().getBoolean("theme_dark", true));
                root.put("theme_accent", prefs().getInt("theme_accent", 1));
                JSONArray favs = new JSONArray();
                for (String f : favPkgs()) favs.put(f);
                root.put("favourites", favs);
                root.put("history", prefs().getString("clone_history", ""));
                JSONArray clones = new JSONArray();
                List<AppItem> cloneItems = new ArrayList<>();
                for (AppItem it : allApps) if (it.isClone) cloneItems.add(it);
                try (OutputStream raw = getContentResolver()
                        .openOutputStream(uri);
                     ZipOutputStream zos = new ZipOutputStream(raw)) {
                    if (raw == null) throw new Exception("open");
                    for (AppItem it : cloneItems) {
                        JSONObject c = new JSONObject();
                        c.put("pkg", it.pkg);
                        c.put("label", it.label);
                        c.put("meta", prefs().getString(
                                "clonemeta:" + it.pkg, ""));
                        String lock = prefs().getString("lock:" + it.pkg, "");
                        if (!lock.isEmpty()) c.put("lock", lock);
                        ApplicationInfo ai = getPackageManager()
                                .getApplicationInfo(it.pkg, 0);
                        List<File> parts = new ArrayList<>();
                        parts.add(new File(ai.sourceDir));
                        if (ai.splitSourceDirs != null) {
                            for (String sp : ai.splitSourceDirs) {
                                parts.add(new File(sp));
                            }
                        }
                        JSONArray partNames = new JSONArray();
                        for (int i = 0; i < parts.size(); i++) {
                            String entry = "clones/" + it.pkg + "/part" + i + ".apk";
                            partNames.put(entry);
                            zos.putNextEntry(new ZipEntry(entry));
                            try (InputStream in = new FileInputStream(parts.get(i))) {
                                byte[] buf = new byte[1 << 16];
                                int n;
                                while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
                            }
                            zos.closeEntry();
                        }
                        c.put("parts", partNames);
                        File iconFile = new File(getFilesDir(),
                                "icons/" + it.pkg + ".png");
                        if (iconFile.isFile()) {
                            String entry = "icons/" + it.pkg + ".png";
                            c.put("icon", entry);
                            zos.putNextEntry(new ZipEntry(entry));
                            try (InputStream in = new FileInputStream(iconFile)) {
                                byte[] buf = new byte[8192];
                                int n;
                                while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
                            }
                            zos.closeEntry();
                        }
                        clones.put(c);
                    }
                    root.put("clones", clones);
                    zos.putNextEntry(new ZipEntry("clonenix-backup.json"));
                    zos.write(root.toString(2).getBytes("UTF-8"));
                    zos.closeEntry();
                }
            } catch (Throwable t) {
                error = CloneEngine.describe(t);
            }
            String err = error;
            ui.post(() -> {
                if (err == null) {
                    new AlertDialog.Builder(this)
                            .setTitle(L("✅ Backup হয়েছে", "✅ Backup done"))
                            .setMessage(L("Clone-গুলোর APK, নাম/icon, lock, favorite"
                                            + " আর settings backup হয়েছে।"
                                            + "\n\n⚠️ Clone-এর ভেতরের data/login backup করা"
                                            + " যায় না — Android প্রতিটা app-এর data"
                                            + " আলাদা sandbox-এ আটকে রাখে, অন্য app তা"
                                            + " পড়তে পারে না (root ছাড়া)। Restore করলে"
                                            + " clone আবার install হবে, কিন্তু ভেতরে নতুন"
                                            + " করে login করতে হবে।",
                                    "Clone APKs, names/icons, locks, favourites and"
                                            + " settings were backed up."
                                            + "\n\n⚠️ Data/login inside clones can't be backed"
                                            + " up — Android sandboxes each app's data and no"
                                            + " other app can read it (without root). Restoring"
                                            + " reinstalls the clones; you'll log in again inside."))
                            .setPositiveButton(L("ঠিক আছে", "OK"), null)
                            .show();
                } else {
                    showError(L("Backup করা গেল না (" + err + ")",
                            "Backup failed (" + err + ")"));
                }
            });
        }).start();
    }

    private void startRestore() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/zip");
            startActivityForResult(i, REQ_RESTORE);
        } catch (Throwable t) {
            Toast.makeText(this, L("Restore খোলা গেল না",
                    "Couldn't start restore"), Toast.LENGTH_SHORT).show();
        }
    }

    private void readRestore(Uri uri) {
        Toast.makeText(this, L("Backup পড়ছি…", "Reading backup…"),
                Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String error = null;
            List<RestoreItem> items = new ArrayList<>();
            try {
                File dir = new File(getCacheDir(), "restore");
                deleteRecursively(dir);
                if (!dir.mkdirs()) throw new Exception("folder");
                String json = null;
                try (InputStream raw = getContentResolver().openInputStream(uri);
                     ZipInputStream zis = new ZipInputStream(raw)) {
                    if (raw == null) throw new Exception("open");
                    ZipEntry entry;
                    byte[] buf = new byte[1 << 16];
                    while ((entry = zis.getNextEntry()) != null) {
                        String name = entry.getName();
                        if (name.contains("..")) continue;
                        File out = new File(dir, name);
                        if (entry.isDirectory()) {
                            out.mkdirs();
                            continue;
                        }
                        File parent = out.getParentFile();
                        if (parent != null && !parent.isDirectory()) {
                            parent.mkdirs();
                        }
                        try (OutputStream os = new FileOutputStream(out)) {
                            int n;
                            while ((n = zis.read(buf)) > 0) os.write(buf, 0, n);
                        }
                        if (name.equals("clonenix-backup.json")) {
                            json = new String(readFileBytes(out), "UTF-8");
                        }
                    }
                }
                if (json == null) throw new Exception("not a Clonenix backup");
                JSONObject root = new JSONObject(json);
                SharedPreferences.Editor ed = prefs().edit();
                ed.putBoolean("lang_en", root.optBoolean("lang_en", english()));
                ed.putBoolean("theme_dark",
                        root.optBoolean("theme_dark", true));
                ed.putInt("theme_accent", root.optInt("theme_accent", 0));
                JSONArray favs = root.optJSONArray("favourites");
                if (favs != null) {
                    Set<String> set = new HashSet<>();
                    for (int i = 0; i < favs.length(); i++) {
                        set.add(favs.optString(i));
                    }
                    ed.putStringSet("fav_pkgs", set);
                }
                String hist = root.optString("history", "");
                if (!hist.isEmpty()) ed.putString("clone_history", hist);
                JSONArray clones = root.optJSONArray("clones");
                if (clones != null) {
                    for (int i = 0; i < clones.length(); i++) {
                        JSONObject c = clones.getJSONObject(i);
                        RestoreItem item = new RestoreItem();
                        item.pkg = c.optString("pkg");
                        item.label = c.optString("label", item.pkg);
                        String meta = c.optString("meta", "");
                        String[] parts = meta.split("\n", -1);
                        item.origPkg = parts.length > 0 ? parts[0] : "";
                        item.customName = parts.length > 2 ? parts[2] : "";
                        ed.putString("clonemeta:" + item.pkg, meta);
                        String lock = c.optString("lock", "");
                        if (!lock.isEmpty()) {
                            ed.putString("lock:" + item.pkg, lock);
                        }
                        item.files = new ArrayList<>();
                        JSONArray partNames = c.optJSONArray("parts");
                        if (partNames != null) {
                            for (int j = 0; j < partNames.length(); j++) {
                                File f = new File(dir, partNames.optString(j));
                                if (f.isFile()) item.files.add(f);
                            }
                        }
                        String iconEntry = c.optString("icon", "");
                        if (!iconEntry.isEmpty()) {
                            File iconFile = new File(dir, iconEntry);
                            if (iconFile.isFile()) {
                                saveCloneIcon(item.pkg, readFileBytes(iconFile));
                            }
                        }
                        if (!item.files.isEmpty()) items.add(item);
                    }
                }
                ed.apply();
            } catch (Throwable t) {
                error = CloneEngine.describe(t);
            }
            String err = error;
            ui.post(() -> {
                if (err != null) {
                    showError(L("এই ফাইলটা Clonenix backup হিসেবে পড়া গেল না ("
                                    + err + ")",
                            "Couldn't read this as a Clonenix backup ("
                                    + err + ")"));
                    return;
                }
                buildUi();
                loadApps();
                if (items.isEmpty()) {
                    Toast.makeText(this, L("Settings restore হয়েছে, কোনো clone ছিল না",
                            "Settings restored; there were no clones"),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                restoreQueue.clear();
                restoreQueue.addAll(items);
                Toast.makeText(this, L(items.size()
                                + "টা clone একে একে install হবে — প্রতিটার install confirm করো",
                        items.size() + " clone(s) will install one by one — confirm each"),
                        Toast.LENGTH_LONG).show();
                installNextRestore();
            });
        }).start();
    }

    private byte[] readFileBytes(File f) throws Exception {
        try (InputStream in = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private void installNextRestore() {
        if (restoreQueue.isEmpty()) {
            Toast.makeText(this, L("✅ Restore শেষ", "✅ Restore finished"),
                    Toast.LENGTH_LONG).show();
            loadApps();
            CloneWidgetProvider.updateAll(this);
            return;
        }
        RestoreItem item = restoreQueue.remove(0);
        pendingClonePkg = item.pkg;
        pendingCloneLabel = item.label;
        pendingOrigPkg = item.origPkg;
        pendingCustomName = item.customName;
        pendingIconPng = null;
        pendingAutoShortcut = false;
        pendingNameApplied = false;
        pendingIconStatus = 0;
        pendingHidden = false;
        String meta = prefs().getString("clonemeta:" + item.pkg, "");
        String[] parts = meta.split("\n", -1);
        pendingLaunchClass = parts.length > 5 ? parts[5] : "";
        try {
            pendingOrigVersion = parts.length > 4
                    ? Long.parseLong(parts[4]) : 0;
        } catch (Throwable ignored) {
            pendingOrigVersion = 0;
        }
        afterInstall = this::installNextRestore;
        cloning = true;
        progressDialog = new ProgressDialog(this);
        progressDialog.setTitle(L("Restore হচ্ছে…", "Restoring…"));
        progressDialog.setMessage(item.label);
        progressDialog.setCancelable(false);
        progressDialog.show();
        new Thread(() -> {
            try {
                installSession(item.files, item.pkg);
            } catch (Throwable t) {
                ui.post(() -> {
                    finishCloning();
                    Toast.makeText(this, item.label + ": "
                                    + CloneEngine.describe(t),
                            Toast.LENGTH_LONG).show();
                    runAfterInstall();
                });
            }
        }).start();
    }

    // ---- notification marks ----
    private void enableNotificationMarks() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{
                    "android.permission.POST_NOTIFICATIONS"}, 99);
        }
        try {
            startActivity(new Intent(
                    "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
            Toast.makeText(this, L("তালিকা থেকে Clonenix-কে Allow করো — তাহলে"
                            + " কোন clone থেকে notification এলো Clonenix আলাদা"
                            + " করে চিহ্ন দিয়ে জানাবে",
                    "Allow Clonenix in the list — then it will mark which"
                            + " clone each notification came from"),
                    Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, L("Settings খোলা গেল না",
                    "Couldn't open Settings"), Toast.LENGTH_SHORT).show();
        }
    }

    private void showNotificationLog() {
        String log = prefs().getString("notif_log", "");
        StringBuilder sb = new StringBuilder();
        if (log.isEmpty()) {
            sb.append(L("এখনো কোনো clone notification ধরা পড়েনি।"
                            + "\n\nSettings থেকে \"Notification চিহ্ন\" চালু করে"
                            + " Clonenix-কে Allow করতে হবে। Clone-এর নিজের নাম/icon"
                            + " থাকায় notification-এ এমনিতেই কোন clone বোঝা যায়;"
                            + " এই feature তার ওপর Clonenix-এর আলাদা চিহ্ন যোগ করে।",
                    "No clone notifications captured yet."
                            + "\n\nEnable \"Notification marks\" in Settings and allow"
                            + " Clonenix. Since clones have their own name/icon, the"
                            + " notification already shows which clone it is; this adds"
                            + " an extra Clonenix mark on top."));
        } else {
            for (String line : log.split("\n")) {
                String[] p = line.split("\\|", -1);
                if (p.length < 3) continue;
                long when = 0;
                try { when = Long.parseLong(p[0]); } catch (Throwable ignored) {}
                sb.append("🔔 ").append(formatDate(when)).append("\n")
                        .append(p[1]).append(": ").append(p[2]).append("\n\n");
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(L("🔔 Clone notification", "🔔 Clone notifications"))
                .setMessage(sb.toString().trim())
                .setPositiveButton(L("ঠিক আছে", "OK"), null)
                .show();
    }

    // ---- decoy calculator ----
    private boolean decoyEnabled() {
        return prefs().getBoolean("decoy_enabled", false)
                && prefs().contains("decoy_pin");
    }

    private void setupDecoy() {
        if (decoyEnabled()) {
            String[] options = {
                    L("🔢 গোপন PIN বদলাও", "🔢 Change secret PIN"),
                    L("❌ Decoy calculator বন্ধ করো", "❌ Turn off decoy calculator")};
            new AlertDialog.Builder(this)
                    .setTitle(L("🧮 Decoy calculator চালু আছে",
                            "🧮 Decoy calculator is on"))
                    .setMessage(L("Clonenix খুললে calculator দেখাবে। গোপন PIN লিখে"
                                    + " = চাপলেই আসল Clonenix খুলবে।",
                            "Opening Clonenix shows a calculator. Type the secret"
                                    + " PIN and press = to open the real Clonenix."))
                    .setItems(options, (d, w) -> {
                        if (w == 0) askDecoyPin();
                        else {
                            prefs().edit().putBoolean("decoy_enabled", false)
                                    .remove("decoy_pin").apply();
                            Toast.makeText(this, L("Decoy বন্ধ হয়েছে",
                                    "Decoy turned off"), Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNegativeButton(L("বাদ দাও", "Cancel"), null)
                    .show();
        } else {
            new AlertDialog.Builder(this)
                    .setTitle(L("🧮 Decoy calculator", "🧮 Decoy calculator"))
                    .setMessage(L("চালু করলে Clonenix খুললে সাধারণ calculator দেখাবে।"
                                    + " গোপন PIN লিখে = চাপলেই আসল Clonenix খুলবে।"
                                    + "\n\nPIN ভুলে গেলে app data clear করা ছাড়া উপায়"
                                    + " থাকবে না — PIN মনে রেখো!",
                            "When on, opening Clonenix shows a plain calculator."
                                    + " Type the secret PIN and press = for the real Clonenix."
                                    + "\n\nIf you forget the PIN, only clearing app data"
                                    + " will get you back in — remember it!"))
                    .setPositiveButton(L("PIN বসাও", "Set PIN"),
                            (d, w) -> askDecoyPin())
                    .setNegativeButton(L("বাদ দাও", "Cancel"), null)
                    .show();
        }
    }

    private void askDecoyPin() {
        askPin(L("🧮 গোপন PIN বসাও (কমপক্ষে ৪ সংখ্যা)",
                        "🧮 Set the secret PIN (at least 4 digits)"),
                pin -> {
                    if (pin.length() < 4) {
                        Toast.makeText(this, L("PIN কমপক্ষে ৪ সংখ্যার হতে হবে",
                                "PIN must be at least 4 digits"),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    askPin(L("আবার একই PIN দাও", "Enter the same PIN again"),
                            pin2 -> {
                                if (!pin.equals(pin2)) {
                                    Toast.makeText(this, L("দুই PIN মিলল না",
                                            "PINs don't match"),
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                String salt = "" + System.nanoTime()
                                        + Math.random();
                                prefs().edit()
                                        .putBoolean("decoy_enabled", true)
                                        .putString("decoy_pin",
                                                salt + ":" + hashPin(pin, salt))
                                        .apply();
                                Toast.makeText(this, L("🧮 Decoy চালু হয়েছে —"
                                                + " পরের বার Clonenix খুললে calculator দেখাবে",
                                        "🧮 Decoy is on — next time Clonenix opens"
                                                + " as a calculator"),
                                        Toast.LENGTH_LONG).show();
                            });
                });
    }

    private boolean checkDecoyPin(String pin) {
        String stored = prefs().getString("decoy_pin", "");
        String[] parts = stored.split(":", -1);
        return parts.length == 2 && hashPin(pin, parts[0]).equals(parts[1]);
    }

    private String calcDisplay = "";
    private double calcAcc = 0;
    private String calcOp = "";
    private boolean calcFresh = true;

    private void showCalculator() {
        calcDisplay = "";
        calcAcc = 0;
        calcOp = "";
        calcFresh = true;
        LinearLayout rootCalc = new LinearLayout(this);
        rootCalc.setOrientation(LinearLayout.VERTICAL);
        rootCalc.setBackgroundColor(Color.parseColor("#111318"));
        rootCalc.setPadding(dp(20), dp(40), dp(20), dp(20));
        TextView display = new TextView(this);
        display.setText("0");
        display.setTextSize(44);
        display.setTextColor(Color.WHITE);
        display.setGravity(Gravity.END);
        display.setPadding(0, dp(30), 0, dp(30));
        rootCalc.addView(display);
        String[][] keys = {
                {"C", "÷", "×", "⌫"},
                {"7", "8", "9", "-"},
                {"4", "5", "6", "+"},
                {"1", "2", "3", "="},
                {"0", ".", "", ""}};
        for (String[] rowKeys : keys) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (String key : rowKeys) {
                Button b = new Button(this);
                b.setText(key);
                b.setTextSize(22);
                b.setTextColor(Color.WHITE);
                b.setBackground(rounded(Color.parseColor("#23262E"), 18));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, dp(72), 1f);
                lp.setMargins(dp(5), dp(5), dp(5), dp(5));
                if (key.equals("0")) lp.weight = 2.1f;
                b.setOnClickListener(v -> onCalcKey(key, display));
                row.addView(b, lp);
            }
            rootCalc.addView(row);
        }
        setContentView(rootCalc);
    }

    private void onCalcKey(String key, TextView display) {
        try {
            if (key.isEmpty()) return;
            if (key.equals("C")) {
                calcDisplay = "";
                calcAcc = 0;
                calcOp = "";
                calcFresh = true;
                display.setText("0");
                return;
            }
            if (key.equals("⌫")) {
                if (!calcDisplay.isEmpty()) {
                    calcDisplay = calcDisplay.substring(
                            0, calcDisplay.length() - 1);
                }
                display.setText(calcDisplay.isEmpty() ? "0" : calcDisplay);
                return;
            }
            if (key.equals("=")) {
                // Secret PIN + "=" opens the real Clonenix.
                if (checkDecoyPin(calcDisplay)) {
                    decoyUnlocked = true;
                    buildUi();
                    checkRemoteSwitch();
                    handleOpenIntent(getIntent());
                    return;
                }
                double value = calcDisplay.isEmpty() ? 0
                        : Double.parseDouble(calcDisplay);
                double result = applyCalc(calcAcc, value, calcOp);
                calcDisplay = formatCalc(result);
                calcAcc = result;
                calcOp = "";
                calcFresh = true;
                display.setText(calcDisplay);
                return;
            }
            if (key.equals("+") || key.equals("-")
                    || key.equals("×") || key.equals("÷")) {
                double value = calcDisplay.isEmpty() ? calcAcc
                        : Double.parseDouble(calcDisplay);
                if (!calcOp.isEmpty() && !calcFresh) {
                    value = applyCalc(calcAcc, value, calcOp);
                    display.setText(formatCalc(value));
                }
                calcAcc = value;
                calcOp = key;
                calcDisplay = "";
                calcFresh = true;
                return;
            }
            // digit or dot
            if (calcFresh && calcOp.isEmpty()) {
                calcDisplay = "";
            }
            calcFresh = false;
            if (key.equals(".") && calcDisplay.contains(".")) return;
            calcDisplay += key;
            display.setText(calcDisplay);
        } catch (Throwable ignored) {
            display.setText("Error");
            calcDisplay = "";
            calcAcc = 0;
            calcOp = "";
            calcFresh = true;
        }
    }

    private double applyCalc(double a, double b, String op) {
        switch (op) {
            case "+": return a + b;
            case "-": return a - b;
            case "×": return a * b;
            case "÷": return b == 0 ? 0 : a / b;
            default: return b;
        }
    }

    private String formatCalc(double v) {
        if (v == Math.floor(v) && Math.abs(v) < 1e15) {
            return "" + (long) v;
        }
        return String.format(Locale.US, "%.8f", v)
                .replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    // ---- settings ----
    private void showSettings() {
        boolean dark = prefs().getBoolean("theme_dark", true);
        int accent = prefs().getInt("theme_accent", 1);
        String accentName = english()
                ? ACCENT_NAMES_EN[Math.max(0, Math.min(accent, 5))]
                : ACCENT_NAMES_BN[Math.max(0, Math.min(accent, 5))];
        String[] options = {
                L("🌐 ভাষা: বাংলা → English", "🌐 Language: English → বাংলা"),
                dark ? L("☀️ Light theme করো", "☀️ Switch to light theme")
                        : L("🌙 Dark theme করো", "🌙 Switch to dark theme"),
                L("🎨 Theme রঙ: ", "🎨 Theme colour: ") + accentName,
                L("💾 Clone backup করো", "💾 Back up clones"),
                L("♻️ Backup restore করো", "♻️ Restore backup"),
                L("🕘 Clone history", "🕘 Clone history"),
                L("🔔 Notification চিহ্ন চালু করো", "🔔 Enable notification marks"),
                L("🔔 Clone notification তালিকা", "🔔 Clone notification list"),
                L("⏹️ সব clone বন্ধ করো", "⏹️ Stop all clones"),
                L("💾 Storage হিসাবের permission (data size)",
                        "💾 Storage permission (exact data size)"),
                L("🧮 Decoy calculator", "🧮 Decoy calculator"),
                L("ℹ️ Clonenix সম্পর্কে / সীমাবদ্ধতা",
                        "ℹ️ About Clonenix / limits")};
        new AlertDialog.Builder(this)
                .setTitle(L("⚙️ Settings", "⚙️ Settings"))
                .setItems(options, (d, w) -> {
                    switch (w) {
                        case 0:
                            prefs().edit().putBoolean("lang_en", !english())
                                    .apply();
                            buildUi();
                            loadApps();
                            break;
                        case 1:
                            prefs().edit().putBoolean("theme_dark", !dark)
                                    .apply();
                            buildUi();
                            loadApps();
                            break;
                        case 2: showAccentPicker(); break;
                        case 3: startBackup(); break;
                        case 4: startRestore(); break;
                        case 5: showHistory(); break;
                        case 6: enableNotificationMarks(); break;
                        case 7: showNotificationLog(); break;
                        case 8: forceStopAllClones(); break;
                        case 9: openUsageAccessSettings(); break;
                        case 10: setupDecoy(); break;
                        case 11: showAbout(); break;
                    }
                })
                .setNegativeButton(L("বন্ধ করো", "Close"), null)
                .show();
    }

    private void showAccentPicker() {
        String[] names = english() ? ACCENT_NAMES_EN : ACCENT_NAMES_BN;
        new AlertDialog.Builder(this)
                .setTitle(L("🎨 Theme রঙ বেছে নাও", "🎨 Pick a theme colour"))
                .setItems(names, (d, w) -> {
                    prefs().edit().putInt("theme_accent", w).apply();
                    buildUi();
                    loadApps();
                })
                .setNegativeButton(L("বাদ দাও", "Cancel"), null)
                .show();
    }

    private void openUsageAccessSettings() {
        try {
            startActivity(new Intent(
                    Settings.ACTION_USAGE_ACCESS_SETTINGS));
            Toast.makeText(this, L("তালিকা থেকে Clonenix-কে Allow করো — তাহলে"
                            + " প্রতিটা clone-এর আসল data size দেখাবে",
                    "Allow Clonenix in the list — then each clone's exact"
                            + " data size will show"), Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, L("Settings খোলা গেল না",
                    "Couldn't open Settings"), Toast.LENGTH_SHORT).show();
        }
    }

    private void showAbout() {
        new AlertDialog.Builder(this)
                .setTitle("Clonenix v" + VERSION)
                .setMessage(L("পুরনো ধাঁচের app cloner — যেকোনো app-এর দ্বিতীয় copy,"
                                + " আলাদা account/data, নিজের নাম/icon নিয়ে।"
                                + "\n\nসীমাবদ্ধতা (Android-এর নিয়ম):"
                                + "\n• Clone-এ Play Store update আসে না"
                                + "\n• Banking / Play Integrity app clone-এ নাও চলতে পারে"
                                + "\n• Clone-এর ভেতরের data backup করা যায় না (sandbox)"
                                + "\n• Clone lock শুধু Clonenix থেকে খুললে কাজ করে"
                                + "\n• Hidden clone Settings > Apps-এ দেখা যায়"
                                + "\n• Force stop পুরোপুরি system-এর হাতে",
                        "Old-style app cloner — a second copy of any app, with"
                                + " separate account/data and its own name/icon."
                                + "\n\nLimits (Android rules):"
                                + "\n• Clones don't get Play Store updates"
                                + "\n• Banking / Play Integrity apps may refuse clones"
                                + "\n• Data inside clones can't be backed up (sandbox)"
                                + "\n• Clone lock works when opening from Clonenix"
                                + "\n• Hidden clones still show in Settings > Apps"
                                + "\n• Full Force stop belongs to the system"))
                .setPositiveButton(L("ঠিক আছে", "OK"), null)
                .show();
    }

}
