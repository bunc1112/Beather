package com.kikefly.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Waypoints saved on the phone (landing fields, fuel stops, points of interest). */
final class Waypoints {
    private Waypoints() {}

    static final class Wp {
        String name;
        double lat, lon;

        Wp(String name, double lat, double lon) {
            this.name = name;
            this.lat = lat;
            this.lon = lon;
        }
    }

    static List<Wp> load(Context c) {
        List<Wp> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(Settings.get(c).s("waypoints", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Wp(o.optString("n", "WP"), o.getDouble("la"), o.getDouble("lo")));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    static void save(Context c, List<Wp> list) {
        JSONArray a = new JSONArray();
        try {
            for (Wp w : list) {
                JSONObject o = new JSONObject();
                o.put("n", w.name);
                o.put("la", w.lat);
                o.put("lo", w.lon);
                a.put(o);
            }
        } catch (Exception ignored) {
        }
        Settings.get(c).put("waypoints", a.toString());
    }

    static void add(Context c, Wp w) {
        List<Wp> l = load(c);
        l.add(w);
        save(c, l);
    }

    static void remove(Context c, Wp w) {
        List<Wp> l = load(c);
        for (int i = 0; i < l.size(); i++) {
            Wp x = l.get(i);
            if (x.name.equals(w.name) && x.lat == w.lat && x.lon == w.lon) {
                l.remove(i);
                break;
            }
        }
        save(c, l);
    }
}
