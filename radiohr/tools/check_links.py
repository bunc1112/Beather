#!/usr/bin/env python3
"""
Re-checks every stream link bundled with Radio HR+ and repairs the lists.

For every country file in app/src/main/assets/verified/:
  * merges in new stations from the upstream checked list (eyalev/verified-radio-streams),
  * tests every link the way the app plays it (redirects, Shoutcast "ICY 200", playlists, HLS),
  * if the main link is dead, uses a working backup, the http/https twin, or a fresh link from
    radio-browser.info for the same station name,
  * drops stations with no working link at all,
  * fills in logos / homepages from radio-browser.info.
Also prunes dead backup links in extra_links.json.

Only the Python standard library is used. Writes LINK_REPORT.md next to this script's parent.
Run:  python3 tools/check_links.py [--write]
"""
import concurrent.futures as cf
import datetime
import json
import os
import re
import socket
import ssl
import sys
import unicodedata
import urllib.parse
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")
VERIFIED = os.path.join(ASSETS, "verified")
UPSTREAM = "https://raw.githubusercontent.com/eyalev/verified-radio-streams/main/stations/{}.json"
RB_SERVERS = ["https://de1.api.radio-browser.info", "https://fi1.api.radio-browser.info",
              "https://nl1.api.radio-browser.info", "https://de2.api.radio-browser.info",
              "https://all.api.radio-browser.info"]
UA = "Mozilla/5.0 (Linux; Android 8.1) RadioHRplus/2.0"
TIMEOUT = 12
TODAY = datetime.date.today().isoformat()
WRITE = "--write" in sys.argv


# ----------------------------------------------------------------------------- http

class Resp:
    def __init__(self):
        self.code = 0
        self.headers = {}
        self.url = ""
        self.sock = None
        self.f = None

    def h(self, k):
        return self.headers.get(k.lower(), "")

    def read(self, n, seconds=8):
        import time
        out = b""
        end = time.time() + seconds
        try:
            while len(out) < n and time.time() < end:
                chunk = self.f.read1(min(8192, n - len(out))) if hasattr(self.f, "read1") else self.f.read(min(8192, n - len(out)))
                if not chunk:
                    break
                out += chunk
        except Exception:
            pass
        return out

    def close(self):
        try:
            self.sock.close()
        except Exception:
            pass


def _once(url, verify=True):
    u = urllib.parse.urlsplit(url)
    if u.scheme not in ("http", "https"):
        raise IOError("scheme " + u.scheme)
    host = u.hostname
    port = u.port or (443 if u.scheme == "https" else 80)
    s = socket.create_connection((host, port), timeout=TIMEOUT)
    if u.scheme == "https":
        ctx = ssl.create_default_context()
        if not verify:
            ctx.check_hostname = False
            ctx.verify_mode = ssl.CERT_NONE
        s = ctx.wrap_socket(s, server_hostname=host)
    path = u.path or "/"
    if u.query:
        path += "?" + u.query
    hosth = u.netloc.rsplit("@", 1)[-1]
    req = (f"GET {path} HTTP/1.1\r\nHost: {hosth}\r\nUser-Agent: {UA}\r\nAccept: */*\r\n"
           f"Icy-MetaData: 0\r\nConnection: close\r\n\r\n")
    s.sendall(req.encode("latin-1"))
    f = s.makefile("rb")
    r = Resp()
    r.sock, r.f, r.url = s, f, url
    status = f.readline(8192).decode("latin-1").strip()
    parts = status.split(" ")
    if len(parts) < 2 or not (parts[0].startswith("HTTP/") or parts[0].startswith("ICY")):
        r.close()
        raise IOError("bad status: " + status[:40])
    r.code = int(parts[1])
    while True:
        line = f.readline(8192).decode("latin-1")
        if line in ("\r\n", "\n", ""):
            break
        if ":" in line:
            k, v = line.split(":", 1)
            r.headers[k.strip().lower()] = v.strip()
    return r


def get(url, verify=True):
    cur = url
    for _ in range(8):
        r = _once(cur, verify)
        if 300 <= r.code < 400 and r.code != 304:
            loc = r.h("location")
            r.close()
            if not loc:
                raise IOError("redirect without location")
            cur = urllib.parse.urljoin(cur, loc)
            continue
        return r
    raise IOError("too many redirects")


def extract_links(text, base):
    out = []
    for line in re.split(r"[\r\n]+", text):
        l = line.strip()
        link = None
        if re.match(r"(?i)^file\d+\s*=", l):
            link = l.split("=", 1)[1].strip()
        elif l.startswith("http://") or l.startswith("https://"):
            link = l
        else:
            m = re.search(r'(?i)(?:href|ref)\s*=\s*"(https?://[^"]+)"', l) or re.search(r"(?i)<location>\s*(https?://[^<\s]+)", l)
            if m:
                link = m.group(1)
        if link and len(link) > 8:
            link = urllib.parse.urljoin(base, link)
            if link not in out:
                out.append(link)
        if len(out) >= 6:
            break
    return out


def probe(url, depth=0):
    """Returns (ok, detail). Same rules as the app's StreamResolver."""
    clean = url[:-6] if url.endswith("#video") else url
    try:
        r = get(clean)
    except ssl.SSLError as e:
        return False, "ssl: " + str(e)[:60]
    except Exception as e:
        return False, type(e).__name__ + ": " + str(e)[:60]
    try:
        if r.code not in (200, 206):
            return False, f"HTTP {r.code}"
        ct = r.h("content-type").lower()
        path = urllib.parse.urlsplit(r.url).path.lower()
        if path.endswith(".m3u8") or "vnd.apple.mpegurl" in ct:
            txt = r.read(4096).decode("utf-8", "replace")
            return ("#EXTM3U" in txt), ("hls" if "#EXTM3U" in txt else "bad hls")
        playlist = (path.endswith((".pls", ".m3u", ".asx", ".xspf")) or "scpls" in ct or "mpegurl" in ct
                    or "ms-asf" in ct or "xspf" in ct)
        if playlist or ct.startswith("text/") or "xml" in ct or "json" in ct:
            txt = r.read(32768).decode("utf-8", "replace")
            if "#EXT-X-" in txt:
                return True, "hls"
            links = extract_links(txt, r.url)
            if not links or depth >= 3:
                return False, "not audio (" + (ct or "?") + ")"
            r.close()
            for l in links[:3]:
                ok, d = probe(l, depth + 1)
                if ok:
                    return True, "playlist → " + d
            return False, "playlist links dead"
        head = r.read(8192)
        if len(head) < 1024:
            return False, "no audio data"
        if b"<html" in head[:256].lower() or b"<!doctype" in head[:256].lower():
            return False, "web page"
        return True, (ct or "audio")
    finally:
        r.close()


def stream_the_world(u):
    """Same as the app: a fixed StreamTheWorld server → the load-balanced redirect link."""
    m = re.search(r"streamtheworld\.com/([A-Za-z0-9_]+)(?:\.aac|\.mp3)?(?:[?#].*)?$", u)
    if "livestream-redirect" in u or not m:
        return None
    call = re.sub(r"_SC$", "", m.group(1))
    return "https://playerservices.streamtheworld.com/api/livestream-redirect/" + call + (".mp3" if ".mp3" in u else ".aac")


def twin(u):
    if u.endswith("#video"):
        return None
    if u.startswith("https://"):
        return "http://" + u[8:]
    if u.startswith("http://"):
        return "https://" + u[7:]
    return None


def fetch_json(url):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=30) as f:
        return json.loads(f.read().decode("utf-8"))


def key(name):
    k = unicodedata.normalize("NFD", name.lower())
    k = "".join(c for c in k if not unicodedata.combining(c)).replace("đ", "d")
    k = re.sub(r"[^a-z0-9]", "", k)
    if k.startswith("radio") and len(k) > 7:
        k = k[5:]
    return k


def radio_browser(cc):
    for srv in RB_SERVERS:
        try:
            return fetch_json(f"{srv}/json/stations/search?countrycode={cc}&hidebroken=false&order=clickcount&reverse=true&limit=3000")
        except Exception:
            continue
    return []


# ----------------------------------------------------------------------------- main

_cache = {}


def cached_probe(u):
    if u not in _cache:
        ok, d = probe(u)
        if not ok and ("timed out" in d or "Timeout" in d or "reset" in d.lower()):
            ok, d = probe(u)  # slow servers: one more try
        _cache[u] = (ok, d)
    return _cache[u]


def check_station(st, rb_by_key):
    """Returns (status, station or None, note). status: ok / fixed / removed."""
    main = st.get("stream", "")
    cands = [main] + [a for a in st.get("alts", []) if a != main]
    rb = rb_by_key.get(key(st.get("name", "")), [])
    rb_links = []
    for s in rb:
        for u in (s.get("url_resolved"), s.get("url")):
            if u and u not in cands and u not in rb_links:
                rb_links.append(u)
    working, notes = [], []
    tried = set()

    def test(u):
        if not u or u in tried:
            return
        tried.add(u)
        ok, d = cached_probe(u)
        if ok:
            working.append(u)
        else:
            notes.append(f"{u} → {d}")

    for u in cands:
        test(u)
    if not working:
        for u in cands:
            test(stream_the_world(u))
    if not working:
        for u in cands:
            test(twin(u))
    if not working:
        for u in rb_links[:6]:
            test(u)
        if not working:
            for u in rb_links[:6]:
                test(twin(u))
    # logo / homepage from radio-browser
    for s in rb:
        if not st.get("favicon") and s.get("favicon"):
            st["favicon"] = s["favicon"]
        if not st.get("homepage") and s.get("homepage"):
            st["homepage"] = s["homepage"]
    if not working:
        return "removed", None, "; ".join(notes[:3])
    out = dict(st)
    out["stream"] = working[0]
    out["alts"] = working[1:4]
    out["verified"] = TODAY
    if not out["alts"]:
        out.pop("alts")
    status = "ok" if working[0] == main else "fixed"
    note = "" if status == "ok" else f"{main} → {working[0]}"
    return status, out, note


def main():
    report = [f"# Radio HR+ link check — {TODAY}", ""]
    totals = {"ok": 0, "fixed": 0, "removed": 0, "added": 0}
    files = sorted(f for f in os.listdir(VERIFIED) if f.endswith(".json"))
    pool = cf.ThreadPoolExecutor(max_workers=24)
    for fn in files:
        cc = fn[:-5]
        path = os.path.join(VERIFIED, fn)
        ours = json.load(open(path, encoding="utf-8"))
        stations = {s["id"]: s for s in ours.get("stations", [])}
        added = 0
        try:
            up = fetch_json(UPSTREAM.format(cc))
            for s in up.get("stations", []):
                if s.get("id") and s["id"] not in stations:
                    stations[s["id"]] = s
                    added += 1
        except Exception as e:
            report.append(f"_upstream list for {cc} not reachable: {e}_")
        rb = radio_browser(cc)
        rb_by_key = {}
        for s in rb:
            rb_by_key.setdefault(key(s.get("name", "")), []).append(s)
        results = list(pool.map(lambda s: check_station(s, rb_by_key), stations.values()))
        ok = [r for r in results if r[0] == "ok"]
        fixed = [r for r in results if r[0] == "fixed"]
        removed = [(s, r) for s, r in zip(stations.values(), results) if r[0] == "removed"]
        dead_share = len(removed) / max(1, len(results))
        report.append(f"## {cc}: {len(ok)} ok, {len(fixed)} repaired, {len(removed)} removed, {added} new from upstream")
        if dead_share > 0.6:
            report.append(f"**Skipped writing {cc}: {int(dead_share * 100)} % dead looks like a network problem on the build machine.**")
            continue
        for r in fixed:
            report.append(f"- repaired **{r[1]['name']}**: {r[2]}")
        for s, r in removed:
            report.append(f"- removed **{s.get('name')}**: {r[2]}")
        report.append("")
        totals["ok"] += len(ok)
        totals["fixed"] += len(fixed)
        totals["removed"] += len(removed)
        totals["added"] += added
        keep = [r[1] for r in results if r[1] is not None]
        keep.sort(key=lambda s: -int(s.get("votes", 0) or 0))
        ours["stations"] = keep
        ours["verified"] = {"oldest": TODAY, "newest": TODAY}
        ours["countryCode"] = cc
        if WRITE:
            with open(path, "w", encoding="utf-8") as f:
                json.dump(ours, f, ensure_ascii=False, separators=(",", ":"))

    # backup links
    xp = os.path.join(ASSETS, "extra_links.json")
    extra = json.load(open(xp, encoding="utf-8"))
    out = {"_comment": extra.get("_comment", "")}
    for k, links in extra.items():
        if k.startswith("_"):
            continue
        good = [l for l in links if cached_probe(l)[0]]
        if good:
            out[k] = good
        if len(good) != len(links):
            report.append(f"- backup links for {k}: kept {len(good)}/{len(links)}")
    if WRITE:
        with open(xp, "w", encoding="utf-8") as f:
            json.dump(out, f, ensure_ascii=False, indent=2)
            f.write("\n")

    summary = (f"**Total: {totals['ok']} working, {totals['fixed']} repaired, "
               f"{totals['removed']} removed (dead), {totals['added']} new stations.**")
    report.insert(2, summary)
    report.insert(3, "")
    text = "\n".join(report) + "\n"
    with open(os.path.join(ROOT, "LINK_REPORT.md"), "w", encoding="utf-8") as f:
        f.write(text)
    print(text)
    gh = os.environ.get("GITHUB_STEP_SUMMARY")
    if gh:
        with open(gh, "a", encoding="utf-8") as f:
            f.write(text)


if __name__ == "__main__":
    main()
