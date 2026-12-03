package com.kikefly.app;

import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/** Pilot, equipment, altimeter, audio vario, automatic recording, fuel, alarms and display. */
final class SettingsPage {
    final View view;
    private final MainActivity a;
    private final LinearLayout box;

    SettingsPage(MainActivity a) {
        this.a = a;
        ScrollView sv = new ScrollView(a);
        box = Ui.vbox(a);
        int p = Ui.dp(a, 12);
        box.setPadding(p, p, p, Ui.dp(a, 30));
        sv.addView(box);
        view = sv;
    }

    void refresh() {
        box.removeAllViews();
        Settings s = Settings.get(a);
        box.addView(Ui.text(a, "POSTAVKE", 22, Ui.WHITE, true));

        section("PILOT I OPREMA");
        textRow("Ime pilota", "pilot", s.pilot(), "upisuje se u IGC zapis");
        textRow("Krilo / motor", "glider", s.glider(), "npr. Ozone Spyder 3 / Moster 185");
        choiceRow("Vrsta leta", "flight_type", new String[]{"Paramotor na leđima", "Paramotor trike", "Paraglajder (bez motora)"}, s.flightType(), true);

        section("VISINOMJER");
        TextView qnh = row("QNH (tlak na razini mora)", String.format(Locale.getDefault(), "%.1f hPa", s.qnh()),
                "dodirni za unos · koristi se kad mobitel ima barometar");
        qnh.setOnClickListener(v -> numberDialog("QNH hPa", s.qnh(), true, val -> {
            if (val >= 900 && val <= 1100) s.put("qnh", (float) val);
            refresh();
        }));
        switchRow("Automatski QNH na startu", "auto_qnh", s.autoQnh(), "barometar se poravna s GPS visinom kad uključiš GPS");
        TextView cal = row("Poravnaj s GPS-om sada", "", "postavi QNH tako da barometar = GPS visina");
        cal.setOnClickListener(v -> {
            if (FlightState.pressure <= 0 || !FlightState.hasFix) {
                Toast.makeText(a, "Treba GPS pozicija i barometar.", Toast.LENGTH_LONG).show();
                return;
            }
            double q = FlightState.pressure / Math.pow(1.0 - FlightState.gpsAlt / 44330.0, 5.255);
            s.put("qnh", (float) q);
            a.settingsChanged(false);
            refresh();
        });

        section("ZVUČNI VARIO");
        switchRow("Zvučni vario", "beep", s.beep(), "pištanje pri dizanju, ton pri jakom propadanju");
        intRow("Glasnoća", "beep_volume", s.beepVolume(), "%", 0, 100);
        floatRow("Pištanje od dizanja", "climb_threshold", s.climbThreshold(), "m/s");
        floatRow("Alarm propadanja", "sink_alarm", s.sinkAlarm(), "m/s (negativno)");
        switchRow("Ton propadanja", "sink_tone", s.sinkTone(), null);

        section("AUTOMATSKO SNIMANJE");
        switchRow("Let počinje sam", "auto_start", s.autoStart(), "snimanje kreće kad brzina prijeđe granicu");
        intRow("Brzina za početak leta", "auto_start_kmh", s.autoStartKmh(), "km/h", 5, 60);
        switchRow("Let završava sam", "auto_stop", s.autoStop(), "nakon 1 min stajanja na tlu let se spremi");

        section("GORIVO");
        floatRow("Spremnik", "tank_l", s.tankLiters(), "L");
        floatRow("Potrošnja", "burn_lph", s.burnLph(), "L/h");
        intRow("Rezerva", "fuel_reserve_min", s.fuelReserveMin(), "min", 0, 120);

        section("ALARMI");
        intRow("Najveća visina (zračni prostor)", "alt_alarm", s.altAlarm(), "m nad morem · 0 = isključeno", 0, 9000);
        intRow("Upozorenje prije zalaska", "sunset_alarm", s.sunsetAlarmMin(), "min · 0 = isključeno", 0, 180);

        section("PRIKAZ I JEDINICE");
        switchRow("Ekran uvijek upaljen u letu", "screen_on", s.keepScreenOn(), null);
        switchRow("Karta okrenuta u smjeru leta", "rotate_map", s.rotateMap(), null);
        switchRow("Veliki brojevi", "big_text", s.bigText(), "za nosač na prsima / koljenu");
        switchRow("Visina u stopama (ft)", "unit_feet", s.feet(), null);
        switchRow("Brzina u mph i udaljenost u miljama", "unit_mph", s.mph(), null);

        section("ISPROBAJ");
        TextView demo = row("DEMO LET", "", "6 minuta simuliranog leta: polijetanje, kruženje, vjetar, slijetanje");
        demo.setTextColor(Ui.ORANGE);
        demo.setOnClickListener(v -> a.startDemo());

        section("O APLIKACIJI");
        TextView about = Ui.text(a, "KikeFly " + BuildConfig.VERSION_NAME + "\nKarta: © OpenStreetMap contributors. "
                + "Pregledana područja karte ostaju spremljena i rade bez interneta.\n\n"
                + "KikeFly je pomoćni instrument. Visina, vario, vjetar i gorivo su procjene. Ne koristi ga kao jedini "
                + "izvor za navigaciju, zračni prostor, vrijeme ili sigurnost leta.", 13, Ui.MUTED, false);
        about.setPadding(0, Ui.dp(a, 4), 0, 0);
        box.addView(about);
    }

    // ------------------------------------------------------------------ rows

    interface NumberDone {
        void done(double v);
    }

    private void section(String title) {
        TextView t = Ui.text(a, title, 13, Ui.ORANGE, true);
        t.setPadding(0, Ui.dp(a, 20), 0, Ui.dp(a, 6));
        box.addView(t);
    }

    /** A tappable row: title, value on the right, optional hint. Returns the title view (click target = row). */
    private TextView row(String title, String value, String hint) {
        LinearLayout r = Ui.hbox(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(a, 12);
        r.setPadding(p, p, p, p);
        r.setBackground(Ui.round(a, Ui.CARD, 12));
        LinearLayout texts = Ui.vbox(a);
        TextView t = Ui.text(a, title, 16, Ui.WHITE, true);
        texts.addView(t);
        if (hint != null && !hint.isEmpty()) texts.addView(Ui.text(a, hint, 12, Ui.MUTED, false));
        r.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        TextView v = Ui.text(a, value, 16, Ui.ORANGE, true);
        r.addView(v);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Ui.dp(a, 6);
        box.addView(r, lp);
        // clicks on the title are forwarded from the whole row
        r.setOnClickListener(x -> t.performClick());
        return t;
    }

    private void switchRow(String title, final String key, boolean value, String hint) {
        LinearLayout r = Ui.hbox(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(a, 12);
        r.setPadding(p, p / 2, p, p / 2);
        r.setBackground(Ui.round(a, Ui.CARD, 12));
        LinearLayout texts = Ui.vbox(a);
        texts.addView(Ui.text(a, title, 16, Ui.WHITE, true));
        if (hint != null) texts.addView(Ui.text(a, hint, 12, Ui.MUTED, false));
        r.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw = new Switch(a);
        sw.setChecked(value);
        sw.setOnCheckedChangeListener((b, on) -> {
            Settings.get(a).put(key, on);
            a.settingsChanged(key.equals("big_text"));
        });
        r.addView(sw);
        r.setOnClickListener(x -> sw.toggle());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Ui.dp(a, 6);
        box.addView(r, lp);
    }

    private void textRow(String title, final String key, String value, String hint) {
        TextView t = row(title, value.isEmpty() ? "–" : value, hint);
        t.setOnClickListener(v -> {
            final EditText e = new EditText(a);
            e.setText(value);
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
            Ui.dialog(a).setTitle(title).setView(e)
                    .setPositiveButton("Spremi", (d, w) -> {
                        Settings.get(a).put(key, e.getText().toString().trim());
                        refresh();
                    })
                    .setNegativeButton("Odustani", null).show();
        });
    }

    private void choiceRow(String title, final String key, final String[] options, int value, boolean rebuild) {
        TextView t = row(title, options[Math.max(0, Math.min(options.length - 1, value))], null);
        t.setOnClickListener(v -> Ui.dialog(a).setTitle(title).setSingleChoiceItems(options, value, (d, i) -> {
            Settings.get(a).put(key, i);
            d.dismiss();
            a.settingsChanged(rebuild);
            refresh();
        }).show());
    }

    private void intRow(String title, final String key, int value, String unit, int min, int max) {
        TextView t = row(title, value + " " + unit.split(" ")[0], unit.contains(" ") ? unit.substring(unit.indexOf(' ') + 1) : null);
        t.setOnClickListener(v -> numberDialog(title, value, false, val -> {
            Settings.get(a).put(key, (int) Math.max(min, Math.min(max, Math.round(val))));
            a.settingsChanged(false);
            refresh();
        }));
    }

    private void floatRow(String title, final String key, float value, String unit) {
        TextView t = row(title, String.format(Locale.getDefault(), "%.1f %s", value, unit.split(" ")[0]),
                unit.contains(" ") ? unit.substring(unit.indexOf(' ') + 1) : null);
        t.setOnClickListener(v -> numberDialog(title, value, true, val -> {
            Settings.get(a).put(key, (float) val);
            a.settingsChanged(false);
            refresh();
        }));
    }

    private void numberDialog(String title, double value, boolean decimal, NumberDone done) {
        final EditText e = new EditText(a);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED
                | (decimal ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
        e.setText(decimal ? String.format(Locale.US, "%.1f", value) : String.valueOf((long) value));
        e.selectAll();
        Ui.dialog(a).setTitle(title).setView(e)
                .setPositiveButton("Spremi", (d, w) -> {
                    try {
                        done.done(Double.parseDouble(e.getText().toString().trim().replace(',', '.')));
                    } catch (NumberFormatException ignored) {
                        Toast.makeText(a, "Neispravan broj", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Odustani", null).show();
    }
}
