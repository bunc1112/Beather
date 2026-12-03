package com.kikefly.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;
import org.osmdroid.views.overlay.ScaleBarOverlay;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Moving map: track-up rotation, flight track, take-off, waypoints, go-to line and flight replay. */
final class MapPage {
    final View view;
    private final MainActivity a;
    private final MapView map;
    private final Polyline track, goLine, replay;
    private final Marker takeoff;
    private final PositionOverlay me;
    private final List<Marker> wpMarkers = new ArrayList<>();
    private final TextView info, followBtn, rotateBtn;
    private final View replayBar;
    private final TextView replayText;
    private boolean follow = true;
    private int drawnPoints;
    private boolean centeredOnce;

    MapPage(MainActivity a) {
        this.a = a;
        FrameLayout root = new FrameLayout(a);
        map = new MapView(a);
        map.setTileSource(TileSourceFactory.MAPNIK);
        map.setMultiTouchControls(true);
        map.setTilesScaledToDpi(true);
        map.getController().setZoom(13.0);
        map.getController().setCenter(new GeoPoint(45.815, 15.982));
        map.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_MOVE && follow) setFollow(false);
            return false;
        });
        root.addView(map, new FrameLayout.LayoutParams(-1, -1));

        replay = line(0xFF4FA3FF, 5);
        track = line(Ui.ORANGE, 5);
        goLine = line(Ui.GREEN, 3);
        takeoff = new Marker(map);
        takeoff.setIcon(dot("T", Ui.ORANGE));
        takeoff.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
        takeoff.setInfoWindow(null);
        takeoff.setEnabled(false);
        map.getOverlays().add(takeoff);
        me = new PositionOverlay(Ui.dp(a, 40));
        me.setEnabled(false);
        map.getOverlays().add(me);
        ScaleBarOverlay scale = new ScaleBarOverlay(map);
        scale.setAlignBottom(true);
        scale.setCentred(true);
        scale.setScaleBarOffset(a.getResources().getDisplayMetrics().widthPixels / 2, Ui.dp(a, 12));
        map.getOverlays().add(scale);
        map.getOverlays().add(new MapEventsOverlay(new MapEventsReceiver() {
            @Override public boolean singleTapConfirmedHelper(GeoPoint p) { return false; }

            @Override
            public boolean longPressHelper(GeoPoint p) {
                askWaypoint(p);
                return true;
            }
        }));

        info = Ui.text(a, "", 15, Ui.WHITE, true);
        info.setBackground(Ui.round(a, 0xCC101820, 10));
        int pad = Ui.dp(a, 8);
        info.setPadding(pad + 4, pad, pad + 4, pad);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        ip.setMargins(pad, pad, Ui.dp(a, 64), pad);
        root.addView(info, ip);

        LinearLayout side = Ui.vbox(a);
        followBtn = sideButton(side, "⌖");
        followBtn.setOnClickListener(v -> setFollow(!follow));
        rotateBtn = sideButton(side, "");
        rotateBtn.setOnClickListener(v -> {
            Settings s = Settings.get(a);
            s.put("rotate_map", !s.rotateMap());
            if (!s.rotateMap()) map.setMapOrientation(0);
            updateRotateBtn();
        });
        TextView addWp = sideButton(side, "+WP");
        addWp.setOnClickListener(v -> {
            if (!FlightState.hasFix) {
                Toast.makeText(a, "Nema GPS pozicije. Dugo pritisni kartu za točku na karti.", Toast.LENGTH_LONG).show();
                return;
            }
            askWaypoint(new GeoPoint(FlightState.lat, FlightState.lon));
        });
        TextView list = sideButton(side, "WP");
        list.setOnClickListener(v -> waypointList());
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        sp.setMargins(pad, pad, pad, pad);
        root.addView(side, sp);

        LinearLayout rb = Ui.hbox(a);
        rb.setGravity(Gravity.CENTER_VERTICAL);
        rb.setBackground(Ui.round(a, 0xEE1F2B36, 12));
        rb.setPadding(pad * 2, pad, pad, pad);
        replayText = Ui.text(a, "", 14, Ui.WHITE, true);
        rb.addView(replayText, new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = Ui.text(a, "ZATVORI", 14, Ui.ORANGE, true);
        close.setPadding(pad * 2, pad, pad, pad);
        close.setOnClickListener(v -> clearReplay());
        rb.addView(close);
        FrameLayout.LayoutParams rp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        rp.setMargins(pad, pad, pad, Ui.dp(a, 40));
        rb.setVisibility(View.GONE);
        replayBar = rb;
        root.addView(rb, rp);

        view = root;
        updateRotateBtn();
        loadWaypoints();
    }

    private Polyline line(int color, float widthDp) {
        Polyline l = new Polyline(map);
        l.getOutlinePaint().setColor(color);
        l.getOutlinePaint().setStrokeWidth(Ui.dp(a, widthDp));
        l.getOutlinePaint().setStrokeCap(Paint.Cap.ROUND);
        l.setInfoWindow(null);
        map.getOverlays().add(l);
        return l;
    }

    private TextView sideButton(LinearLayout side, String label) {
        TextView t = Ui.text(a, label, 16, Ui.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.round(a, 0xDD1F2B36, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(a, 52), Ui.dp(a, 52));
        lp.bottomMargin = Ui.dp(a, 8);
        side.addView(t, lp);
        return t;
    }

    private void setFollow(boolean on) {
        follow = on;
        followBtn.setTextColor(on ? Ui.ORANGE : Ui.WHITE);
        if (on && FlightState.hasFix) map.getController().animateTo(new GeoPoint(FlightState.lat, FlightState.lon));
        if (!on) map.setMapOrientation(0);
    }

    private void updateRotateBtn() {
        boolean r = Settings.get(a).rotateMap();
        rotateBtn.setText(r ? "↑" : "N");
        rotateBtn.setTextColor(r ? Ui.ORANGE : Ui.WHITE);
    }

    // ------------------------------------------------------------------ live

    void onShown() {
        followBtn.setTextColor(follow ? Ui.ORANGE : Ui.WHITE);
        update();
    }

    void update() {
        Settings s = Settings.get(a);
        boolean fix = FlightState.mode != FlightState.IDLE && FlightState.hasFix;
        StringBuilder b = new StringBuilder();
        if (fix) {
            b.append(Fmt.speed(s, FlightState.speedKmh)).append("   ").append(Fmt.alt(s, FlightState.alt()))
                    .append("   ").append(Fmt.vario(FlightState.vario));
            Waypoints.Wp t = FlightState.target;
            if (t != null) {
                double d = Geo.distance(FlightState.lat, FlightState.lon, t.lat, t.lon);
                b.append("\n→ ").append(t.name).append(": ").append(Fmt.dist(s, d));
            } else if (FlightState.hasTakeoff) {
                b.append("\nDo starta: ").append(Fmt.dist(s, Geo.distance(FlightState.lat, FlightState.lon, FlightState.toLat, FlightState.toLon)));
            }
        } else {
            b.append(FlightState.mode == FlightState.IDLE ? "GPS isključen · uključi na stranici LET" : "Tražim GPS…");
            b.append("\nDugo pritisni kartu za novu točku (WP)");
        }
        info.setText(b.toString());

        if (fix) {
            GeoPoint here = new GeoPoint(FlightState.lat, FlightState.lon);
            me.set(here, (float) FlightState.track);
            me.setEnabled(true);
            boolean rotate = s.rotateMap() && follow && FlightState.speedKmh > 4;
            if (rotate) map.setMapOrientation((float) -FlightState.track);
            if (follow || !centeredOnce) {
                map.getController().animateTo(here);
                if (!centeredOnce && map.getZoomLevelDouble() < 14) map.getController().setZoom(15.0);
                centeredOnce = true;
            }
        }
        if (FlightState.hasTakeoff) {
            takeoff.setPosition(new GeoPoint(FlightState.toLat, FlightState.toLon));
            takeoff.setEnabled(true);
        }
        // new track points only
        synchronized (FlightState.track_points) {
            int n = FlightState.track_points.size();
            if (n < drawnPoints) {
                track.setPoints(new ArrayList<GeoPoint>());
                drawnPoints = 0;
            }
            for (int i = drawnPoints; i < n; i++) {
                double[] p = FlightState.track_points.get(i);
                track.addPoint(new GeoPoint(p[0], p[1]));
            }
            drawnPoints = n;
        }
        Waypoints.Wp t = FlightState.target;
        if (t != null && fix) {
            List<GeoPoint> gl = new ArrayList<>();
            gl.add(new GeoPoint(FlightState.lat, FlightState.lon));
            gl.add(new GeoPoint(t.lat, t.lon));
            goLine.setPoints(gl);
            goLine.setEnabled(true);
        } else goLine.setEnabled(false);
        map.invalidate();
    }

    // ------------------------------------------------------------------ waypoints

    private void loadWaypoints() {
        for (Marker m : wpMarkers) map.getOverlays().remove(m);
        wpMarkers.clear();
        for (final Waypoints.Wp w : Waypoints.load(a)) {
            Marker m = new Marker(map);
            m.setPosition(new GeoPoint(w.lat, w.lon));
            m.setIcon(dot("", Ui.GREEN));
            m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
            m.setInfoWindow(null);
            m.setOnMarkerClickListener((mk, mv) -> {
                waypointActions(w);
                return true;
            });
            map.getOverlays().add(1, m);
            wpMarkers.add(m);
        }
        map.invalidate();
    }

    private void askWaypoint(GeoPoint p) {
        final EditText name = new EditText(a);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setText("WP " + (Waypoints.load(a).size() + 1));
        name.selectAll();
        Ui.dialog(a).setTitle("Nova točka")
                .setMessage(String.format(Locale.US, "%.5f, %.5f", p.getLatitude(), p.getLongitude()))
                .setView(name)
                .setPositiveButton("Spremi", (d, w) -> {
                    String n = name.getText().toString().trim();
                    Waypoints.add(a, new Waypoints.Wp(n.isEmpty() ? "WP" : n, p.getLatitude(), p.getLongitude()));
                    loadWaypoints();
                })
                .setNeutralButton("Spremi i leti", (d, w) -> {
                    String n = name.getText().toString().trim();
                    Waypoints.Wp wp = new Waypoints.Wp(n.isEmpty() ? "WP" : n, p.getLatitude(), p.getLongitude());
                    Waypoints.add(a, wp);
                    FlightState.target = wp;
                    loadWaypoints();
                    update();
                })
                .setNegativeButton("Odustani", null).show();
    }

    private void waypointActions(Waypoints.Wp w) {
        Settings s = Settings.get(a);
        String msg = String.format(Locale.US, "%.5f, %.5f", w.lat, w.lon);
        if (FlightState.hasFix) {
            msg += "\nUdaljenost: " + Fmt.dist(s, Geo.distance(FlightState.lat, FlightState.lon, w.lat, w.lon));
        }
        Ui.dialog(a).setTitle(w.name).setMessage(msg)
                .setPositiveButton("LETI DO OVDJE", (d, x) -> {
                    FlightState.target = w;
                    update();
                })
                .setNeutralButton("Obriši", (d, x) -> {
                    Waypoints.remove(a, w);
                    if (FlightState.target != null && FlightState.target.name.equals(w.name)) FlightState.target = null;
                    loadWaypoints();
                })
                .setNegativeButton("Zatvori", null).show();
    }

    private void waypointList() {
        final List<Waypoints.Wp> list = Waypoints.load(a);
        List<String> names = new ArrayList<>();
        names.add(FlightState.target == null ? "✓ Bez cilja (prikaži start)" : "Ukloni cilj (prikaži start)");
        Settings s = Settings.get(a);
        for (Waypoints.Wp w : list) {
            String d = FlightState.hasFix ? " · " + Fmt.dist(s, Geo.distance(FlightState.lat, FlightState.lon, w.lat, w.lon)) : "";
            boolean on = FlightState.target != null && FlightState.target.name.equals(w.name);
            names.add((on ? "✓ " : "") + w.name + d);
        }
        Ui.dialog(a).setTitle(list.isEmpty() ? "Nema točaka – dugo pritisni kartu" : "Točke (WP)")
                .setItems(names.toArray(new String[0]), (d, i) -> {
                    if (i == 0) FlightState.target = null;
                    else {
                        Waypoints.Wp w = list.get(i - 1);
                        map.getController().animateTo(new GeoPoint(w.lat, w.lon));
                        setFollow(false);
                        waypointActions(w);
                    }
                    update();
                })
                .setNegativeButton("Zatvori", null).show();
    }

    // ------------------------------------------------------------------ replay

    void showFlight(FlightLog.Flight f) {
        List<double[]> pts = FlightLog.points(f.csv);
        List<GeoPoint> g = new ArrayList<>();
        for (double[] p : pts) g.add(new GeoPoint(p[1], p[2]));
        replay.setPoints(g);
        replay.setEnabled(true);
        Settings s = Settings.get(a);
        long dur = f.sum.optLong("duration");
        replayText.setText(Fmt.date(f.sum.optLong("start")) + "\n" + Fmt.duration(dur) + " · "
                + Fmt.dist(s, f.sum.optDouble("distance", 0)) + " · max " + Fmt.alt(s, f.sum.optDouble("maxAlt", 0)));
        replayBar.setVisibility(View.VISIBLE);
        setFollow(false);
        map.setMapOrientation(0);
        a.selectTab(1);
        if (g.size() > 1) {
            final BoundingBox box = BoundingBox.fromGeoPoints(g);
            map.post(() -> map.zoomToBoundingBox(box.increaseByScale(1.3f), false));
        } else if (g.size() == 1) map.getController().setCenter(g.get(0));
        map.invalidate();
    }

    private void clearReplay() {
        replay.setPoints(new ArrayList<GeoPoint>());
        replay.setEnabled(false);
        replayBar.setVisibility(View.GONE);
        setFollow(true);
        map.invalidate();
    }

    // ------------------------------------------------------------------ drawing

    private Drawable dot(String label, int color) {
        int s = Ui.dp(a, 26);
        Bitmap bm = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF101820);
        c.drawCircle(s / 2f, s / 2f, s / 2f, p);
        p.setColor(color);
        c.drawCircle(s / 2f, s / 2f, s / 2f - s * 0.12f, p);
        if (!label.isEmpty()) {
            p.setColor(0xFF101820);
            p.setTextSize(s * 0.55f);
            p.setFakeBoldText(true);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText(label, s / 2f, s / 2f + s * 0.2f, p);
        }
        return new BitmapDrawable(a.getResources(), bm);
    }

    /** Pilot position: an arrow drawn in map coordinates, so it points along the track at any map rotation. */
    private static final class PositionOverlay extends org.osmdroid.views.overlay.Overlay {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final android.graphics.Point px = new android.graphics.Point();
        private GeoPoint pos;
        private float track;

        PositionOverlay(int size) {
            fill.setColor(Ui.ORANGE);
            edge.setColor(0xFF101820);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(size * 0.06f);
            float h = size / 2f;
            path.moveTo(0, -h * 0.9f);
            path.lineTo(h * 0.72f, h * 0.8f);
            path.lineTo(0, h * 0.4f);
            path.lineTo(-h * 0.72f, h * 0.8f);
            path.close();
        }

        void set(GeoPoint p, float trackDeg) {
            pos = p;
            track = trackDeg;
        }

        @Override
        public void draw(Canvas c, MapView mv, boolean shadow) {
            if (shadow || pos == null || !isEnabled()) return;
            mv.getProjection().toPixels(pos, px);
            c.save();
            c.translate(px.x, px.y);
            c.rotate(track);
            c.drawPath(path, fill);
            c.drawPath(path, edge);
            c.restore();
        }
    }

    void onResume() {
        map.onResume();
    }

    void onPause() {
        map.onPause();
    }
}
