package com.obs.livevr;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

// Atualização automática igual ao TV2V: consulta a última release publicada
// no GitHub, avisa ao abrir/voltar ao app e abre o instalador do Android.
public class UpdateChecker {
    private static final String LATEST_RELEASE_URL =
            "https://api.github.com/repos/DevPedroBala/OBS-LIVE-VR-/releases/latest";

    private final Activity activity;
    private long lastCheckAt = 0;
    private boolean running = false;
    private AlertDialog dialog;
    private long downloadId = -1;
    private String pendingUrl;
    private Uri pendingInstallUri;
    private BroadcastReceiver receiver;

    public UpdateChecker(Activity activity) {
        this.activity = activity;
    }

    public void register() {
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
                if (id != downloadId) return;
                DownloadManager manager =
                        (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
                if (manager == null) return;
                Uri uri = manager.getUriForDownloadedFile(id);
                if (uri != null) installApk(uri);
            }
        };
        IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            activity.registerReceiver(receiver, filter);
        }
    }

    public void unregister() {
        try {
            if (receiver != null) activity.unregisterReceiver(receiver);
        } catch (Exception ignored) {
        }
    }

    public void check() {
        long now = System.currentTimeMillis();
        if (running || now - lastCheckAt < 5 * 60 * 1000L) return;
        if (dialog != null && dialog.isShowing()) return;
        lastCheckAt = now;
        running = true;
        new Thread(() -> {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(LATEST_RELEASE_URL).openConnection();
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(15000);
                connection.setRequestProperty("Accept", "application/vnd.github+json");
                connection.setRequestProperty("User-Agent", "OBS-Live-VR-Android");
                if (connection.getResponseCode() != 200) return;
                StringBuilder body = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(connection.getInputStream(), "UTF-8"))) {
                    String line;
                    while ((line = reader.readLine()) != null) body.append(line);
                }
                JSONObject release = new JSONObject(body.toString());
                String tag = release.optString("tag_name", "");
                String latest = tag.startsWith("v") || tag.startsWith("V")
                        ? tag.substring(1) : tag;
                String installed = activity.getPackageManager()
                        .getPackageInfo(activity.getPackageName(), 0).versionName;
                if (latest.isEmpty() || installed == null
                        || compareVersions(latest, installed) <= 0) return;
                String apkUrl = null;
                JSONArray assets = release.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.optJSONObject(i);
                        if (asset == null) continue;
                        String name = asset.optString("name", "");
                        String url = asset.optString("browser_download_url", "");
                        if (name.toLowerCase().endsWith(".apk") && !url.isEmpty()) {
                            apkUrl = url;
                            if ("OBS-Live-VR.apk".equals(name)) break;
                        }
                    }
                }
                if (apkUrl == null) return;
                final String updateUrl = apkUrl;
                activity.runOnUiThread(() -> showDialog(latest, updateUrl));
            } catch (Exception ignored) {
                // Sem internet ou sem release: o app abre normalmente.
            } finally {
                if (connection != null) connection.disconnect();
                running = false;
            }
        }).start();
    }

    private int compareVersions(String first, String second) {
        String[] a = first.split("[^0-9]+");
        String[] b = second.split("[^0-9]+");
        int length = Math.max(a.length, b.length);
        for (int i = 0; i < length; i++) {
            int av = i < a.length && !a[i].isEmpty() ? Integer.parseInt(a[i]) : 0;
            int bv = i < b.length && !b[i].isEmpty() ? Integer.parseInt(b[i]) : 0;
            if (av != bv) return Integer.compare(av, bv);
        }
        return 0;
    }

    private void showDialog(String version, String apkUrl) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (dialog != null && dialog.isShowing()) return;
        dialog = new AlertDialog.Builder(activity)
                .setTitle("Atualização disponível")
                .setMessage("Uma nova versão do OBS Live VR está disponível: " + version
                        + ".\n\nQuer atualizar agora?")
                .setPositiveButton("Atualizar", (d, which) -> startUpdate(apkUrl))
                .setNegativeButton("Depois", null)
                .setOnDismissListener(d -> dialog = null)
                .show();
    }

    private boolean canInstall() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                || activity.getPackageManager().canRequestPackageInstalls();
    }

    private void startUpdate(String apkUrl) {
        if (!canInstall()) {
            pendingUrl = apkUrl;
            Toast.makeText(activity,
                    "Permita instalar aplicativos pelo OBS Live VR e volte para continuar.",
                    Toast.LENGTH_LONG).show();
            try {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName())));
            } catch (Exception e) {
                pendingUrl = null;
            }
            return;
        }
        download(apkUrl);
    }

    private void download(String apkUrl) {
        try {
            File directory = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (directory != null) {
                File old = new File(directory, "OBS-Live-VR.apk");
                if (old.exists()) old.delete();
            }
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(apkUrl))
                    .setTitle("OBS Live VR")
                    .setDescription("Baixando atualização")
                    .setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(
                            DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setAllowedOverMetered(true)
                    .setAllowedOverRoaming(true)
                    .setDestinationInExternalFilesDir(
                            activity, Environment.DIRECTORY_DOWNLOADS, "OBS-Live-VR.apk");
            DownloadManager manager =
                    (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
            if (manager == null) throw new IllegalStateException("DownloadManager indisponível");
            downloadId = manager.enqueue(request);
            Toast.makeText(activity, "Baixando atualização...", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(activity, "Não foi possível baixar a atualização.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void installApk(Uri apkUri) {
        if (!canInstall()) {
            pendingInstallUri = apkUri;
            startUpdate("");
            pendingUrl = null;
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(activity, "Não foi possível abrir o instalador.",
                    Toast.LENGTH_LONG).show();
        }
    }

    public void onResume() {
        check();
        if (canInstall()) {
            if (pendingInstallUri != null) {
                Uri apk = pendingInstallUri;
                pendingInstallUri = null;
                installApk(apk);
            } else if (pendingUrl != null && !pendingUrl.isEmpty()) {
                String url = pendingUrl;
                pendingUrl = null;
                download(url);
            }
        }
    }
}
