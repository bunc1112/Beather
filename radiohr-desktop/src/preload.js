'use strict';
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('radio', {
  stations: () => ipcRenderer.invoke('stations'),
  refreshStations: () => ipcRenderer.invoke('refresh-stations'),
  wrap: (url, tag) => ipcRenderer.invoke('wrap', url, tag),
  stop: () => ipcRenderer.invoke('stop'),
  version: () => ipcRenderer.invoke('version'),
  open: (url) => ipcRenderer.invoke('open', url),
  onTop: (on) => ipcRenderer.invoke('on-top', on),
  onTitle: (fn) => ipcRenderer.on('title', (e, tag, t) => fn(tag, t)),
  onInfo: (fn) => ipcRenderer.on('info', (e, tag, i) => fn(tag, i)),
  onFail: (fn) => ipcRenderer.on('relay-fail', (e, tag, why, hls) => fn(tag, why, hls)),
});
