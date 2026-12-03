package com.kikefly.app;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Numbers as the pilot reads them, in the chosen units. */
final class Fmt {
    private Fmt() {}

    static String speedValue(Settings s, double kmh) {
        return String.format(Locale.getDefault(), "%.0f", s.mph() ? kmh / 1.609344 : kmh);
    }

    static String speedUnit(Settings s) {
        return s.mph() ? "mph" : "km/h";
    }

    static String speed(Settings s, double kmh) {
        return speedValue(s, kmh) + " " + speedUnit(s);
    }

    static String altValue(Settings s, double m) {
        return String.format(Locale.getDefault(), "%.0f", s.feet() ? m * 3.28084 : m);
    }

    static String altUnit(Settings s) {
        return s.feet() ? "ft" : "m";
    }

    static String alt(Settings s, double m) {
        return altValue(s, m) + " " + altUnit(s);
    }

    static String vario(double v) {
        return String.format(Locale.getDefault(), "%+.1f m/s", v);
    }

    static String distValue(Settings s, double m) {
        double v = s.mph() ? m / 1609.344 : m / 1000.0;
        return String.format(Locale.getDefault(), v < 10 ? "%.2f" : "%.1f", v);
    }

    static String distUnit(Settings s) {
        return s.mph() ? "mi" : "km";
    }

    static String dist(Settings s, double m) {
        return distValue(s, m) + " " + distUnit(s);
    }

    static String duration(long ms) {
        long sec = Math.max(0, ms) / 1000;
        return String.format(Locale.getDefault(), "%d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60);
    }

    static String clock(long ms) {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(ms));
    }

    static String date(long ms) {
        return new SimpleDateFormat("dd.MM.yyyy. HH:mm", Locale.getDefault()).format(new Date(ms));
    }

    /** Minutes of fuel left for the current flight (tank / consumption minus time flown). */
    static double fuelMinutesLeft(Settings s) {
        if (s.burnLph() <= 0) return 999;
        double total = s.tankLiters() / s.burnLph() * 60.0;
        return total - FlightState.elapsedMs / 60000.0;
    }

    static String flightType(int t) {
        return t == 1 ? "Paramotor trike" : t == 2 ? "Paraglajder (slobodni let)" : "Paramotor na leđima";
    }
}
