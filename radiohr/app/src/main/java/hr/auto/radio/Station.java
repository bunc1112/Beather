package hr.auto.radio;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class Station {
    public String uuid = "";
    public String name = "";
    public String url = "";
    public String favicon = "";
    public String tags = "";
    public String country = "";
    public String codec = "";
    public String homepage = "";
    public int bitrate;
    public boolean verified;
    /** Added by the user (Settings → My stations). */
    public boolean custom;
    public final List<String> alts = new ArrayList<>();

    static Station fromApi(JSONObject o) {
        Station s = new Station();
        s.uuid = o.optString("stationuuid", "");
        s.name = o.optString("name", "").trim();
        String resolved = o.optString("url_resolved", "");
        String url = o.optString("url", "");
        s.url = resolved.length() > 0 ? resolved : url;
        if (url.length() > 0) s.addAlt(url);
        s.favicon = o.optString("favicon", "");
        s.tags = o.optString("tags", "");
        s.country = o.optString("countrycode", "");
        s.codec = o.optString("codec", "");
        s.homepage = o.optString("homepage", "");
        s.bitrate = o.optInt("bitrate", 0);
        s.verified = o.optBoolean("verified_ok", false);
        s.custom = o.optBoolean("custom", false);
        JSONArray a = o.optJSONArray("alts");
        if (a != null) for (int i = 0; i < a.length(); i++) s.addAlt(a.optString(i, ""));
        return s;
    }

    static Station fromVerified(JSONObject o, String country) {
        Station s = new Station();
        s.uuid = "gh-" + country + "-" + o.optString("id", "");
        s.name = o.optString("name", "").trim();
        s.url = o.optString("stream", "");
        s.codec = o.optString("codec", "");
        s.bitrate = o.optInt("bitrate", 0);
        s.favicon = o.optString("favicon", "");
        s.homepage = o.optString("homepage", "");
        s.country = country;
        s.verified = true;
        JSONArray g = o.optJSONArray("genre");
        if (g != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < g.length(); i++) {
                if (sb.length() > 0) sb.append(',');
                sb.append(g.optString(i));
            }
            s.tags = sb.toString();
        }
        JSONArray a = o.optJSONArray("alts");
        if (a != null) for (int i = 0; i < a.length(); i++) s.addAlt(a.optString(i, ""));
        return s;
    }

    /** Name key used to match the same station across lists ("Radio Kaj" == "Kaj"). */
    static String key(String name) {
        String k = Normalizer.normalize(name.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").replace("đ", "d").replaceAll("[^a-z0-9]", "");
        if (k.startsWith("radio") && k.length() > 7) k = k.substring(5);
        return k;
    }

    void addAlt(String u) {
        if (u == null) return;
        String t = u.trim();
        if (t.length() >= 8 && !t.equals(url) && !alts.contains(t)) alts.add(t);
    }

    List<String> allUrls() {
        List<String> out = new ArrayList<>();
        if (url.length() > 0) out.add(url);
        for (String a : alts) if (!out.contains(a)) out.add(a);
        return out;
    }

    boolean isRadioBrowser() {
        return uuid.length() > 0 && !uuid.startsWith("gh-") && !custom;
    }

    String subtitle() {
        StringBuilder sb = new StringBuilder();
        if (custom) sb.append(App.s(R.string.sub_custom));
        else if (verified) sb.append(App.s(R.string.sub_verified));
        if (tags != null && tags.length() > 0) {
            String[] t = tags.split(",");
            for (int i = 0, n = 0; i < t.length && n < 2; i++) {
                if (t[i].trim().length() == 0) continue;
                if (sb.length() > 0) sb.append(" · ");
                sb.append(t[i].trim());
                n++;
            }
        }
        if (bitrate > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(bitrate).append(" kbps");
        }
        int links = allUrls().size();
        if (links > 1) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(App.s(R.string.sub_links, links));
        }
        return sb.toString();
    }

    JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("stationuuid", uuid);
            o.put("name", name);
            o.put("url_resolved", url);
            o.put("favicon", favicon);
            o.put("tags", tags);
            o.put("countrycode", country);
            o.put("codec", codec);
            o.put("homepage", homepage);
            o.put("bitrate", bitrate);
            o.put("verified_ok", verified);
            if (custom) o.put("custom", true);
            JSONArray a = new JSONArray();
            for (String s : alts) a.put(s);
            o.put("alts", a);
        } catch (Exception ignored) {
        }
        return o;
    }
}
