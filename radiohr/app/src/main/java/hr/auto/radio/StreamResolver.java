package hr.auto.radio;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLException;

/** Checks a link before playing: is it audio, a playlist (pls/m3u/asx/xspf) or HLS? Finds alternatives. */
final class StreamResolver {
    private StreamResolver() {}

    static final class Result {
        String playUrl;
        String error;
        boolean hls;
        String contentType = "";
        final List<String> more = new ArrayList<>();
    }

    static Result probe(String url) {
        return probe(url, 0);
    }

    private static Result probe(String url, int depth) {
        Result res = new Result();
        boolean video = url.endsWith("#video");
        String clean = video ? url.substring(0, url.length() - 6) : url;
        Prefs p = Prefs.get(App.ctx);
        int timeout = Math.max(4, Math.min(p.timeoutSec(), 30)) * 1000 / 2 + 2000;
        RawHttp.Resp r = null;
        try {
            r = RawHttp.get(clean, timeout, p.lenientTls(), "Icy-MetaData", "0");
            if (r.code != 200 && r.code != 206) {
                res.error = "HTTP " + r.code;
                return res;
            }
            String ct = r.contentType();
            res.contentType = ct;
            String path = new URL(r.url).getPath().toLowerCase(Locale.ROOT);
            boolean hls = path.endsWith(".m3u8") || ct.contains("vnd.apple.mpegurl") || ct.contains("application/x-mpegurl") && path.endsWith(".m3u8");
            boolean playlist = !hls && (path.endsWith(".pls") || path.endsWith(".m3u") || path.endsWith(".asx")
                    || path.endsWith(".xspf") || ct.contains("scpls") || ct.contains("mpegurl") || ct.contains("ms-asf")
                    || ct.contains("xspf"));
            if (hls) {
                String txt = new String(read(r, 4096), "UTF-8");
                if (!txt.contains("#EXTM3U")) {
                    res.error = App.s(R.string.err_bad_hls);
                    return res;
                }
                res.hls = true;
                res.playUrl = url;
                return res;
            }
            if (playlist || ct.startsWith("text/") || ct.contains("xml") || ct.contains("json")) {
                String txt = new String(read(r, 32768), "UTF-8");
                if (txt.contains("#EXT-X-")) {
                    res.hls = true;
                    res.playUrl = url;
                    return res;
                }
                List<String> links = extractLinks(txt, r.url);
                if (links.isEmpty() || depth >= 3) {
                    res.error = App.s(R.string.err_not_audio, ct.length() == 0 ? "?" : ct);
                    return res;
                }
                for (int i = 1; i < links.size(); i++) res.more.add(links.get(i));
                Result inner = probe(links.get(0), depth + 1);
                res.playUrl = inner.playUrl;
                res.error = inner.error;
                res.hls = inner.hls;
                res.contentType = inner.contentType;
                res.more.addAll(inner.more);
                return res;
            }
            byte[] head = read(r, 4096);
            if (head.length < 64) {
                res.error = App.s(R.string.err_no_audio);
                return res;
            }
            String start = new String(head, 0, Math.min(head.length, 256), "ISO-8859-1").toLowerCase(Locale.ROOT);
            if (start.contains("<html") || start.contains("<!doctype")) {
                res.error = App.s(R.string.err_web_page);
                return res;
            }
            res.playUrl = url;
            return res;
        } catch (Exception e) {
            res.error = describe(e);
            return res;
        } finally {
            if (r != null) r.close();
        }
    }

    static String describe(Exception e) {
        if (e instanceof SSLException) {
            return Net.clockLooksWrong() ? App.s(R.string.err_clock) : App.s(R.string.err_ssl);
        }
        if (e instanceof SocketTimeoutException) return App.s(R.string.err_timeout);
        if (e instanceof UnknownHostException) return App.s(R.string.err_unknown_host);
        if (e instanceof ConnectException) return App.s(R.string.err_refused);
        String m = e.getMessage();
        return m != null && m.length() < 60 ? m : e.getClass().getSimpleName();
    }

    private static byte[] read(RawHttp.Resp r, int max) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[2048];
        long until = System.currentTimeMillis() + 6000;
        while (out.size() < max && System.currentTimeMillis() < until) {
            int n = r.body.read(buf, 0, Math.min(buf.length, max - out.size()));
            if (n < 0) break;
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    /** Stream links inside pls / m3u / asx / xspf / html text. */
    static List<String> extractLinks(String text, String base) {
        List<String> out = new ArrayList<>();
        Pattern href = Pattern.compile("(?:href|ref)\\s*=\\s*\"(https?://[^\"]+)\"", Pattern.CASE_INSENSITIVE);
        Pattern loc = Pattern.compile("<location>\\s*(https?://[^<\\s]+)\\s*</location>", Pattern.CASE_INSENSITIVE);
        for (String raw : text.split("[\\r\\n]+")) {
            String l = raw.trim();
            String link = null;
            if (l.toLowerCase(Locale.ROOT).matches("^file\\d+\\s*=.*")) {
                link = l.substring(l.indexOf('=') + 1).trim();
            } else if (l.startsWith("http://") || l.startsWith("https://")) {
                link = l;
            } else {
                Matcher m = href.matcher(l);
                if (m.find()) link = m.group(1);
                else {
                    m = loc.matcher(l);
                    if (m.find()) link = m.group(1);
                }
            }
            if (link != null && link.length() > 8) {
                try {
                    link = new URL(new URL(base), link).toString();
                } catch (Exception ignored) {
                }
                if (!out.contains(link)) out.add(link);
            }
            if (out.size() >= 6) break;
        }
        return out;
    }

    /** Asks an Icecast server for its other mount points (status-json.xsl). */
    static List<String> icecastLinks(String link) {
        List<String> out = new ArrayList<>();
        try {
            URL u = new URL(link.endsWith("#video") ? link.substring(0, link.length() - 6) : link);
            String host = u.getHost();
            String path = u.getPath();
            int port = u.getPort() > 0 ? u.getPort() : u.getDefaultPort();
            String[] bases = u.getProtocol().equals("https")
                    ? new String[]{"https://" + host + ":" + port, "http://" + host + ":" + port}
                    : new String[]{"http://" + host + ":" + port};
            for (String b : bases) {
                String txt;
                try {
                    RawHttp.Resp r = RawHttp.get(b + "/status-json.xsl", 5000, true);
                    try {
                        if (r.code != 200) continue;
                        txt = new String(RawHttp.readAll(r.body, 262144), "UTF-8");
                    } finally {
                        r.close();
                    }
                } catch (Exception e) {
                    continue;
                }
                try {
                    JSONObject ice = new JSONObject(txt).getJSONObject("icestats");
                    JSONArray src = ice.optJSONArray("source");
                    if (src == null) {
                        src = new JSONArray();
                        JSONObject one = ice.optJSONObject("source");
                        if (one != null) src.put(one);
                    }
                    List<String> same = new ArrayList<>();
                    for (int i = 0; i < src.length(); i++) {
                        String l = src.getJSONObject(i).optString("listenurl", "");
                        if (l.length() < 8) continue;
                        URL lu = new URL(l);
                        String h = lu.getHost();
                        if (h.equals("localhost") || h.startsWith("127.") || h.equals("0.0.0.0")) {
                            l = lu.getProtocol() + "://" + host + (lu.getPort() > 0 ? ":" + lu.getPort() : "") + lu.getFile();
                        }
                        if (!l.equals(link) && new URL(l).getPath().equals(path)) same.add(l);
                    }
                    out.addAll(same);
                } catch (Exception ignored) {
                }
                if (!out.isEmpty()) break;
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}
