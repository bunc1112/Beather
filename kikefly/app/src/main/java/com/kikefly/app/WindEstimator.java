package com.kikefly.app;

/**
 * Wind from GPS only. While the pilot turns, the ground-velocity vectors lie on a circle whose centre is
 * the wind vector and whose radius is the airspeed. A least-squares circle fit over the last minute of
 * fixes gives both, once the turns cover enough directions.
 */
final class WindEstimator {
    private static final int N = 90;
    private final double[] vx = new double[N], vy = new double[N], hd = new double[N];
    private final long[] t = new long[N];
    private int count, head;

    /** Wind blowing FROM this direction (degrees), speed m/s, airspeed m/s; valid = false until enough turning. */
    double fromDeg, speed, airspeed;
    boolean valid;
    long updated;

    void add(long timeMs, double groundSpeed, double trackDeg) {
        if (groundSpeed < 2) return; // standing or walking: no information
        double r = Math.toRadians(trackDeg);
        vx[head] = groundSpeed * Math.sin(r); // east
        vy[head] = groundSpeed * Math.cos(r); // north
        hd[head] = trackDeg;
        t[head] = timeMs;
        head = (head + 1) % N;
        if (count < N) count++;
        compute(timeMs);
    }

    private void compute(long now) {
        // use fixes from the last 90 s
        int n = 0;
        double sx = 0, sy = 0, sxx = 0, syy = 0, sxy = 0, sxxx = 0, syyy = 0, sxyy = 0, sxxy = 0;
        boolean[] sector = new boolean[12];
        for (int k = 0; k < count; k++) {
            if (now - t[k] > 90000) continue;
            double x = vx[k], y = vy[k];
            n++;
            sx += x; sy += y;
            sxx += x * x; syy += y * y; sxy += x * y;
            sxxx += x * x * x; syyy += y * y * y; sxyy += x * y * y; sxxy += x * x * y;
            sector[(int) (((hd[k] % 360) + 360) % 360 / 30) % 12] = true;
        }
        int covered = 0;
        for (boolean b : sector) if (b) covered++;
        if (n < 10 || covered < 7) return; // need turns covering at least ~210°
        // Kasa circle fit: solve for centre (a, b)
        double mx = sx / n, my = sy / n;
        double suu = sxx / n - mx * mx, svv = syy / n - my * my, suv = sxy / n - mx * my;
        double suuu = sxxx / n - 3 * mx * sxx / n + 2 * mx * mx * mx;
        double svvv = syyy / n - 3 * my * syy / n + 2 * my * my * my;
        double suvv = sxyy / n - mx * syy / n - 2 * my * sxy / n + 2 * mx * my * my;
        double svuu = sxxy / n - my * sxx / n - 2 * mx * sxy / n + 2 * my * mx * mx;
        double det = suu * svv - suv * suv;
        if (Math.abs(det) < 1e-6) return;
        double rhs1 = 0.5 * (suuu + suvv), rhs2 = 0.5 * (svvv + svuu);
        double uc = (rhs1 * svv - rhs2 * suv) / det;
        double vc = (rhs2 * suu - rhs1 * suv) / det;
        double a = uc + mx, b = vc + my;
        double rad = Math.sqrt(uc * uc + vc * vc + (suu + svv));
        double ws = Math.sqrt(a * a + b * b);
        if (rad < 3 || rad > 40 || ws > 25) return; // not a sensible fit
        speed = ws;
        airspeed = rad;
        // (a, b) is where the air moves TO; the wind comes FROM the opposite direction
        fromDeg = (Math.toDegrees(Math.atan2(a, b)) + 180 + 360) % 360;
        valid = true;
        updated = now;
    }

    void reset() {
        count = 0;
        head = 0;
        valid = false;
    }
}
