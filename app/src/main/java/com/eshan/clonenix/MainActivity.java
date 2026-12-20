package com.eshan.clonenix;

import android.app.Activity;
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
import java.util.Locale;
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
    private static final String VERSION = "1.1.0";
    private static final int REQ_PICK_APK = 42;

    private static final int BG = Color.parseColor("#0C0F13");
    private static final int CARD = Color.parseColor("#171C22");
    private static final int INK = Color.parseColor("#F4F7F5");
    private static final int MUTED = Color.parseColor("#9AA7A0");
    private static final int ACCENT = Color.parseColor("#A3E635");
    private static final int TEAL = Color.parseColor("#2DD4BF");
    private static final int DANGER = Color.parseColor("#E5484D");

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
    private EditText searchBox;

    private static final class AppItem {
        String label, pkg;
        long size;
        int splits;
        Drawable icon;
        boolean isClone;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            buildUi();
            checkRemoteSwitch();
        } catch (Throwable t) {
            Toast.makeText(this, "Clonenix খুলতে সমস্যা হয়েছে", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Reflect installs/uninstalls done outside the app.
        if (!allApps.isEmpty() && !cloning
                && !prefs().getBoolean("remote_disabled", false)) {
            loadApps();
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

    private void buildUi() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(18), dp(16), dp(8));

        TextView title = text("👥 Clonenix", 26, INK, true);
        root.addView(title);
        TextView sub = text("যেকোনো app-এর দ্বিতীয় copy — আলাদা account, আলাদা data",
                13, MUTED, false);
        sub.setPadding(0, dp(2), 0, dp(12));
        root.addView(sub);

        EditText search = new EditText(this);
        searchBox = search;
        search.setHint("App খুঁজো… (Search apps)");
        search.setHintTextColor(MUTED);
        search.setTextColor(INK);
        search.setSingleLine(true);
        search.setBackground(rounded(CARD, 14));
        search.setPadding(dp(14), dp(12), dp(14), dp(12));
        root.addView(search, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(10), 0, 0);
        Button apkBtn = smallBtn("📦 APK থেকে clone");
        apkBtn.setOnClickListener(v -> pickApkFile());
        clonesBtn = smallBtn("👥 আমার Clone");
        clonesBtn.setOnClickListener(v -> {
            showingClones = !showingClones;
            refreshList();
        });
        sortBtn = smallBtn("⇅ নাম অনুযায়ী");
        sortBtn.setOnClickListener(v -> {
            sortMode = (sortMode + 1) % 4;
            refreshList();
        });
        btnRow.addView(apkBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f));
        LinearLayout.LayoutParams mid = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mid.setMargins(dp(8), 0, dp(8), 0);
        btnRow.addView(clonesBtn, mid);
        btnRow.addView(sortBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(btnRow);

        statusView = text("App list লোড হচ্ছে…", 13, MUTED, false);
        statusView.setPadding(dp(2), dp(10), dp(2), dp(6));
        root.addView(statusView);

        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(dp(8));
        adapter = new AppAdapter();
        listView.setAdapter(adapter);
        root.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView foot = text("Clonenix v" + VERSION
                + " • Clone-এ Play Store update আসবে না", 11, MUTED, false);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, dp(8), 0, dp(4));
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
                if (item != null) {
                    if (item.isClone) showCloneActions(item);
                    else showCloneDialog(item);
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
    }

    private Button smallBtn(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(12);
        b.setTextColor(INK);
        b.setAllCaps(false);
        b.setBackground(rounded(CARD, 12));
        b.setPadding(dp(6), dp(8), dp(6), dp(8));
        return b;
    }

    private void refreshList() {
        if (adapter == null) return;
        adapter.filter(searchBox == null ? "" : searchBox.getText().toString());
        int cloneCount = 0;
        for (AppItem it : allApps) if (it.isClone) cloneCount++;
        if (clonesBtn != null) {
            clonesBtn.setText(showingClones
                    ? "📱 সব app" : "👥 আমার Clone (" + cloneCount + ")");
            clonesBtn.setTextColor(showingClones ? ACCENT : INK);
        }
        if (sortBtn != null) {
            sortBtn.setText(sortMode == 0 ? "⇅ নাম অনুযায়ী"
                    : sortMode == 1 ? "⇅ বড় আগে"
                    : sortMode == 2 ? "⇅ ছোট আগে" : "⇅ Clone আগে");
        }
        if (statusView != null && !allApps.isEmpty()) {
            long free = freeBytes(getCacheDir());
            statusView.setText(showingClones
                    ? cloneCount + "টা clone আছে — tap করলে খোলা/uninstall করা যাবে"
                    : allApps.size() + "টা app — যেটা clone করবে সেটায় tap করো"
                            + (free > 0 ? " • খালি জায়গা " + fmtSize(free) : ""));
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
        TextView t = text("⛔ Clonenix বন্ধ আছে", 22, INK, true);
        t.setPadding(0, dp(40), 0, dp(10));
        root.addView(t);
        root.addView(text(msg == null || msg.isEmpty()
                ? "এই app-টা আপাতত বন্ধ রাখা হয়েছে।" : msg, 15, MUTED, false));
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
                List<ApplicationInfo> infos = pm.getInstalledApplications(0);
                for (ApplicationInfo ai : infos) {
                    try {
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
                            for (String s : ai.splitSourceDirs) size += fileSize(s);
                        }
                        it.size = size;
                        it.isClone = prefs().contains("clone:" + ai.packageName);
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
                row.setBackground(rounded(CARD, 16));
                row.setPadding(dp(12), dp(10), dp(12), dp(10));
                icon = new ImageView(MainActivity.this);
                row.addView(icon, new LinearLayout.LayoutParams(dp(46), dp(46)));
                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(dp(12), 0, 0, 0);
                name = text("", 16, INK, true);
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
                name.setText(custom.isEmpty()
                        ? it.label + (it.isClone ? "  (clone)" : "")
                        : custom + "  (clone)");
                meta.setText(it.pkg + " • " + fmtSize(it.size)
                        + (it.splits > 0 ? " • " + (it.splits + 1) + "টা অংশ (split)" : ""));
                arrow.setText(it.isClone ? "খোলো ›" : "Clone ›");
                arrow.setTextColor(it.isClone ? TEAL : ACCENT);
            }
            return row;
        }
    }

    // ------------------------------------------------------ cloning

    private void showCloneDialog(AppItem item) {
        if (cloning) {
            Toast.makeText(this, "একটা clone চলছে, একটু অপেক্ষা করো",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        int existing = countClonesOf(item.pkg, item.label);
        String msg = item.label + "\n" + item.pkg + " • " + fmtSize(item.size)
                + (item.splits > 0 ? " • split app (" + (item.splits + 1) + "টা অংশ)" : "")
                + (existing > 0
                        ? "\n\nএই app-এর আগেই " + existing + "টা clone আছে — "
                                + "এটা হবে Clone " + (existing + 1)
                        : "")
                + "\n\nClone-টা পাশাপাশি install হবে, নিজের আলাদা data/login নিয়ে।"
                + "\nনিচে clone-এর নিজের নাম দিতে পারো — home screen shortcut-এ "
                + "ওই নামই দেখাবে।"
                + "\n\n⚠️ জেনে রাখো:"
                + "\n• Clone-এ Play Store থেকে update আসবে না"
                + "\n• কিছু app-এ Google login / Play Integrity কাজ নাও করতে পারে"
                + " (banking app-এ সাধারণত clone চলে না)";
        EditText nameBox = new EditText(this);
        nameBox.setText(item.label + " " + (existing + 2));
        nameBox.setSelectAllOnFocus(true);
        nameBox.setSingleLine(true);
        nameBox.setHint("Clone-এর নাম");
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(nameBox);
        new AlertDialog.Builder(this)
                .setTitle(existing > 0 ? "👥 আরেকটা clone করবে?" : "👥 Clone করবে?")
                .setMessage(msg)
                .setView(wrap)
                .setPositiveButton("Clone করো", (d, w) -> {
                    String custom = nameBox.getText().toString().trim();
                    startClone(item, custom);
                })
                .setNegativeButton("বাদ দাও", null)
                .show();
    }

    /** Actions for an existing clone: open / shortcut / info / uninstall. */
    private void showCloneActions(AppItem item) {
        String custom = cloneCustomName(item.pkg);
        String title = custom.isEmpty() ? item.label + " (clone)" : custom;
        String[] options = {"▶️ Clone খোলো", "📌 Home screen-এ shortcut বানাও",
                "ℹ️ App info", "🗑️ Clone uninstall করো"};
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(options, (d, w) -> {
                    try {
                        if (w == 0) openApp(item.pkg);
                        else if (w == 1) askShortcutName(item);
                        else if (w == 2) openAppInfo(item.pkg);
                        else uninstallApp(item);
                    } catch (Throwable t) {
                        Toast.makeText(this, "কাজটা করা গেল না",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("বাদ দাও", null)
                .show();
    }

    /** Long-press actions for any app. */
    private void showAppActions(AppItem item) {
        String[] options = item.isClone
                ? new String[]{"▶️ খোলো", "📌 Shortcut বানাও", "ℹ️ App info",
                        "🗑️ Uninstall করো"}
                : new String[]{"👥 Clone করো", "▶️ খোলো", "ℹ️ App info"};
        new AlertDialog.Builder(this)
                .setTitle(item.label)
                .setItems(options, (d, w) -> {
                    try {
                        if (item.isClone) {
                            if (w == 0) openApp(item.pkg);
                            else if (w == 1) askShortcutName(item);
                            else if (w == 2) openAppInfo(item.pkg);
                            else uninstallApp(item);
                        } else {
                            if (w == 0) showCloneDialog(item);
                            else if (w == 1) openApp(item.pkg);
                            else openAppInfo(item.pkg);
                        }
                    } catch (Throwable t) {
                        Toast.makeText(this, "কাজটা করা গেল না",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("বাদ দাও", null)
                .show();
    }

    private void openApp(String pkg) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch != null) startActivity(launch);
        else Toast.makeText(this, "App-টা home screen থেকে খোলো",
                Toast.LENGTH_SHORT).show();
    }

    private void openAppInfo(String pkg) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + pkg));
        startActivity(i);
    }

    private void uninstallApp(AppItem item) {
        new AlertDialog.Builder(this)
                .setTitle("🗑️ Uninstall করবে?")
                .setMessage(item.label + " clone-টা মুছে যাবে, ওর data-ও যাবে। "
                        + "আসল app-এর কিছু হবে না।")
                .setPositiveButton("Uninstall", (d, w) -> {
                    try {
                        Intent i = new Intent(Intent.ACTION_DELETE,
                                Uri.parse("package:" + item.pkg));
                        startActivity(i);
                    } catch (Throwable t) {
                        Toast.makeText(this, "Uninstall খোলা গেল না",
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
                .setTitle("📌 Shortcut-এর নাম")
                .setMessage("Home screen-এ এই নামেই clone-টা দেখাবে, "
                        + "আসল app থেকে আলাদা করে চেনা যাবে।")
                .setView(wrap)
                .setPositiveButton("Shortcut বানাও", (d, w) ->
                        pinShortcut(item.pkg, item.label,
                                nameBox.getText().toString().trim()))
                .setNegativeButton("বাদ দাও", null)
                .show();
    }

    private void pinShortcut(String pkg, String label, String customName) {
        try {
            String name = customName == null || customName.isEmpty()
                    ? label + " 2" : customName;
            // Remember the chosen name for the My Clones list too.
            String meta = prefs().getString("clonemeta:" + pkg, "");
            String[] parts = meta.split("\n", -1);
            String orig = parts.length > 0 ? parts[0] : "";
            prefs().edit().putString("clonemeta:" + pkg,
                    orig + "\n" + label + "\n" + name + "\n"
                            + System.currentTimeMillis()).apply();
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
                Drawable d = getPackageManager().getApplicationIcon(pkg);
                Bitmap bmp = drawableToBitmap(d);
                if (bmp != null) b.setIcon(Icon.createWithBitmap(bmp));
            } catch (Throwable ignored) {}
            boolean ok = sm.requestPinShortcut(b.build(), null);
            Toast.makeText(this, ok
                    ? "Shortcut বানানোর confirm চাইবে — Allow করো"
                    : "Shortcut বানানো গেল না", Toast.LENGTH_LONG).show();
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
            Toast.makeText(this, "একটা clone চলছে, একটু অপেক্ষা করো",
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
            Toast.makeText(this, "File picker খোলা গেল না",
                    Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_APK || resultCode != RESULT_OK
                || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        Toast.makeText(this, "APK পড়ছি…", Toast.LENGTH_SHORT).show();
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
                ui.post(() -> showError("এই ফাইলটা APK হিসেবে পড়া গেল না। "
                        + "ঠিক .apk ফাইল বেছে নাও।"));
            }
        }).start();
    }

    private void showApkCloneDialog(File apk, String pkg, String label, long size) {
        if (pkg.equals(getPackageName())) {
            showError("এটা Clonenix-এর নিজের APK — এটা clone করার দরকার নেই।");
            return;
        }
        int existing = countClonesOf(pkg, label);
        EditText nameBox = new EditText(this);
        nameBox.setText(label + " " + (existing + 2));
        nameBox.setSelectAllOnFocus(true);
        nameBox.setSingleLine(true);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(nameBox);
        new AlertDialog.Builder(this)
                .setTitle("📦 APK থেকে clone?")
                .setMessage(label + "\n" + pkg + " • " + fmtSize(size)
                        + (isInstalled(pkg)
                                ? "\n\nআসল app-টা ফোনে আছে — clone পাশাপাশি বসবে।"
                                : "\n\nআসল app ফোনে নেই — শুধু clone-টাই install হবে।")
                        + "\n\n⚠️ Split (.apks/.xapk) app হলে একটা APK দিয়ে "
                        + "install নাও হতে পারে; সেক্ষেত্রে আসল app install করে "
                        + "list থেকে clone করো।")
                .setView(wrap)
                .setPositiveButton("Clone করো", (d, w) -> {
                    List<File> sources = new ArrayList<>();
                    sources.add(apk);
                    startCloneInternal(pkg, label,
                            nameBox.getText().toString().trim(), sources);
                })
                .setNegativeButton("বাদ দাও", null)
                .show();
    }

    private void startClone(AppItem item, String customName) {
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
            showError("App-এর ফাইল পাওয়া যাচ্ছে না — list refresh করে আবার চেষ্টা করো।");
            return;
        }
        startCloneInternal(item.pkg, item.label, customName, sources);
    }

    private void startCloneInternal(final String origPkg, final String label,
                                    final String customName,
                                    final List<File> sources) {
        if (cloning) {
            Toast.makeText(this, "একটা clone চলছে, একটু অপেক্ষা করো",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        // Install permission first, so we never build a clone we cannot install.
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this)
                    .setTitle("Install permission লাগবে")
                    .setMessage("Clone install করতে Clonenix-কে \"Install unknown apps\" "
                            + "permission দিতে হবে। Settings-এ গিয়ে Allow করো, "
                            + "তারপর আবার Clone চাপো।")
                    .setPositiveButton("Settings খোলো", (d, w) -> {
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
                    .setNegativeButton("পরে", null)
                    .show();
            return;
        }

        cloning = true;
        cancelClone = false;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        progressDialog = new ProgressDialog(this);
        progressDialog.setTitle(label + " clone হচ্ছে…");
        progressDialog.setMessage("শুরু হচ্ছে…");
        progressDialog.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progressDialog.setMax(100);
        progressDialog.setCancelable(false);
        progressDialog.setButton(AlertDialog.BUTTON_NEGATIVE, "বাতিল করো",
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
                List<String> candidates =
                        CloneEngine.candidatePackages(origPkg, 60);
                CloneEngine.CloneException lastRetry = null;

                for (String cand : candidates) {
                    if (isInstalled(cand)) continue;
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
                            sets = CloneEngine.cloneOneApk(src, unsigned,
                                    origPkg, cand, sets,
                                    (pct, stage) -> showProgress(pct,
                                            stage + " (" + partNo + "/"
                                                    + sources.size() + ")"),
                                    pctFrom, pctTo);
                            showProgress(pctTo, "Sign হচ্ছে…");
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
                showProgress(85, "Install-এর জন্য তৈরি…");
                pendingClonePkg = newPkg;
                pendingCloneLabel = label;
                pendingOrigPkg = origPkg;
                pendingCustomName = customName;
                installSession(signedFiles, newPkg);
                // Result arrives via InstallReceiver; keep dialog until then.
                showProgress(95, "Install confirm করো…");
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
                    showError(err);
                } else if (err != null) {
                    Toast.makeText(this, "Clone বাতিল হয়েছে", Toast.LENGTH_SHORT).show();
                }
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
                    .setTitle("⚠️ Clone হয়নি")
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
                    prefs().edit()
                            .putString("clone:" + pendingClonePkg,
                                    pendingCloneLabel)
                            .putString("clonemeta:" + pendingClonePkg,
                                    (pendingOrigPkg == null ? "" : pendingOrigPkg)
                                            + "\n" + pendingCloneLabel
                                            + "\n" + (pendingCustomName == null
                                                    ? "" : pendingCustomName)
                                            + "\n" + System.currentTimeMillis())
                            .apply();
                    loadApps();
                    showCloneSuccess();
                } else if (status
                        == PackageInstaller.STATUS_FAILURE_ABORTED) {
                    Toast.makeText(this, "Install বাতিল হয়েছে",
                            Toast.LENGTH_SHORT).show();
                } else {
                    showError(installErrorText(status, message));
                }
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
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("✅ Clone তৈরি!")
                .setMessage(custom + " install হয়ে গেছে।\n"
                        + "Home screen-এ নাম/icon আসলটার মতোই দেখাতে পারে — "
                        + "\"" + custom + "\" নামে shortcut বানিয়ে নিলে "
                        + "আলাদা করে চেনা যাবে। নতুনটায় আলাদা account দিয়ে login করো।")
                .setNegativeButton("ঠিক আছে", null);
        if (pkg != null) {
            b.setPositiveButton("Clone খোলো", (d, w) -> openApp(pkg));
            b.setNeutralButton("📌 Shortcut বানাও", (d, w) ->
                    pinShortcut(pkg, label, custom));
        }
        b.show();
    }
}
