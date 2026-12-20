package com.eshan.clonenix;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.RemoteViews;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Home-screen widget (v1.2.0): up to 4 clone icons + names in a box,
 * plus a "new Clone" button. One tap opens that clone (through
 * Clonenix, so clone lock is respected). Original implementation.
 */
public class CloneWidgetProvider extends AppWidgetProvider {

    private static final int[] SLOT_LAYOUTS = {
            R.id.slot1, R.id.slot2, R.id.slot3, R.id.slot4};
    private static final int[] SLOT_ICONS = {
            R.id.slot1_icon, R.id.slot2_icon, R.id.slot3_icon, R.id.slot4_icon};
    private static final int[] SLOT_NAMES = {
            R.id.slot1_name, R.id.slot2_name, R.id.slot3_name, R.id.slot4_name};

    @Override
    public void onUpdate(Context context, AppWidgetManager manager,
                         int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            manager.updateAppWidget(id, buildViews(context));
        }
    }

    public static void updateAll(Context context) {
        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            int[] ids = manager.getAppWidgetIds(new ComponentName(
                    context, CloneWidgetProvider.class));
            for (int id : ids) {
                manager.updateAppWidget(id, buildViews(context));
            }
        } catch (Throwable ignored) {}
    }

    private static RemoteViews buildViews(Context context) {
        RemoteViews views = new RemoteViews(context.getPackageName(),
                R.layout.widget_clones);
        SharedPreferences prefs = context.getSharedPreferences(
                "clonenix", Context.MODE_PRIVATE);
        boolean english = prefs.getBoolean("lang_en", false);
        views.setTextViewText(R.id.widget_title,
                english ? "👥 My Clones" : "👥 আমার Clone");
        views.setTextViewText(R.id.widget_new_clone,
                english ? "＋ New Clone" : "＋ নতুন Clone");
        views.setOnClickPendingIntent(R.id.widget_new_clone,
                openClonenixIntent(context, null, 100));

        List<String[]> clones = new ArrayList<>(); // pkg, display name
        for (String key : prefs.getAll().keySet()) {
            if (!key.startsWith("clonemeta:")) continue;
            String pkg = key.substring("clonemeta:".length());
            String meta = prefs.getString(key, "");
            String[] parts = meta.split("\n", -1);
            String name = parts.length > 2 && !parts[2].isEmpty()
                    ? parts[2]
                    : (parts.length > 1 ? parts[1] : pkg);
            clones.add(new String[]{pkg, name});
        }
        // Only clones that are still installed.
        List<String[]> installed = new ArrayList<>();
        for (String[] c : clones) {
            try {
                context.getPackageManager().getPackageInfo(c[0], 0);
                installed.add(c);
            } catch (Throwable ignored) {}
        }

        for (int i = 0; i < SLOT_LAYOUTS.length; i++) {
            if (i < installed.size()) {
                String pkg = installed.get(i)[0];
                String name = installed.get(i)[1];
                views.setViewVisibility(SLOT_LAYOUTS[i], View.VISIBLE);
                views.setTextViewText(SLOT_NAMES[i], name);
                Bitmap icon = cloneIcon(context, pkg);
                if (icon != null) {
                    views.setImageViewBitmap(SLOT_ICONS[i], icon);
                }
                views.setOnClickPendingIntent(SLOT_LAYOUTS[i],
                        openClonenixIntent(context, pkg, 200 + i));
            } else {
                views.setViewVisibility(SLOT_LAYOUTS[i], View.INVISIBLE);
            }
        }
        views.setViewVisibility(R.id.widget_empty,
                installed.isEmpty() ? View.VISIBLE : View.GONE);
        views.setTextViewText(R.id.widget_empty,
                english ? "No clones yet" : "এখনো clone নেই");
        return views;
    }

    private static PendingIntent openClonenixIntent(
            Context context, String openPkg, int requestCode) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (openPkg != null) intent.putExtra("open_pkg", openPkg);
        return PendingIntent.getActivity(context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }

    private static Bitmap cloneIcon(Context context, String pkg) {
        try {
            File saved = new File(context.getFilesDir(),
                    "icons/" + pkg + ".png");
            if (saved.isFile()) {
                Bitmap bmp = BitmapFactory.decodeFile(saved.getAbsolutePath());
                if (bmp != null) return bmp;
            }
            Drawable d = context.getPackageManager()
                    .getApplicationIcon(pkg);
            int w = Math.max(1, Math.min(192, d.getIntrinsicWidth()));
            int h = Math.max(1, Math.min(192, d.getIntrinsicHeight()));
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            d.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
            d.draw(canvas);
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }
}
