package com.kikefly.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.osmdroid.config.Configuration;

import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_LOCATION = 41;

    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout content;
    private final TextView[] tabs = new TextView[4];
    private int tab;
    private View flyPage;
    MapPage mapPage;
    private LogPage logPage;
    private SettingsPage settingsPage;
    private Runnable afterPermission;

    // instrument views
    private TextView modeChip, gpsInfo, clockInfo, alarmBanner;
    private TextView vSpeed, vAlt, vAltLabel, vVario, vAgl, vTrack, vTrackSub, vWind, vWindSub, vGlide, vHome, vHomeSub,
            vTime, vDist, vFuel, vFuelSub, vSunset, vSunsetSub, vTarget, vTargetSub, uSpeed, uAlt, uAgl, uDist;
    private View fuelCard, targetCard;
    private ArrowView windArrow, homeArrow, targetArrow;
    private VarioBar varioBar;
    private Button mainButton, secondButton;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", MODE_PRIVATE));
        Configuration.getInstance().setUserAgentValue("KikeFly/" + BuildConfig.VERSION_NAME + " (" + getPackageName() + ")");
        getWindow().getDecorView().setBackgroundColor(Ui.BG);

        LinearLayout root = Ui.vbox(this);
        root.setFitsSystemWindows(true); // Android 15: stay clear of status and navigation bars
        root.setBackgroundColor(Ui.BG);
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(tabBar(), new LinearLayout.LayoutParams(-1, Ui.dp(this, 60)));
        setContentView(root);

        flyPage = buildFlyPage();
        mapPage = new MapPage(this);
        logPage = new LogPage(this);
        settingsPage = new SettingsPage(this);
        content.addView(flyPage);
        content.addView(mapPage.view);
        content.addView(logPage.view);
        content.addView(settingsPage.view);
        selectTab(0);
    }

    // ------------------------------------------------------------------ tabs

    private View tabBar() {
        LinearLayout bar = Ui.hbox(this);
        bar.setBackgroundColor(Ui.CARD);
        String[] names = {"LET", "KARTA", "DNEVNIK", "POSTAVKE"};
        for (int i = 0; i < 4; i++) {
            TextView t = Ui.text(this, names[i], 14, Ui.MUTED, true);
            t.setGravity(Gravity.CENTER);
            final int idx = i;
            t.setOnClickListener(v -> selectTab(idx));
            bar.addView(t, new LinearLayout.LayoutParams(0, -1, 1));
            tabs[i] = t;
        }
        return bar;
    }

    void selectTab(int i) {
        tab = i;
        for (int k = 0; k < 4; k++) {
            tabs[k].setTextColor(k == i ? Ui.ORANGE : Ui.MUTED);
            content.getChildAt(k).setVisibility(k == i ? View.VISIBLE : View.GONE);
        }
        if (i == 2) logPage.refresh();
        if (i == 3) settingsPage.refresh();
        if (i == 1) mapPage.onShown();
    }

    // ------------------------------------------------------------------ flight page

    private View buildFlyPage() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout root = Ui.vbox(this);
        int pad = Ui.dp(this, 10);
        root.setPadding(pad, pad, pad, pad);
        sv.addView(root);

        LinearLayout top = Ui.hbox(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        modeChip = Ui.text(this, "ISKLJUČEN", 13, Ui.BG, true);
        modeChip.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        modeChip.setBackground(Ui.round(this, Ui.MUTED, 12));
        top.addView(modeChip);
        gpsInfo = Ui.text(this, "", 13, Ui.MUTED, false);
        gpsInfo.setPadding(Ui.dp(this, 10), 0, 0, 0);
        top.addView(gpsInfo, new LinearLayout.LayoutParams(0, -2, 1));
        clockInfo = Ui.text(this, "", 13, Ui.MUTED, true);
        top.addView(clockInfo);
        root.addView(top);

        alarmBanner = Ui.text(this, "", 18, Ui.WHITE, true);
        alarmBanner.setGravity(Gravity.CENTER);
        alarmBanner.setBackground(Ui.round(this, Ui.RED, 10));
        alarmBanner.setPadding(pad, pad, pad, pad);
        alarmBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-1, -2);
        ap.topMargin = pad;
        root.addView(alarmBanner, ap);

        // row 1: speed | altitude
        LinearLayout r1 = row(root);
        View cSpeed = card(r1, "BRZINA");
        vSpeed = big(cSpeed);
        uSpeed = unit(cSpeed, "km/h");
        View cAlt = card(r1, "VISINA");
        vAltLabel = (TextView) ((LinearLayout) cAlt).getChildAt(0);
        vAlt = big(cAlt);
        uAlt = unit(cAlt, "m");

        // row 2: vario (wide, with bar)
        LinearLayout r2 = row(root);
        View cVario = card(r2, "VARIO");
        LinearLayout vrow = Ui.hbox(this);
        vrow.setGravity(Gravity.CENTER_VERTICAL);
        vVario = Ui.text(this, "+0.0", 44, Ui.WHITE, true);
        vrow.addView(vVario, new LinearLayout.LayoutParams(0, -2, 1));
        varioBar = new VarioBar(this);
        vrow.addView(varioBar, new LinearLayout.LayoutParams(Ui.dp(this, 120), Ui.dp(this, 52)));
        ((LinearLayout) cVario).addView(vrow);
        unit(cVario, "m/s");
        View cAgl = card(r2, "IZNAD STARTA");
        vAgl = big(cAgl);
        uAgl = unit(cAgl, "m");
        ((LinearLayout.LayoutParams) cVario.getLayoutParams()).weight = 1.6f;

        // row 3: track | wind
        LinearLayout r3 = row(root);
        View cTrack = card(r3, "KURS");
        vTrack = big(cTrack);
        vTrackSub = unit(cTrack, "");
        View cWind = card(r3, "VJETAR");
        LinearLayout wrow = Ui.hbox(this);
        wrow.setGravity(Gravity.CENTER_VERTICAL);
        vWind = Ui.text(this, "–", 30, Ui.WHITE, true);
        wrow.addView(vWind, new LinearLayout.LayoutParams(0, -2, 1));
        windArrow = new ArrowView(this, 0xFF6EC6FF);
        wrow.addView(windArrow, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
        ((LinearLayout) cWind).addView(wrow);
        vWindSub = unit(cWind, "napravi krug za procjenu");

        // row 4: glide | to take-off
        LinearLayout r4 = row(root);
        View cGlide = card(r4, "FINESA (L/D)");
        vGlide = big(cGlide);
        unit(cGlide, "m naprijed po m visine");
        View cHome = card(r4, "DO STARTA");
        LinearLayout hrow = Ui.hbox(this);
        hrow.setGravity(Gravity.CENTER_VERTICAL);
        vHome = Ui.text(this, "–", 30, Ui.WHITE, true);
        hrow.addView(vHome, new LinearLayout.LayoutParams(0, -2, 1));
        homeArrow = new ArrowView(this, Ui.ORANGE);
        hrow.addView(homeArrow, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
        ((LinearLayout) cHome).addView(hrow);
        vHomeSub = unit(cHome, "km");

        // row 5: target (only with a go-to waypoint)
        LinearLayout r5 = row(root);
        targetCard = card(r5, "CILJ");
        LinearLayout trow = Ui.hbox(this);
        trow.setGravity(Gravity.CENTER_VERTICAL);
        vTarget = Ui.text(this, "–", 30, Ui.WHITE, true);
        trow.addView(vTarget, new LinearLayout.LayoutParams(0, -2, 1));
        targetArrow = new ArrowView(this, Ui.GREEN);
        trow.addView(targetArrow, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
        ((LinearLayout) targetCard).addView(trow);
        vTargetSub = unit(targetCard, "");
        r5.setVisibility(View.GONE);

        // row 6: time | distance
        LinearLayout r6 = row(root);
        View cTime = card(r6, "TRAJANJE LETA");
        vTime = big(cTime);
        unit(cTime, "h:min:s");
        View cDist = card(r6, "PRELETJENO");
        vDist = big(cDist);
        uDist = unit(cDist, "km");

        // row 7: fuel | sunset
        LinearLayout r7 = row(root);
        fuelCard = card(r7, "GORIVO");
        vFuel = big(fuelCard);
        vFuelSub = unit(fuelCard, "min do rezerve");
        View cSun = card(r7, "ZALAZAK SUNCA");
        vSunset = big(cSun);
        vSunsetSub = unit(cSun, "");

        mainButton = Ui.button(this, "UKLJUČI GPS", Ui.ORANGE, Ui.BG);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 62));
        bp.topMargin = Ui.dp(this, 14);
        root.addView(mainButton, bp);
        mainButton.setOnClickListener(v -> onMainButton());
        secondButton = Ui.button(this, "ZAPOČNI LET ODMAH", Ui.CARD2, Ui.WHITE);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 52));
        sp.topMargin = Ui.dp(this, 8);
        root.addView(secondButton, sp);
        secondButton.setOnClickListener(v -> onSecondButton());

        TextView note = Ui.text(this, "KikeFly je pomoćni instrument. Ne koristi ga kao jedini izvor za navigaciju, zračni prostor, "
                + "vrijeme ili sigurnost leta. GPS i barometarska visina mogu odstupati.", 12, Ui.MUTED, false);
        note.setPadding(0, Ui.dp(this, 14), 0, 0);
        root.addView(note);
        return sv;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout r = Ui.hbox(this);
        parent.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    private View card(LinearLayout row, String label) {
        LinearLayout c = Ui.vbox(this);
        int p = Ui.dp(this, 10);
        c.setPadding(p + 2, p, p, p);
        c.setBackground(Ui.round(this, Ui.CARD, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
        lp.setMargins(Ui.dp(this, 3), Ui.dp(this, 4), Ui.dp(this, 3), Ui.dp(this, 4));
        c.setLayoutParams(lp);
        c.addView(Ui.text(this, label, 11, Ui.MUTED, true));
        row.addView(c);
        return c;
    }

    private TextView big(View card) {
        TextView t = Ui.text(this, "–", Settings.get(this).bigText() ? 50 : 38, Ui.WHITE, true);
        t.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        t.setSingleLine(true);
        ((LinearLayout) card).addView(t);
        return t;
    }

    private TextView unit(View card, String s) {
        TextView t = Ui.text(this, s, 11, Ui.ORANGE, false);
        t.setSingleLine(true);
        ((LinearLayout) card).addView(t);
        return t;
    }

    // ------------------------------------------------------------------ live update

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            updateFly();
            if (tab == 1) mapPage.update();
            main.postDelayed(this, 500);
        }
    };

    private void updateFly() {
        Settings s = Settings.get(this);
        int mode = FlightState.mode;
        boolean fix = FlightState.hasFix && System.currentTimeMillis() - FlightState.fixTime < 10000;
        if (mode == FlightState.FLYING) {
            modeChip.setText(FlightState.demo ? "DEMO LET" : "U LETU");
            modeChip.setBackground(Ui.round(this, Ui.GREEN, 12));
        } else if (mode == FlightState.READY) {
            modeChip.setText(FlightState.demo ? "DEMO" : "SPREMAN");
            modeChip.setBackground(Ui.round(this, Ui.ORANGE, 12));
        } else {
            modeChip.setText("ISKLJUČEN");
            modeChip.setBackground(Ui.round(this, Ui.MUTED, 12));
        }
        String gps = mode == FlightState.IDLE ? "GPS isključen" : !fix ? "Tražim GPS…"
                : String.format(Locale.getDefault(), "GPS ±%.0f m · %d sat", FlightState.accuracy, FlightState.satellites);
        BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
        int batt = bm == null ? -1 : bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        gpsInfo.setText(gps + (batt > 0 ? " · baterija " + batt + "%" : ""));
        clockInfo.setText(Fmt.clock(System.currentTimeMillis()));

        String alarm = FlightState.alarm;
        alarmBanner.setVisibility(alarm.isEmpty() ? View.GONE : View.VISIBLE);
        alarmBanner.setText(alarm);

        boolean live = mode != FlightState.IDLE && fix;
        uSpeed.setText(Fmt.speedUnit(s));
        uAlt.setText(Fmt.altUnit(s) + (Double.isNaN(FlightState.baroAlt) ? " · GPS" : String.format(Locale.getDefault(), " · baro (QNH %.0f)", s.qnh())));
        uAgl.setText(Fmt.altUnit(s));
        uDist.setText(Fmt.distUnit(s));
        vSpeed.setText(live ? Fmt.speedValue(s, FlightState.speedKmh) : "–");
        vAlt.setText(mode != FlightState.IDLE && (fix || !Double.isNaN(FlightState.baroAlt)) ? Fmt.altValue(s, FlightState.alt()) : "–");
        double v = FlightState.vario;
        vVario.setText(mode != FlightState.IDLE ? String.format(Locale.getDefault(), "%+.1f", v) : "–");
        vVario.setTextColor(v > 0.3 ? Ui.GREEN : v < -1.5 ? Ui.RED : Ui.WHITE);
        varioBar.set(mode != FlightState.IDLE ? v : 0);
        vAgl.setText(live && FlightState.hasTakeoff ? Fmt.altValue(s, FlightState.alt() - FlightState.toAlt) : "–");

        vTrack.setText(live && FlightState.speedKmh > 3 ? String.format(Locale.getDefault(), "%03.0f°", FlightState.track) : "–");
        vTrackSub.setText(live && FlightState.speedKmh > 3 ? Geo.compass(FlightState.track) : "");

        if (FlightState.windValid) {
            vWind.setText(Fmt.speedValue(s, FlightState.windSpeed * 3.6));
            vWindSub.setText(String.format(Locale.getDefault(), "%s iz %s (%03.0f°) · zrak %s", Fmt.speedUnit(s),
                    Geo.compass(FlightState.windFrom), FlightState.windFrom, Fmt.speed(s, FlightState.airspeed * 3.6)));
            // arrow shows where the wind blows, relative to the direction of flight
            windArrow.setAngle(FlightState.windFrom + 180 - FlightState.track, true);
        } else {
            vWind.setText("–");
            vWindSub.setText("napravi pun krug za procjenu");
            windArrow.setAngle(0, false);
        }

        vGlide.setText(!Double.isNaN(FlightState.glide) && FlightState.glide < 99 ? String.format(Locale.getDefault(), "%.1f", FlightState.glide) : "–");

        if (live && FlightState.hasTakeoff) {
            double d = Geo.distance(FlightState.lat, FlightState.lon, FlightState.toLat, FlightState.toLon);
            double brg = Geo.bearing(FlightState.lat, FlightState.lon, FlightState.toLat, FlightState.toLon);
            vHome.setText(Fmt.distValue(s, d));
            vHomeSub.setText(Fmt.distUnit(s) + " · " + String.format(Locale.getDefault(), "%03.0f° %s", brg, Geo.compass(brg)) + eta(d));
            homeArrow.setAngle(brg - FlightState.track, d > 20);
        } else {
            vHome.setText("–");
            vHomeSub.setText(Fmt.distUnit(s));
            homeArrow.setAngle(0, false);
        }

        Waypoints.Wp tgt = FlightState.target;
        ((View) targetCard.getParent()).setVisibility(tgt == null ? View.GONE : View.VISIBLE);
        if (tgt != null) {
            ((TextView) ((LinearLayout) targetCard).getChildAt(0)).setText("CILJ: " + tgt.name.toUpperCase(Locale.getDefault()));
            if (live) {
                double d = Geo.distance(FlightState.lat, FlightState.lon, tgt.lat, tgt.lon);
                double brg = Geo.bearing(FlightState.lat, FlightState.lon, tgt.lat, tgt.lon);
                vTarget.setText(Fmt.distValue(s, d));
                vTargetSub.setText(Fmt.distUnit(s) + " · " + String.format(Locale.getDefault(), "%03.0f° %s", brg, Geo.compass(brg)) + eta(d));
                targetArrow.setAngle(brg - FlightState.track, true);
            }
        }

        vTime.setText(mode == FlightState.FLYING ? Fmt.duration(FlightState.elapsedMs) : "0:00:00");
        vDist.setText(Fmt.distValue(s, mode == FlightState.FLYING ? FlightState.distanceM : 0));

        boolean motor = s.flightType() != 2;
        fuelCard.setVisibility(motor ? View.VISIBLE : View.INVISIBLE);
        if (motor) {
            double left = Fmt.fuelMinutesLeft(s) - s.fuelReserveMin();
            vFuel.setText(String.format(Locale.getDefault(), "%.0f", Math.max(0, left)));
            vFuel.setTextColor(left <= 0 ? Ui.RED : left < 15 ? Ui.ORANGE : Ui.WHITE);
            vFuelSub.setText(String.format(Locale.getDefault(), "min do rezerve · %.1f L, %.1f L/h", s.tankLiters(), s.burnLph()));
        }
        if (FlightState.sunset > 0) {
            long left = FlightState.sunset - System.currentTimeMillis();
            vSunset.setText(Fmt.clock(FlightState.sunset));
            vSunsetSub.setText(left > 0 ? "za " + (left / 3600000) + " h " + ((left / 60000) % 60) + " min" : "sunce je zašlo");
            vSunset.setTextColor(left < 30 * 60000L ? Ui.ORANGE : Ui.WHITE);
        } else {
            vSunset.setText("–");
            vSunsetSub.setText("čeka GPS");
        }

        if (mode == FlightState.FLYING) {
            mainButton.setText("ZAVRŠI LET I SPREMI");
            mainButton.setBackground(Ui.round(this, Ui.RED, 14));
            mainButton.setTextColor(Ui.WHITE);
            secondButton.setVisibility(View.GONE);
        } else if (mode == FlightState.READY) {
            mainButton.setText("ZAPOČNI LET SADA");
            mainButton.setBackground(Ui.round(this, Ui.GREEN, 14));
            mainButton.setTextColor(Ui.BG);
            secondButton.setText("ISKLJUČI");
            secondButton.setVisibility(View.VISIBLE);
        } else {
            mainButton.setText(s.autoStart() ? "UKLJUČI · LET KREĆE SAM" : "UKLJUČI I ZAPOČNI LET");
            mainButton.setBackground(Ui.round(this, Ui.ORANGE, 14));
            mainButton.setTextColor(Ui.BG);
            secondButton.setText("ZAPOČNI LET ODMAH");
            secondButton.setVisibility(s.autoStart() ? View.VISIBLE : View.GONE);
        }
        boolean keepOn = s.keepScreenOn() && mode != FlightState.IDLE;
        if (keepOn) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private String eta(double meters) {
        if (FlightState.speedKmh < 5) return "";
        long min = Math.round(meters / (FlightState.speedKmh / 3.6) / 60.0);
        return " · " + (min < 60 ? min + " min" : (min / 60) + " h " + (min % 60) + " min");
    }

    // ------------------------------------------------------------------ buttons

    private void onMainButton() {
        int mode = FlightState.mode;
        if (mode == FlightState.FLYING) {
            Ui.dialog(this).setTitle("Završiti let?")
                    .setMessage("Let će se spremiti u dnevnik.")
                    .setPositiveButton("ZAVRŠI", (d, w) -> service(FlightService.ACTION_STOP))
                    .setNegativeButton("Nastavi let", null).show();
        } else if (mode == FlightState.READY) {
            service(FlightService.ACTION_START);
        } else {
            withLocation(() -> service(FlightService.ACTION_ARM));
        }
    }

    private void onSecondButton() {
        if (FlightState.mode == FlightState.READY) service(FlightService.ACTION_OFF);
        else withLocation(() -> service(FlightService.ACTION_START));
    }

    void startDemo() {
        withLocation(() -> {
            service(FlightService.ACTION_DEMO);
            selectTab(0);
            Toast.makeText(this, "Demo let: 6 minuta simuliranog leta", Toast.LENGTH_LONG).show();
        });
    }

    void service(String action) {
        Intent i = new Intent(this, FlightService.class).setAction(action);
        if (FlightState.mode == FlightState.IDLE && !FlightService.ACTION_SETTINGS.equals(action)) startForegroundService(i);
        else if (FlightState.mode != FlightState.IDLE) startService(i);
    }

    private void withLocation(Runnable r) {
        boolean fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean notif = Build.VERSION.SDK_INT < 33 || checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED;
        if (fine && notif) {
            r.run();
            return;
        }
        afterPermission = r;
        String[] perms = Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, "android.permission.POST_NOTIFICATIONS"}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
        requestPermissions(perms, REQ_LOCATION);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != REQ_LOCATION) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            if (afterPermission != null) afterPermission.run();
        } else {
            Toast.makeText(this, "Za let je potrebna precizna lokacija (GPS).", Toast.LENGTH_LONG).show();
        }
        afterPermission = null;
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onResume() {
        super.onResume();
        mapPage.onResume();
        main.post(refresh);
    }

    @Override
    protected void onPause() {
        main.removeCallbacks(refresh);
        mapPage.onPause();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (tab != 0) selectTab(0);
        else super.onBackPressed();
    }

    /** Settings changed: rebuild the instrument page (text size) and tell the service. */
    void settingsChanged(boolean rebuild) {
        if (FlightState.mode != FlightState.IDLE) service(FlightService.ACTION_SETTINGS);
        if (rebuild) {
            int idx = content.indexOfChild(flyPage);
            content.removeView(flyPage);
            flyPage = buildFlyPage();
            content.addView(flyPage, idx);
            flyPage.setVisibility(tab == 0 ? View.VISIBLE : View.GONE);
        }
    }
}
