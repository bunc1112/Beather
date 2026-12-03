'use strict';
const { app, BrowserWindow, ipcMain, shell, Menu, nativeImage, net } = require('electron');
const path = require('path');
const fs = require('fs');
const { Relay } = require('./relay');

if (!app.requestSingleInstanceLock()) {
  app.quit();
  process.exit(0);
}

const COUNTRIES = ['HR', 'SI', 'BA', 'RS', 'ME', 'HU'];
let win;
let relay;

function stationsDir() {
  if (process.env.RADIOHR_STATIONS) return process.env.RADIOHR_STATIONS;
  return app.isPackaged
    ? path.join(process.resourcesPath, 'stations')
    : path.join(__dirname, '..', '..', 'radiohr', 'app', 'src', 'main', 'assets');
}

// The weekly link check on GitHub repairs these lists; the app downloads them on every start.
const REMOTE_BASES = [
  'https://raw.githubusercontent.com/bunc1112/Beather/ccr-aae48a4b-v4ido2/radiohr/app/src/main/assets',
  'https://raw.githubusercontent.com/bunc1112/Beather/main/radiohr/app/src/main/assets',
];
const cacheDir = () => path.join(app.getPath('userData'), 'stations');

/** Newest lists: downloaded copy if there is one, otherwise the ones inside the app. */
function loadStations() {
  const cached = cacheDir();
  const useCache = !process.env.RADIOHR_STATIONS && fs.existsSync(path.join(cached, 'verified', 'HR.json'));
  const out = readStations(useCache ? cached : stationsDir());
  out.source = useCache ? 'online' : 'built-in';
  try { out.updated = fs.statSync(path.join(cached, 'verified', 'HR.json')).mtimeMs; } catch (e) { out.updated = 0; }
  return out;
}

async function fetchText(url) {
  const r = await net.fetch(url + '?t=' + Date.now(), { cache: 'no-store' });
  if (!r.ok) throw new Error('HTTP ' + r.status);
  return r.text();
}

/** Downloads every list; replaces the saved copy only if all of them are valid. */
async function refreshStations() {
  let lastErr;
  for (const base of REMOTE_BASES) {
    try {
      const files = {};
      for (const cc of COUNTRIES) {
        const t = await fetchText(`${base}/verified/${cc}.json`);
        const j = JSON.parse(t);
        if (!Array.isArray(j.stations) || j.stations.length === 0) throw new Error('empty ' + cc);
        files[`verified/${cc}.json`] = t;
      }
      try {
        const x = await fetchText(`${base}/extra_links.json`);
        JSON.parse(x);
        files['extra_links.json'] = x;
      } catch (e) { /* optional */ }
      const dir = cacheDir();
      fs.mkdirSync(path.join(dir, 'verified'), { recursive: true });
      for (const [name, text] of Object.entries(files)) fs.writeFileSync(path.join(dir, name), text);
      return loadStations();
    } catch (e) {
      lastErr = e;
    }
  }
  throw lastErr || new Error('no connection');
}

function readStations(dir) {
  const out = { countries: {}, extra: {} };
  for (const cc of COUNTRIES) {
    try {
      const j = JSON.parse(fs.readFileSync(path.join(dir, 'verified', cc + '.json'), 'utf8'));
      out.countries[cc] = j.stations || [];
    } catch (e) {
      out.countries[cc] = [];
    }
  }
  try {
    const x = JSON.parse(fs.readFileSync(path.join(dir, 'extra_links.json'), 'utf8'));
    delete x._comment;
    out.extra = x;
  } catch (e) { /* none */ }
  return out;
}

// ------------------------------------------------------------------ window size memory

const boundsFile = () => path.join(app.getPath('userData'), 'window.json');

function readBounds() {
  try {
    return JSON.parse(fs.readFileSync(boundsFile(), 'utf8'));
  } catch (e) {
    return { width: 520, height: 860 };
  }
}

function saveBounds() {
  if (!win || win.isDestroyed() || win.isMinimized() || win.isMaximized()) return;
  try {
    fs.writeFileSync(boundsFile(), JSON.stringify(win.getBounds()));
  } catch (e) { /* ignore */ }
}

function send(ch, ...args) {
  if (win && !win.isDestroyed()) win.webContents.send(ch, ...args);
}

function createWindow() {
  const b = readBounds();
  win = new BrowserWindow({
    ...b,
    minWidth: 360,
    minHeight: 480,
    backgroundColor: '#0D1117',
    title: 'Radio HR+',
    icon: nativeImage.createFromPath(path.join(__dirname, 'icon.png')),
    autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      // HLS streams are fetched by hls.js straight from radio servers that send no CORS headers.
      // The page itself is local and never loads remote scripts.
      webSecurity: false,
      autoplayPolicy: 'no-user-gesture-required',
      backgroundThrottling: false,
    },
  });
  win.loadFile(path.join(__dirname, 'index.html'));
  win.on('resize', saveBounds);
  win.on('move', saveBounds);
  // links (station home pages) open in the normal browser
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https?:/.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
  win.webContents.on('will-navigate', (e, url) => {
    if (!url.startsWith('file:')) {
      e.preventDefault();
      if (/^https?:/.test(url)) shell.openExternal(url);
    }
  });
}

app.on('second-instance', () => {
  if (win) {
    if (win.isMinimized()) win.restore();
    win.show();
    win.focus();
  }
});

app.whenReady().then(async () => {
  Menu.setApplicationMenu(null);
  relay = new Relay(
    (tag, title) => send('title', tag, title),
    (tag, info) => send('info', tag, info),
    (tag, why, hls) => send('relay-fail', tag, why, hls),
  );
  await relay.start();

  ipcMain.handle('stations', () => loadStations());
  ipcMain.handle('refresh-stations', async () => {
    try {
      return { ok: true, data: await refreshStations() };
    } catch (e) {
      return { ok: false, error: String(e.message || e) };
    }
  });
  ipcMain.handle('wrap', (e, url, tag) => {
    relay.closeAll();
    return relay.wrap(url, tag);
  });
  ipcMain.handle('stop', () => relay.closeAll());
  ipcMain.handle('version', () => app.getVersion());
  ipcMain.handle('open', (e, url) => {
    if (/^https?:/.test(url)) shell.openExternal(url);
  });
  ipcMain.handle('on-top', (e, on) => {
    if (win) win.setAlwaysOnTop(!!on);
  });

  createWindow();
});

app.on('window-all-closed', () => app.quit());
