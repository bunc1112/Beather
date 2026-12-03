package hr.auto.radio;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** All settings in one place. Same preference file ("radio") as the original app, so old data carries over. */
final class Prefs {
    static final String FILE = "radio";

    /** Countries offered in Settings, in display order. The first six have a bundled, checked list. */
    static final String[] ALL_COUNTRIES = {
            "HR", "SI", "BA", "RS", "ME", "MK", "HU", "AT", "DE", "IT", "CH", "SK", "CZ", "PL", "GB", "FR", "ES", "NL", "US"
    };
    static final String DEFAULT_COUNTRIES = "HR,SI,HU,RS,BA,ME";

    private final SharedPreferences p;

    private Prefs(Context c) {
        p = c.getApplicationContext() != null
                ? c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE)
                : c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static Prefs get(Context c) {
        return new Prefs(c);
    }

    SharedPreferences raw() {
        return p;
    }

    private boolean b(String k, boolean d) { return p.getBoolean(k, d); }
    private int i(String k, int d) { return p.getInt(k, d); }
    private String s(String k, String d) { return p.getString(k, d); }

    void put(String k, boolean v) { p.edit().putBoolean(k, v).apply(); }
    void put(String k, int v) { p.edit().putInt(k, v).apply(); }
    void put(String k, String v) { p.edit().putString(k, v).apply(); }

    // ---- General
    String lang() { return s("lang", ""); }
    boolean autoplay() { return b("autoplay", true); }
    boolean bootStart() { return b("boot_start", false); }
    int bootDelay() { return i("boot_delay", 8); }
    boolean bootOpenApp() { return b("boot_open", false); }
    int updateDays() { return i("update_days", 1); }

    // ---- Connection
    boolean reconnectForever() { return b("reconnect_forever", true); }
    int retries() { return i("retries", 5); }
    int timeoutSec() { return i("timeout", 20); }
    boolean useProxy() { return b("proxy", true); }
    /** ExoPlayer on Android 5+: starts streams after ~0.7 s instead of several seconds. */
    boolean fastEngine() { return b("fast_engine", true); }
    boolean lenientTls() { return b("lenient_tls", false); }
    boolean allowVideo() { return b("allow_video", true); }
    boolean warm() { return b("warm", true); }
    int warmCount() { return i("warm_count", 4); }
    boolean wifiOnlyWarm() { return b("warm_wifi_only", false); }

    // ---- Audio
    /** "duck", "pause" or "ignore": what to do when navigation or another app speaks briefly. */
    String focusMode() { return s("focus_mode", "duck"); }
    int duckLevel() { return i("duck_level", 25); }
    boolean resumeAfterLoss() { return b("resume_after_loss", true); }
    int balance() { return i("balance", 0); }
    int appVolume() { return i("app_volume", 100); }
    boolean eqEnabled() { return b("eq_enabled", false); }
    int eqPreset() { return i("eq_preset", -1); }
    String eqBands() { return s("eq_bands", ""); }
    int bass() { return i("eq_bass", 0); }
    int virt() { return i("eq_virt", 0); }
    int loud() { return i("eq_loud", 0); }

    // ---- Display
    boolean showLogos() { return b("show_logos", true); }
    boolean keepScreenOn() { return b("keep_screen_on", false); }
    boolean fullscreen() { return b("fullscreen", false); }
    /** 0 = compact, 1 = normal, 2 = large (for big car screens). */
    int tileSize() { return i("tile_size", 1); }
    int textScale() { return i("text_scale", 100); }
    String theme() { return s("theme", "dark"); }
    int accent() { return i("accent", 0); }
    boolean showTitle() { return b("show_title", true); }
    /** "auto", "UTF-8", "windows-1250", "ISO-8859-2", "windows-1252". */
    String titleCharset() { return s("title_charset", "auto"); }
    boolean showNotification() { return b("notif", true); }

    // ---- Stations
    List<String> countries() {
        String v = s("countries", DEFAULT_COUNTRIES);
        List<String> out = new ArrayList<>();
        for (String c : v.split(",")) if (c.trim().length() == 2) out.add(c.trim());
        if (out.isEmpty()) out.addAll(Arrays.asList(DEFAULT_COUNTRIES.split(",")));
        return out;
    }

    void setCountries(List<String> c) {
        StringBuilder sb = new StringBuilder();
        for (String x : c) { if (sb.length() > 0) sb.append(','); sb.append(x); }
        put("countries", sb.toString());
    }

    // ---- Backup
    JSONObject export() throws Exception {
        JSONObject o = new JSONObject();
        for (Map.Entry<String, ?> e : p.getAll().entrySet()) {
            String k = e.getKey();
            if (k.startsWith("fail_") || k.equals("lastUpdate")) continue;
            Object v = e.getValue();
            JSONObject t = new JSONObject();
            if (v instanceof Boolean) t.put("b", v);
            else if (v instanceof Integer) t.put("i", v);
            else if (v instanceof Long) t.put("l", v);
            else if (v instanceof Float) t.put("f", (double) (Float) v);
            else if (v instanceof String) t.put("s", v);
            else continue;
            o.put(k, t);
        }
        JSONObject root = new JSONObject();
        root.put("app", "RadioHR+");
        root.put("version", 2);
        root.put("prefs", o);
        return root;
    }

    int restore(JSONObject root) throws Exception {
        JSONObject o = root.getJSONObject("prefs");
        SharedPreferences.Editor e = p.edit();
        int n = 0;
        for (Iterator<String> it = o.keys(); it.hasNext(); ) {
            String k = it.next();
            JSONObject t = o.getJSONObject(k);
            if (t.has("b")) e.putBoolean(k, t.getBoolean("b"));
            else if (t.has("i")) e.putInt(k, t.getInt("i"));
            else if (t.has("l")) e.putLong(k, t.getLong("l"));
            else if (t.has("f")) e.putFloat(k, (float) t.getDouble("f"));
            else if (t.has("s")) e.putString(k, t.getString("s"));
            else continue;
            n++;
        }
        e.apply();
        return n;
    }

    static JSONArray arr(String json) {
        try {
            return new JSONArray(json == null ? "[]" : json);
        } catch (Exception e) {
            return new JSONArray();
        }
    }
}
