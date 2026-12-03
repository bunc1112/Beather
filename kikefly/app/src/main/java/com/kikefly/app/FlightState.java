package com.kikefly.app;

import java.util.ArrayList;
import java.util.List;

/** Live values computed by FlightService, read by the screens twice a second. */
final class FlightState {
    private FlightState() {}

    /** idle = service off; ready = GPS on, waiting for take-off; flying = recording. */
    static final int IDLE = 0, READY = 1, FLYING = 2;
    static volatile int mode = IDLE;
    static volatile boolean demo;

    static volatile boolean hasFix;
    static volatile long fixTime;
    static volatile float accuracy;
    static volatile int satellites;
    static volatile double lat, lon;
    static volatile double gpsAlt;
    static volatile double baroAlt = Double.NaN; // NaN = phone has no pressure sensor
    static volatile double pressure;              // hPa
    static volatile double speedKmh, maxSpeedKmh;
    static volatile double track;                 // degrees, direction of travel
    static volatile double vario;                 // m/s, smoothed
    static volatile double glide = Double.NaN;    // ground distance per metre of sink
    static volatile double maxAlt, minAlt;
    static volatile double distanceM;

    static volatile boolean hasTakeoff;
    static volatile double toLat, toLon, toAlt;
    static volatile long startTime;               // flight start, wall clock
    static volatile long elapsedMs;

    static volatile double windFrom, windSpeed, airspeed;
    static volatile boolean windValid;

    static volatile long sunset;                  // epoch ms, 0 = unknown
    static volatile String alarm = "";            // text of the active alarm, "" = none

    /** Altitude to show: barometric when available, otherwise GPS. */
    static double alt() {
        return Double.isNaN(baroAlt) ? gpsAlt : baroAlt;
    }

    /** Recorded points of the current flight (for the map). Guarded by itself. */
    static final List<double[]> track_points = new ArrayList<>();

    /** Waypoint picked for "go to" (null = take-off). */
    static volatile Waypoints.Wp target;
}
