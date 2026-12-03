package hr.auto.radio;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public class SettingsActivity extends Activity {
    private static final int REQ_EXPORT = 11, REQ_IMPORT = 12;
    private Prefs prefs;
    private LinearLayout root;

    @Override
    protected void onCreate(Bundle b) {
        Lang.apply(this);
        super.onCreate(b);
        prefs = Prefs.get(this);
        Ui.load(this);
        Ui.window(this);
        build();
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private void build() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(32));
        sv.addView(root);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Ui.labelButton(this, "‹  " + getString(R.string.back), 0);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(-2, dp(44)));
        TextView t = Ui.text(this, getString(R.string.settings), 22, Ui.TEXT, true);
        t.setPadding(dp(16), 0, 0, 0);
        head.addView(t);
        root.addView(head);

        // ---------------- General
        section(R.string.s_general);
        choice(R.string.s_lang, "lang", new String[]{getString(R.string.s_lang_system), "Hrvatski", "English"},
                new String[]{"", "hr", "en"}, prefs.lang(), v -> {
                    Lang.apply(this);
                    recreate();
                });
        toggle(R.string.s_autoplay, R.string.s_autoplay_sum, "autoplay", true, null);
        toggle(R.string.s_boot, R.string.s_boot_sum, "boot_start", false, null);
        toggle(R.string.s_boot_open, R.string.s_boot_open_sum, "boot_open", false, null);
        intChoice(R.string.s_boot_delay, "boot_delay", new int[]{0, 3, 5, 8, 15, 30}, prefs.bootDelay(), "%d s", null);
        toggle(R.string.s_noisy, R.string.s_noisy_sum, "noisy_pause", true, null);

        // ---------------- Audio
        section(R.string.s_audio);
        action(getString(R.string.eq_title), getString(R.string.s_eq_sum), () -> startActivity(new Intent(this, EqualizerActivity.class)));
        choice(R.string.s_focus, "focus_mode", new String[]{getString(R.string.s_focus_duck), getString(R.string.s_focus_pause), getString(R.string.s_focus_ignore)},
                new String[]{"duck", "pause", "ignore"}, prefs.focusMode(), null);
        intChoice(R.string.s_duck_level, "duck_level", new int[]{10, 20, 25, 35, 50, 70}, prefs.duckLevel(), "%d %%", null);
        toggle(R.string.s_resume, R.string.s_resume_sum, "resume_after_loss", true, null);
        toggle(R.string.s_title, R.string.s_title_sum, "show_title", true, null);
        choice(R.string.s_charset, "title_charset", new String[]{getString(R.string.s_charset_auto), "UTF-8", "Windows-1250", "ISO-8859-2", "Windows-1252"},
                new String[]{"auto", "UTF-8", "windows-1250", "ISO-8859-2", "windows-1252"}, prefs.titleCharset(), null);

        // ---------------- Connection
        section(R.string.s_conn);
        toggle(R.string.s_forever, R.string.s_forever_sum, "reconnect_forever", true, null);
        intChoice(R.string.s_retries, "retries", new int[]{2, 3, 5, 10, 20}, prefs.retries(), "%d×", null);
        intChoice(R.string.s_timeout, "timeout", new int[]{10, 15, 20, 30, 45, 60}, prefs.timeoutSec(), "%d s", null);
        toggle(R.string.s_proxy, R.string.s_proxy_sum, "proxy", true, null);
        if (android.os.Build.VERSION.SDK_INT >= 21) toggle(R.string.s_fast, R.string.s_fast_sum, "fast_engine", true, null);
        toggle(R.string.s_lenient, R.string.s_lenient_sum, "lenient_tls", false, null);
        toggle(R.string.s_video, R.string.s_video_sum, "allow_video", true, null);
        toggle(R.string.s_warm, R.string.s_warm_sum, "warm", true, v -> {
            if (!v) WarmPool.releaseAll();
        });
        intChoice(R.string.s_warm_count, "warm_count", new int[]{1, 2, 3, 4, 6}, prefs.warmCount(), "%d", null);
        toggle(R.string.s_warm_wifi, R.string.s_warm_wifi_sum, "warm_wifi_only", false, null);

        // ---------------- Stations
        section(R.string.s_stations);
        action(getString(R.string.s_countries), countriesSummary(), this::chooseCountries);
        intChoice(R.string.s_update, "update_days", new int[]{0, 1, 3, 7}, prefs.updateDays(), null,
                new String[]{getString(R.string.s_never), getString(R.string.s_daily), getString(R.string.s_3days), getString(R.string.s_weekly)});
        action(getString(R.string.my_add), getString(R.string.my_add_sum), () ->
                MainActivity.editCustom(this, new Station(), null));
        int hidden = new StationRepo(this).hidden().size();
        action(getString(R.string.s_unhide), getString(R.string.s_unhide_sum, hidden), () -> {
            new StationRepo(this).unhideAll();
            Toast.makeText(this, R.string.done, Toast.LENGTH_SHORT).show();
            recreate();
        });
        action(getString(R.string.s_reset_links), getString(R.string.s_reset_links_sum), () -> {
            int n = new StationRepo(this).clearLinkMemory();
            Toast.makeText(this, getString(R.string.s_reset_done, n), Toast.LENGTH_SHORT).show();
        });

        // ---------------- Display
        section(R.string.s_display);
        choice(R.string.s_theme, "theme", new String[]{getString(R.string.s_theme_dark), getString(R.string.s_theme_black), getString(R.string.s_theme_light)},
                new String[]{"dark", "black", "light"}, prefs.theme(), v -> {
                    Ui.load(this);
                    recreate();
                });
        accentRow();
        intChoice(R.string.s_tiles, "tile_size", new int[]{0, 1, 2}, prefs.tileSize(), null,
                new String[]{getString(R.string.s_tiles_s), getString(R.string.s_tiles_m), getString(R.string.s_tiles_l)});
        intChoice(R.string.s_text, "text_scale", new int[]{85, 100, 115, 130, 150}, prefs.textScale(), "%d %%", null);
        toggle(R.string.s_logos, R.string.s_logos_sum, "show_logos", true, null);
        toggle(R.string.s_screen_on, R.string.s_screen_on_sum, "keep_screen_on", false, v -> Ui.window(this));
        toggle(R.string.s_fullscreen, R.string.s_fullscreen_sum, "fullscreen", false, v -> Ui.window(this));

        // ---------------- Backup / about
        section(R.string.s_backup);
        action(getString(R.string.s_export), getString(R.string.s_export_sum), this::export);
        action(getString(R.string.s_import), getString(R.string.s_import_sum), this::pickImport);
        section(R.string.s_about);
        toggle(R.string.s_auto_upd, R.string.s_auto_upd_sum, "auto_update_check", true, null);
        action(getString(R.string.s_check_upd), getString(R.string.s_version, BuildConfig.VERSION_NAME), () -> Updater.checkInteractive(this));
        TextView about = Ui.text(this, getString(R.string.s_about_text), 13, Ui.MUTED, false);
        about.setPadding(dp(4), dp(10), dp(4), 0);
        root.addView(about);

        setContentView(sv);
    }

    // ------------------------------------------------------------------ row builders

    interface Changed<T> {
        void on(T v);
    }

    private void section(int title) {
        TextView t = Ui.text(this, getString(title), 15, Ui.ACCENT, true);
        t.setPadding(dp(4), dp(22), 0, dp(6));
        root.addView(t);
    }

    private LinearLayout row(String title, String summary) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(10), dp(14), dp(10));
        r.setMinimumHeight(dp(60));
        Ui.bg(r, Ui.rounded(this, Ui.CARD, 12));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.text(this, title, 16, Ui.TEXT, false);
        col.addView(t);
        if (summary != null && summary.length() > 0) {
            TextView s = Ui.text(this, summary, 13, Ui.MUTED, false);
            s.setTag("sum");
            col.addView(s);
        }
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);
        root.addView(r, lp);
        return r;
    }

    private void toggle(int title, int summary, final String key, boolean def, final Changed<Boolean> cb) {
        LinearLayout r = row(getString(title), getString(summary));
        final android.widget.Switch sw = new android.widget.Switch(this);
        sw.setChecked(prefs.raw().getBoolean(key, def));
        sw.setOnCheckedChangeListener((CompoundButton b, boolean v) -> {
            prefs.put(key, v);
            if (cb != null) cb.on(v);
        });
        r.addView(sw);
        r.setOnClickListener(v -> sw.toggle());
    }

    private void choice(int title, final String key, final String[] labels, final String[] values, String cur, final Changed<String> cb) {
        int idx = 0;
        for (int i = 0; i < values.length; i++) if (values[i].equals(cur)) idx = i;
        final LinearLayout r = row(getString(title), labels[idx]);
        final int sel = idx;
        r.setOnClickListener(v -> Ui.dialog(this).setTitle(title).setSingleChoiceItems(labels, sel, (d, w) -> {
            d.dismiss();
            prefs.put(key, values[w]);
            setSummary(r, labels[w]);
            if (cb != null) cb.on(values[w]);
        }).setNegativeButton(R.string.cancel, null).show());
    }

    private void intChoice(int title, final String key, final int[] values, int cur, String fmt, String[] names) {
        final String[] labels = new String[values.length];
        int idx = -1;
        for (int i = 0; i < values.length; i++) {
            labels[i] = names != null ? names[i] : String.format(fmt, values[i]);
            if (values[i] == cur) idx = i;
        }
        final LinearLayout r = row(getString(title), idx >= 0 ? labels[idx] : (fmt != null ? String.format(fmt, cur) : String.valueOf(cur)));
        final int sel = idx;
        r.setOnClickListener(v -> Ui.dialog(this).setTitle(title).setSingleChoiceItems(labels, sel, (d, w) -> {
            d.dismiss();
            prefs.put(key, values[w]);
            setSummary(r, labels[w]);
        }).setNegativeButton(R.string.cancel, null).show());
    }

    private static void setSummary(LinearLayout r, String s) {
        View v = r.findViewWithTag("sum");
        if (v instanceof TextView) ((TextView) v).setText(s);
    }

    private void action(String title, String summary, final Runnable run) {
        LinearLayout r = row(title, summary);
        r.setOnClickListener(v -> run.run());
    }

    private void accentRow() {
        LinearLayout r = row(getString(R.string.s_accent), null);
        for (int i = 0; i < Ui.ACCENTS.length; i++) {
            final int idx = i;
            View dot = new View(this);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            g.setColor(Ui.ACCENTS[i]);
            if (prefs.accent() == i) g.setStroke(dp(3), Ui.TEXT);
            Ui.bg(dot, g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(32), dp(32));
            lp.leftMargin = dp(6);
            dot.setOnClickListener(v -> {
                prefs.put("accent", idx);
                Ui.load(this);
                recreate();
            });
            r.addView(dot, lp);
        }
    }

    private String countriesSummary() {
        StringBuilder sb = new StringBuilder();
        for (String c : prefs.countries()) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(c);
        }
        return sb.toString();
    }

    private void chooseCountries() {
        final String[] all = Prefs.ALL_COUNTRIES;
        final String[] labels = new String[all.length];
        final boolean[] checked = new boolean[all.length];
        List<String> cur = prefs.countries();
        for (int i = 0; i < all.length; i++) {
            int id = getResources().getIdentifier("cc_" + all[i].toLowerCase(), "string", getPackageName());
            labels[i] = (id != 0 ? getString(id) : all[i]) + (StationRepo.hasBundled(all[i]) ? "  ✓" : "");
            checked[i] = cur.contains(all[i]);
        }
        Ui.dialog(this).setTitle(R.string.s_countries)
                .setMultiChoiceItems(labels, checked, (d, w, on) -> checked[w] = on)
                .setPositiveButton(R.string.save, (d, w) -> {
                    List<String> out = new ArrayList<>();
                    // keep the user's existing order, then add new ones
                    for (String c : prefs.countries()) {
                        for (int i = 0; i < all.length; i++) if (all[i].equals(c) && checked[i]) out.add(c);
                    }
                    for (int i = 0; i < all.length; i++) if (checked[i] && !out.contains(all[i])) out.add(all[i]);
                    if (out.isEmpty()) out.add("HR");
                    prefs.setCountries(out);
                    recreate();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    // ------------------------------------------------------------------ backup

    private void export() {
        if (Build.VERSION.SDK_INT >= 19) {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, "RadioHR-backup.json");
            try {
                startActivityForResult(i, REQ_EXPORT);
                return;
            } catch (Exception ignored) {
                // some head units have no file picker: fall through to Downloads
            }
        }
        try {
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (!dir.exists() && !dir.mkdirs()) dir = getExternalFilesDir(null);
            File f = new File(dir, "RadioHR-backup.json");
            FileOutputStream o = new FileOutputStream(f);
            o.write(prefs.export().toString(2).getBytes("UTF-8"));
            o.close();
            Toast.makeText(this, getString(R.string.s_export_done, f.getAbsolutePath()), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.error_x, String.valueOf(e.getMessage())), Toast.LENGTH_LONG).show();
        }
    }

    private void pickImport() {
        Intent i = new Intent(Build.VERSION.SDK_INT >= 19 ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_GET_CONTENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try {
            startActivityForResult(i, REQ_IMPORT);
        } catch (Exception e) {
            Toast.makeText(this, R.string.s_no_picker, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        try {
            if (req == REQ_EXPORT) {
                OutputStream o = getContentResolver().openOutputStream(u);
                o.write(prefs.export().toString(2).getBytes("UTF-8"));
                o.close();
                Toast.makeText(this, R.string.s_export_ok, Toast.LENGTH_LONG).show();
            } else if (req == REQ_IMPORT) {
                InputStream in = getContentResolver().openInputStream(u);
                JSONObject o = new JSONObject(new String(StationRepo.readAll(in), "UTF-8"));
                int n = prefs.restore(o);
                Toast.makeText(this, getString(R.string.s_import_ok, n), Toast.LENGTH_LONG).show();
                Lang.apply(this);
                Ui.load(this);
                recreate();
            }
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.error_x, String.valueOf(e.getMessage())), Toast.LENGTH_LONG).show();
        }
    }
}
