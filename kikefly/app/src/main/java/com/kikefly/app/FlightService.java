package com.kikefly.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class FlightService extends Service implements LocationListener {
    public static final String ACTION_START = "com.kikefly.START";
    public static final String ACTION_STOP = "com.kikefly.STOP";
    public static final String ACTION_UPDATE = "com.kikefly.UPDATE";
    public static final String EXTRA_TYPE = "flight_type";
    public static final String EXTRA_ACTIVE = "active";
    public static final String EXTRA_SPEED = "speed";
    public static final String EXTRA_ALT = "altitude";
    public static final String EXTRA_CLIMB = "climb";
    public static final String EXTRA_DISTANCE = "distance";
    public static final String EXTRA_ELAPSED = "elapsed";
    public static final String EXTRA_LAT = "latitude";
    public static final String EXTRA_LON = "longitude";
    private static final String CHANNEL = "kike_fly_flights";

    private LocationManager locationManager;
    private Location previous;
    private long startElapsed;
    private long lastAltitudeTime;
    private double distanceMeters;
    private double climbRate;
    private double altitude;
    private float speedKmh;
    private float maxSpeedKmh;
    private String flightType = "Paramotor na leđima";
    private boolean running;
    private double currentLatitude;
    private double currentLongitude;

    @Override public void onCreate() {
        super.onCreate();
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        createChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopFlight();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_START.equals(intent.getAction()) && !running) {
            flightType = intent.getStringExtra(EXTRA_TYPE) == null ? "Paramotor" : intent.getStringExtra(EXTRA_TYPE);
            startFlight();
        }
        return START_STICKY;
    }

    private void startFlight() {
        running = true;
        previous = null;
        distanceMeters = 0;
        climbRate = 0;
        speedKmh = 0;
        maxSpeedKmh = 0;
        altitude = 0;
        currentLatitude = 0;
        currentLongitude = 0;
        getSharedPreferences("flight_track", MODE_PRIVATE).edit().putString("points", "").apply();
        startElapsed = SystemClock.elapsedRealtime();
        startForeground(7, notification("Let je aktivan • čeka se GPS"));
        try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this);
        } catch (SecurityException e) {
            stopSelf();
        }
        broadcast();
    }

    @Override public void onLocationChanged(Location location) {
        if (!running) return;
        long now = SystemClock.elapsedRealtime();
        if (location.hasAccuracy() && location.getAccuracy() > 60) return;
        if (previous != null) {
            float meters = previous.distanceTo(location);
            long dt = Math.max(1, location.getTime() - previous.getTime());
            if (meters >= 0 && meters < 500) distanceMeters += meters;
            if (location.hasSpeed()) speedKmh = location.getSpeed() * 3.6f;
            else speedKmh = (meters / (dt / 1000f)) * 3.6f;
            if (location.hasAltitude() && previous.hasAltitude()) climbRate = (location.getAltitude() - previous.getAltitude()) / Math.max(1f, dt / 1000f);
        } else if (location.hasSpeed()) {
            speedKmh = location.getSpeed() * 3.6f;
        }
        if (location.hasAltitude()) altitude = location.getAltitude();
        currentLatitude = location.getLatitude();
        currentLongitude = location.getLongitude();
        appendTrackPoint(currentLatitude, currentLongitude);
        if (speedKmh > maxSpeedKmh) maxSpeedKmh = speedKmh;
        previous = new Location(location);
        lastAltitudeTime = now;
        broadcast();
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(7, notification(String.format(Locale.getDefault(), "%.0f km/h • %.0f m", speedKmh, altitude)));
    }

    private void broadcast() {
        Intent i = new Intent(ACTION_UPDATE);
        i.setPackage(getPackageName());
        i.putExtra(EXTRA_ACTIVE, running);
        i.putExtra(EXTRA_SPEED, speedKmh);
        i.putExtra(EXTRA_ALT, altitude);
        i.putExtra(EXTRA_CLIMB, climbRate);
        i.putExtra(EXTRA_DISTANCE, distanceMeters / 1000.0);
        i.putExtra(EXTRA_ELAPSED, running ? SystemClock.elapsedRealtime() - startElapsed : 0L);
        i.putExtra(EXTRA_LAT, currentLatitude);
        i.putExtra(EXTRA_LON, currentLongitude);
        sendBroadcast(i);
    }


    private void appendTrackPoint(double lat, double lon) {
        android.content.SharedPreferences prefs = getSharedPreferences("flight_track", MODE_PRIVATE);
        String old = prefs.getString("points", "");
        String point = String.format(Locale.US, "%.6f,%.6f", lat, lon);
        String updated = old.isEmpty() ? point : old + ";" + point;
        int count = updated.split(";").length;
        if (count > 12000) updated = updated.substring(updated.indexOf(";") + 1);
        prefs.edit().putString("points", updated).apply();
    }

    private void stopFlight() {
        if (!running) { stopSelf(); return; }
        running = false;
        try { locationManager.removeUpdates(this); } catch (SecurityException ignored) { }
        long duration = SystemClock.elapsedRealtime() - startElapsed;
        String stamp = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(new Date());
        String summary = stamp + " | " + flightType + " | " + formatDuration(duration) + " | " + String.format(Locale.getDefault(), "%.2f km", distanceMeters / 1000.0) + " | max. " + String.format(Locale.getDefault(), "%.0f km/h", maxSpeedKmh);
        getSharedPreferences("flights", MODE_PRIVATE).edit().putString("last_" + System.currentTimeMillis(), summary).apply();
        broadcast();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private String formatDuration(long ms) {
        long sec = ms / 1000;
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60);
    }

    private Notification notification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        return b.setContentTitle("KikeFly • " + flightType).setContentText(text).setSmallIcon(android.R.drawable.ic_menu_compass).setContentIntent(pi).setOngoing(true).build();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "KikeFly – aktivni let", NotificationManager.IMPORTANCE_LOW);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(channel);
        }
    }

    @Override public void onProviderDisabled(String provider) { broadcast(); }
    @Override public void onProviderEnabled(String provider) { }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() {
        if (running) {
            try { locationManager.removeUpdates(this); } catch (SecurityException ignored) { }
        }
        super.onDestroy();
    }
}
