'use strict';
/* global Hls */

// ------------------------------------------------------------------ text

const HR = /^(hr|bs|sr|sh|cnr)/i.test(navigator.language || '');
const T = HR ? {
  fav: '★ Omiljene', HR: 'Hrvatska', SI: 'Slovenija', BA: 'BiH', RS: 'Srbija', ME: 'Crna Gora', HU: 'Mađarska',
  search: 'Traži…', noFav: 'Nema omiljenih. Kliknite zvjezdicu kod postaje.', none: 'Nema postaja.',
  connecting: 'Spajanje…', backup: (a, b) => `Rezervni link ${a}/${b}…`, reconnect: (n) => `Ponovno spajanje (${n})…`,
  failed: 'Nijedan link ne radi', waitingNet: 'Čekam internet…', stopped: 'Zaustavljeno', pick: 'Odaberite postaju',
  sleep: 'Isključi nakon', sleepOff: 'Timer isključen', settings: 'Postavke', theme: 'Tema',
  themes: { dark: 'Tamna', black: 'Crna', light: 'Svijetla' }, autoplay: 'Pokreni zadnju postaju pri otvaranju',
  onTop: 'Uvijek iznad drugih prozora', logos: 'Prikaži logotipe', close: 'Zatvori', verified: 'provjereno',
  keys: 'Tipke: razmaknica = sviraj/stani, ← → = prethodna/sljedeća, ↑ ↓ = glasnoća, Ctrl+F = traži. Radi i s medijskim tipkama tipkovnice.',
  play: 'Sviraj', stop: 'Stani', prev: 'Prethodna', next: 'Sljedeća', favT: 'Omiljena', minutes: 'min',
  refresh: 'Osvježi popis postaja', refreshed: (n) => `Popis postaja osvježen (${n} postaja)`,
  refreshFail: 'Nema veze s internetom – koristim spremljeni popis', listFrom: 'Popis postaja',
  online: 'osvježen', builtIn: 'ugrađen u aplikaciju',
} : {
  fav: '★ Favourites', HR: 'Croatia', SI: 'Slovenia', BA: 'Bosnia', RS: 'Serbia', ME: 'Montenegro', HU: 'Hungary',
  search: 'Search…', noFav: 'No favourites yet. Click the star next to a station.', none: 'No stations.',
  connecting: 'Connecting…', backup: (a, b) => `Backup link ${a}/${b}…`, reconnect: (n) => `Reconnecting (${n})…`,
  failed: 'No link works', waitingNet: 'Waiting for internet…', stopped: 'Stopped', pick: 'Pick a station',
  sleep: 'Stop after', sleepOff: 'Sleep timer off', settings: 'Settings', theme: 'Theme',
  themes: { dark: 'Dark', black: 'Black', light: 'Light' }, autoplay: 'Play the last station on start',
  onTop: 'Always on top', logos: 'Show logos', close: 'Close', verified: 'verified',
  keys: 'Keys: Space = play/stop, ← → = previous/next, ↑ ↓ = volume, Ctrl+F = search. Keyboard media keys work too.',
  play: 'Play', stop: 'Stop', prev: 'Previous', next: 'Next', favT: 'Favourite', minutes: 'min',
  refresh: 'Refresh station list', refreshed: (n) => `Station list refreshed (${n} stations)`,
  refreshFail: 'No internet – using the saved list', listFrom: 'Station list',
  online: 'updated', builtIn: 'built into the app',
};

// ------------------------------------------------------------------ settings

const store = {
  get(k, d) {
    try {
      const v = localStorage.getItem(k);
      return v === null ? d : JSON.parse(v);
    } catch (e) { return d; }
  },
  set(k, v) {
    try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) { /* full or blocked */ }
  },
};

const $ = (id) => document.getElementById(id);
const media = $('media');
const COUNTRIES = ['HR', 'SI', 'BA', 'RS', 'ME', 'HU'];

let data = { countries: {}, extra: {} };
let all = [];            // every station, with .key = "CC:id" and .cc
let tab = store.get('tab', 'HR');
let favs = store.get('favs', []);
let working = store.get('working', {}); // station key -> link that played last time

// playback state
let current = null;      // station
let playlist = [];       // stations for next/previous
let state = 'idle';      // idle | loading | playing | error
let gen = 0;
let cands = [];
let candIdx = 0;
let retries = 0;
let everPlayed = false;
let hls = null;
let loadTimer = 0;
let stallTimer = 0;
let songTitle = '';
let sleepAt = 0;

// ------------------------------------------------------------------ station list

function stationsOf(t) {
  if (t === 'FAV') return favs.map((k) => all.find((s) => s.key === k)).filter(Boolean);
  return all.filter((s) => s.cc === t);
}

function visible() {
  const q = $('search').value.trim().toLowerCase();
  const list = q ? all.filter((s) => (s.name + ' ' + (s.genre || []).join(' ')).toLowerCase().includes(q)) : stationsOf(tab);
  return list;
}

function logoEl(s, big) {
  const d = document.createElement('div');
  d.className = 'logo' + (big ? ' big' : '');
  const initials = (s.name || '?').replace(/[^\p{L}\p{N} ]/gu, '').trim().split(/\s+/).slice(0, 2).map((w) => w[0]).join('').toUpperCase() || '?';
  if (s.favicon && store.get('logos', true)) {
    const img = new Image();
    img.referrerPolicy = 'no-referrer';
    img.onload = () => { d.style.backgroundImage = `url("${s.favicon.replace(/"/g, '%22')}")`; d.textContent = ''; };
    img.onerror = () => { d.classList.add('none'); d.textContent = initials; };
    d.classList.add('none');
    d.textContent = initials;
    img.src = s.favicon;
  } else {
    d.classList.add('none');
    d.textContent = initials;
  }
  return d;
}

function subText(s) {
  if (current && current.key === s.key && songTitle) return '♪ ' + songTitle;
  const parts = [];
  if (s.verified) parts.push('✓ ' + T.verified);
  for (const g of (s.genre || []).slice(0, 2)) parts.push(g);
  if (s.bitrate) parts.push(s.bitrate + ' kbps');
  if (!$('search').value.trim() || tab === 'FAV') { /* country shown by tab */ } else parts.push(T[s.cc] || s.cc);
  return parts.join(' · ');
}

const starSvg = '<svg viewBox="0 0 24 24"><path d="M12 3l2.7 5.6 6.1.8-4.5 4.2 1.1 6.1L12 16.8 6.6 19.7l1.1-6.1L3.2 9.4l6.1-.8z"/></svg>';

function renderTabs() {
  const nav = $('tabs');
  nav.innerHTML = '';
  for (const t of ['FAV', ...COUNTRIES]) {
    const b = document.createElement('button');
    b.textContent = t === 'FAV' ? T.fav : T[t];
    b.className = t === tab ? 'on' : '';
    b.onclick = () => {
      tab = t;
      store.set('tab', t);
      $('search').value = '';
      renderTabs();
      renderList();
      $('list').scrollTop = 0;
    };
    nav.appendChild(b);
  }
}

function renderList() {
  const box = $('list');
  box.innerHTML = '';
  const list = visible();
  if (!list.length) {
    const p = document.createElement('div');
    p.className = 'empty';
    p.textContent = tab === 'FAV' && !$('search').value.trim() ? T.noFav : T.none;
    box.appendChild(p);
    return;
  }
  for (const s of list) {
    const row = document.createElement('div');
    row.className = 'st' + (current && current.key === s.key ? ' on' : '');
    row.dataset.key = s.key;
    row.appendChild(logoEl(s));
    const info = document.createElement('div');
    info.className = 'info';
    const n = document.createElement('div');
    n.className = 'name';
    n.textContent = s.name;
    const sub = document.createElement('div');
    sub.className = 'sub' + (current && current.key === s.key && songTitle ? ' song' : '');
    sub.textContent = subText(s);
    info.append(n, sub);
    row.appendChild(info);
    const star = document.createElement('button');
    star.className = 'star' + (favs.includes(s.key) ? ' on' : '');
    star.innerHTML = starSvg;
    star.title = T.favT;
    star.onclick = (e) => { e.stopPropagation(); toggleFav(s); };
    row.appendChild(star);
    row.onclick = () => {
      if (current && current.key === s.key && state !== 'idle' && state !== 'error') stop();
      else play(s, list);
    };
    box.appendChild(row);
  }
}

function refreshRow() {
  for (const row of document.querySelectorAll('.st')) {
    const on = current && row.dataset.key === current.key;
    row.classList.toggle('on', !!on);
    const s = all.find((x) => x.key === row.dataset.key);
    const sub = row.querySelector('.sub');
    if (s && sub) {
      sub.textContent = subText(s);
      sub.classList.toggle('song', !!(on && songTitle));
    }
  }
}

function toggleFav(s) {
  const i = favs.indexOf(s.key);
  if (i >= 0) favs.splice(i, 1);
  else favs.push(s.key);
  store.set('favs', favs);
  if (tab === 'FAV') renderList();
  else for (const b of document.querySelectorAll(`.st[data-key="${CSS.escape(s.key)}"] .star`)) b.classList.toggle('on', i < 0);
  updatePlayer();
}

// ------------------------------------------------------------------ player bar

function setStatus(st, msg) {
  state = st;
  const el = $('nowStatus');
  el.textContent = msg || '';
  el.classList.toggle('err', st === 'error');
  updatePlayer();
}

function updatePlayer() {
  const active = state === 'loading' || state === 'playing';
  $('playIcon').innerHTML = active ? '<rect x="6" y="6" width="12" height="12" rx="1.5"/>' : '<path d="M7 4l13 8-13 8z"/>';
  $('playBtn').title = active ? T.stop : T.play;
  $('favBtn').classList.toggle('on', !!(current && favs.includes(current.key)));
  if (!current) {
    $('nowName').textContent = T.pick;
    $('nowTitle').textContent = '';
    return;
  }
  $('nowName').textContent = current.name;
  $('nowTitle').textContent = songTitle;
  document.title = songTitle ? `${songTitle} – ${current.name}` : `${current.name} – Radio HR+`;
  updateSession();
}

function showNowLogo() {
  const old = $('nowLogo');
  const el = current ? logoEl(current, true) : document.createElement('div');
  if (!current) el.className = 'logo big none';
  el.id = 'nowLogo';
  old.replaceWith(el);
}

// ------------------------------------------------------------------ playback

function candidatesFor(s) {
  const list = [s.stream, ...((data.extra && data.extra[s.stream]) || [])];
  const w = working[s.key];
  if (w && list.includes(w)) {
    list.splice(list.indexOf(w), 1);
    list.unshift(w);
  }
  // video streams last: they use much more data
  return [...list.filter((l) => !l.endsWith('#video')), ...list.filter((l) => l.endsWith('#video'))];
}

function play(s, list) {
  current = s;
  if (list) playlist = list.slice();
  store.set('last', s.key);
  gen++;
  cands = candidatesFor(s);
  candIdx = 0;
  retries = 0;
  songTitle = '';
  showNowLogo();
  refreshRow();
  openLink(cands[0], false);
}

function clearMedia() {
  clearTimeout(loadTimer);
  clearTimeout(stallTimer);
  if (hls) {
    try { hls.destroy(); } catch (e) { /* ignore */ }
    hls = null;
  }
  media.onplaying = media.onerror = media.onended = media.onwaiting = null;
  try {
    media.pause();
    media.removeAttribute('src');
    media.load();
  } catch (e) { /* ignore */ }
}

async function openLink(link, reconnect) {
  const my = gen;
  clearMedia();
  everPlayed = false;
  setStatus('loading', reconnect ? T.reconnect(retries) : candIdx === 0 ? T.connecting : T.backup(candIdx + 1, cands.length));
  media.volume = store.get('volume', 80) / 100;
  const clean = link.replace(/#video$/, '');
  if (/\.m3u8(\?|$)/i.test(clean)) {
    playHls(clean, my, link);
  } else {
    const local = await window.radio.wrap(clean, my);
    if (my !== gen) return;
    hookMedia(my, link);
    media.src = local;
    media.play().catch(() => { /* reported through onerror */ });
  }
  loadTimer = setTimeout(() => {
    if (my === gen && !everPlayed) failed(my, 'timeout');
  }, 15000);
}

function playHls(url, my, link) {
  hookMedia(my, link);
  if (window.Hls && Hls.isSupported()) {
    hls = new Hls({ lowLatencyMode: false, maxBufferLength: 30 });
    hls.on(Hls.Events.ERROR, (e, d) => {
      if (d.fatal && my === gen) failed(my, 'hls ' + d.details);
    });
    hls.loadSource(url);
    hls.attachMedia(media);
    hls.on(Hls.Events.MANIFEST_PARSED, () => media.play().catch(() => {}));
  } else {
    media.src = url;
    media.play().catch(() => {});
  }
}

function hookMedia(my, link) {
  media.onplaying = () => {
    if (my !== gen) return;
    clearTimeout(stallTimer);
    if (!everPlayed) {
      everPlayed = true;
      retries = 0;
      working[current.key] = link;
      store.set('working', working);
    }
    setStatus('playing', '');
  };
  media.onerror = () => { if (my === gen) failed(my, 'error'); };
  media.onended = () => { if (my === gen) failed(my, 'ended'); };
  media.onwaiting = () => {
    if (my !== gen || !everPlayed) return;
    clearTimeout(stallTimer);
    // the stream stalled: reconnect if it does not recover by itself
    stallTimer = setTimeout(() => { if (my === gen) failed(my, 'stalled'); }, 10000);
  };
}

let pendingHls = null;

function failed(my, why) {
  if (my !== gen) return;
  const played = everPlayed;
  const link = cands[candIdx];
  clearMedia();
  window.radio.stop();
  if (!navigator.onLine) {
    setStatus('loading', T.waitingNet);
    return; // the 'online' event reconnects
  }
  if (pendingHls && pendingHls.tag === my) {
    // the relay found an HLS playlist behind this link
    const u = pendingHls.url;
    pendingHls = null;
    gen++;
    const g = gen;
    setStatus('loading', T.connecting);
    playHls(u, g, link);
    loadTimer = setTimeout(() => { if (g === gen && !everPlayed) failed(g, 'timeout'); }, 15000);
    return;
  }
  if (played) {
    retries++;
    gen++;
    const g = gen;
    setStatus('loading', T.reconnect(retries));
    setTimeout(() => { if (g === gen) openLink(link, true); }, Math.min(10000, 1000 * retries));
    return;
  }
  candIdx++;
  if (candIdx < cands.length) {
    gen++;
    openLink(cands[candIdx], false);
    return;
  }
  setStatus('error', T.failed + (why ? ` (${why})` : ''));
  // keep trying every minute: a station may be down only for a moment
  const g = ++gen;
  setTimeout(() => {
    if (g === gen && state === 'error' && current) play(current);
  }, 60000);
}

function stop() {
  gen++;
  clearMedia();
  window.radio.stop();
  songTitle = '';
  setStatus('idle', T.stopped);
  refreshRow();
}

function togglePlay() {
  if (state === 'loading' || state === 'playing') stop();
  else if (current) play(current);
  else {
    const list = visible();
    if (list.length) play(list[0], list);
  }
}

function skip(dir) {
  const list = playlist.length ? playlist : visible();
  if (!list.length) return;
  let i = current ? list.findIndex((s) => s.key === current.key) : -1;
  i = (i + dir + list.length) % list.length;
  play(list[i], list);
}

window.radio.onTitle((tag, t) => {
  if (tag !== gen) return;
  songTitle = t;
  updatePlayer();
  refreshRow();
});
window.radio.onFail((tag, why, hlsUrl) => {
  if (hlsUrl) pendingHls = { tag, url: hlsUrl };
});
window.radio.onInfo(() => {});

window.addEventListener('online', () => {
  if (current && state === 'loading') play(current);
});

// ------------------------------------------------------------------ media keys / Windows media overlay

function updateSession() {
  if (!('mediaSession' in navigator) || !current) return;
  try {
    navigator.mediaSession.metadata = new MediaMetadata({
      title: songTitle || current.name,
      artist: songTitle ? current.name : 'Radio HR+',
      artwork: current.favicon ? [{ src: current.favicon, sizes: '256x256' }] : [],
    });
    navigator.mediaSession.playbackState = state === 'playing' ? 'playing' : 'paused';
  } catch (e) { /* ignore */ }
}

if ('mediaSession' in navigator) {
  const ms = navigator.mediaSession;
  const h = (a, fn) => { try { ms.setActionHandler(a, fn); } catch (e) { /* unsupported */ } };
  h('play', () => { if (state !== 'playing' && state !== 'loading') togglePlay(); });
  h('pause', () => stop());
  h('stop', () => stop());
  h('nexttrack', () => skip(1));
  h('previoustrack', () => skip(-1));
}

// ------------------------------------------------------------------ sleep timer

const SLEEP_STEPS = [0, 15, 30, 45, 60, 90, 120];

function sleepTick() {
  const left = sleepAt ? Math.ceil((sleepAt - Date.now()) / 60000) : 0;
  if (sleepAt && Date.now() >= sleepAt) {
    sleepAt = 0;
    stop();
  }
  $('sleepLeft').textContent = sleepAt ? `${left} ${T.minutes}` : '';
  $('sleepBtn').classList.toggle('on', !!sleepAt);
}

$('sleepBtn').onclick = () => {
  const left = sleepAt ? Math.ceil((sleepAt - Date.now()) / 60000) : 0;
  const next = SLEEP_STEPS.find((m) => m > left) || 0;
  sleepAt = next ? Date.now() + next * 60000 : 0;
  sleepTick();
};
setInterval(sleepTick, 15000);

// ------------------------------------------------------------------ settings sheet

function applyTheme() {
  document.body.className = store.get('theme', 'dark') === 'dark' ? '' : store.get('theme', 'dark');
}

function setupSettings() {
  $('sTitle').textContent = T.settings;
  $('sTheme').textContent = T.theme;
  const sel = $('theme');
  for (const k of ['dark', 'black', 'light']) {
    const o = document.createElement('option');
    o.value = k;
    o.textContent = T.themes[k];
    sel.appendChild(o);
  }
  sel.value = store.get('theme', 'dark');
  sel.onchange = () => { store.set('theme', sel.value); applyTheme(); };
  $('sAutoplay').textContent = T.autoplay;
  $('autoplay').checked = store.get('autoplay', true);
  $('autoplay').onchange = (e) => store.set('autoplay', e.target.checked);
  $('sOnTop').textContent = T.onTop;
  $('onTop').checked = store.get('onTop', false);
  $('onTop').onchange = (e) => { store.set('onTop', e.target.checked); window.radio.onTop(e.target.checked); };
  $('sLogos').textContent = T.logos;
  $('logos').checked = store.get('logos', true);
  $('logos').onchange = (e) => { store.set('logos', e.target.checked); renderList(); showNowLogo(); };
  $('sKeys').textContent = T.keys;
  $('closeSettings').textContent = T.close;
  $('closeSettings').onclick = () => $('settings').classList.add('hidden');
  $('settings').onclick = (e) => { if (e.target.id === 'settings') $('settings').classList.add('hidden'); };
  $('settingsBtn').onclick = () => $('settings').classList.remove('hidden');
  $('settingsBtn').title = T.settings;
  $('sleepBtn').title = T.sleep;
  updateAbout();
  if (store.get('onTop', false)) window.radio.onTop(true);
}

// ------------------------------------------------------------------ station list refresh

function setData(d) {
  data = d;
  all = [];
  for (const cc of COUNTRIES) {
    for (const s of data.countries[cc] || []) all.push({ ...s, cc, key: cc + ':' + s.id });
  }
  // the playing station keeps playing; pick up its new data (links) if it is still listed
  if (current) current = all.find((s) => s.key === current.key) || current;
  if (playlist.length) playlist = playlist.map((p) => all.find((s) => s.key === p.key) || p);
  updateAbout();
}

function updateAbout() {
  window.radio.version().then((v) => {
    const when = data.updated ? new Date(data.updated).toLocaleString() : '';
    $('about').textContent = `Radio HR+ ${v} · ${all.length} ${HR ? 'postaja' : 'stations'} · ${T.listFrom}: `
      + (data.source === 'online' ? `${T.online} ${when}` : T.builtIn);
  });
}

function toast(msg) {
  const t = document.createElement('div');
  t.className = 'toast';
  t.textContent = msg;
  document.body.appendChild(t);
  setTimeout(() => t.remove(), 3500);
}

let refreshing = false;

async function refreshStations(manual) {
  if (refreshing) return;
  refreshing = true;
  $('refreshBtn').classList.add('busy');
  try {
    const r = await window.radio.refreshStations();
    if (r.ok) {
      const q = $('search').value;
      const scroll = $('list').scrollTop;
      setData(r.data);
      $('search').value = q;
      renderList();
      $('list').scrollTop = scroll;
      if (manual) toast(T.refreshed(all.length));
    } else if (manual) toast(T.refreshFail);
  } finally {
    refreshing = false;
    $('refreshBtn').classList.remove('busy');
  }
}

// ------------------------------------------------------------------ start

async function init() {
  applyTheme();
  setData(await window.radio.stations());
  if (tab !== 'FAV' && !COUNTRIES.includes(tab)) tab = 'HR';
  $('tabs').addEventListener('wheel', (e) => {
    if (Math.abs(e.deltaY) > Math.abs(e.deltaX)) { $('tabs').scrollLeft += e.deltaY; e.preventDefault(); }
  }, { passive: false });
  $('search').placeholder = T.search;
  $('search').oninput = () => renderList();
  $('prevBtn').title = T.prev;
  $('nextBtn').title = T.next;
  $('favBtn').title = T.favT;
  $('prevBtn').onclick = () => skip(-1);
  $('nextBtn').onclick = () => skip(1);
  $('playBtn').onclick = togglePlay;
  $('favBtn').onclick = () => { if (current) toggleFav(current); };
  const vol = $('volume');
  vol.value = store.get('volume', 80);
  vol.oninput = () => {
    store.set('volume', Number(vol.value));
    media.volume = vol.value / 100;
  };
  $('refreshBtn').title = T.refresh;
  $('refreshBtn').onclick = () => refreshStations(true);
  setupSettings();
  renderTabs();
  renderList();
  const last = all.find((s) => s.key === store.get('last', ''));
  if (last) {
    current = last;
    playlist = stationsOf(tab).some((s) => s.key === last.key) ? stationsOf(tab) : stationsOf(last.cc);
    showNowLogo();
    refreshRow();
    if (store.get('autoplay', true)) play(last);
    else setStatus('idle', '');
  }
  updatePlayer();
  // fetch the newest checked links in the background; the list on screen updates when they arrive
  refreshStations(false);
}

document.addEventListener('keydown', (e) => {
  const typing = e.target.tagName === 'INPUT' && e.target.type === 'search';
  if ((e.ctrlKey && e.key.toLowerCase() === 'f') || (e.key === '/' && !typing)) {
    e.preventDefault();
    $('search').focus();
    $('search').select();
    return;
  }
  if (e.key === 'Escape') {
    $('settings').classList.add('hidden');
    if (typing && $('search').value) { $('search').value = ''; renderList(); }
    return;
  }
  if (typing) {
    if (e.key === 'Enter') {
      const list = visible();
      if (list.length) play(list[0], list);
    }
    return;
  }
  if (e.key === ' ') { e.preventDefault(); togglePlay(); }
  else if (e.key === 'ArrowRight') skip(1);
  else if (e.key === 'ArrowLeft') skip(-1);
  else if (e.key === 'ArrowUp' || e.key === 'ArrowDown') {
    e.preventDefault();
    const vol = $('volume');
    vol.value = Math.max(0, Math.min(100, Number(vol.value) + (e.key === 'ArrowUp' ? 5 : -5)));
    vol.oninput();
  }
});

init();
