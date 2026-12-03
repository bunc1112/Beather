package hr.auto.radio;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.audiofx.Equalizer;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Equalizer (device bands), presets, bass boost, surround, loudness, balance and volume. */
public class EqualizerActivity extends Activity {
    private Prefs prefs;
    private Equalizer eq;
    private boolean ownEq;
    private final List<VSlider> bands = new ArrayList<>();
    private final List<TextView> bandValues = new ArrayList<>();
    private TextView presetBtn;
    private android.widget.Switch sw;
    private short minLv = -1500, maxLv = 1500;

    @Override
    protected void onCreate(Bundle b) {
        Lang.apply(this);
        super.onCreate(b);
        prefs = Prefs.get(this);
        Ui.load(this);
        Ui.window(this);
        eq = AudioFx.equalizer();
        if (eq == null) {
            eq = AudioFx.probe(this);
            ownEq = eq != null;
        }
        setContentView(build());
    }

    @Override
    protected void onDestroy() {
        if (ownEq && eq != null) {
            try {
                eq.release();
            } catch (Throwable ignored) {
            }
        }
        super.onDestroy();
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private View build() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(24));
        sv.addView(root);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Ui.labelButton(this, "‹  " + getString(R.string.back), 0);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(-2, dp(44)));
        TextView t = Ui.text(this, getString(R.string.eq_title), 22, Ui.TEXT, true);
        t.setPadding(dp(16), 0, 0, 0);
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        sw = new android.widget.Switch(this);
        sw.setChecked(prefs.eqEnabled());
        sw.setOnCheckedChangeListener((CompoundButton c, boolean on) -> {
            prefs.put("eq_enabled", on);
            AudioFx.apply(this);
            refreshEnabled(on);
        });
        head.addView(sw);
        root.addView(head);

        TextView note = Ui.text(this, "", 13, Ui.MUTED, false);
        note.setPadding(0, dp(8), 0, dp(4));
        if (eq == null) note.setText(R.string.eq_unsupported);
        else if (AudioFx.session() < 0) note.setText(R.string.eq_not_playing);
        root.addView(note);

        if (eq != null) {
            try {
                short[] r = eq.getBandLevelRange();
                minLv = r[0];
                maxLv = r[1];
            } catch (Throwable ignored) {
            }
            presetBtn = Ui.labelButton(this, "", 0);
            presetBtn.setOnClickListener(v -> choosePreset());
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, dp(48));
            plp.topMargin = dp(8);
            root.addView(presetBtn, plp);

            HorizontalScrollView hs = new HorizontalScrollView(this);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(12), 0, dp(4));
            hs.addView(row);
            short n = 0;
            try {
                n = eq.getNumberOfBands();
            } catch (Throwable ignored) {
            }
            int[] lv = AudioFx.bandLevels(eq, prefs);
            int colW = Math.max(dp(60), (getResources().getDisplayMetrics().widthPixels - dp(40)) / Math.max(1, (int) n));
            colW = Math.min(colW, dp(110));
            for (short i = 0; i < n; i++) {
                final short band = i;
                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setGravity(Gravity.CENTER_HORIZONTAL);
                TextView val = Ui.text(this, "", 13, Ui.TEXT, false);
                val.setGravity(Gravity.CENTER);
                col.addView(val, new LinearLayout.LayoutParams(-1, -2));
                VSlider s = new VSlider(this, minLv, maxLv);
                s.setValue(lv[i]);
                s.listener = value -> {
                    val.setText(db(value));
                    saveCustomBands();
                };
                col.addView(s, new LinearLayout.LayoutParams(dp(48), dp(200)));
                TextView f = Ui.text(this, freq(eq.getCenterFreq(band)), 13, Ui.MUTED, false);
                f.setGravity(Gravity.CENTER);
                col.addView(f, new LinearLayout.LayoutParams(-1, -2));
                val.setText(db(lv[i]));
                row.addView(col, new LinearLayout.LayoutParams(colW, -2));
                bands.add(s);
                bandValues.add(val);
            }
            root.addView(hs);
            updatePresetLabel();
        }

        section(root, getString(R.string.eq_effects));
        slider(root, getString(R.string.eq_bass), 0, 1000, prefs.bass(), v -> {
            prefs.put("eq_bass", v);
            AudioFx.apply(this);
        }, v -> v / 10 + " %");
        slider(root, getString(R.string.eq_virt), 0, 1000, prefs.virt(), v -> {
            prefs.put("eq_virt", v);
            AudioFx.apply(this);
        }, v -> v / 10 + " %");
        if (Build.VERSION.SDK_INT >= 19) {
            slider(root, getString(R.string.eq_loud), 0, 1500, prefs.loud(), v -> {
                prefs.put("eq_loud", v);
                AudioFx.apply(this);
            }, v -> String.format(Locale.ROOT, "+%.1f dB", v / 100f));
        }
        TextView fxNote = Ui.text(this, getString(R.string.eq_fx_note), 12, Ui.MUTED, false);
        fxNote.setPadding(0, dp(4), 0, 0);
        root.addView(fxNote);

        section(root, getString(R.string.eq_output));
        slider(root, getString(R.string.eq_balance), 0, 200, prefs.balance() + 100, v -> {
            prefs.put("balance", v - 100);
            RadioService.refreshVolume();
        }, v -> v == 100 ? getString(R.string.eq_center) : v < 100 ? "L " + (100 - v) + " %" : "D " + (v - 100) + " %");
        slider(root, getString(R.string.eq_volume), 5, 100, prefs.appVolume(), v -> {
            prefs.put("app_volume", v);
            RadioService.refreshVolume();
        }, v -> v + " %");

        TextView reset = Ui.labelButton(this, getString(R.string.eq_reset), 0);
        reset.setOnClickListener(v -> {
            prefs.raw().edit().putInt("eq_preset", -1).putString("eq_bands", "").putInt("eq_bass", 0)
                    .putInt("eq_virt", 0).putInt("eq_loud", 0).putInt("balance", 0).putInt("app_volume", 100).apply();
            AudioFx.apply(this);
            RadioService.refreshVolume();
            recreate();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, dp(48));
        rlp.topMargin = dp(20);
        root.addView(reset, rlp);
        refreshEnabled(prefs.eqEnabled());
        return sv;
    }

    private void refreshEnabled(boolean on) {
        for (VSlider s : bands) s.setAlpha(on ? 1f : 0.45f);
    }

    interface IntCb {
        void on(int v);
    }

    interface Fmt {
        String f(int v);
    }

    private void section(LinearLayout root, String title) {
        TextView t = Ui.text(this, title, 15, Ui.ACCENT, true);
        t.setPadding(0, dp(22), 0, dp(4));
        root.addView(t);
    }

    private void slider(LinearLayout root, String label, final int min, int max, int value, final IntCb cb, final Fmt fmt) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(6));
        Ui.bg(row, Ui.rounded(this, Ui.CARD, 12));
        LinearLayout top = new LinearLayout(this);
        TextView l = Ui.text(this, label, 16, Ui.TEXT, false);
        top.addView(l, new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView v = Ui.text(this, fmt.f(value), 15, Ui.MUTED, false);
        top.addView(v);
        row.addView(top);
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(value - min);
        sb.setPadding(dp(16), dp(14), dp(16), dp(14));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                v.setText(fmt.f(p + min));
                if (user) cb.on(p + min);
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        row.addView(sb);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        root.addView(row, lp);
    }

    private static String freq(int milliHz) {
        int hz = milliHz / 1000;
        if (hz >= 1000) return String.format(Locale.ROOT, hz % 1000 == 0 ? "%.0f kHz" : "%.1f kHz", hz / 1000f);
        return hz + " Hz";
    }

    private static String db(int mB) {
        return String.format(Locale.ROOT, "%+.1f", mB / 100f);
    }

    private void saveCustomBands() {
        StringBuilder sb = new StringBuilder();
        for (VSlider s : bands) {
            if (sb.length() > 0) sb.append(',');
            sb.append(s.value);
        }
        prefs.raw().edit().putString("eq_bands", sb.toString()).putInt("eq_preset", -1).apply();
        if (!prefs.eqEnabled()) {
            prefs.put("eq_enabled", true);
            if (sw != null) sw.setChecked(true);
        }
        AudioFx.apply(this);
        updatePresetLabel();
    }

    private String[] ownNames() {
        return Locale.getDefault().getLanguage().equals("hr") || prefs.lang().equals("hr")
                ? AudioFx.OWN_PRESET_NAMES_HR : AudioFx.OWN_PRESET_NAMES_EN;
    }

    private void updatePresetLabel() {
        if (presetBtn == null) return;
        int p = prefs.eqPreset();
        String name;
        if (p >= 1000) name = ownNames()[Math.min(ownNames().length - 1, p - 1000)];
        else if (p >= 0) {
            try {
                name = eq.getPresetName((short) p);
            } catch (Throwable e) {
                name = "?";
            }
        } else name = getString(R.string.eq_custom);
        presetBtn.setText(getString(R.string.eq_preset, name));
    }

    private void choosePreset() {
        final List<String> names = new ArrayList<>();
        final List<Integer> ids = new ArrayList<>();
        names.add(getString(R.string.eq_custom));
        ids.add(-1);
        String[] own = ownNames();
        for (int i = 0; i < own.length; i++) {
            names.add(own[i]);
            ids.add(1000 + i);
        }
        try {
            short n = eq.getNumberOfPresets();
            for (short i = 0; i < n; i++) {
                names.add(getString(R.string.eq_device_preset, eq.getPresetName(i)));
                ids.add((int) i);
            }
        } catch (Throwable ignored) {
        }
        Ui.dialog(this).setTitle(R.string.eq_presets).setItems(names.toArray(new String[0]), (d, w) -> {
            prefs.put("eq_preset", ids.get(w));
            if (!prefs.eqEnabled()) prefs.put("eq_enabled", true);
            int[] lv = AudioFx.bandLevels(eq, prefs);
            for (int i = 0; i < bands.size() && i < lv.length; i++) {
                bands.get(i).setValue(lv[i]);
                bandValues.get(i).setText(db(lv[i]));
            }
            if (ids.get(w) != -1) {
                StringBuilder sb = new StringBuilder();
                for (int x : lv) {
                    if (sb.length() > 0) sb.append(',');
                    sb.append(x);
                }
                prefs.put("eq_bands", sb.toString());
            }
            AudioFx.apply(this);
            updatePresetLabel();
            refreshEnabled(true);
            if (sw != null) sw.setChecked(true);
        }).setNegativeButton(R.string.close, null).show();
    }

    /** Simple vertical slider that works on every Android version. */
    static final class VSlider extends View {
        interface Cb {
            void on(int v);
        }

        final int min, max;
        int value;
        Cb listener;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        VSlider(Context c, int min, int max) {
            super(c);
            this.min = min;
            this.max = max;
            setFocusable(true);
        }

        void setValue(int v) {
            value = Math.max(min, Math.min(max, v));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float pad = Ui.dp(getContext(), 14);
            float cx = w / 2;
            float top = pad, bottom = h - pad;
            float frac = (value - min) / (float) (max - min);
            float y = bottom - frac * (bottom - top);
            float zero = bottom - (0 - min) / (float) (max - min) * (bottom - top);
            float tw = Ui.dp(getContext(), 6);
            p.setColor(Ui.CARD_ACTIVE);
            r.set(cx - tw / 2, top, cx + tw / 2, bottom);
            c.drawRoundRect(r, tw, tw, p);
            p.setColor(Ui.ACCENT);
            r.set(cx - tw / 2, Math.min(y, zero), cx + tw / 2, Math.max(y, zero));
            c.drawRect(r, p);
            p.setColor(Ui.MUTED);
            c.drawRect(cx - tw * 1.6f, zero - 1, cx + tw * 1.6f, zero + 1, p);
            p.setColor(Ui.ACCENT);
            c.drawCircle(cx, y, Ui.dp(getContext(), 12), p);
            p.setColor(Ui.ON_ACCENT);
            c.drawCircle(cx, y, Ui.dp(getContext(), 5), p);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!isEnabled()) return false;
            float pad = Ui.dp(getContext(), 14);
            float top = pad, bottom = getHeight() - pad;
            float frac = (bottom - e.getY()) / (bottom - top);
            frac = Math.max(0, Math.min(1, frac));
            int v = Math.round(min + frac * (max - min));
            int step = 50; // 0.5 dB
            v = Math.round(v / (float) step) * step;
            if (Math.abs(v) < 60) v = 0; // snap to flat
            if (v != value) {
                value = Math.max(min, Math.min(max, v));
                invalidate();
                if (listener != null) listener.on(value);
            }
            if (e.getAction() == MotionEvent.ACTION_DOWN && getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            return true;
        }
    }
}
