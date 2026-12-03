package com.kikefly.app;

import android.content.Context;
import android.content.SharedPreferences;

/** All user settings in one place. */
final class Settings {
    private final SharedPreferences p;

    private Settings(Context c) {
        p = c.getApplicationContext().getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static Settings get(Context c) {
        return new Settings(c);
    }

    SharedPreferences raw() { return p; }

    String s(String k, String d) { return p.getString(k, d); }
    boolean b(String k, boolean d) { return p.getBoolean(k, d); }
    int i(String k, int d) { return p.getInt(k, d); }
    float f(String k, float d) { return p.getFloat(k, d); }

    void put(String k, String v) { p.edit().putString(k, v).apply(); }
    void put(String k, boolean v) { p.edit().putBoolean(k, v).apply(); }
    void put(String k, int v) { p.edit().putInt(k, v).apply(); }
    void put(String k, float v) { p.edit().putFloat(k, v).apply(); }

    // pilot and equipment
    String pilot() { return s("pilot", ""); }
    String glider() { return s("glider", ""); }
    /** 0 = foot launch, 1 = trike, 2 = free flight (paraglider, no motor). */
    int flightType() { return i("flight_type", 0); }

    // units
    boolean feet() { return b("unit_feet", false); }
    boolean mph() { return b("unit_mph", false); }

    // altimeter
    /** Sea-level pressure in hPa used by the barometric altimeter. */
    float qnh() { return f("qnh", 1013.25f); }
    /** Set the barometric altimeter to GPS altitude when the flight starts. */
    boolean autoQnh() { return b("auto_qnh", true); }

    // audio vario
    boolean beep() { return b("beep", true); }
    int beepVolume() { return i("beep_volume", 70); }
    float climbThreshold() { return f("climb_threshold", 0.2f); }
    float sinkAlarm() { return f("sink_alarm", -3.0f); }
    boolean sinkTone() { return b("sink_tone", true); }

    // automatic recording
    boolean autoStart() { return b("auto_start", true); }
    int autoStartKmh() { return i("auto_start_kmh", 15); }
    boolean autoStop() { return b("auto_stop", true); }

    // fuel
    float tankLiters() { return f("tank_l", 12f); }
    float burnLph() { return f("burn_lph", 4f); }
    int fuelReserveMin() { return i("fuel_reserve_min", 15); }

    // alarms
    int altAlarm() { return i("alt_alarm", 0); } // metres above sea level, 0 = off
    int sunsetAlarmMin() { return i("sunset_alarm", 30); }

    // display
    boolean keepScreenOn() { return b("screen_on", true); }
    boolean rotateMap() { return b("rotate_map", true); }
    boolean bigText() { return b("big_text", false); }
}
