package com.kikefly.app;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Flight files in the app folder: one ".csv" per flight with every fix
 * (time ms, lat, lon, gps alt, baro alt, speed km/h) and a ".json" summary.
 * IGC, GPX and KML are written from the csv when the pilot shares a flight.
 */
final class FlightLog {
    private FlightLog() {}

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "flights");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File exportDir(Context c) {
        File d = new File(c.getCacheDir(), "export");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    // ------------------------------------------------------------------ recording

    static final class Recorder {
        final File csv;
        final String id;
        private Writer w;

        Recorder(Context c, long start) throws IOException {
            id = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date(start));
            csv = new File(dir(c), id + ".csv");
            w = new OutputStreamWriter(new FileOutputStream(csv, true), StandardCharsets.UTF_8);
        }

        void add(long t, double lat, double lon, double gpsAlt, double baroAlt, double kmh) {
            if (w == null) return;
            try {
                w.write(String.format(Locale.US, "%d,%.6f,%.6f,%.1f,%s,%.1f\n", t, lat, lon, gpsAlt,
                        Double.isNaN(baroAlt) ? "" : String.format(Locale.US, "%.1f", baroAlt), kmh));
                w.flush(); // a crash or empty battery keeps the flight up to the last second
            } catch (IOException ignored) {
            }
        }

        void close() {
            try {
                if (w != null) w.close();
            } catch (IOException ignored) {
            }
            w = null;
        }
    }

    static void saveSummary(Context c, String id, JSONObject s) {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(new File(dir(c), id + ".json")), StandardCharsets.UTF_8)) {
            w.write(s.toString());
        } catch (IOException ignored) {
        }
    }

    // ------------------------------------------------------------------ reading

    static final class Flight {
        String id;
        JSONObject sum;
        File csv;
    }

    static List<Flight> list(Context c) {
        List<Flight> out = new ArrayList<>();
        File[] files = dir(c).listFiles();
        if (files == null) return out;
        Arrays.sort(files);
        for (File f : files) {
            if (!f.getName().endsWith(".json")) continue;
            Flight fl = new Flight();
            fl.id = f.getName().substring(0, f.getName().length() - 5);
            fl.csv = new File(dir(c), fl.id + ".csv");
            try {
                fl.sum = new JSONObject(readText(f));
            } catch (Exception e) {
                fl.sum = new JSONObject();
            }
            out.add(fl);
        }
        Collections.reverse(out);
        return out;
    }

    static void delete(Context c, Flight f) {
        new File(dir(c), f.id + ".json").delete();
        f.csv.delete();
    }

    /** Rows of the csv: {t, lat, lon, gpsAlt, baroAlt(NaN), kmh}. */
    static List<double[]> points(File csv) {
        List<double[]> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(csv))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split(",", -1);
                if (p.length < 6) continue;
                try {
                    out.add(new double[]{Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]),
                            Double.parseDouble(p[3]), p[4].isEmpty() ? Double.NaN : Double.parseDouble(p[4]), Double.parseDouble(p[5])});
                } catch (NumberFormatException ignored) {
                }
            }
        } catch (IOException ignored) {
        }
        return out;
    }

    private static String readText(File f) throws IOException {
        StringBuilder b = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String l;
            while ((l = r.readLine()) != null) b.append(l).append('\n');
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ export

    /** IGC file (accepted by Leonardo, XContest, SeeYou...). */
    static File igc(Context c, Flight f) throws IOException {
        List<double[]> pts = points(f.csv);
        File out = new File(exportDir(c), "KikeFly_" + f.id + ".igc");
        SimpleDateFormat day = new SimpleDateFormat("ddMMyy", Locale.US);
        SimpleDateFormat hms = new SimpleDateFormat("HHmmss", Locale.US);
        day.setTimeZone(TimeZone.getTimeZone("UTC"));
        hms.setTimeZone(TimeZone.getTimeZone("UTC"));
        Settings s = Settings.get(c);
        long first = pts.isEmpty() ? System.currentTimeMillis() : (long) pts.get(0)[0];
        try (Writer w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.US_ASCII)) {
            w.write("AXXXKikeFly\r\n");
            w.write("HFDTEDATE:" + day.format(new Date(first)) + ",01\r\n");
            w.write("HFPLTPILOTINCHARGE:" + ascii(s.pilot()) + "\r\n");
            w.write("HFGTYGLIDERTYPE:" + ascii(s.glider()) + "\r\n");
            w.write("HFGIDGLIDERID:\r\n");
            w.write("HFDTMGPSDATUM:WGS84\r\n");
            w.write("HFFTYFRTYPE:KikeFly,Android\r\n");
            w.write("HFGPSRECEIVER:Phone GPS\r\n");
            w.write("HFPRSPRESSALTSENSOR:" + (hasBaro(pts) ? "Phone barometer" : "None") + "\r\n");
            for (double[] p : pts) {
                w.write("B" + hms.format(new Date((long) p[0])) + igcLat(p[1]) + igcLon(p[2]) + "A"
                        + igcAlt(Double.isNaN(p[4]) ? 0 : p[4]) + igcAlt(p[3]) + "\r\n");
            }
        }
        return out;
    }

    static File gpx(Context c, Flight f) throws IOException {
        List<double[]> pts = points(f.csv);
        File out = new File(exportDir(c), "KikeFly_" + f.id + ".gpx");
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));
        try (Writer w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8)) {
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"KikeFly\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
            w.write("<trk><name>KikeFly " + f.id + "</name><trkseg>\n");
            for (double[] p : pts) {
                w.write(String.format(Locale.US, "<trkpt lat=\"%.6f\" lon=\"%.6f\"><ele>%.1f</ele><time>%s</time></trkpt>\n",
                        p[1], p[2], Double.isNaN(p[4]) ? p[3] : p[4], iso.format(new Date((long) p[0]))));
            }
            w.write("</trkseg></trk>\n</gpx>\n");
        }
        return out;
    }

    /** KML with the track drawn at its real altitude (Google Earth). */
    static File kml(Context c, Flight f) throws IOException {
        List<double[]> pts = points(f.csv);
        File out = new File(exportDir(c), "KikeFly_" + f.id + ".kml");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8)) {
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document>\n");
            w.write("<name>KikeFly " + f.id + "</name>\n");
            w.write("<Style id=\"t\"><LineStyle><color>ff23a6f5</color><width>4</width></LineStyle>"
                    + "<PolyStyle><color>5523a6f5</color></PolyStyle></Style>\n");
            w.write("<Placemark><name>Let</name><styleUrl>#t</styleUrl><LineString><extrude>1</extrude>"
                    + "<altitudeMode>absolute</altitudeMode><coordinates>\n");
            for (double[] p : pts) {
                w.write(String.format(Locale.US, "%.6f,%.6f,%.1f\n", p[2], p[1], Double.isNaN(p[4]) ? p[3] : p[4]));
            }
            w.write("</coordinates></LineString></Placemark>\n</Document></kml>\n");
        }
        return out;
    }

    private static boolean hasBaro(List<double[]> pts) {
        for (double[] p : pts) if (!Double.isNaN(p[4])) return true;
        return false;
    }

    private static String ascii(String s) {
        String v = (s == null ? "" : s).replace("đ", "d").replace("Đ", "D");
        String n = java.text.Normalizer.normalize(v, java.text.Normalizer.Form.NFD);
        return n.replaceAll("[^\\x20-\\x7E]", "");
    }

    static String igcLat(double lat) {
        double a = Math.abs(lat);
        int d = (int) a;
        int mm = (int) Math.round((a - d) * 60000);
        if (mm >= 60000) { d++; mm -= 60000; }
        return String.format(Locale.US, "%02d%05d%s", d, mm, lat >= 0 ? "N" : "S");
    }

    static String igcLon(double lon) {
        double a = Math.abs(lon);
        int d = (int) a;
        int mm = (int) Math.round((a - d) * 60000);
        if (mm >= 60000) { d++; mm -= 60000; }
        return String.format(Locale.US, "%03d%05d%s", d, mm, lon >= 0 ? "E" : "W");
    }

    private static String igcAlt(double m) {
        int v = (int) Math.round(m);
        return v < 0 ? String.format(Locale.US, "-%04d", Math.min(9999, -v)) : String.format(Locale.US, "%05d", Math.min(99999, v));
    }
}
