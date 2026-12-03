package hr.auto.radio;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local relay on 127.0.0.1. The player always gets a plain "http://127.0.0.1/..." link and this
 * class fetches the real stream. That fixes, on every Android version:
 *  - HTTPS streams on Android 4.x (its media server cannot do modern TLS at all),
 *  - Shoutcast "ICY 200 OK" replies that some players reject,
 *  - http → https redirects that MediaPlayer refuses to follow,
 * and it reads the song title (ICY metadata) for the screen, the notification and Bluetooth.
 */
final class StreamProxy {
    interface MetaListener {
        void onTitle(int session, String title);
    }

    private static StreamProxy instance;

    private ServerSocket server;
    private final Map<String, String> routes = Collections.synchronizedMap(new HashMap<String, String>());
    private final Map<String, Integer> sessions = Collections.synchronizedMap(new HashMap<String, Integer>());
    private final Map<Socket, Integer> open = Collections.synchronizedMap(new HashMap<Socket, Integer>());
    private final AtomicInteger ids = new AtomicInteger();
    static final AtomicLong bytes = new AtomicLong();
    static volatile MetaListener listener;

    static synchronized StreamProxy get() {
        if (instance == null || instance.server == null || instance.server.isClosed()) {
            instance = new StreamProxy();
            instance.start();
        }
        return instance;
    }

    private void start() {
        try {
            server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
            Thread t = new Thread(this::acceptLoop, "proxy");
            t.setDaemon(true);
            t.start();
        } catch (IOException e) {
            server = null;
        }
    }

    boolean ok() {
        return server != null && !server.isClosed();
    }

    /** Returns a local link that relays {@code upstream}; {@code session} tags the song-title callbacks. */
    String wrap(String upstream, int session) {
        String id = Integer.toString(ids.incrementAndGet());
        routes.put(id, upstream);
        sessions.put(id, session);
        String name;
        try {
            name = URLEncoder.encode(guessName(upstream), "UTF-8");
        } catch (Exception e) {
            name = "stream";
        }
        return "http://127.0.0.1:" + server.getLocalPort() + "/" + id + "/" + name;
    }

    /** Ends the relayed connections of one player (when the station changes or stops). */
    void closeSession(int session) {
        synchronized (open) {
            for (Map.Entry<Socket, Integer> e : open.entrySet()) {
                if (e.getValue() != null && e.getValue() == session) {
                    try {
                        e.getKey().close();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        synchronized (sessions) {
            for (java.util.Iterator<Map.Entry<String, Integer>> it = sessions.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<String, Integer> e = it.next();
                if (e.getValue() == session) {
                    routes.remove(e.getKey());
                    it.remove();
                }
            }
        }
    }

    private static String guessName(String url) {
        String u = url.toLowerCase(Locale.ROOT);
        if (u.contains(".aac") || u.contains("aac")) return "stream.aac";
        if (u.contains(".ogg") || u.contains(".oga")) return "stream.ogg";
        if (u.contains(".opus")) return "stream.opus";
        return "stream.mp3";
    }

    private void acceptLoop() {
        while (server != null && !server.isClosed()) {
            try {
                final Socket c = server.accept();
                Thread t = new Thread(() -> serve(c), "proxy-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (server == null || server.isClosed()) break;
            }
        }
    }

    private void serve(Socket client) {
        open.put(client, Integer.MIN_VALUE);
        RawHttp.Resp up = null;
        try {
            client.setSoTimeout(30000);
            InputStream cin = client.getInputStream();
            String req = RawHttp.line(cin);
            if (req == null) return;
            String h;
            while ((h = RawHttp.line(cin)) != null && h.length() > 0) {
                // headers from the player are not needed
            }
            String[] parts = req.split(" ");
            String path = parts.length > 1 ? parts[1] : "/";
            String[] seg = path.split("/");
            String id = seg.length > 1 ? seg[1] : "";
            String target = routes.get(id);
            Integer session = sessions.get(id);
            if (session != null) open.put(client, session);
            OutputStream out = client.getOutputStream();
            if (target == null) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes("ISO-8859-1"));
                return;
            }
            boolean head = req.startsWith("HEAD");
            Prefs p = Prefs.get(App.ctx);
            int timeout = Math.max(8, p.timeoutSec()) * 1000;
            try {
                up = RawHttp.get(target, timeout, p.lenientTls(), "Icy-MetaData", "1");
            } catch (IOException e) {
                out.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes("ISO-8859-1"));
                return;
            }
            if (up.code != 200 && up.code != 206) {
                out.write(("HTTP/1.1 502 Upstream " + up.code + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes("ISO-8859-1"));
                return;
            }
            String ct = up.header("content-type");
            // Not audio (playlist, HLS, web page): fail at once so the app tests the link and finds the
            // real stream, instead of the player waiting for audio that never comes.
            String lc = ct.toLowerCase(Locale.ROOT);
            java.io.PushbackInputStream body = new java.io.PushbackInputStream(up.body, 64);
            boolean notAudio = lc.contains("mpegurl") || lc.contains("scpls") || lc.contains("xml") || lc.contains("json")
                    || lc.contains("ms-asf") || lc.contains("xspf");
            if (!notAudio && (lc.length() == 0 || lc.startsWith("text/"))) {
                byte[] head = new byte[64];
                int n = body.read(head, 0, head.length);
                if (n > 0) {
                    String start = new String(head, 0, n, "ISO-8859-1").trim().toLowerCase(Locale.ROOT);
                    notAudio = start.startsWith("<") || start.startsWith("[playlist]") || start.startsWith("#extm3u")
                            || start.startsWith("http://") || start.startsWith("https://") || start.startsWith("{");
                    body.unread(head, 0, n);
                }
            }
            if (notAudio) {
                out.write("HTTP/1.1 415 Not Audio\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes("ISO-8859-1"));
                return;
            }
            if (ct.length() == 0 || lc.startsWith("text/")) ct = mimeFor(target);
            int metaint = 0;
            try {
                metaint = Integer.parseInt(up.header("icy-metaint").trim());
            } catch (NumberFormatException ignored) {
            }
            String hdr = "HTTP/1.1 200 OK\r\nContent-Type: " + ct + "\r\nConnection: close\r\nCache-Control: no-cache\r\nAccept-Ranges: none\r\n\r\n";
            out.write(hdr.getBytes("ISO-8859-1"));
            out.flush();
            if (head) return;
            up.socket.setSoTimeout(timeout);
            pump(body, out, metaint, session == null ? -1 : session);
        } catch (Exception ignored) {
            // player closed the connection or the station dropped: the service handles retries
        } finally {
            if (up != null) up.close();
            try {
                client.close();
            } catch (Exception ignored) {
            }
            open.remove(client);
        }
    }

    private static String mimeFor(String url) {
        String n = guessName(url);
        if (n.endsWith(".aac")) return "audio/aac";
        if (n.endsWith(".ogg")) return "audio/ogg";
        if (n.endsWith(".opus")) return "audio/ogg";
        return "audio/mpeg";
    }

    private void pump(InputStream in, OutputStream out, int metaint, int session) throws IOException {
        byte[] buf = new byte[16384];
        int untilMeta = metaint;
        String lastTitle = null;
        while (true) {
            int want = metaint > 0 ? Math.min(buf.length, untilMeta) : buf.length;
            int n = in.read(buf, 0, want);
            if (n < 0) break;
            if (n == 0) continue;
            out.write(buf, 0, n);
            bytes.addAndGet(n);
            if (metaint > 0) {
                untilMeta -= n;
                if (untilMeta == 0) {
                    int len = in.read();
                    if (len < 0) break;
                    len *= 16;
                    if (len > 0) {
                        byte[] meta = new byte[len];
                        int got = 0;
                        while (got < len) {
                            int m = in.read(meta, got, len - got);
                            if (m < 0) throw new IOException("eof in metadata");
                            got += m;
                        }
                        String title = parseTitle(meta);
                        if (title != null && !title.equals(lastTitle)) {
                            lastTitle = title;
                            MetaListener l = listener;
                            if (l != null) l.onTitle(session, title);
                        }
                    }
                    untilMeta = metaint;
                }
            }
        }
        out.flush();
    }

    private static final Pattern TITLE = Pattern.compile("StreamTitle='(.*?)';", Pattern.DOTALL);

    static String parseTitle(byte[] meta) {
        int end = meta.length;
        while (end > 0 && meta[end - 1] == 0) end--;
        byte[] m = new byte[end];
        System.arraycopy(meta, 0, m, 0, end);
        String text = decode(m);
        Matcher mt = TITLE.matcher(text);
        if (!mt.find()) {
            int i = text.indexOf("StreamTitle='");
            if (i < 0) return null;
            String t = text.substring(i + 13);
            int q = t.lastIndexOf('\'');
            return clean(q >= 0 ? t.substring(0, q) : t);
        }
        return clean(mt.group(1));
    }

    private static String clean(String t) {
        t = t.trim();
        if (t.equals("-") || t.equals(" - ")) return "";
        if (t.startsWith("- ")) t = t.substring(2);
        if (t.endsWith(" -")) t = t.substring(0, t.length() - 2);
        return t.trim();
    }

    /** Song titles come in UTF-8 or, on many Croatian stations, Windows-1250. */
    static String decode(byte[] b) {
        String cs = Prefs.get(App.ctx).titleCharset();
        try {
            if (!cs.equals("auto")) return new String(b, cs);
            try {
                return Charset.forName("UTF-8").newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(b)).toString();
            } catch (CharacterCodingException e) {
                return new String(b, "windows-1250");
            }
        } catch (Exception e) {
            try {
                return new String(b, "ISO-8859-1");
            } catch (Exception e2) {
                return "";
            }
        }
    }
}
