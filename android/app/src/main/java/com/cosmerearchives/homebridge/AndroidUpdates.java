package com.cosmerearchives.homebridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import java.io.File;
import java.util.Arrays;
import java.util.concurrent.Executors;

final class AndroidUpdates {
    private final Activity activity;
    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor();
    private boolean working;
    private File pending;

    AndroidUpdates(Activity activity) { this.activity = activity; }

    private void message(String text) { Toast.makeText(activity, text, Toast.LENGTH_LONG).show(); }
    private boolean active() { return !activity.isFinishing() && !activity.isDestroyed(); }

    void check(boolean manual) {
        var prefs = activity.getPreferences(0);
        long elapsed = System.currentTimeMillis() - prefs.getLong("lastUpdateCheck", 0);
        if (!manual && (elapsed >= 0 && elapsed < 86400000L)) return;
        if (working) { if (manual) message("An update check or download is running."); return; }
        working = true;
        if (manual) message("Checking for HomeBridge updates…");
        worker.submit(() -> {
            try {
                var installed = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
                var release = AndroidRelease.latest(installed.getLongVersionCode());
                activity.runOnUiThread(() -> {
                    working = false;
                    if (!active() || (!manual && !activity.hasWindowFocus())) return;
                    prefs.edit().putLong("lastUpdateCheck", System.currentTimeMillis()).apply();
                    if (release == null) {
                        if (manual) message("HomeBridge " + installed.versionName + " is up to date.");
                        return;
                    }
                    new AlertDialog.Builder(activity).setTitle("Update HomeBridge?")
                        .setMessage("Android preview " + release.version() + " is available on GitHub. Android will ask before installing.")
                        .setPositiveButton("Download update", (dialog, which) -> download(release))
                        .setNegativeButton("Later", null).show();
                });
            } catch (Exception ex) {
                activity.runOnUiThread(() -> {
                    working = false;
                    if (active() && manual) message("Update check failed. Check your internet connection and try again.");
                });
            }
        });
    }

    private void download(AndroidRelease release) {
        working = true;
        message("Downloading and verifying HomeBridge…");
        worker.submit(() -> {
            var directory = new File(activity.getCacheDir(), "updates");
            directory.mkdirs();
            var file = new File(directory, "HomeBridge-" + release.version() + ".apk");
            try {
                release.download(file);
                var manager = activity.getPackageManager();
                var installed = manager.getPackageInfo(activity.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
                var apk = manager.getPackageArchiveInfo(file.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
                if (apk == null || !installed.packageName.equals(apk.packageName)
                    || apk.getLongVersionCode() != release.version() || apk.getLongVersionCode() <= installed.getLongVersionCode()
                    || apk.signingInfo == null || installed.signingInfo == null
                    || !Arrays.equals(installed.signingInfo.getApkContentsSigners(), apk.signingInfo.getApkContentsSigners()))
                    throw new SecurityException();
                activity.runOnUiThread(() -> {
                    working = false;
                    if (!active()) return;
                    pending = file;
                    install(false);
                });
            } catch (Exception ex) {
                file.delete();
                activity.runOnUiThread(() -> {
                    working = false;
                    if (active()) message(ex instanceof SecurityException
                        ? "Update identity mismatch. Installation blocked."
                        : "Could not download or verify the update. Retry from Tools.");
                });
            }
        });
    }

    void install(boolean returning) {
        if (pending == null) return;
        try {
            if (!activity.getPackageManager().canRequestPackageInstalls()) {
                if (returning) { message("Installation permission was not granted."); pending = null; return; }
                message("Allow HomeBridge to install updates, then return here.");
                activity.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName())), 803);
                return;
            }
            var uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".updates", pending);
            activity.startActivity(new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            pending = null;
        } catch (RuntimeException ex) {
            pending = null;
            message("Android could not open the installer. Check your installation permissions.");
        }
    }

    void close() { worker.shutdownNow(); }
}
