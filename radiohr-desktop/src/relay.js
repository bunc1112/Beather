'use strict';
// Local stream relay on 127.0.0.1, same idea as the Android app's StreamProxy:
//  - Shoutcast "ICY 200 OK" replies (Chromium refuses them) become plain HTTP,
//  - redirects (also http <-> https) are followed,
//  - .pls / .m3u / .asx / .xspf playlists are opened and the first working entry is played,
//  - ICY metadata (song title) is cut out of the audio and reported through onTitle.
const net = require('net');
const tls = require('tls');
const http = require('http');
const { URL } = require('url');

const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) RadioHRplus/1.0';
const TIMEOUT = 12000;

/** One raw GET. Resolves {code, headers, status, socket, first} where first = body bytes already read. */
function rawGet(url, extraHeaders = {}) {
  return new Promise((resolve, reject) => {
    let u;
    try { u = new URL(url); } catch (e) { return reject(new Error('bad link')); }
    const secure = u.protocol === 'https:';
    if (!secure && u.protocol !== 'http:') return reject(new Error('unsupported ' + u.protocol));
    const host = u.hostname.replace(/^\[|\]$/g, '');
    const port = Number(u.port) || (secure ? 443 : 80);
    const sock = secure
      ? tls.connect({ host, port, servername: net.isIP(host) ? undefined : host, rejectUnauthorized: false })
      : net.connect({ host, port });
    let done = false;
    let buf = Buffer.alloc(0);
    const fail = (e) => { if (!done) { done = true; sock.destroy(); reject(e); } };
    sock.setTimeout(TIMEOUT, () => fail(new Error('timeout')));
    sock.on('error', fail);
    sock.on('close', () => fail(new Error('connection closed')));
    sock.once(secure ? 'secureConnect' : 'connect', () => {
      const lines = [
        `GET ${(u.pathname || '/') + (u.search || '')} HTTP/1.0`,
        `Host: ${u.host}`,
        `User-Agent: ${UA}`,
        'Accept: */*',
        ...Object.entries(extraHeaders).map(([k, v]) => `${k}: ${v}`),
        'Connection: close', '', '',
      ];
      sock.write(lines.join('\r\n'));
    });
    const onData = (chunk) => {
      buf = Buffer.concat([buf, chunk]);
      let end = buf.indexOf('\r\n\r\n');
      let sep = 4;
      if (end < 0) { end = buf.indexOf('\n\n'); sep = 2; }
      if (end < 0) {
        if (buf.length > 16384) fail(new Error('header too long'));
        return;
      }
      sock.removeListener('data', onData);
      const head = buf.slice(0, end).toString('latin1').split(/\r?\n/);
      const status = head.shift() || '';
      const m = status.match(/^(HTTP\/\d(?:\.\d)?|ICY)\s+(\d{3})/i);
      if (!m) return fail(new Error('bad reply'));
      const headers = {};
      for (const h of head) {
        const i = h.indexOf(':');
        if (i > 0) headers[h.slice(0, i).trim().toLowerCase()] = h.slice(i + 1).trim();
      }
      done = true;
      sock.pause();
      sock.setTimeout(0);
      resolve({ code: Number(m[2]), status, headers, socket: sock, first: buf.slice(end + sep), url });
    };
    sock.on('data', onData);
  });
}

/** GET following redirects. */
async function get(url, extraHeaders) {
  let cur = url;
  for (let hop = 0; hop < 8; hop++) {
    const r = await rawGet(cur, extraHeaders);
    if (r.code >= 300 && r.code < 400 && r.headers.location) {
      r.socket.destroy();
      cur = new URL(r.headers.location, cur).toString();
      continue;
    }
    return r;
  }
  throw new Error('too many redirects');
}

function readText(r, max = 65536) {
  return new Promise((resolve) => {
    let b = r.first;
    let fin = false;
    const end = () => { if (fin) return; fin = true; r.socket.destroy(); resolve(b.slice(0, max).toString('utf8')); };
    if (r.ended || r.socket.readableEnded || r.socket.destroyed) return end();
    r.socket.on('data', (c) => { b = Buffer.concat([b, c]); if (b.length >= max) end(); });
    r.socket.on('end', end);
    r.socket.on('close', end);
    r.socket.setTimeout(TIMEOUT, end);
    r.socket.resume();
  });
}

/** Links found in a playlist (pls, m3u, asx, xspf, or any text with URLs). */
function playlistLinks(text, base) {
  const out = [];
  const add = (s) => {
    try {
      const u = new URL(s.trim(), base).toString();
      if (/^https?:/.test(u) && !out.includes(u)) out.push(u);
    } catch (e) { /* ignore */ }
  };
  for (const m of text.matchAll(/^\s*File\d+\s*=\s*(\S+)/gim)) add(m[1]);
  for (const m of text.matchAll(/<(?:ref|entryref)[^>]*href\s*=\s*"([^"]+)"/gi)) add(m[1]);
  for (const m of text.matchAll(/<location>\s*([^<]+)<\/location>/gi)) add(m[1]);
  if (!out.length) for (const line of text.split(/\r?\n/)) if (/^\s*https?:\/\//i.test(line)) add(line);
  return out;
}

function looksLikeText(ct, first) {
  const c = (ct || '').toLowerCase();
  if (/mpegurl|scpls|xml|json|ms-asf|xspf/.test(c)) return true;
  if (c && !c.startsWith('text/')) return false;
  const s = first.slice(0, 64).toString('latin1').trim().toLowerCase();
  return s.startsWith('<') || s.startsWith('[playlist]') || s.startsWith('#extm3u') || /^https?:\/\//.test(s) || s.startsWith('{');
}

/** Opens a link and returns an audio response, unwrapping playlists. Throws {hls:url} for HLS. */
async function openAudio(url, depth = 0) {
  const r = await get(url, { 'Icy-MetaData': '1' });
  if (r.code !== 200 && r.code !== 206) { r.socket.destroy(); throw new Error('HTTP ' + r.code); }
  // wait for a few bytes so a text reply can be told from audio
  if (r.first.length < 16 && !r.headers['content-type']?.startsWith('audio')) {
    await new Promise((res) => {
      const t = setTimeout(res, 1500);
      const on = (c) => { r.first = Buffer.concat([r.first, c]); if (r.first.length >= 16) { clearTimeout(t); r.socket.pause(); r.socket.removeListener('data', on); res(); } };
      r.socket.on('data', on);
      r.socket.once('end', () => { r.ended = true; clearTimeout(t); res(); });
      r.socket.resume();
    });
    r.socket.removeAllListeners('data');
    r.socket.pause();
  }
  if (looksLikeText(r.headers['content-type'], r.first)) {
    const text = await readText(r);
    if (text.includes('#EXT-X-')) { const e = new Error('hls'); e.hls = r.url; throw e; }
    const links = playlistLinks(text, r.url);
    if (!links.length || depth >= 3) throw new Error('not audio');
    let last;
    for (const l of links.slice(0, 4)) {
      try { return await openAudio(l, depth + 1); } catch (e) { if (e.hls) throw e; last = e; }
    }
    throw last || new Error('not audio');
  }
  return r;
}

function mimeFor(url, ct) {
  const c = (ct || '').toLowerCase();
  if (c.startsWith('audio/') || c.startsWith('application/ogg') || c.startsWith('video/')) return ct;
  const u = url.toLowerCase();
  if (u.includes('aac')) return 'audio/aac';
  if (u.includes('.ogg') || u.includes('.opus')) return 'audio/ogg';
  return 'audio/mpeg';
}

class Relay {
  constructor(onTitle, onInfo, onFail) {
    this.onFail = onFail;
    this.routes = new Map();
    this.onTitle = onTitle;
    this.onInfo = onInfo;
    this.seq = 0;
    this.open = new Set();
    this.server = http.createServer((req, res) => this.serve(req, res));
  }

  start() {
    return new Promise((res) => this.server.listen(0, '127.0.0.1', () => {
      this.port = this.server.address().port;
      res(this.port);
    }));
  }

  /** Local link for {@code url}; titles are reported with {@code tag}. */
  wrap(url, tag) {
    const id = String(++this.seq);
    this.routes.set(id, { url, tag });
    return `http://127.0.0.1:${this.port}/s/${id}`;
  }

  /** Ends every relayed connection (station changed or stopped). */
  closeAll() {
    for (const s of this.open) s.destroy();
    this.open.clear();
    this.routes.clear();
  }

  async serve(req, res) {
    const m = req.url.match(/^\/s\/(\d+)/);
    const route = m && this.routes.get(m[1]);
    if (!route) { res.writeHead(404); return res.end(); }
    let up;
    try {
      up = await openAudio(route.url);
    } catch (e) {
      if (this.onFail) this.onFail(route.tag, e.hls ? 'hls' : String(e.message), e.hls || null);
      if (e.hls) {
        res.writeHead(409, { 'X-HLS': e.hls, 'Content-Length': 0 });
        return res.end();
      }
      res.writeHead(502, { 'X-Error': String(e.message).slice(0, 80), 'Content-Length': 0 });
      return res.end();
    }
    const sock = up.socket;
    this.open.add(sock);
    const br = Number(up.headers['icy-br']) || 0;
    if (this.onInfo) this.onInfo(route.tag, { bitrate: br, name: up.headers['icy-name'] || '', url: up.url });
    res.writeHead(200, {
      'Content-Type': mimeFor(up.url, up.headers['content-type']),
      'Cache-Control': 'no-cache',
      'Access-Control-Allow-Origin': '*',
    });
    const metaint = Number(up.headers['icy-metaint']) || 0;
    // ICY stream: <metaint audio bytes> <1 length byte> <length*16 metadata bytes>, repeated
    let state = 'audio';
    let left = metaint;
    let meta = [];
    let lastTitle = null;
    const feed = (chunk) => {
      if (!metaint) { res.write(chunk); return; }
      let i = 0;
      const audio = [];
      while (i < chunk.length) {
        if (state === 'audio') {
          const n = Math.min(left, chunk.length - i);
          audio.push(chunk.subarray(i, i + n));
          i += n;
          left -= n;
          if (left === 0) state = 'len';
        } else if (state === 'len') {
          left = chunk[i++] * 16;
          meta = [];
          if (left === 0) { state = 'audio'; left = metaint; } else state = 'meta';
        } else {
          const n = Math.min(left, chunk.length - i);
          meta.push(chunk.subarray(i, i + n));
          i += n;
          left -= n;
          if (left === 0) {
            const t = parseTitle(Buffer.concat(meta));
            if (t !== null && t !== lastTitle) { lastTitle = t; this.onTitle(route.tag, t); }
            state = 'audio';
            left = metaint;
          }
        }
      }
      if (audio.length) res.write(Buffer.concat(audio));
    };
    const step = (chunk) => {
      try { feed(chunk); } catch (e) { sock.destroy(); }
    };
    if (up.first.length) step(up.first);
    sock.on('data', step);
    sock.setTimeout(TIMEOUT, () => sock.destroy());
    const end = () => { this.open.delete(sock); try { res.end(); } catch (e) { /* closed */ } };
    sock.on('end', end);
    sock.on('close', end);
    sock.on('error', end);
    req.on('close', () => { sock.destroy(); this.open.delete(sock); });
    sock.resume();
  }
}

function parseTitle(buf) {
  let s = buf.toString('utf8').replace(/\0+$/, '');
  if (s.includes('�')) s = buf.toString('latin1').replace(/\0+$/, '');
  const m = s.match(/StreamTitle='(.*?)';/s);
  if (!m) return null;
  return m[1].trim();
}

module.exports = { Relay, playlistLinks, parseTitle, openAudio };
