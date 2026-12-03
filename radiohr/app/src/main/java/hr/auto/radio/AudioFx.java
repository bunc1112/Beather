package hr.auto.radio;

import android.content.Context;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.Virtualizer;
import android.os.Build;

/**
 * Equalizer, bass boost, surround (virtualizer) and loudness, attached to the player's audio
 * session. Head units differ a lot: every effect is optional and failures are ignored.
 */
final class AudioFx {
    /** Built-in presets used when the device has none of its own (values in millibels for 5 bands). */
    static final String[] OWN_PRESET_NAMES_EN = {"Flat", "Car", "Bass", "Vocal / talk", "Rock", "Pop", "Jazz", "Classical", "Treble", "Loudness"};
    static final String[] OWN_PRESET_NAMES_HR = {"Ravno", "Auto", "Basovi", "Govor", "Rock", "Pop", "Jazz", "Klasika", "Visoki", "Loudness"};
    /** Gains at roughly 60 Hz, 230 Hz, 910 Hz, 3.6 kHz, 14 kHz. */
    static final int[][] OWN_PRESETS = {
            {0, 0, 0, 0, 0},
            {400, 200, -100, 200, 400},
            {800, 500, 0, 0, 0},
            {-300, 0, 400, 500, 100},
            {500, 300, -200, 300, 500},
            {-100, 200, 500, 200, -100},
            {400, 200, -200, 200, 500},
            {500, 300, -200, 400, 400},
            {0, 0, 0, 400, 800},
            {600, 300, 0, 300, 600},
    };

    private static Equalizer eq;
    private static BassBoost bass;
    private static Virtualizer virt;
    private static Object loud; // LoudnessEnhancer (API 19+)
    private static int session = -1;
    private static boolean eqFailed;

    private AudioFx() {}

    /** Attaches effects to a new audio session (call after the player is created). */
    static synchronized void attach(Context c, int audioSession) {
        if (audioSession == session && eq != null) {
            apply(c);
            return;
        }
        release();
        session = audioSession;
        apply(c);
    }

    static synchronized void release() {
        try { if (eq != null) eq.release(); } catch (Throwable ignored) {}
        try { if (bass != null) bass.release(); } catch (Throwable ignored) {}
        try { if (virt != null) virt.release(); } catch (Throwable ignored) {}
        try { if (loud != null && Build.VERSION.SDK_INT >= 19) Loud19.release(); } catch (Throwable ignored) {}
        eq = null;
        bass = null;
        virt = null;
        loud = null;
        session = -1;
        eqFailed = false;
    }

    /** Re-applies all settings (called when the user moves a slider). */
    static synchronized void apply(Context c) {
        if (session < 0) return;
        Prefs p = Prefs.get(c);
        boolean on = p.eqEnabled();
        if (eq == null && !eqFailed) {
            // created even when off, so the equalizer screen can show the real bands
            try { eq = new Equalizer(0, session); } catch (Throwable e) { eq = null; eqFailed = true; }
        }
        if (eq != null) {
            try {
                eq.setEnabled(on);
                if (on) setBands(eq, p);
            } catch (Throwable ignored) {
            }
        }
        int b = p.bass();
        if (on && b > 0 && bass == null) {
            try { bass = new BassBoost(0, session); } catch (Throwable e) { bass = null; }
        }
        if (bass != null) {
            try {
                bass.setEnabled(on && b > 0);
                if (on && b > 0 && bass.getStrengthSupported()) bass.setStrength((short) b);
            } catch (Throwable ignored) {
            }
        }
        int v = p.virt();
        if (on && v > 0 && virt == null) {
            try { virt = new Virtualizer(0, session); } catch (Throwable e) { virt = null; }
        }
        if (virt != null) {
            try {
                virt.setEnabled(on && v > 0);
                if (on && v > 0 && virt.getStrengthSupported()) virt.setStrength((short) v);
            } catch (Throwable ignored) {
            }
        }
        int l = p.loud();
        if (Build.VERSION.SDK_INT >= 19) Loud19.apply(on, l);
    }

    @android.annotation.TargetApi(19)
    private static final class Loud19 {
        static void release() {
            ((LoudnessEnhancer) loud).release();
        }

        static void apply(boolean on, int gain) {
            if (on && gain > 0 && loud == null) {
                try { loud = new LoudnessEnhancer(session); } catch (Throwable e) { loud = null; }
            }
            if (loud != null) {
                try {
                    LoudnessEnhancer le = (LoudnessEnhancer) loud;
                    le.setTargetGain(on ? gain : 0);
                    le.setEnabled(on && gain > 0);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void setBands(Equalizer e, Prefs p) {
        short n = e.getNumberOfBands();
        short[] range = e.getBandLevelRange();
        int[] levels = bandLevels(e, p);
        for (short i = 0; i < n; i++) {
            int lv = Math.max(range[0], Math.min(range[1], levels[i]));
            e.setBandLevel(i, (short) lv);
        }
    }

    /** Current band levels from the settings (custom values or the chosen preset). */
    static int[] bandLevels(Equalizer e, Prefs p) {
        short n = e.getNumberOfBands();
        int[] out = new int[n];
        int preset = p.eqPreset();
        if (preset >= 1000) {
            int[] own = OWN_PRESETS[Math.min(OWN_PRESETS.length - 1, preset - 1000)];
            for (short i = 0; i < n; i++) out[i] = interpolate(own, e.getCenterFreq(i) / 1000);
            return out;
        }
        if (preset >= 0 && preset < e.getNumberOfPresets()) {
            try {
                e.usePreset((short) preset);
                for (short i = 0; i < n; i++) out[i] = e.getBandLevel(i);
                return out;
            } catch (Throwable ignored) {
            }
        }
        String[] parts = p.eqBands().split(",");
        for (int i = 0; i < n; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].trim());
            } catch (Exception ex) {
                out[i] = 0;
            }
        }
        return out;
    }

    /** Maps our 5-point curve onto however many bands the device has (log-frequency interpolation). */
    static int interpolate(int[] curve, int hz) {
        double[] f = {60, 230, 910, 3600, 14000};
        double x = Math.log(Math.max(20, hz));
        if (x <= Math.log(f[0])) return curve[0];
        for (int i = 0; i < f.length - 1; i++) {
            double a = Math.log(f[i]), b = Math.log(f[i + 1]);
            if (x <= b) {
                double t = (x - a) / (b - a);
                return (int) Math.round(curve[i] + t * (curve[i + 1] - curve[i]));
            }
        }
        return curve[curve.length - 1];
    }

    static synchronized Equalizer equalizer() {
        return eq;
    }

    static synchronized int session() {
        return session;
    }

    /** Creates a temporary equalizer to read band info when nothing is playing. */
    static Equalizer probe(Context c) {
        if (Build.VERSION.SDK_INT >= 21) {
            try {
                android.media.AudioManager am = (android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
                return new Equalizer(0, am.generateAudioSessionId());
            } catch (Throwable ignored) {
            }
        }
        try {
            return new Equalizer(0, 0);
        } catch (Throwable e) {
            return null;
        }
    }
}
