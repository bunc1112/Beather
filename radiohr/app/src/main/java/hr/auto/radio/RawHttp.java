package hr.auto.radio;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocket;

/**
 * Tiny HTTP/1.1 client on plain sockets. Android's HttpURLConnection rejects Shoutcast v1 servers
 * ("ICY 200 OK" status line) and some odd Icecast replies, which made many stations look dead in
 * the old app. This client accepts them, follows redirects (also http ↔ https), de-chunks bodies,
 * and uses the TLS fixes from {@link Net}.
 */
final class RawHttp {
    private RawHttp() {}

    static final class Resp implements Closeable {
        int code;
        String statusLine = "";
        String url;
        boolean icy;
        final Map<String, String> headers = new LinkedHashMap<>();
        InputStream body;
        Socket socket;

        String header(String name) {
            String v = headers.get(name.toLowerCase(Locale.ROOT));
            return v == null ? "" : v;
        }

        String contentType() {
            return header("content-type").toLowerCase(Locale.ROOT);
        }

        @Override
        public void close() {
            try {
                if (socket != null) socket.close();
            } catch (Exception ignored) {
            }
        }
    }

    static Resp get(String url, int timeoutMs, boolean lenient, String... extraHeaders) throws IOException {
        String cur = url;
        for (int hop = 0; hop < 8; hop++) {
            Resp r = once(cur, timeoutMs, lenient, extraHeaders);
            if (r.code >= 300 && r.code < 400 && r.code != 304) {
                String loc = r.header("location");
                r.close();
                if (loc.length() == 0) throw new IOException("redirect without Location");
                cur = new URL(new URL(cur), loc.trim()).toString();
                continue;
            }
            return r;
        }
        throw new IOException("too many redirects");
    }

    static byte[] fetch(String url, int timeoutMs, int maxBytes) throws IOException {
        Resp r = get(url, timeoutMs, false);
        try {
            if (r.code != 200) throw new IOException("HTTP " + r.code);
            return readAll(r.body, maxBytes);
        } finally {
            r.close();
        }
    }

    static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > max) break;
        }
        return out.toByteArray();
    }

    private static Resp once(String url, int timeoutMs, boolean lenient, String[] extra) throws IOException {
        URL u = new URL(url);
        String proto = u.getProtocol().toLowerCase(Locale.ROOT);
        boolean tls = proto.equals("https");
        if (!tls && !proto.equals("http")) throw new IOException("unsupported " + proto);
        String host = u.getHost();
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        int port = u.getPort() > 0 ? u.getPort() : (tls ? 443 : 80);

        Socket s = new Socket();
        Resp r = new Resp();
        r.url = url;
        r.socket = s;
        try {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            s.setSoTimeout(timeoutMs);
            if (tls) {
                SSLSocket ss = (SSLSocket) Net.factory(lenient).createSocket(s, host, port, true);
                Net.sni(ss, host);
                ss.setSoTimeout(timeoutMs);
                ss.startHandshake();
                if (!lenient && !HttpsURLConnection.getDefaultHostnameVerifier().verify(host, ss.getSession())) {
                    throw new SSLPeerUnverifiedException("certificate is not for " + host);
                }
                s = ss;
                r.socket = ss;
            }
            String path = u.getFile();
            if (path == null || path.length() == 0) path = "/";
            StringBuilder req = new StringBuilder();
            req.append("GET ").append(path).append(" HTTP/1.1\r\n");
            req.append("Host: ").append(u.getHost());
            if (u.getPort() > 0) req.append(':').append(u.getPort());
            req.append("\r\n");
            boolean hasUa = false, hasAccept = false;
            for (int i = 0; i + 1 < extra.length; i += 2) {
                req.append(extra[i]).append(": ").append(extra[i + 1]).append("\r\n");
                if (extra[i].equalsIgnoreCase("User-Agent")) hasUa = true;
                if (extra[i].equalsIgnoreCase("Accept")) hasAccept = true;
            }
            if (!hasUa) req.append("User-Agent: ").append(Net.UA).append("\r\n");
            if (!hasAccept) req.append("Accept: */*\r\n");
            req.append("Connection: close\r\n\r\n");
            OutputStream os = s.getOutputStream();
            os.write(req.toString().getBytes("ISO-8859-1"));
            os.flush();

            InputStream in = new BufferedInputStream(s.getInputStream(), 16384);
            String status = line(in);
            if (status == null) throw new IOException("empty reply");
            r.statusLine = status;
            String[] parts = status.split(" ");
            if (parts.length < 2) throw new IOException("bad status: " + status);
            r.icy = parts[0].startsWith("ICY");
            if (!parts[0].startsWith("HTTP/") && !r.icy) throw new IOException("bad status: " + status);
            try {
                r.code = Integer.parseInt(parts[1].trim());
            } catch (NumberFormatException e) {
                throw new IOException("bad status: " + status);
            }
            String h;
            while ((h = line(in)) != null && h.length() > 0) {
                int c = h.indexOf(':');
                if (c > 0) r.headers.put(h.substring(0, c).trim().toLowerCase(Locale.ROOT), h.substring(c + 1).trim());
            }
            if (r.header("transfer-encoding").toLowerCase(Locale.ROOT).contains("chunked")) {
                r.body = new Chunked(in);
            } else if (r.header("content-length").length() > 0) {
                long len = -1;
                try {
                    len = Long.parseLong(r.header("content-length"));
                } catch (NumberFormatException ignored) {
                }
                r.body = len >= 0 ? new Limited(in, len) : in;
            } else {
                r.body = in;
            }
            return r;
        } catch (IOException e) {
            r.close();
            throw e;
        } catch (RuntimeException e) {
            r.close();
            throw new IOException(e.toString());
        }
    }

    /** Reads one header line (up to 8 KB), without the line ending. */
    static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(80);
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > 8192) throw new IOException("header too long");
        }
        if (c < 0 && b.size() == 0) return null;
        return b.toString("ISO-8859-1");
    }

    private static final class Limited extends FilterInputStream {
        private long left;

        Limited(InputStream in, long len) { super(in); left = len; }

        @Override public int read() throws IOException {
            if (left <= 0) return -1;
            int c = super.read();
            if (c >= 0) left--;
            return c;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) return -1;
            int n = super.read(b, off, (int) Math.min(len, left));
            if (n > 0) left -= n;
            return n;
        }
    }

    private static final class Chunked extends InputStream {
        private final InputStream in;
        private long left = 0;
        private boolean done;

        Chunked(InputStream in) { this.in = in; }

        private boolean next() throws IOException {
            if (done) return false;
            if (left > 0) return true;
            String l = line(in);
            if (l != null && l.length() == 0) l = line(in); // CRLF after previous chunk
            if (l == null) { done = true; return false; }
            int semi = l.indexOf(';');
            if (semi >= 0) l = l.substring(0, semi);
            try {
                left = Long.parseLong(l.trim(), 16);
            } catch (NumberFormatException e) {
                throw new IOException("bad chunk");
            }
            if (left == 0) { done = true; return false; }
            return true;
        }

        @Override public int read() throws IOException {
            byte[] b = new byte[1];
            int n = read(b, 0, 1);
            return n <= 0 ? -1 : b[0] & 0xff;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (!next()) return -1;
            int n = in.read(b, off, (int) Math.min(len, left));
            if (n < 0) { done = true; return -1; }
            left -= n;
            return n;
        }

        @Override public void close() throws IOException { in.close(); }
    }
}
