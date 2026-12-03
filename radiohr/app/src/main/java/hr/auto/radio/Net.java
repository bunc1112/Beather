package hr.auto.radio;

import android.content.Context;
import android.os.Build;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.Socket;
import java.security.KeyStore;
import java.security.cert.CertPath;
import java.security.cert.CertPathValidator;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.PKIXParameters;
import java.security.cert.TrustAnchor;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Makes HTTPS work on old car head units:
 *  - adds modern root certificates (Let's Encrypt ISRG X1/X2, DigiCert G2, Google GTS, ...) that Android 4–7 lack;
 *  - turns on TLS 1.1/1.2 on Android 4.x where it exists but is off by default;
 *  - when the unit's clock is wrong (no RTC battery: it often boots in 2010 or 2016), checks the
 *    certificate chain against the date the app was built instead of failing every HTTPS stream;
 *  - optional "lenient" mode for stream connections only, for servers with broken certificates.
 */
final class Net {
    static final String UA = "Mozilla/5.0 (Linux; Android " + Build.VERSION.RELEASE + ") RadioHRplus/2.0";

    private static SSLSocketFactory strict;
    private static SSLSocketFactory lenient;

    private Net() {}

    static synchronized void init(Context c) {
        if (strict != null) return;
        try {
            X509TrustManager tm = new SmartTrust(c);
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{tm}, null);
            strict = new Tls12Factory(ctx.getSocketFactory());
            // HttpURLConnection and (on Android 5+) MediaPlayer's own HTTP use this default.
            HttpsURLConnection.setDefaultSSLSocketFactory(strict);
        } catch (Exception e) {
            strict = (SSLSocketFactory) SSLSocketFactory.getDefault();
        }
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{new X509TrustManager() {
                public void checkClientTrusted(X509Certificate[] a, String b) {}
                public void checkServerTrusted(X509Certificate[] a, String b) {}
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            }}, null);
            lenient = new Tls12Factory(ctx.getSocketFactory());
        } catch (Exception e) {
            lenient = strict;
        }
    }

    static SSLSocketFactory factory(boolean lenientMode) {
        if (strict == null) init(App.ctx);
        return lenientMode ? lenient : strict;
    }

    /** Turns on SNI for raw SSL sockets on every Android version. */
    static void sni(SSLSocket s, String host) {
        if (Build.VERSION.SDK_INT >= 24) {
            try {
                Sni24.set(s, host);
                return;
            } catch (Throwable ignored) {
            }
        }
        try {
            Method m = s.getClass().getMethod("setHostname", String.class);
            m.invoke(s, host);
        } catch (Throwable ignored) {
        }
        try {
            Method m = s.getClass().getMethod("setUseSessionTickets", boolean.class);
            m.invoke(s, true);
        } catch (Throwable ignored) {
        }
    }

    /** Kept in its own class so Android 4.x never loads the API 24 types. */
    @android.annotation.TargetApi(24)
    private static final class Sni24 {
        static void set(SSLSocket s, String host) {
            SSLParameters p = s.getSSLParameters();
            List<SNIServerName> names = new ArrayList<>();
            names.add(new SNIHostName(host));
            p.setServerNames(names);
            s.setSSLParameters(p);
        }
    }

    static boolean clockLooksWrong() {
        return System.currentTimeMillis() < BuildConfig.BUILD_TIME - 24L * 3600 * 1000;
    }

    /** Platform trust + bundled roots + wrong-clock tolerance. */
    private static final class SmartTrust implements X509TrustManager {
        private final X509TrustManager system;
        private X509TrustManager extra;
        private final List<X509Certificate> extraCerts = new ArrayList<>();
        private Set<TrustAnchor> anchors;

        SmartTrust(Context c) throws Exception {
            TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            f.init((KeyStore) null);
            system = first(f.getTrustManagers());
            try {
                CertificateFactory cf = CertificateFactory.getInstance("X.509");
                InputStream in = c.getResources().openRawResource(R.raw.extra_cas);
                Collection<? extends Certificate> certs = cf.generateCertificates(in);
                in.close();
                KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
                ks.load(null, null);
                int n = 0;
                for (Certificate cert : certs) {
                    ks.setCertificateEntry("extra" + (n++), cert);
                    extraCerts.add((X509Certificate) cert);
                }
                TrustManagerFactory f2 = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                f2.init(ks);
                extra = first(f2.getTrustManagers());
            } catch (Exception ignored) {
            }
        }

        private static X509TrustManager first(TrustManager[] tms) {
            for (TrustManager t : tms) if (t instanceof X509TrustManager) return (X509TrustManager) t;
            throw new IllegalStateException("no X509TrustManager");
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            system.checkClientTrusted(chain, authType);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            CertificateException err;
            try {
                system.checkServerTrusted(chain, authType);
                return;
            } catch (CertificateException e) {
                err = e;
            }
            if (extra != null) {
                try {
                    extra.checkServerTrusted(chain, authType);
                    return;
                } catch (CertificateException ignored) {
                }
            }
            if (clockLooksWrong()) {
                try {
                    validateAt(chain, new Date(BuildConfig.BUILD_TIME));
                    return;
                } catch (Exception ignored) {
                }
            }
            throw err;
        }

        private synchronized Set<TrustAnchor> anchors() {
            if (anchors != null) return anchors;
            Set<TrustAnchor> a = new HashSet<>();
            for (X509Certificate c : system.getAcceptedIssuers()) a.add(new TrustAnchor(c, null));
            try {
                KeyStore ks = KeyStore.getInstance("AndroidCAStore");
                ks.load(null, null);
                Enumeration<String> al = ks.aliases();
                while (al.hasMoreElements()) {
                    Certificate c = ks.getCertificate(al.nextElement());
                    if (c instanceof X509Certificate) a.add(new TrustAnchor((X509Certificate) c, null));
                }
            } catch (Exception ignored) {
            }
            for (X509Certificate c : extraCerts) a.add(new TrustAnchor(c, null));
            anchors = a;
            return a;
        }

        private void validateAt(X509Certificate[] chain, Date when) throws Exception {
            List<X509Certificate> path = new ArrayList<>(Arrays.asList(chain));
            // Drop a self-signed root at the end: PKIX wants it as an anchor, not in the path.
            while (path.size() > 1) {
                X509Certificate last = path.get(path.size() - 1);
                if (last.getSubjectX500Principal().equals(last.getIssuerX500Principal())) path.remove(path.size() - 1);
                else break;
            }
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            CertPath cp = cf.generateCertPath(path);
            PKIXParameters params = new PKIXParameters(anchors());
            params.setRevocationEnabled(false);
            params.setDate(when);
            CertPathValidator.getInstance("PKIX").validate(cp, params);
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            X509Certificate[] a = system.getAcceptedIssuers();
            X509Certificate[] out = Arrays.copyOf(a, a.length + extraCerts.size());
            for (int i = 0; i < extraCerts.size(); i++) out[a.length + i] = extraCerts.get(i);
            return out;
        }
    }

    /** Enables every TLS version the device has (TLS 1.2 is off by default on Android 4.x). */
    private static final class Tls12Factory extends SSLSocketFactory {
        private final SSLSocketFactory d;

        Tls12Factory(SSLSocketFactory d) { this.d = d; }

        private Socket fix(Socket s) {
            if (s instanceof SSLSocket) {
                SSLSocket ss = (SSLSocket) s;
                List<String> want = new ArrayList<>();
                List<String> have = Arrays.asList(ss.getSupportedProtocols());
                for (String p : new String[]{"TLSv1.3", "TLSv1.2", "TLSv1.1", "TLSv1"}) if (have.contains(p)) want.add(p);
                if (!want.isEmpty()) {
                    try {
                        ss.setEnabledProtocols(want.toArray(new String[0]));
                    } catch (Exception ignored) {
                    }
                }
            }
            return s;
        }

        @Override public String[] getDefaultCipherSuites() { return d.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return d.getSupportedCipherSuites(); }
        @Override public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws java.io.IOException { return fix(d.createSocket(s, host, port, autoClose)); }
        @Override public Socket createSocket() throws java.io.IOException { return fix(d.createSocket()); }
        @Override public Socket createSocket(String host, int port) throws java.io.IOException { return fix(d.createSocket(host, port)); }
        @Override public Socket createSocket(String host, int port, InetAddress la, int lp) throws java.io.IOException { return fix(d.createSocket(host, port, la, lp)); }
        @Override public Socket createSocket(InetAddress host, int port) throws java.io.IOException { return fix(d.createSocket(host, port)); }
        @Override public Socket createSocket(InetAddress a, int port, InetAddress la, int lp) throws java.io.IOException { return fix(d.createSocket(a, port, la, lp)); }
    }
}
