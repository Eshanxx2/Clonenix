package com.eshan.clonenix;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Notification marks (v1.2.0): when a clone posts a notification and
 * the user has allowed Clonenix notification access, Clonenix records
 * it and posts its own marked summary so it is clear which clone it
 * came from. Android does not let one app change another app's
 * notification itself, so the original stays as-is (it already shows
 * the clone's own name/icon).
 */
public class NotificationMarkService extends NotificationListenerService {

    private static final String CHANNEL_ID = "clonenix_marks";

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            if (sbn == null) return;
            String pkg = sbn.getPackageName();
            if (pkg == null || pkg.equals(getPackageName())) return;
            SharedPreferences prefs = getSharedPreferences(
                    "clonenix", Context.MODE_PRIVATE);
            if (!prefs.contains("clone:" + pkg)) return;
            String meta = prefs.getString("clonemeta:" + pkg, "");
            String[] parts = meta.split("\n", -1);
            String cloneName = parts.length > 2 && !parts[2].isEmpty()
                    ? parts[2]
                    : prefs.getString("clone:" + pkg, pkg);
            CharSequence title = null;
            CharSequence text = null;
            if (sbn.getNotification() != null
                    && sbn.getNotification().extras != null) {
                title = sbn.getNotification().extras
                        .getCharSequence(Notification.EXTRA_TITLE);
                text = sbn.getNotification().extras
                        .getCharSequence(Notification.EXTRA_TEXT);
            }
            String shown = (title == null ? "" : title.toString())
                    + (text == null || text.length() == 0
                            ? "" : " — " + text);
            shown = shown.replace("|", " ").replace("\n", " ").trim();
            if (shown.isEmpty()) shown = cloneName;

            String line = System.currentTimeMillis() + "|"
                    + cloneName.replace("|", " ") + "|" + shown;
            String old = prefs.getString("notif_log", "");
            String updated = old.isEmpty() ? line : line + "\n" + old;
            String[] lines = updated.split("\n");
            if (lines.length > 50) {
                updated = String.join("\n",
                        java.util.Arrays.copyOf(lines, 50));
            }
            int count = prefs.getInt("notif_count:" + pkg, 0) + 1;
            prefs.edit().putString("notif_log", updated)
                    .putInt("notif_count:" + pkg, count).apply();

            boolean english = prefs.getBoolean("lang_en", false);
            NotificationManager nm = (NotificationManager)
                    getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID,
                        english ? "Clone notification marks"
                                : "Clone notification চিহ্ন",
                        NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(channel);
            }
            Intent open = new Intent(this, MainActivity.class);
            open.putExtra("open_pkg", pkg);
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(this,
                    pkg.hashCode(), open,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CHANNEL_ID)
                    : new Notification.Builder(this);
            Notification notification = builder
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("🔔 " + cloneName
                            + (english ? " (clone) notification"
                                    : " (clone) থেকে notification"))
                    .setContentText(shown)
                    .setNumber(count)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build();
            nm.notify(pkg.hashCode(), notification);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        try {
            if (sbn == null) return;
            String pkg = sbn.getPackageName();
            SharedPreferences prefs = getSharedPreferences(
                    "clonenix", Context.MODE_PRIVATE);
            if (prefs.contains("clone:" + pkg)) {
                prefs.edit().remove("notif_count:" + pkg).apply();
            }
        } catch (Throwable ignored) {}
    }
}
