package hr.auto.radio;

import android.app.Activity;
import android.app.ProgressDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Checks GitHub Releases (tags "radiohr-v2.0.N") for a newer build, downloads it and opens the installer. */
final class Updater {
    private static final String API = "https://api.github.com/repos/" + BuildConfig.REPO + "/releases?per_page=30";
    private static final Handler main = new Handler(Looper.getMainLooper());

    static final class Release {
        String tag, url, notes;
        int build;
    }

    private Updater() {}

    static int currentBuild() {
        return BuildConfig.VERSION_CODE - 100;
    }

    static Release latest() throws Exception {
        JSONArray a = new JSONArray(new String(RawHttp.fetch(API, 15000, 4 * 1024 * 1024), "UTF-8"));
        Release best = null;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            String tag = o.optString("tag_name", "");
            if (!tag.startsWith("radiohr-v") || o.optBoolean("draft")) continue;
            int build;
            try {
                build = Integer.parseInt(tag.substring(tag.lastIndexOf('.') + 1));
            } catch (Exception e) {
                continue;
            }
            JSONArray as = o.optJSONArray("assets");
            String url = null;
            for (int j = 0; as != null && j < as.length(); j++) {
                String n = as.getJSONObject(j).optString("name");
                if (n.endsWith(".apk")) url = as.getJSONObject(j).optString("browser_download_url");
            }
            if (url == null) continue;
            if (best == null || build > best.build) {
                best = new Release();
                best.tag = tag;
                best.build = build;
                best.url = url;
                best.notes = o.optString("body", "");
            }
        }
        return best;
    }

    /** Once a day, silently; shows a dialog only when there is something new. */
    static void checkQuietly(final Activity a) {
        final Prefs p = Prefs.get(a);
        long last = p.raw().getLong("upd_checked", 0);
        if (System.currentTimeMillis() - last < 24L * 3600 * 1000) return;
        p.raw().edit().putLong("upd_checked", System.currentTimeMillis()).apply();
        new Thread(() -> {
            try {
                final Release r = latest();
                if (r != null && r.build > currentBuild() && r.build != p.raw().getInt("upd_skip", -1)) {
                    main.post(() -> offer(a, r, true));
                }
            } catch (Exception ignored) {
            }
        }).start();
    }

    static void checkInteractive(final Activity a) {
        Toast.makeText(a, R.string.upd_checking, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            Release r = null;
            String err = null;
            try {
                r = latest();
            } catch (Exception e) {
                err = StreamResolver.describe(e);
            }
            final Release fr = r;
            final String fe = err;
            main.post(() -> {
                if (a.isFinishing()) return;
                if (fe != null) Toast.makeText(a, a.getString(R.string.error_x, fe), Toast.LENGTH_LONG).show();
                else if (fr == null || fr.build <= currentBuild()) Toast.makeText(a, R.string.upd_latest, Toast.LENGTH_LONG).show();
                else offer(a, fr, false);
            });
        }).start();
    }

    private static void offer(final Activity a, final Release r, boolean quiet) {
        if (a.isFinishing()) return;
        String notes = r.notes.length() > 600 ? r.notes.substring(0, 600) + "…" : r.notes;
        android.app.AlertDialog.Builder b = Ui.dialog(a).setTitle(a.getString(R.string.upd_available, r.tag.replace("radiohr-v", "")))
                .setMessage(notes)
                .setPositiveButton(R.string.upd_install, (d, w) -> download(a, r))
                .setNegativeButton(R.string.later, null);
        if (quiet) b.setNeutralButton(R.string.upd_skip, (d, w) -> Prefs.get(a).put("upd_skip", r.build));
        b.show();
    }

    @SuppressWarnings("deprecation")
    private static void download(final Activity a, final Release r) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(a, R.string.upd_allow, Toast.LENGTH_LONG).show();
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
            } catch (Exception ignored) {
            }
            return;
        }
        final ProgressDialog pd = new ProgressDialog(a, Ui.dialogTheme());
        pd.setMessage(a.getString(R.string.upd_downloading));
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(false);
        pd.show();
        new Thread(() -> {
            File f = ApkProvider.file(a);
            String err = null;
            RawHttp.Resp resp = null;
            try {
                f.getParentFile().mkdirs();
                resp = RawHttp.get(r.url, 30000, false);
                if (resp.code != 200) throw new Exception("HTTP " + resp.code);
                long total = -1;
                try {
                    total = Long.parseLong(resp.header("content-length"));
                } catch (Exception ignored) {
                }
                InputStream in = resp.body;
                FileOutputStream o = new FileOutputStream(f);
                byte[] buf = new byte[65536];
                long done = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    o.write(buf, 0, n);
                    done += n;
                    if (total > 0) {
                        final int pct = (int) (done * 100 / total);
                        main.post(() -> pd.setProgress(pct));
                    }
                }
                o.close();
            } catch (Exception e) {
                err = StreamResolver.describe(e);
            } finally {
                if (resp != null) resp.close();
            }
            final String fe = err;
            main.post(() -> {
                try {
                    pd.dismiss();
                } catch (Exception ignored) {
                }
                if (fe != null) {
                    Toast.makeText(a, a.getString(R.string.error_x, fe), Toast.LENGTH_LONG).show();
                    return;
                }
                Intent i = new Intent(Intent.ACTION_VIEW);
                Uri u = Build.VERSION.SDK_INT >= 24 ? ApkProvider.uri(a) : Uri.fromFile(f);
                i.setDataAndType(u, "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    a.startActivity(i);
                } catch (Exception e) {
                    Toast.makeText(a, a.getString(R.string.error_x, String.valueOf(e.getMessage())), Toast.LENGTH_LONG).show();
                }
            });
        }).start();
    }
}
