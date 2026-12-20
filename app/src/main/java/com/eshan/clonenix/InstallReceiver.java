package com.eshan.clonenix;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/** Receives PackageInstaller session results for cloned apps. */
public class InstallReceiver extends BroadcastReceiver {

    public interface Listener {
        void onInstallResult(int status, String message, String packageName);
    }

    public static volatile Listener listener;

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                    PackageInstaller.STATUS_FAILURE);
            String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            String pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME);

            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(confirm);
                }
                return;
            }
            Listener l = listener;
            if (l != null) {
                l.onInstallResult(status, message, pkg);
            } else if (status == PackageInstaller.STATUS_SUCCESS) {
                Toast.makeText(context, "Clone install হয়ে গেছে ✅",
                        Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(context, "Clone install হয়নি",
                        Toast.LENGTH_LONG).show();
            }
        } catch (Throwable ignored) {
            // Never crash from a broadcast.
        }
    }
}
