package hr.auto.radio;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Station lists (bundled checked lists + radio-browser.info), favourites, link memory. */
public class StationRepo {
    private static final String[] SERVERS = {
            "https://de1.api.radio-browser.info",
            "https://de2.api.radio-browser.info",
            "https://fi1.api.radio-browser.info",
            "https://nl1.api.radio-browser.info",
            "https://all.api.radio-browser.info",
    };
    private static final String VERIFIED_URL = "https://raw.githubusercontent.com/eyalev/verified-radio-streams/main/stations/";
    /** Our own list, re-checked by the GitHub build. Newer than the bundled copy once a new build ran. */
    private static final String OWN_URL = "https://raw.githubusercontent.com/" + BuildConfig.REPO + "/main/radiohr/app/src/main/assets/verified/";

    private final Context ctx;

    public StationRepo(Context c) {
        ctx = c.getApplicationContext() != null ? c.getApplicationContext() : c;
    }

    private SharedPreferences prefs() {
        return ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE);
    }

    static byte[] httpGet(String url, int timeout) throws Exception {
        return RawHttp.fetch(url, timeout, 4 * 1024 * 1024);
    }

    static Bitmap loadLogo(String url, int px) {
        if (url == null || url.length() < 8) return null;
        try {
            byte[] b = RawHttp.fetch(url, 6000, 2 * 1024 * 1024);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(b, 0, b.length, o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= px && o.outHeight / (sample * 2) >= px) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(b, 0, b.length, o2);
        } catch (Throwable e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ lists

    private File cacheFile(String cc) {
        return new File(ctx.getFilesDir(), "stations_" + cc + ".json");
    }

    static boolean hasBundled(String cc) {
        try {
            InputStream in = App.ctx.getAssets().open("verified/" + cc + ".json");
            in.close();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public List<Station> loadCache(String cc) {
        if ("FAV".equals(cc)) return favourites();
        if ("MY".equals(cc)) return customStations();
        List<Station> out = new ArrayList<>();
        try {
            File f = cacheFile(cc);
            if (!f.exists()) return loadVerified(cc);
            JSONArray a = new JSONArray(new String(readAll(new FileInputStream(f)), "UTF-8"));
            for (int i = 0; i < a.length(); i++) out.add(Station.fromApi(a.getJSONObject(i)));
        } catch (Exception ignored) {
        }
        return out;
    }

    public List<Station> loadVerified(String cc) {
        List<Station> out = new ArrayList<>();
        try {
            File f = new File(ctx.getFilesDir(), "verified_" + cc + ".json");
            byte[] b;
            if (f.exists()) b = readAll(new FileInputStream(f));
            else b = readAll(ctx.getAssets().open("verified/" + cc + ".json"));
            JSONArray st = new JSONObject(new String(b, "UTF-8")).getJSONArray("stations");
            for (int i = 0; i < st.length(); i++) {
                Station s = Station.fromVerified(st.getJSONObject(i), cc);
                if (s.url.length() > 0 && s.name.length() > 0) out.add(s);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private void saveCache(String cc, List<Station> list) throws Exception {
        JSONArray a = new JSONArray();
        for (Station s : list) a.put(s.toJson());
        FileOutputStream o = new FileOutputStream(cacheFile(cc));
        o.write(a.toString().getBytes("UTF-8"));
        o.close();
    }

    /** Refreshes the checked list (ours first, then the upstream project) and merges radio-browser.info. */
    public List<Station> fetchCountry(String cc) throws Exception {
        for (String base : new String[]{OWN_URL, VERIFIED_URL}) {
            try {
                byte[] b = httpGet(base + cc + ".json", 12000);
                JSONObject o = new JSONObject(new String(b, "UTF-8"));
                if (o.optJSONArray("stations") == null || o.getJSONArray("stations").length() == 0) continue;
                // Keep the newer of the downloaded list and what we have.
                String newest = o.optJSONObject("verified") != null ? o.getJSONObject("verified").optString("newest", "") : "";
                String have = currentVerifiedDate(cc);
                if (newest.compareTo(have) < 0) continue;
                FileOutputStream f = new FileOutputStream(new File(ctx.getFilesDir(), "verified_" + cc + ".json"));
                f.write(b);
                f.close();
                break;
            } catch (Exception ignored) {
            }
        }
        List<Station> verified = loadVerified(cc);
        JSONArray api = null;
        Exception last = null;
        for (String srv : SERVERS) {
            try {
                api = new JSONArray(new String(httpGet(srv + "/json/stations/search?countrycode=" + cc
                        + "&hidebroken=true&order=clickcount&reverse=true&limit=500", 12000), "UTF-8"));
                break;
            } catch (Exception e) {
                last = e;
            }
        }
        if (api == null && verified.isEmpty()) throw last != null ? last : new Exception("no server");
        List<Station> merged = merge(api, verified);
        saveCache(cc, merged);
        return merged;
    }

    private String currentVerifiedDate(String cc) {
        try {
            File f = new File(ctx.getFilesDir(), "verified_" + cc + ".json");
            byte[] b = f.exists() ? readAll(new FileInputStream(f)) : readAll(ctx.getAssets().open("verified/" + cc + ".json"));
            JSONObject v = new JSONObject(new String(b, "UTF-8")).optJSONObject("verified");
            return v == null ? "" : v.optString("newest", "");
        } catch (Exception e) {
            return "";
        }
    }

    /** Checked stations first (with radio-browser links as backups), then the rest of radio-browser. */
    private static List<Station> merge(JSONArray api, List<Station> verified) {
        LinkedHashMap<String, Station> byKey = new LinkedHashMap<>();
        if (api != null) {
            for (int i = 0; i < api.length(); i++) {
                JSONObject o = api.optJSONObject(i);
                if (o == null) continue;
                Station s = Station.fromApi(o);
                if (s.url.length() == 0 || s.name.length() == 0) continue;
                String k = Station.key(s.name);
                if (k.length() == 0) continue;
                boolean ok = o.optInt("lastcheckok", 1) == 1;
                Station have = byKey.get(k);
                if (have != null) {
                    for (String u : s.allUrls()) have.addAlt(u);
                    if (have.favicon.length() == 0) have.favicon = s.favicon;
                    if (have.homepage.length() == 0) have.homepage = s.homepage;
                } else if (ok) {
                    byKey.put(k, s);
                }
            }
        }
        List<Station> onlyVerified = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Station v : verified) {
            String k = Station.key(v.name);
            Station rb = byKey.get(k);
            if (rb != null && !seen.contains(k)) {
                String oldUrl = rb.url;
                List<String> oldAlts = new ArrayList<>(rb.alts);
                rb.url = v.url;
                rb.alts.clear();
                for (String a : v.alts) rb.addAlt(a);
                rb.addAlt(oldUrl);
                for (String a : oldAlts) rb.addAlt(a);
                rb.verified = true;
                if (rb.tags.length() == 0) rb.tags = v.tags;
                if (rb.favicon.length() == 0) rb.favicon = v.favicon;
                seen.add(k);
            } else if (seen.contains(k)) {
                for (Station x : onlyVerified) if (Station.key(x.name).equals(k)) x.addAlt(v.url);
                if (rb != null) rb.addAlt(v.url);
            } else {
                seen.add(k);
                onlyVerified.add(v);
            }
        }
        List<Station> top = new ArrayList<>();
        List<Station> rest = new ArrayList<>();
        for (Station s : byKey.values()) (s.verified ? top : rest).add(s);
        top.addAll(onlyVerified);
        top.addAll(rest);
        return top;
    }

    public Station fetchByUuid(String uuid) throws Exception {
        Exception last = null;
        for (String srv : SERVERS) {
            try {
                JSONArray a = new JSONArray(new String(httpGet(srv + "/json/stations/byuuid/" + uuid, 8000), "UTF-8"));
                return a.length() == 0 ? null : Station.fromApi(a.getJSONObject(0));
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new Exception("no server");
    }

    /** Internet search across all countries (radio-browser.info). */
    public List<Station> searchOnline(String q) throws Exception {
        Exception last = null;
        for (String srv : SERVERS) {
            try {
                JSONArray a = new JSONArray(new String(httpGet(srv + "/json/stations/search?name="
                        + URLEncoder.encode(q, "UTF-8") + "&hidebroken=true&order=clickcount&reverse=true&limit=150", 12000), "UTF-8"));
                return merge(a, new ArrayList<Station>());
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new Exception("no server");
    }

    // ------------------------------------------------------------------ links

    private static Map<String, List<String>> extraLinks;

    private synchronized Map<String, List<String>> extraLinks() {
        if (extraLinks != null) return extraLinks;
        Map<String, List<String>> m = new HashMap<>();
        try {
            JSONObject o = new JSONObject(new String(readAll(ctx.getAssets().open("extra_links.json")), "UTF-8"));
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONArray a = o.optJSONArray(k);
                if (a == null) continue;
                List<String> l = new ArrayList<>();
                for (int i = 0; i < a.length(); i++) l.add(a.optString(i));
                m.put(k, l);
            }
        } catch (Exception ignored) {
        }
        extraLinks = m;
        return m;
    }

    static String streamTheWorld(String u) {
        Matcher m = Pattern.compile("streamtheworld\\.com/([A-Za-z0-9_]+)(?:\\.aac|\\.mp3)?(?:[?#].*)?$").matcher(u);
        if (u.contains("livestream-redirect") || !m.find()) return null;
        String call = m.group(1).replaceAll("_SC$", "");
        return "https://playerservices.streamtheworld.com/api/livestream-redirect/" + call + (u.contains(".mp3") ? ".mp3" : ".aac");
    }

    /** Every link worth trying, best first: chosen, last working, own, station's, known backups, http/https twins, video. */
    public List<String> candidates(Station s) {
        List<String> out = new ArrayList<>();
        String pin = getPinned(s);
        if (pin != null) out.add(pin);
        String work = lastWorking(s);
        if (work != null && !out.contains(work)) out.add(work);
        for (String u : userLinks(s)) if (!out.contains(u)) out.add(u);
        for (String u : s.allUrls()) if (!out.contains(u)) out.add(u);

        List<String> video = new ArrayList<>();
        Map<String, List<String>> extra = extraLinks();
        for (String base : new ArrayList<>(out)) {
            List<String> l = extra.get(base);
            if (l == null) continue;
            int at = out.indexOf(base) + 1;
            for (String e : l) {
                if (e.endsWith("#video")) {
                    if (!video.contains(e)) video.add(e);
                } else if (!out.contains(e)) {
                    out.add(at++, e);
                }
            }
        }
        List<String> twins = new ArrayList<>();
        for (String u : out) {
            String t = streamTheWorld(u);
            if (t != null && !out.contains(t) && !twins.contains(t)) twins.add(t);
        }
        for (String u : out) {
            if (u.endsWith("#video")) continue;
            String t = u.startsWith("https://") ? "http://" + u.substring(8)
                    : u.startsWith("http://") ? "https://" + u.substring(7) : null;
            if (t != null && !out.contains(t) && !twins.contains(t)) twins.add(t);
        }
        out.addAll(twins);
        if (Prefs.get(ctx).allowVideo()) {
            for (String v : video) if (!out.contains(v)) out.add(v);
        } else {
            for (Iterator<String> it = out.iterator(); it.hasNext(); ) if (it.next().endsWith("#video")) it.remove();
        }
        return out;
    }

    public String quickLink(Station s) {
        String p = getPinned(s);
        return p != null ? p : lastWorking(s);
    }

    public String getPinned(Station s) {
        return prefs().getString("pin_" + s.uuid, null);
    }

    public void setPinned(Station s, String link) {
        if (link != null) prefs().edit().putString("pin_" + s.uuid, link).remove("fail_" + s.uuid).apply();
        else prefs().edit().remove("pin_" + s.uuid).apply();
    }

    public String lastWorking(Station s) {
        return prefs().getString("work_" + s.uuid, null);
    }

    public void markWorking(Station s, String link) {
        prefs().edit().putString("work_" + s.uuid, link).remove("fail_" + s.uuid).apply();
    }

    public void markFailed(Station s) {
        prefs().edit().putLong("fail_" + s.uuid, System.currentTimeMillis()).remove("work_" + s.uuid).apply();
    }

    public boolean recentlyFailed(Station s) {
        long t = prefs().getLong("fail_" + s.uuid, 0);
        return t > 0 && System.currentTimeMillis() - t < 3L * 24 * 3600 * 1000;
    }

    public List<String> userLinks(Station s) {
        JSONArray a = Prefs.arr(prefs().getString("ulinks_" + s.uuid, "[]"));
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        return out;
    }

    public void addUserLink(Station s, String link) {
        List<String> l = userLinks(s);
        l.remove(link);
        l.add(0, link);
        JSONArray a = new JSONArray();
        for (String x : l) a.put(x);
        prefs().edit().putString("ulinks_" + s.uuid, a.toString()).remove("fail_" + s.uuid).apply();
    }

    public void removeUserLink(Station s, String link) {
        List<String> l = userLinks(s);
        l.remove(link);
        JSONArray a = new JSONArray();
        for (String x : l) a.put(x);
        prefs().edit().putString("ulinks_" + s.uuid, a.toString()).apply();
    }

    /** Forget every remembered/pinned/failed link (Settings → Reset link memory). */
    public int clearLinkMemory() {
        SharedPreferences.Editor e = prefs().edit();
        int n = 0;
        for (String k : prefs().getAll().keySet()) {
            if (k.startsWith("work_") || k.startsWith("fail_") || k.startsWith("pin_")) {
                e.remove(k);
                n++;
            }
        }
        e.apply();
        return n;
    }

    // ------------------------------------------------------------------ favourites

    public List<Station> favourites() {
        List<Station> out = new ArrayList<>();
        JSONArray a = Prefs.arr(prefs().getString("favs", "[]"));
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) out.add(Station.fromApi(o));
        }
        return out;
    }

    private void saveFavourites(List<Station> l) {
        JSONArray a = new JSONArray();
        for (Station s : l) a.put(s.toJson());
        prefs().edit().putString("favs", a.toString()).apply();
    }

    public boolean isFavourite(Station s) {
        for (Station f : favourites()) if (f.uuid.equals(s.uuid)) return true;
        return false;
    }

    /** @return true if it is now a favourite */
    public boolean toggleFavourite(Station s) {
        List<Station> l = favourites();
        boolean removed = false;
        for (int i = l.size() - 1; i >= 0; i--) {
            if (l.get(i).uuid.equals(s.uuid)) {
                l.remove(i);
                removed = true;
            }
        }
        if (!removed) l.add(s);
        saveFavourites(l);
        return !removed;
    }

    public void moveFavourite(Station s, int delta) {
        List<Station> l = favourites();
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).uuid.equals(s.uuid)) {
                int j = Math.max(0, Math.min(l.size() - 1, i + delta));
                Station x = l.remove(i);
                l.add(j, x);
                saveFavourites(l);
                return;
            }
        }
    }

    public void replaceStation(Station s) {
        List<Station> l = favourites();
        boolean changed = false;
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).uuid.equals(s.uuid)) {
                l.set(i, s);
                changed = true;
            }
        }
        if (changed) saveFavourites(l);
        Station last = last();
        if (last != null && last.uuid.equals(s.uuid)) prefs().edit().putString("last", s.toJson().toString()).apply();
    }

    // ------------------------------------------------------------------ my stations / hidden

    public List<Station> customStations() {
        List<Station> out = new ArrayList<>();
        JSONArray a = Prefs.arr(prefs().getString("custom", "[]"));
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) out.add(Station.fromApi(o));
        }
        return out;
    }

    public void saveCustom(Station s) {
        s.custom = true;
        if (s.uuid.length() == 0) s.uuid = "my-" + System.currentTimeMillis();
        List<Station> l = customStations();
        boolean found = false;
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).uuid.equals(s.uuid)) {
                l.set(i, s);
                found = true;
            }
        }
        if (!found) l.add(s);
        JSONArray a = new JSONArray();
        for (Station x : l) a.put(x.toJson());
        prefs().edit().putString("custom", a.toString()).apply();
        replaceStation(s);
    }

    public void deleteCustom(Station s) {
        List<Station> l = customStations();
        JSONArray a = new JSONArray();
        for (Station x : l) if (!x.uuid.equals(s.uuid)) a.put(x.toJson());
        prefs().edit().putString("custom", a.toString()).apply();
        if (isFavourite(s)) toggleFavourite(s);
    }

    public Set<String> hidden() {
        Set<String> out = new HashSet<>();
        JSONArray a = Prefs.arr(prefs().getString("hidden", "[]"));
        for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        return out;
    }

    public void setHidden(Station s, boolean hide) {
        Set<String> h = hidden();
        if (hide) h.add(s.uuid);
        else h.remove(s.uuid);
        JSONArray a = new JSONArray();
        for (String x : h) a.put(x);
        prefs().edit().putString("hidden", a.toString()).apply();
    }

    public void unhideAll() {
        prefs().edit().remove("hidden").apply();
    }

    // ------------------------------------------------------------------ last / misc

    public Station last() {
        try {
            String j = prefs().getString("last", null);
            return j == null ? null : Station.fromApi(new JSONObject(j));
        } catch (Exception e) {
            return null;
        }
    }

    public void saveLast(Station s, String tab) {
        prefs().edit().putString("last", s.toJson().toString()).putString("lastTab", tab).apply();
    }

    public String lastTab() {
        return prefs().getString("lastTab", "HR");
    }

    public boolean autoplay() {
        return Prefs.get(ctx).autoplay();
    }

    public long lastUpdate() {
        return prefs().getLong("lastUpdate", 0);
    }

    public boolean updateDue() {
        int days = Prefs.get(ctx).updateDays();
        return days > 0 && System.currentTimeMillis() - lastUpdate() > days * 86400000L;
    }

    static byte[] readAll(InputStream in) throws Exception {
        try {
            return RawHttp.readAll(in, 32 * 1024 * 1024);
        } finally {
            in.close();
        }
    }

    // ------------------------------------------------------------------ update

    public static class UpdateResult {
        int total, added, removed, changedUrls, favsUpdated, failedCountries, countries;
        final StringBuilder perCountry = new StringBuilder();
    }

    public UpdateResult updateAll() {
        UpdateResult r = new UpdateResult();
        Map<String, Station> fresh = new HashMap<>();
        List<String> countries = Prefs.get(ctx).countries();
        r.countries = countries.size();
        for (String cc : countries) {
            List<Station> old = loadCache(cc);
            Map<String, Station> oldBy = new HashMap<>();
            for (Station s : old) oldBy.put(s.uuid, s);
            List<Station> now;
            try {
                now = fetchCountry(cc);
            } catch (Exception e) {
                r.failedCountries++;
                r.perCountry.append(cc).append(": ").append(App.s(R.string.upd_error)).append("   ");
                continue;
            }
            int added = 0, changed = 0, removed = 0;
            Set<String> ids = new HashSet<>();
            for (Station s : now) {
                ids.add(s.uuid);
                fresh.put(s.uuid, s);
                Station o = oldBy.get(s.uuid);
                if (o == null) added++;
                else if (!o.url.equals(s.url)) changed++;
            }
            if (old.isEmpty()) {
                added = 0;
            } else {
                for (Station s : old) if (!ids.contains(s.uuid)) removed++;
            }
            r.total += now.size();
            r.added += added;
            r.removed += removed;
            r.changedUrls += changed;
            r.perCountry.append(cc).append(": ").append(now.size());
            if (added > 0) r.perCountry.append(" (+").append(added).append(")");
            if (removed > 0) r.perCountry.append(" (−").append(removed).append(")");
            r.perCountry.append("   ");
        }
        List<Station> favs = favourites();
        boolean changed = false;
        for (int i = 0; i < favs.size(); i++) {
            Station f = favs.get(i);
            Station n = fresh.get(f.uuid);
            if (n == null && f.isRadioBrowser()) {
                try {
                    n = fetchByUuid(f.uuid);
                } catch (Exception ignored) {
                }
            }
            if (n == null) continue;
            if (n.url.equals(f.url) && n.favicon.equals(f.favicon) && n.name.equals(f.name)) continue;
            if (!n.url.equals(f.url)) r.favsUpdated++;
            favs.set(i, n);
            changed = true;
        }
        if (changed) saveFavourites(favs);
        if (r.failedCountries < countries.size()) prefs().edit().putLong("lastUpdate", System.currentTimeMillis()).apply();
        return r;
    }
}
