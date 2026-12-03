package com.kikefly.app;

import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Flight log: every saved flight with its statistics, replay on the map and IGC / GPX / KML sharing. */
final class LogPage {
    final View view;
    private final MainActivity a;
    private final LinearLayout list;

    LogPage(MainActivity a) {
        this.a = a;
        ScrollView sv = new ScrollView(a);
        list = Ui.vbox(a);
        int p = Ui.dp(a, 12);
        list.setPadding(p, p, p, p);
        sv.addView(list);
        view = sv;
    }

    void refresh() {
        list.removeAllViews();
        Settings s = Settings.get(a);
        List<FlightLog.Flight> flights = FlightLog.list(a);
        long totalMs = 0;
        double totalKm = 0;
        int real = 0;
        for (FlightLog.Flight f : flights) {
            if (f.sum.optBoolean("demo")) continue;
            real++;
            totalMs += f.sum.optLong("duration");
            totalKm += f.sum.optDouble("distance", 0) / 1000.0;
        }
        list.addView(Ui.text(a, "DNEVNIK LETOVA", 22, Ui.WHITE, true));
        TextView tot = Ui.text(a, String.format(Locale.getDefault(), "%d letova · ukupno %s h · %.0f %s", real,
                Fmt.duration(totalMs).replaceAll(":\\d\\d$", ""), s.mph() ? totalKm / 1.609 : totalKm, Fmt.distUnit(s)), 14, Ui.ORANGE, true);
        tot.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 10));
        list.addView(tot);
        if (flights.isEmpty()) {
            TextView e = Ui.text(a, "Još nema letova. Uključi GPS na stranici LET – let se snima sam kad poletiš. "
                    + "Za probu: POSTAVKE → DEMO LET.", 14, Ui.MUTED, false);
            list.addView(e);
        }
        for (final FlightLog.Flight f : flights) list.addView(row(f, s));
        legacy();
    }

    private View row(final FlightLog.Flight f, Settings s) {
        JSONObject j = f.sum;
        LinearLayout c = Ui.vbox(a);
        int p = Ui.dp(a, 12);
        c.setPadding(p, p, p, p);
        c.setBackground(Ui.round(a, Ui.CARD, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Ui.dp(a, 8);
        c.setLayoutParams(lp);
        String title = Fmt.date(j.optLong("start")) + (j.optBoolean("demo") ? "  · DEMO" : "");
        c.addView(Ui.text(a, title, 16, Ui.WHITE, true));
        String line = Fmt.duration(j.optLong("duration")) + " · " + Fmt.dist(s, j.optDouble("distance", 0))
                + " · max " + Fmt.alt(s, j.optDouble("maxAlt", 0)) + " · " + Fmt.speed(s, j.optDouble("maxSpeed", 0));
        c.addView(Ui.text(a, line, 14, Ui.MUTED, false));
        String g = j.optString("glider", "");
        c.addView(Ui.text(a, Fmt.flightType(j.optInt("type")) + (g.isEmpty() ? "" : " · " + g), 12, Ui.ORANGE, false));
        c.setOnClickListener(v -> details(f));
        return c;
    }

    private void details(final FlightLog.Flight f) {
        Settings s = Settings.get(a);
        JSONObject j = f.sum;
        String msg = "Trajanje: " + Fmt.duration(j.optLong("duration"))
                + "\nPreletjeno: " + Fmt.dist(s, j.optDouble("distance", 0))
                + "\nNajveća visina: " + Fmt.alt(s, j.optDouble("maxAlt", 0))
                + "\nNajveća visina iznad starta: " + Fmt.alt(s, j.optDouble("maxAlt", 0) - j.optDouble("toAlt", 0))
                + "\nNajveća brzina: " + Fmt.speed(s, j.optDouble("maxSpeed", 0))
                + String.format(Locale.getDefault(), "\nNajveće dizanje: %+.1f m/s\nNajveće propadanje: %+.1f m/s",
                j.optDouble("maxClimb", 0), j.optDouble("maxSink", 0))
                + "\nVrsta: " + Fmt.flightType(j.optInt("type"));
        String[] items = {"Prikaži na karti", "Podijeli IGC (XContest, Leonardo)", "Podijeli GPX", "Podijeli KML (Google Earth)", "Obriši let"};
        Ui.dialog(a).setTitle(Fmt.date(j.optLong("start")))
                .setMessage(msg)
                .setPositiveButton("Opcije", (d, w) -> Ui.dialog(a).setTitle("Let").setItems(items, (d2, i) -> {
                    try {
                        if (i == 0) a.mapPage.showFlight(f);
                        else if (i == 1) share(FlightLog.igc(a, f), "application/octet-stream");
                        else if (i == 2) share(FlightLog.gpx(a, f), "application/gpx+xml");
                        else if (i == 3) share(FlightLog.kml(a, f), "application/vnd.google-earth.kml+xml");
                        else confirmDelete(f);
                    } catch (Exception e) {
                        Toast.makeText(a, "Greška: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                }).show())
                .setNeutralButton("Na karti", (d, w) -> a.mapPage.showFlight(f))
                .setNegativeButton("Zatvori", null).show();
    }

    private void confirmDelete(final FlightLog.Flight f) {
        Ui.dialog(a).setTitle("Obrisati let?").setMessage(Fmt.date(f.sum.optLong("start")))
                .setPositiveButton("Obriši", (d, w) -> {
                    FlightLog.delete(a, f);
                    refresh();
                })
                .setNegativeButton("Odustani", null).show();
    }

    private void share(File file, String mime) {
        Uri uri = androidx.core.content.FileProvider.getUriForFile(a, a.getPackageName() + ".files", file);
        Intent i = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, file.getName())
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.startActivity(Intent.createChooser(i, file.getName()));
    }

    /** Text entries saved by the first KikeFly version. */
    private void legacy() {
        Map<String, ?> all = a.getSharedPreferences("flights", android.content.Context.MODE_PRIVATE).getAll();
        List<String> entries = new ArrayList<>();
        for (Map.Entry<String, ?> e : all.entrySet()) if (e.getValue() instanceof String) entries.add((String) e.getValue());
        if (entries.isEmpty()) return;
        Collections.sort(entries, Collections.reverseOrder());
        TextView h = Ui.text(a, "STARI ZAPISI (KikeFly 1)", 14, Ui.MUTED, true);
        h.setPadding(0, Ui.dp(a, 16), 0, Ui.dp(a, 6));
        list.addView(h);
        for (String e : entries) {
            TextView t = Ui.text(a, "• " + e, 13, Ui.MUTED, false);
            t.setGravity(Gravity.START);
            t.setPadding(0, 0, 0, Ui.dp(a, 6));
            list.addView(t);
        }
    }
}
