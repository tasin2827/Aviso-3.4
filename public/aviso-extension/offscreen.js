// Pure Vanilla JS Offscreen Web Audio Alarm for Captcha Alerts

let audioCtx = null;
let loopTimer = null;
let currentVolume = 0.85;
let isPlayingAlarm = false;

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
