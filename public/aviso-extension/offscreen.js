// Pure Vanilla JS Offscreen Web Audio Alarm + Silent Micro-Audio & MediaSession Keep-Alive

let audioCtx = null;
let loopTimer = null;
let currentVolume = 0.85;
let isPlayingAlarm = false;

let keepAlivePort = null;
let keepAlivePingTimer = null;
let keepAliveAudioActive = false;
let silentBlobUrl = null;

function createSilentWavBlobUrl() {
  if (silentBlobUrl) return silentBlobUrl;
  const sampleRate = 8000;
  const numSamples = sampleRate; // 1 second of silent 16-bit mono PCM
  const buffer = new ArrayBuffer(44 + numSamples * 2);
  const view = new DataView(buffer);

  function writeStr(offset, str) {
    for (let i = 0; i < str.length; i += 1) {
      view.setUint8(offset + i, str.charCodeAt(i));
    }
  }

  writeStr(0, 'RIFF');
  view.setUint32(4, 36 + numSamples * 2, true);
  writeStr(8, 'WAVE');
  writeStr(12, 'fmt ');
  view.setUint32(16, 16, true); // PCM chunk size
  view.setUint16(20, 1, true); // PCM format
  view.setUint16(22, 1, true); // mono
  view.setUint32(24, sampleRate, true);
  view.setUint32(28, sampleRate * 2, true);
  view.setUint16(32, 2, true);
  view.setUint16(34, 16, true);
  writeStr(36, 'data');
  view.setUint32(40, numSamples * 2, true);

  const blob = new Blob([buffer], { type: 'audio/wav' });
  silentBlobUrl = URL.createObjectURL(blob);
  return silentBlobUrl;
}

function connectKeepAlivePort() {
  try {
    if (keepAlivePort) return;
    keepAlivePort = chrome.runtime.connect({ name: 'keepAlive' });
    keepAlivePort.onDisconnect.addListener(function () {
      keepAlivePort = null;
      setTimeout(connectKeepAlivePort, 2000);
    });
  } catch (_e) {
    keepAlivePort = null;
  }
}

connectKeepAlivePort();
if (!keepAlivePingTimer) {
  keepAlivePingTimer = setInterval(function () {
    if (!keepAlivePort) {
      connectKeepAlivePort();
    }
    if (keepAlivePort) {
      try {
        keepAlivePort.postMessage({ type: 'ping' });
      } catch (_e) {
        keepAlivePort = null;
      }
    }
  }, 15000);
}

function startSilentKeepAliveAudio() {
  keepAliveAudioActive = true;
  try {
    const audioEl = document.getElementById('silentKeepAliveAudio') || new Audio();
    const url = createSilentWavBlobUrl();
    if (audioEl.src !== url) {
      audioEl.src = url;
    }
    audioEl.loop = true;
    audioEl.muted = false;
    audioEl.volume = 0.005;
    audioEl.play().catch(function () {});
  } catch (_e) {}

  try {
    if ('mediaSession' in navigator) {
      navigator.mediaSession.metadata = new MediaMetadata({
        title: 'Aviso Pro Active',
        artist: 'Running Automation',
      });
      navigator.mediaSession.playbackState = 'playing';
    }
  } catch (_e2) {}
}

function stopSilentKeepAliveAudio() {
  keepAliveAudioActive = false;
  try {
    const audioEl = document.getElementById('silentKeepAliveAudio');
    if (audioEl) {
      audioEl.pause();
    }
  } catch (_e) {}
  try {
    if ('mediaSession' in navigator) {
      navigator.mediaSession.playbackState = 'none';
    }
  } catch (_e2) {}
}

function ensureAudioContext() {
  if (!audioCtx) {
    const Ctx = window.AudioContext || window.webkitAudioContext;
    if (Ctx) {
      audioCtx = new Ctx();
    }
  }
  if (audioCtx && audioCtx.state === 'suspended') {
    audioCtx.resume().catch(function () {});
  }
  return audioCtx;
}

function playSingleAlertPattern(volumeZeroToOne) {
  const ctx = ensureAudioContext();
  if (!ctx) return;

  const vol = Math.max(0, Math.min(1, Number(volumeZeroToOne) || 0));
  if (vol <= 0.001) return;

  const now = ctx.currentTime;
  const tones = [
    { start: 0.0, dur: 0.16, freq: 880 },
    { start: 0.2, dur: 0.16, freq: 1174 },
    { start: 0.4, dur: 0.22, freq: 1396 },
  ];

  tones.forEach(function (t) {
    const osc = ctx.createOscillator();
    const gain = ctx.createGain();
    osc.type = 'sawtooth';
    osc.frequency.setValueAtTime(t.freq, now + t.start);

    gain.gain.setValueAtTime(0.0001, now + t.start);
    gain.gain.exponentialRampToValueAtTime(vol * 0.45, now + t.start + 0.02);
    gain.gain.exponentialRampToValueAtTime(0.0001, now + t.start + t.dur);

    osc.connect(gain);
    gain.connect(ctx.destination);
    osc.start(now + t.start);
    osc.stop(now + t.start + t.dur + 0.02);
  });
}

function startAlarmLoop(volumePercent) {
  currentVolume = Math.max(0, Math.min(100, Number(volumePercent) || 85)) / 100;
  if (isPlayingAlarm) return;
  isPlayingAlarm = true;
  playSingleAlertPattern(currentVolume);
  loopTimer = setInterval(function () {
    if (isPlayingAlarm) {
      playSingleAlertPattern(currentVolume);
    }
  }, 1450);
}

function stopAlarmLoop() {
  isPlayingAlarm = false;
  if (loopTimer) {
    clearInterval(loopTimer);
    loopTimer = null;
  }
}

chrome.runtime.onMessage.addListener(function (msg, _sender, sendResponse) {
  if (!msg || typeof msg !== 'object') return false;
  if (msg.type === 'OFFSCREEN_START_KEEPALIVE') {
    connectKeepAlivePort();
    startSilentKeepAliveAudio();
    sendResponse({ ok: true, active: keepAliveAudioActive });
    return true;
  }
  if (msg.type === 'OFFSCREEN_STOP_KEEPALIVE') {
    stopSilentKeepAliveAudio();
    sendResponse({ ok: true });
    return true;
  }
  if (msg.type === 'OFFSCREEN_PLAY_ALARM') {
    startAlarmLoop(msg.volume);
    sendResponse({ ok: true });
    return true;
  }
  if (msg.type === 'OFFSCREEN_STOP_ALARM') {
    stopAlarmLoop();
    sendResponse({ ok: true });
    return true;
  }
  if (msg.type === 'OFFSCREEN_TEST_SOUND') {
    const vol = Math.max(0, Math.min(100, Number(msg.volume) || 85)) / 100;
    playSingleAlertPattern(vol);
    sendResponse({ ok: true });
    return true;
  }
  if (msg.type === 'OFFSCREEN_SET_VOLUME') {
    currentVolume = Math.max(0, Math.min(100, Number(msg.volume) || 85)) / 100;
    sendResponse({ ok: true });
    return true;
  }
  return false;
});
