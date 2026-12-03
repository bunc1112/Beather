// Runs the real app against a fake Shoutcast station on 127.0.0.1 and saves a screenshot.
const { app, BrowserWindow } = require('electron');
const net = require('net'), fs = require('fs'), path = require('path'), os = require('os');
const mp3 = fs.readFileSync(process.env.TONE || '/tmp/tone.mp3');
const out = process.env.SHOT || '/tmp/radiohr.png';
const srv = net.createServer((s) => {
  s.once('data', () => {
    s.write('ICY 200 OK\r\ncontent-type:audio/mpeg\r\nicy-metaint:8192\r\nicy-br:128\r\n\r\n');
    let pos = 0, k = 0;
    const iv = setInterval(() => {
      if (s.destroyed) return clearInterval(iv);
      const chunk = mp3.subarray(pos, pos + 8192); pos = (pos + 8192) % (mp3.length - 8192);
      const t = Buffer.from("StreamTitle='Duško Kuliš - Rujno vino';"); const L = Math.ceil(t.length / 16);
      const m = Buffer.alloc(1 + L * 16); m[0] = L; t.copy(m, 1);
      s.write(Buffer.concat([chunk, k++ % 3 ? Buffer.from([0]) : m]));
    }, 250);
    s.on('error', () => clearInterval(iv));
  });
});
srv.listen(0, '127.0.0.1', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'st-'));
  fs.mkdirSync(path.join(dir, 'verified'));
  const real = JSON.parse(fs.readFileSync(path.join(__dirname, '../../radiohr/app/src/main/assets/verified/HR.json')));
  real.stations.unshift({ id: 'test', name: 'Banovina Turbo (test)', stream: 'http://127.0.0.1:9/dead', codec: 'mp3', bitrate: 128, genre: ['folk'], verified: '2026-12-03' });
  fs.writeFileSync(path.join(dir, 'verified', 'HR.json'), JSON.stringify(real));
  fs.writeFileSync(path.join(dir, 'extra_links.json'), JSON.stringify({ 'http://127.0.0.1:9/dead': ['http://127.0.0.1:' + srv.address().port + '/;'] }));
  process.env.RADIOHR_STATIONS = dir;
  app.setPath('userData', fs.mkdtempSync(path.join(os.tmpdir(), 'ud-')));
  app.on('browser-window-created', (e, win) => {
    win.webContents.once('did-finish-load', async () => {
      await new Promise((r) => setTimeout(r, 800));
      await win.webContents.executeJavaScript("document.querySelector('.st').click()");
      await new Promise((r) => setTimeout(r, 5000));
      const st = await win.webContents.executeJavaScript(
        "({status: document.getElementById('nowStatus').textContent, title: document.getElementById('nowTitle').textContent, paused: document.getElementById('media').paused, time: document.getElementById('media').currentTime, err: document.getElementById('media').error && document.getElementById('media').error.message})");
      console.log('STATE', JSON.stringify(st));
      fs.writeFileSync(out, (await win.webContents.capturePage()).toPNG());
      app.exit(0);
    });
  });
  require('../src/main.js');
});
