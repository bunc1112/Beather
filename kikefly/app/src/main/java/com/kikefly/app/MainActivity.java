package com.kikefly.app;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {
    private static final int REQUEST_LOCATION = 41;
    private TextView speed, altitude, climb, distance, timer, status, history;
    private Button startButton, stopButton;
    private Spinner typeSpinner;
    private boolean receiverRegistered;
    private MapView mapView;
    private Marker currentMarker;
    private Polyline flightLine;
    private boolean hasCenteredOnGps;

    private final BroadcastReceiver updates = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!FlightService.ACTION_UPDATE.equals(intent.getAction())) return;
            boolean active = intent.getBooleanExtra(FlightService.EXTRA_ACTIVE, false);
            speed.setText(String.format(Locale.getDefault(), "%.0f", intent.getFloatExtra(FlightService.EXTRA_SPEED, 0)));
            altitude.setText(String.format(Locale.getDefault(), "%.0f", intent.getDoubleExtra(FlightService.EXTRA_ALT, 0)));
            climb.setText(String.format(Locale.getDefault(), "%+.1f", intent.getDoubleExtra(FlightService.EXTRA_CLIMB, 0)));
            distance.setText(String.format(Locale.getDefault(), "%.2f", intent.getDoubleExtra(FlightService.EXTRA_DISTANCE, 0)));
            timer.setText(formatTime(intent.getLongExtra(FlightService.EXTRA_ELAPSED, 0)));
            status.setText(active ? "GPS LET AKTIVAN" : "LET ZAUSTAVLJEN");
            startButton.setEnabled(!active);
            stopButton.setEnabled(active);
            double lat = intent.getDoubleExtra(FlightService.EXTRA_LAT, 0);
            double lon = intent.getDoubleExtra(FlightService.EXTRA_LON, 0);
            if (lat != 0 || lon != 0) updateFlightMap(lat, lon, false);
            if (!active) refreshHistory();
        }
    };

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Configuration.getInstance().load(this, getPreferences(MODE_PRIVATE));
        Configuration.getInstance().setUserAgentValue(getPackageName());
        buildUi();
        refreshHistory();
        loadSavedTrack();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(16, 24, 32));
        scroll.setFitsSystemWindows(true);
        getWindow().getDecorView().setBackgroundColor(Color.rgb(16, 24, 32));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(24));
        scroll.addView(root);

        TextView brand = text("KikeFly", 30, Color.WHITE, true);
        root.addView(brand);
        TextView subtitle = text("PARAMOTOR FLIGHT INSTRUMENT", 12, Color.rgb(245, 166, 35), true);
        root.addView(subtitle);
        status = text("GPS SPREMAN", 13, Color.rgb(120, 210, 150), true);
        status.setPadding(0, dp(18), 0, dp(14));
        root.addView(status);

        LinearLayout grid1 = row();
        grid1.addView(metricCard("BRZINA", "0", "km/h", 1));
        grid1.addView(metricCard("VISINA", "0", "m", 1));
        root.addView(grid1);
        LinearLayout grid2 = row();
        grid2.addView(metricCard("VARIO", "0.0", "m/s", 1));
        grid2.addView(metricCard("UDALJENOST", "0.00", "km", 1));
        root.addView(grid2);

        TextView mapTitle = text("GPS KARTA LETA", 18, Color.WHITE, true);
        mapTitle.setPadding(0, dp(22), 0, dp(8));
        root.addView(mapTitle);
        mapView = new MapView(this);
        mapView.setTileSource(TileSourceFactory.MAPNIK);
        mapView.setMultiTouchControls(true);
        mapView.getController().setZoom(10.0);
        mapView.getController().setCenter(new GeoPoint(45.8150, 15.9819));
        mapView.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(270)));
        mapView.setOnTouchListener((v, ev) -> {
            v.getParent().requestDisallowInterceptTouchEvent(ev.getAction() != android.view.MotionEvent.ACTION_UP
                    && ev.getAction() != android.view.MotionEvent.ACTION_CANCEL);
            return false;
        });
        root.addView(mapView);
        TextView mapHint = text("Karta: © OpenStreetMap contributors. Za prikaz karte potrebna je internetska veza; GPS zapis putanje sprema se na uređaj.", 11, Color.LTGRAY, false);
        mapHint.setPadding(0, dp(6), 0, dp(4));
        root.addView(mapHint);

        TextView elapsedLabel = text("TRAJANJE LETA", 12, Color.LTGRAY, true);
        elapsedLabel.setPadding(0, dp(20), 0, dp(4));
        root.addView(elapsedLabel);
        timer = text("00:00:00", 34, Color.WHITE, true);
        root.addView(timer);

        TextView typeLabel = text("VRSTA PARAMOTORA", 12, Color.LTGRAY, true);
        typeLabel.setPadding(0, dp(20), 0, dp(6));
        root.addView(typeLabel);
        typeSpinner = new Spinner(this);
        String[] types = {"Paramotor na leđima (foot launch)", "Paramotor s kotačima (trike)"};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, types);
        typeSpinner.setAdapter(adapter);
        root.addView(typeSpinner);

        startButton = new Button(this);
        startButton.setText("ZAPOČNI LET");
        startButton.setTextColor(Color.BLACK);
        startButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(245, 166, 35)));
        startButton.setOnClickListener(v -> requestAndStart());
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(58));
        bp.topMargin = dp(18);
        root.addView(startButton, bp);

        stopButton = new Button(this);
        stopButton.setText("ZAVRŠI LET I SPREMI");
        stopButton.setEnabled(false);
        stopButton.setOnClickListener(v -> stopFlight());
        root.addView(stopButton, new LinearLayout.LayoutParams(-1, dp(54)));

        TextView safety = text("NAPOMENA: KikeFly je pomoćni GPS zapisivač. Ne koristi ga kao jedini navigacijski ili sigurnosni instrument. GPS visina i vario mogu odstupati.", 12, Color.LTGRAY, false);
        safety.setPadding(0, dp(18), 0, dp(18));
        root.addView(safety);

        TextView histTitle = text("DNEVNIK LETOVA", 18, Color.WHITE, true);
        root.addView(histTitle);
        history = text("Još nema spremljenih letova.", 13, Color.LTGRAY, false);
        history.setPadding(0, dp(8), 0, 0);
        root.addView(history);
        setContentView(scroll);
        flightLine = new Polyline(mapView);
        flightLine.setWidth(dp(4));
        flightLine.setColor(Color.rgb(245, 166, 35));
        mapView.getOverlays().add(flightLine);
        currentMarker = new Marker(mapView);
        currentMarker.setTitle("Trenutna GPS pozicija");
        currentMarker.setEnabled(false);
        mapView.getOverlays().add(currentMarker);
    }

    private void updateFlightMap(double lat, double lon, boolean center) {
        if (mapView == null || (lat == 0 && lon == 0)) return;
        GeoPoint point = new GeoPoint(lat, lon);
        if (currentMarker != null) {
            currentMarker.setPosition(point);
            currentMarker.setEnabled(true);
        }
        if (flightLine != null) {
            java.util.List<GeoPoint> points = flightLine.getPoints();
            if (points.isEmpty() || points.get(points.size() - 1).distanceTo(point) > 2) points.add(point);
            flightLine.setPoints(points);
        }
        if (center || !hasCenteredOnGps) {
            mapView.getController().animateTo(point);
            if (mapView.getZoomLevelDouble() < 14) mapView.getController().setZoom(14.0);
            hasCenteredOnGps = true;
        }
        mapView.invalidate();
    }

    private void loadSavedTrack() {
        if (mapView == null) return;
        String saved = getSharedPreferences("flight_track", MODE_PRIVATE).getString("points", "");
        if (saved.isEmpty()) return;
        flightLine.setPoints(new java.util.ArrayList<GeoPoint>());
        String[] entries = saved.split(";");
        GeoPoint last = null;
        for (String entry : entries) {
            try {
                String[] pair = entry.split(",");
                GeoPoint point = new GeoPoint(Double.parseDouble(pair[0]), Double.parseDouble(pair[1]));
                if (flightLine != null) flightLine.addPoint(point);
                last = point;
            } catch (Exception ignored) { }
        }
        if (last != null) {
            currentMarker.setPosition(last);
            currentMarker.setEnabled(true);
            mapView.getController().setCenter(last);
            mapView.getController().setZoom(14.0);
            hasCenteredOnGps = true;
        }
        mapView.invalidate();
    }

    private View metricCard(String label, String initial, String unit, int weight) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackgroundColor(Color.rgb(31, 43, 54));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(112), weight);
        p.setMargins(0, dp(5), dp(8), dp(5));
        TextView l = text(label, 11, Color.LTGRAY, true);
        TextView value = text(initial, 30, Color.WHITE, true);
        TextView u = text(unit, 11, Color.rgb(245, 166, 35), false);
        card.addView(l); card.addView(value); card.addView(u);
        switch (label) {
            case "BRZINA": speed = value; break;
            case "VISINA": altitude = value; break;
            case "VARIO": climb = value; break;
            case "UDALJENOST": distance = value; break;
        }
        card.setLayoutParams(p);
        return card;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        return r;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value); t.setTextSize(size); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }

    private void requestAndStart() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            String[] perms = Build.VERSION.SDK_INT >= 33
                    ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, "android.permission.POST_NOTIFICATIONS"}
                    : new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
            requestPermissions(perms, REQUEST_LOCATION);
            return;
        }
        startFlightService();
    }

    private void startFlightService() {
        if (flightLine != null) flightLine.setPoints(new java.util.ArrayList<GeoPoint>());
        hasCenteredOnGps = false;
        if (mapView != null) mapView.invalidate();
        String type = typeSpinner.getSelectedItemPosition() == 0 ? "Paramotor na leđima" : "Paramotor trike";
        Intent i = new Intent(this, FlightService.class);
        i.setAction(FlightService.ACTION_START);
        i.putExtra(FlightService.EXTRA_TYPE, type);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
    }

    private void stopFlight() {
        Intent i = new Intent(this, FlightService.class);
        i.setAction(FlightService.ACTION_STOP);
        startService(i);
        Toast.makeText(this, "Let spremljen u dnevnik.", Toast.LENGTH_SHORT).show();
        refreshHistory();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_LOCATION) {
            boolean fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            if (fine) startFlightService();
            else Toast.makeText(this, "Za GPS praćenje dopusti preciznu lokaciju.", Toast.LENGTH_LONG).show();
        }
    }

    private void refreshHistory() {
        if (history == null) return;
        Map<String, ?> all = getSharedPreferences("flights", MODE_PRIVATE).getAll();
        ArrayList<String> entries = new ArrayList<>();
        for (Map.Entry<String, ?> e : all.entrySet()) if (e.getValue() instanceof String) entries.add((String)e.getValue());
        Collections.sort(entries, Collections.reverseOrder());
        if (entries.isEmpty()) { history.setText("Još nema spremljenih letova."); return; }
        StringBuilder b = new StringBuilder();
        int count = 0;
        for (String e : entries) { if (count++ == 20) break; b.append("• ").append(e).append("\n\n"); }
        history.setText(b.toString());
    }

    private String formatTime(long ms) {
        long s = ms / 1000;
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
    }

    @Override protected void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter(FlightService.ACTION_UPDATE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(updates, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(updates, filter);
        receiverRegistered = true;
        if (mapView != null) mapView.onResume();
        refreshHistory();
    }

    @Override protected void onPause() {
        if (receiverRegistered) { unregisterReceiver(updates); receiverRegistered = false; }
        if (mapView != null) mapView.onPause();
        super.onPause();
    }
}
