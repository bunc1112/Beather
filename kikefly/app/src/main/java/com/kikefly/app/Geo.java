package com.kikefly.app;

import java.util.Calendar;
import java.util.TimeZone;

/** Distances, bearings and sunset. */
final class Geo {
    private Geo() {}

    static final double R = 6371000.0;

    static double distance(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = p2 - p1, dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * R * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    /** Initial bearing from point 1 to point 2, degrees 0..360. */
    static double bearing(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2), dl = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dl) * Math.cos(p2);
        double x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360;
    }

    static double norm180(double d) {
        d = ((d % 360) + 360) % 360;
        return d > 180 ? d - 360 : d;
    }

    static String compass(double deg) {
        String[] n = {"S", "SSI", "SI", "ISI", "I", "IJI", "JI", "JJI", "J", "JJZ", "JZ", "ZJZ", "Z", "ZSZ", "SZ", "SSZ"};
        return n[(int) Math.round(((deg % 360) + 360) % 360 / 22.5) % 16];
    }

    /**
     * Sunset for today at this place, as epoch millis (NOAA sunrise/sunset algorithm, zenith 90.833°).
     * Returns 0 for polar day/night.
     */
    static long sunset(double lat, double lon, long now) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        c.setTimeInMillis(now);
        int n = c.get(Calendar.DAY_OF_YEAR);
        double lngHour = lon / 15.0;
        double t = n + ((18 - lngHour) / 24.0);
        double m = 0.9856 * t - 3.289;
        double l = m + 1.916 * Math.sin(Math.toRadians(m)) + 0.020 * Math.sin(Math.toRadians(2 * m)) + 282.634;
        l = ((l % 360) + 360) % 360;
        double ra = Math.toDegrees(Math.atan(0.91764 * Math.tan(Math.toRadians(l))));
        ra = ((ra % 360) + 360) % 360;
        double lq = Math.floor(l / 90) * 90, rq = Math.floor(ra / 90) * 90;
        ra = (ra + (lq - rq)) / 15.0;
        double sinDec = 0.39782 * Math.sin(Math.toRadians(l));
        double cosDec = Math.cos(Math.asin(sinDec));
        double cosH = (Math.cos(Math.toRadians(90.833)) - sinDec * Math.sin(Math.toRadians(lat))) / (cosDec * Math.cos(Math.toRadians(lat)));
        if (cosH > 1 || cosH < -1) return 0;
        double h = Math.toDegrees(Math.acos(cosH)) / 15.0;
        double tt = h + ra - 0.06571 * t - 6.622;
        double ut = ((tt - lngHour) % 24 + 24) % 24;
        Calendar r = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        r.setTimeInMillis(now);
        r.set(Calendar.HOUR_OF_DAY, 0);
        r.set(Calendar.MINUTE, 0);
        r.set(Calendar.SECOND, 0);
        r.set(Calendar.MILLISECOND, 0);
        long ms = r.getTimeInMillis() + (long) (ut * 3600000.0);
        // the UTC date can differ from the local date near midnight: pick the sunset closest to now
        if (ms < now - 12 * 3600000L) ms += 24 * 3600000L;
        else if (ms > now + 12 * 3600000L) ms -= 24 * 3600000L;
        return ms;
    }
}
