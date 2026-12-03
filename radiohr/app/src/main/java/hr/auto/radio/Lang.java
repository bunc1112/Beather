package hr.auto.radio;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;

import java.util.Locale;

/** In-app language override (head units often run in English while the driver wants Croatian). */
final class Lang {
    private Lang() {}

    @SuppressWarnings("deprecation")
    static void apply(Context c) {
        String code = Prefs.get(c).lang();
        Locale loc = code.length() == 0 ? Resources.getSystem().getConfiguration().locale : new Locale(code);
        set(c.getResources(), loc);
        if (c.getApplicationContext() != null && c.getApplicationContext() != c) {
            set(c.getApplicationContext().getResources(), loc);
        }
    }

    @SuppressWarnings("deprecation")
    private static void set(Resources r, Locale loc) {
        Configuration cfg = new Configuration(r.getConfiguration());
        cfg.locale = loc;
        r.updateConfiguration(cfg, r.getDisplayMetrics());
    }
}
