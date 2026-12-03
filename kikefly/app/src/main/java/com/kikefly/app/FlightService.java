package com.kikefly.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;

import org.json.JSONObject;

import java.util.Locale;

/**
 * Everything that has to keep running in flight: GPS, barometer, vario, wind, audio vario,
 * automatic take-off / landing detection, alarms and the flight recorder.
 */
public class FlightService extends Service implements LocationListener, SensorEventListener {
    static final String ACTION_ARM = "com.kikefly.ARM";        // GPS on, start recording at take-off
    static final String ACTION_START = "com.kikefly.START";    // start recording now
    static final String ACTION_STOP = "com.kikefly.STOP";      // stop and save
    static final String ACTION_OFF = "com.kikefly.OFF";        // switch everything off
    static final String ACTION_DEMO = "com.kikefly.DEMO";      // simulated flight
    static final String ACTION_SETTINGS = "com.kikefly.SETTINGS";

    private static final String CHANNEL = "kikefly_flight", ALARM_CHANNEL = "kikefly_alarm";
    private static final int NOTIF = 7, NOTIF_DONE = 8;

    private final Handler main = new Handler(Looper.getMainLooper());
    private LocationManager lm;
    private SensorManager sm;
    private PowerManager.WakeLock wake;
    private final Beeper beeper = new Beeper();
    private final WindEstimator wind = new WindEstimator();
    private FlightLog.Recorder rec;
    private Object gnssCallback;
    private Thread demoThread;
    private volatile boolean demoRunning;

    // barometer filter
    private double baroFiltered = Double.NaN;
    private long baroLastNs;
    private final double[] bt = new double[64], ba = new double[64];
    private int bn, bh;
    private double varioSmooth;
    private boolean qnhSet;

    // GPS vario fallback and glide ratio
    private final double[] gt = new double[30], galt = new double[30], gdist = new double[30];
    private int gn, gh;

    private Location prev;
    private int fastFixes;
    private long slowSince;
    private Location lastSlow;
    private long lastAlarmAt;
    private String lastAlarm = "";
    private long lastFixWall;
    private double maxClimb, maxSink;

    @Override
    public void onCreate() {
        super.onCreate();
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        wake = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kikefly:flight");
        channels();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? ACTION_ARM : intent.getAction();
        if (a == null) a = ACTION_ARM;
        switch (a) {
            case ACTION_STOP:
                if (FlightState.mode == FlightState.FLYING) finishFlight(false);
                else shutDown();
                break;
            case ACTION_OFF:
                if (FlightState.mode == FlightState.FLYING) finishFlight(false);
                shutDown();
                break;
            case ACTION_SETTINGS:
                applySettings();
                break;
            case ACTION_START:
                if (!sensorsOn()) startSensors(false);
                if (FlightState.mode != FlightState.FLYING) beginFlight();
                break;
            case ACTION_DEMO:
                if (FlightState.mode == FlightState.FLYING) finishFlight(false);
                stopSensors();
                startSensors(true);
                break;
            default:
                if (!sensorsOn()) startSensors(false);
                if (!Settings.get(this).autoStart() && FlightState.mode != FlightState.FLYING) beginFlight();
                break;
        }
        return START_STICKY;
    }

    private boolean sensorsOn() {
        return FlightState.mode != FlightState.IDLE;
    }

    // ------------------------------------------------------------------ start / stop

    private void startSensors(boolean demo) {
        FlightState.demo = demo;
        FlightState.mode = FlightState.READY;
        FlightState.hasFix = false;
        FlightState.hasTakeoff = false;
        FlightState.alarm = "";
        FlightState.baroAlt = Double.NaN;
        FlightState.target = null;
        qnhSet = false;
        baroFiltered = Double.NaN;
        bn = 0;
        gn = 0;
        prev = null;
        fastFixes = 0;
        wind.reset();
        FlightState.windValid = false;
        synchronized (FlightState.track_points) {
            FlightState.track_points.clear();
        }
        startForeground(NOTIF, notification(demo ? "DEMO • simulirani let" : "Čekam GPS…"));
        if (!wake.isHeld()) wake.acquire(12 * 3600 * 1000L);
        applySettings();
        if (demo) {
            startDemo();
            return;
        }
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper());
        } catch (SecurityException e) {
            shutDown();
            return;
        }
        if (Build.VERSION.SDK_INT >= 24) Gnss.register(this);
        Sensor p = sm.getDefaultSensor(Sensor.TYPE_PRESSURE);
        if (p != null) sm.registerListener(this, p, SensorManager.SENSOR_DELAY_GAME);
        main.postDelayed(tick, 1000);
    }

    private void stopSensors() {
        demoRunning = false;
        try {
            lm.removeUpdates(this);
        } catch (SecurityException ignored) {
        }
        if (Build.VERSION.SDK_INT >= 24) Gnss.unregister(this);
        sm.unregisterListener(this);
        main.removeCallbacks(tick);
    }

    private void shutDown() {
        stopSensors();
        beeper.stop();
        FlightState.mode = FlightState.IDLE;
        FlightState.demo = false;
        if (wake.isHeld()) wake.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void applySettings() {
        Settings s = Settings.get(this);
        beeper.config(s.beep() && FlightState.mode != FlightState.IDLE, s.beepVolume(), s.climbThreshold(), s.sinkAlarm(), s.sinkTone());
    }

    private void beginFlight() {
        long now = System.currentTimeMillis();
        FlightState.mode = FlightState.FLYING;
        FlightState.startTime = now;
        FlightState.elapsedMs = 0;
        FlightState.distanceM = 0;
        FlightState.maxSpeedKmh = 0;
        FlightState.maxAlt = FlightState.alt();
        FlightState.minAlt = FlightState.alt();
        maxClimb = 0;
        maxSink = 0;
        slowSince = 0;
        if (!FlightState.hasTakeoff && FlightState.hasFix) {
            Location l = lastSlow != null ? lastSlow : prev;
            setTakeoff(l != null ? l.getLatitude() : FlightState.lat, l != null ? l.getLongitude() : FlightState.lon, FlightState.alt());
        }
        if (Settings.get(this).autoQnh() && !qnhSet) calibrateQnh();
        try {
            rec = new FlightLog.Recorder(this, now);
        } catch (Exception e) {
            rec = null;
        }
        synchronized (FlightState.track_points) {
            FlightState.track_points.clear();
        }
        updateNotification();
        vibrate(new long[]{0, 120, 80, 120});
    }

    private void finishFlight(boolean automatic) {
        if (FlightState.mode != FlightState.FLYING) return;
        long dur = System.currentTimeMillis() - FlightState.startTime;
        FlightState.mode = FlightState.READY;
        if (rec != null) {
            rec.close();
            try {
                JSONObject j = new JSONObject();
                Settings s = Settings.get(this);
                j.put("start", FlightState.startTime);
                j.put("duration", dur);
                j.put("distance", FlightState.distanceM);
                j.put("maxAlt", FlightState.maxAlt);
                j.put("minAlt", FlightState.minAlt);
                j.put("maxSpeed", FlightState.maxSpeedKmh);
                j.put("maxClimb", maxClimb);
                j.put("maxSink", maxSink);
                j.put("type", s.flightType());
                j.put("glider", s.glider());
                j.put("toLat", FlightState.toLat);
                j.put("toLon", FlightState.toLon);
                j.put("toAlt", FlightState.toAlt);
                j.put("demo", FlightState.demo);
                FlightLog.saveSummary(this, rec.id, j);
            } catch (Exception ignored) {
            }
            rec = null;
        }
        String msg = String.format(Locale.getDefault(), "Let spremljen • %s • %.1f km", Fmt.duration(dur), FlightState.distanceM / 1000);
        notifyDone(msg);
        vibrate(new long[]{0, 300});
        // after landing: switch everything off to save the battery
        shutDown();
    }

    // ------------------------------------------------------------------ GPS

    @Override
    public void onLocationChanged(Location l) {
        handleFix(l, System.currentTimeMillis());
    }

    private void handleFix(Location l, long now) {
        if (l.hasAccuracy() && l.getAccuracy() > 50) return;
        FlightState.hasFix = true;
        FlightState.fixTime = now;
        lastFixWall = SystemClock.elapsedRealtime();
        FlightState.accuracy = l.hasAccuracy() ? l.getAccuracy() : 0;
        FlightState.lat = l.getLatitude();
        FlightState.lon = l.getLongitude();
        if (l.hasAltitude()) FlightState.gpsAlt = l.getAltitude();

        double kmh;
        double track = FlightState.track;
        double meters = 0;
        if (prev != null) {
            meters = prev.distanceTo(l);
            double dt = Math.max(0.2, (l.getTime() - prev.getTime()) / 1000.0);
            kmh = l.hasSpeed() ? l.getSpeed() * 3.6 : meters / dt * 3.6;
            if (l.hasBearing() && kmh > 3) track = l.getBearing();
            else if (meters > 2) track = prev.bearingTo(l);
        } else {
            kmh = l.hasSpeed() ? l.getSpeed() * 3.6 : 0;
        }
        FlightState.speedKmh = kmh;
        FlightState.track = (track + 360) % 360;
        if (FlightState.sunset == 0 || now - FlightState.sunset > 12 * 3600000L) {
            FlightState.sunset = Geo.sunset(l.getLatitude(), l.getLongitude(), now);
        }
        if (!FlightState.hasTakeoff) setTakeoff(l.getLatitude(), l.getLongitude(), FlightState.alt());
        if (Settings.get(this).autoQnh() && !qnhSet && FlightState.mode == FlightState.READY && l.hasAltitude()
                && l.hasAccuracy() && l.getAccuracy() < 12) calibrateQnh();

        wind.add(now, kmh / 3.6, FlightState.track);
        if (wind.valid && now - wind.updated < 180000) {
            FlightState.windValid = true;
            FlightState.windFrom = wind.fromDeg;
            FlightState.windSpeed = wind.speed;
            FlightState.airspeed = wind.airspeed;
        }

        // GPS altitude history: vario without barometer, and glide ratio
        gt[gh] = now / 1000.0;
        galt[gh] = FlightState.alt();
        gdist[gh] = (gn == 0 ? 0 : gdist[(gh + gt.length - 1) % gt.length]) + meters;
        gh = (gh + 1) % gt.length;
        if (gn < gt.length) gn++;
        if (Double.isNaN(FlightState.baroAlt)) {
            FlightState.vario = slope(gt, galt, gn, gh, 5);
            beeper.set(FlightState.vario);
        }
        glide();

        if (kmh < 5) lastSlow = new Location(l);
        Settings s = Settings.get(this);
        if (FlightState.mode == FlightState.READY && s.autoStart()) {
            boolean fast = kmh >= s.autoStartKmh();
            fastFixes = fast ? fastFixes + 1 : 0;
            boolean climbed = FlightState.hasTakeoff && FlightState.alt() - FlightState.toAlt > 30;
            if (fastFixes >= 4 || (climbed && kmh > 8)) beginFlight();
        }
        if (FlightState.mode == FlightState.FLYING) {
            if (prev != null && meters < 500) FlightState.distanceM += meters;
            FlightState.maxSpeedKmh = Math.max(FlightState.maxSpeedKmh, kmh);
            FlightState.maxAlt = Math.max(FlightState.maxAlt, FlightState.alt());
            FlightState.minAlt = Math.min(FlightState.minAlt, FlightState.alt());
            maxClimb = Math.max(maxClimb, FlightState.vario);
            maxSink = Math.min(maxSink, FlightState.vario);
            if (rec != null) rec.add(now, l.getLatitude(), l.getLongitude(), FlightState.gpsAlt, FlightState.baroAlt, kmh);
            synchronized (FlightState.track_points) {
                if (FlightState.track_points.size() < 30000) FlightState.track_points.add(new double[]{l.getLatitude(), l.getLongitude()});
            }
            // landing: slow and level for a minute, after at least a minute in the air
            if (s.autoStop() && now - FlightState.startTime > 60000) {
                if (kmh < 5 && Math.abs(FlightState.vario) < 0.5) {
                    if (slowSince == 0) slowSince = now;
                    else if (now - slowSince > 60000) {
                        finishFlight(true);
                        return;
                    }
                } else slowSince = 0;
            }
        }
        prev = new Location(l);
        updateNotification();
    }

    private void setTakeoff(double lat, double lon, double alt) {
        FlightState.toLat = lat;
        FlightState.toLon = lon;
        FlightState.toAlt = alt;
        FlightState.hasTakeoff = true;
    }

    /** Glide ratio over the last ~15 s: ground distance / height lost. */
    private void glide() {
        if (gn < 10) {
            FlightState.glide = Double.NaN;
            return;
        }
        int newest = (gh + gt.length - 1) % gt.length;
        int back = Math.min(gn - 1, 15);
        int old = (newest - back + gt.length) % gt.length;
        double dd = gdist[newest] - gdist[old];
        double dh = galt[old] - galt[newest];
        FlightState.glide = dh > 1.5 && dd > 30 ? dd / dh : Double.NaN;
    }

    /** Least-squares slope of the last {@code seconds} of samples. */
    private static double slope(double[] t, double[] y, int n, int head, double seconds) {
        if (n < 2) return 0;
        int len = t.length;
        double tEnd = t[(head + len - 1) % len];
        double st = 0, sy = 0, stt = 0, sty = 0;
        int k = 0;
        for (int i = 1; i <= n; i++) {
            int idx = (head - i + len) % len;
            if (tEnd - t[idx] > seconds) break;
            double tt = t[idx] - tEnd;
            st += tt;
            sy += y[idx];
            stt += tt * tt;
            sty += tt * y[idx];
            k++;
        }
        if (k < 2) return 0;
        double d = k * stt - st * st;
        return Math.abs(d) < 1e-9 ? 0 : (k * sty - st * sy) / d;
    }

    @Override public void onProviderDisabled(String provider) { FlightState.hasFix = false; }
    @Override public void onProviderEnabled(String provider) { }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }

    // ------------------------------------------------------------------ barometer

    @Override
    public void onSensorChanged(SensorEvent e) {
        if (e.sensor.getType() != Sensor.TYPE_PRESSURE) return;
        double hpa = e.values[0];
        FlightState.pressure = hpa;
        double raw = 44330.0 * (1.0 - Math.pow(hpa / Settings.get(this).qnh(), 1.0 / 5.255));
        double dt = baroLastNs == 0 ? 0.04 : Math.min(0.5, (e.timestamp - baroLastNs) / 1e9);
        baroLastNs = e.timestamp;
        // low-pass the altitude (tau 0.4 s), then take the slope over the last 1.5 s
        double a = dt / (0.4 + dt);
        baroFiltered = Double.isNaN(baroFiltered) ? raw : baroFiltered + a * (raw - baroFiltered);
        FlightState.baroAlt = baroFiltered;
        bt[bh] = e.timestamp / 1e9;
        ba[bh] = baroFiltered;
        bh = (bh + 1) % bt.length;
        if (bn < bt.length) bn++;
        double v = slope(bt, ba, bn, bh, 1.5);
        double b = dt / (0.5 + dt);
        varioSmooth += b * (v - varioSmooth);
        FlightState.vario = varioSmooth;
        beeper.set(varioSmooth);
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    /** Sets QNH so the barometric altitude equals the current GPS altitude. */
    private void calibrateQnh() {
        if (FlightState.pressure <= 0 || !FlightState.hasFix) return;
        double qnh = FlightState.pressure / Math.pow(1.0 - FlightState.gpsAlt / 44330.0, 5.255);
        if (qnh < 900 || qnh > 1100) return;
        Settings.get(this).put("qnh", (float) qnh);
        baroFiltered = Double.NaN;
        bn = 0;
        qnhSet = true;
        if (!FlightState.hasTakeoff || FlightState.mode == FlightState.READY) FlightState.toAlt = FlightState.gpsAlt;
    }

    // ------------------------------------------------------------------ once a second: alarms, notification

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (FlightState.mode == FlightState.IDLE) return;
            long now = System.currentTimeMillis();
            if (FlightState.mode == FlightState.FLYING) FlightState.elapsedMs = now - FlightState.startTime;
            checkAlarms(now);
            main.postDelayed(this, 1000);
        }
    };

    private void checkAlarms(long now) {
        Settings s = Settings.get(this);
        String alarm = "";
        long repeat = 30000;
        if (FlightState.mode == FlightState.FLYING) {
            if (!FlightState.demo && SystemClock.elapsedRealtime() - lastFixWall > 10000) {
                alarm = "GPS SIGNAL IZGUBLJEN";
            }
            int altMax = s.altAlarm();
            if (altMax > 0 && FlightState.alt() > altMax) {
                alarm = "VISINA IZNAD " + altMax + " m";
                repeat = 10000;
            }
            if (s.flightType() != 2) {
                double left = Fmt.fuelMinutesLeft(s);
                if (left <= s.fuelReserveMin()) alarm = left <= 0 ? "GORIVO: REZERVA POTROŠENA" : String.format(Locale.getDefault(), "GORIVO: %.0f min", left);
            }
            if (FlightState.sunset > 0 && s.sunsetAlarmMin() > 0) {
                long toSunset = FlightState.sunset - now;
                if (toSunset < s.sunsetAlarmMin() * 60000L && toSunset > -3600000L) {
                    if (alarm.isEmpty()) alarm = toSunset > 0 ? "ZALAZAK ZA " + (toSunset / 60000) + " min" : "SUNCE JE ZAŠLO";
                }
            }
        }
        FlightState.alarm = alarm;
        if (!alarm.isEmpty() && (!alarm.equals(lastAlarm) || now - lastAlarmAt > repeat)) {
            lastAlarmAt = now;
            vibrate(new long[]{0, 400, 150, 400, 150, 400});
            alarmNotification(alarm);
        }
        lastAlarm = alarm;
    }

    // ------------------------------------------------------------------ demo flight

    /** A 6-minute simulated paramotor flight near Lučko airfield: take-off run, climb, thermal turns, cruise, landing. */
    private void startDemo() {
        demoRunning = true;
        demoThread = new Thread(() -> {
            double lat = 45.7668, lon = 15.8490, alt = 123, hdg = 135, spd = 0, vs = 0;
            double windE = 2.5, windN = -1.5; // m/s, wind from NNW-ish
            int t = 0;
            final int total = 360;
            while (demoRunning && t < total + 90) {
                if (t < 10) { spd = 0; vs = 0; }                          // waiting
                else if (t < 20) { spd = (t - 10) * 2.2; vs = 0; }        // take-off run
                else if (t < 70) { spd = 11; vs = 2.4; }                  // climb out
                else if (t < 160) { spd = 10.5; vs = 1.2; hdg += 9; }     // turning in a thermal
                else if (t < 260) { spd = 12.5; vs = 0.1; hdg = 60 + 20 * Math.sin(t / 25.0); } // cruise
                else if (t < 300) { spd = 11; vs = -1.8; hdg = 250; }     // descent back
                else if (t < 340) { spd = 10; vs = -1.4; hdg = 315; }     // final approach
                else if (t < 350) { spd = Math.max(0, 10 - (t - 340) * 1.2); vs = alt > 124 ? -1.5 : 0; } // flare
                else { spd = 0; vs = 0; }                                   // landed
                double air = spd;
                double ge = air * Math.sin(Math.toRadians(hdg)) + (spd > 0 ? windE : 0);
                double gn2 = air * Math.cos(Math.toRadians(hdg)) + (spd > 0 ? windN : 0);
                double gs = Math.hypot(ge, gn2);
                double trk = (Math.toDegrees(Math.atan2(ge, gn2)) + 360) % 360;
                lat += gn2 / 111320.0;
                lon += ge / (111320.0 * Math.cos(Math.toRadians(lat)));
                alt = Math.max(123, alt + vs);
                final Location l = new Location("demo");
                l.setLatitude(lat);
                l.setLongitude(lon);
                l.setAltitude(alt + (Math.random() - 0.5) * 1.5);
                l.setSpeed((float) gs);
                l.setBearing((float) trk);
                l.setAccuracy(4);
                l.setTime(System.currentTimeMillis());
                final double fakeAlt = alt, fakeVs = vs;
                main.post(() -> {
                    if (!demoRunning) return;
                    FlightState.satellites = 14;
                    FlightState.baroAlt = fakeAlt;
                    FlightState.pressure = 1013.25 * Math.pow(1 - fakeAlt / 44330.0, 5.255);
                    FlightState.vario = FlightState.vario + 0.5 * (fakeVs - FlightState.vario);
                    beeper.set(FlightState.vario);
                    handleFix(l, System.currentTimeMillis());
                });
                t++;
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    return;
                }
            }
            main.post(() -> {
                if (FlightState.demo && FlightState.mode == FlightState.FLYING) finishFlight(true);
                if (FlightState.demo) shutDown();
            });
        }, "demo");
        demoThread.start();
        main.postDelayed(tick, 1000);
    }

    // ------------------------------------------------------------------ notifications, vibration

    private void channels() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "KikeFly – let", NotificationManager.IMPORTANCE_LOW));
        NotificationChannel al = new NotificationChannel(ALARM_CHANNEL, "KikeFly – alarmi", NotificationManager.IMPORTANCE_HIGH);
        al.enableVibration(true);
        nm.createNotificationChannel(al);
    }

    private PendingIntent openApp() {
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification notification(String text) {
        Intent stop = new Intent(this, FlightService.class).setAction(ACTION_STOP);
        PendingIntent ps = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String title = FlightState.mode == FlightState.FLYING ? "KikeFly • let " + Fmt.duration(FlightState.elapsedMs)
                : FlightState.demo ? "KikeFly • demo" : "KikeFly • spreman";
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentIntent(openApp())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null,
                        FlightState.mode == FlightState.FLYING ? "Završi let" : "Isključi", ps).build())
                .build();
    }

    private long lastNotif;

    private void updateNotification() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastNotif < 2000) return;
        lastNotif = now;
        Settings s = Settings.get(this);
        String text = FlightState.mode == FlightState.FLYING
                ? Fmt.speed(s, FlightState.speedKmh) + " • " + Fmt.alt(s, FlightState.alt()) + " • " + Fmt.vario(FlightState.vario)
                : "GPS ±" + Math.round(FlightState.accuracy) + " m • čekam polijetanje (" + s.autoStartKmh() + " km/h)";
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTIF, notification(text));
    }

    private void alarmNotification(String text) {
        Notification n = new Notification.Builder(this, ALARM_CHANNEL)
                .setContentTitle("KikeFly • ALARM")
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .build();
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTIF + 10, n);
    }

    private void notifyDone(String text) {
        Notification n = new Notification.Builder(this, CHANNEL)
                .setContentTitle("KikeFly")
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .build();
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTIF_DONE, n);
    }

    private void vibrate(long[] pattern) {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) v.vibrate(VibrationEffect.createWaveform(pattern, -1));
        } catch (Exception ignored) {
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        if (FlightState.mode == FlightState.FLYING) finishFlight(false);
        stopSensors();
        beeper.stop();
        FlightState.mode = FlightState.IDLE;
        if (wake.isHeld()) wake.release();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ satellites (Android 7+)

    @android.annotation.TargetApi(24)
    private static final class Gnss {
        static void register(FlightService s) {
            GnssStatus.Callback cb = new GnssStatus.Callback() {
                @Override
                public void onSatelliteStatusChanged(GnssStatus status) {
                    int used = 0;
                    for (int i = 0; i < status.getSatelliteCount(); i++) if (status.usedInFix(i)) used++;
                    FlightState.satellites = used;
                }
            };
            try {
                s.lm.registerGnssStatusCallback(cb, new Handler(Looper.getMainLooper()));
                s.gnssCallback = cb;
            } catch (SecurityException ignored) {
            }
        }

        static void unregister(FlightService s) {
            if (s.gnssCallback != null) s.lm.unregisterGnssStatusCallback((GnssStatus.Callback) s.gnssCallback);
            s.gnssCallback = null;
        }
    }
}
