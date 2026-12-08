// Pure Vanilla JS Popup Controller for Aviso Pro Extension

(function initPopup() {
  const CFG = window.AVISO_EXT_CONFIG;

  const els = {
    planBadge: document.getElementById('planBadge'),
    logoutBtn: document.getElementById('logoutBtn'),
    configWarning: document.getElementById('configWarning'),
    captchaBanner: document.getElementById('captchaBanner'),
    resumeCaptchaBtn: document.getElementById('resumeCaptchaBtn'),
    authSection: document.getElementById('authSection'),
    mainSection: document.getElementById('mainSection'),
    loginForm: document.getElementById('loginForm'),
    loginEmail: document.getElementById('loginEmail'),
    loginPassword: document.getElementById('loginPassword'),
    authError: document.getElementById('authError'),
    loginSubmitBtn: document.getElementById('loginSubmitBtn'),
    userEmailText: document.getElementById('userEmailText'),
    expiryText: document.getElementById('expiryText'),
    refreshLicenseBtn: document.getElementById('refreshLicenseBtn'),
    liveStatusPill: document.getElementById('liveStatusPill'),
    countdownText: document.getElementById('countdownText'),
    taskCaption: document.getElementById('taskCaption'),
    progressBar: document.getElementById('progressBar'),
    ytCountVal: document.getElementById('ytCountVal'),
    surfCountVal: document.getElementById('surfCountVal'),
    balanceVal: document.getElementById('balanceVal'),
    hourSelect: document.getElementById('hourSelect'),
    sessionRemainingLabel: document.getElementById('sessionRemainingLabel'),
    toggleYtBtn: document.getElementById('toggleYtBtn'),
    toggleSurfBtn: document.getElementById('toggleSurfBtn'),
    startBtn: document.getElementById('startBtn'),
    stopHoldBtn: document.getElementById('stopHoldBtn'),
    stopHoldFill: document.getElementById('stopHoldFill'),
    stopHoldLabel: document.getElementById('stopHoldLabel'),
    proxyModeSelect: document.getElementById('proxyModeSelect'),
    nordPanel: document.getElementById('nordPanel'),
    nordCountrySelect: document.getElementById('nordCountrySelect'),
    nordUserInput: document.getElementById('nordUserInput'),
    nordPassInput: document.getElementById('nordPassInput'),
    manualProxyPanel: document.getElementById('manualProxyPanel'),
    manualTypeSelect: document.getElementById('manualTypeSelect'),
    manualHostInput: document.getElementById('manualHostInput'),
    manualPortInput: document.getElementById('manualPortInput'),
    manualUserInput: document.getElementById('manualUserInput'),
    manualPassInput: document.getElementById('manualPassInput'),
    applyProxyBtn: document.getElementById('applyProxyBtn'),
    volumeSlider: document.getElementById('volumeSlider'),
    volumePct: document.getElementById('volumePct'),
    testSoundBtn: document.getElementById('testSoundBtn'),
    logsBox: document.getElementById('logsBox'),
  };

  let currentSettings = {};
  let currentRuntime = {};
  let holdInterval = null;
  let holdStartAt = 0;

  // Connect keepAlive port while popup is open
  try {
    chrome.runtime.connect({ name: 'keepAlive' });
  } catch (_e) {}

  function sendMsg(payload) {
    return new Promise(function (resolve) {
      chrome.runtime.sendMessage(payload, function (resp) {
        resolve(resp || {});
      });
    });
  }

  function renderLogs(logs) {
    if (!Array.isArray(logs)) return;
    els.logsBox.textContent = '';
    logs.slice(-40).forEach(function (entry) {
      const div = document.createElement('div');
      div.className = 'log-line log-' + (entry.level || 'info');
      div.textContent = '[' + entry.ts + '] ' + entry.msg;
      els.logsBox.appendChild(div);
    });
    els.logsBox.scrollTop = els.logsBox.scrollHeight;
  }

  function formatRemainingMs(ms) {
    if (!ms || ms <= 0) return 'Expired';
    const sec = Math.floor(ms / 1000);
    const d = Math.floor(sec / 86400);
    const h = Math.floor((sec % 86400) / 3600);
    const m = Math.floor((sec % 3600) / 60);
    return (d > 0 ? d + 'd ' : '') + h + 'h ' + m + 'm left';
  }

  function updateProxyPanels(mode) {
    els.nordPanel.classList.toggle('hidden', mode !== 'nordvpn');
    els.manualProxyPanel.classList.toggle('hidden', mode !== 'manual');
  }

  function renderState(data) {
    if (!data) return;
    const auth = data.auth || null;
    const rt = data.runtime || currentRuntime;
    const st = data.settings || currentSettings;
    currentRuntime = rt;
    currentSettings = st;

    if (els.configWarning) {
      els.configWarning.classList.toggle('hidden', CFG && CFG.isConfigured());
    }

    const signedIn = Boolean(auth && auth.uid);
    els.authSection.classList.toggle('hidden', signedIn);
    els.mainSection.classList.toggle('hidden', !signedIn);
    els.logoutBtn.classList.toggle('hidden', !signedIn);

    if (!signedIn) {
      els.planBadge.textContent = 'Signed Out';
      els.planBadge.className = 'badge badge-muted';
      return;
    }

    els.userEmailText.textContent = auth.email || 'User';
    if (rt.isPlanActive) {
      els.planBadge.textContent = rt.planType === 'trial' ? '4H Trial' : String(rt.planType).toUpperCase();
      els.planBadge.className = 'badge badge-active';
      const nowServer = rt.serverNowMs || Date.now();
      els.expiryText.textContent =
        rt.planExpiresAtMs ? formatRemainingMs(rt.planExpiresAtMs - nowServer) : 'Active';
    } else {
      els.planBadge.textContent = 'No Active Plan';
      els.planBadge.className = 'badge badge-muted';
      els.expiryText.textContent = 'Activate 4H Trial or Plan in Portal';
    }

    els.captchaBanner.classList.toggle('hidden', !rt.captchaPaused);

    // Live Countdown Card
    const pill = els.liveStatusPill;
    if (rt.ytPlaybackState === 'PLAYING') {
      pill.textContent = '▶ PLAYING';
      pill.className = 'status-pill status-playing';
    } else if (rt.ytPlaybackState === 'PAUSED') {
      pill.textContent = '⏸ PAUSED: Clicking Play...';
      pill.className = 'status-pill status-paused';
    } else if (rt.ytPlaybackState === 'AD') {
      pill.textContent = '⏩ AD: Skipping Ad...';
      pill.className = 'status-pill status-ad';
    } else if (rt.surfRemainingSec > 0) {
      pill.textContent = '🌐 SURFING';
      pill.className = 'status-pill status-playing';
    } else {
      pill.textContent = rt.running ? 'SCANNING...' : 'IDLE';
      pill.className = 'status-pill status-idle';
    }

    if (rt.ytTargetSec > 0 && rt.running) {
      els.countdownText.textContent = Number(rt.ytWatchedSec || 0).toFixed(1) + 's / ' + rt.ytTargetSec + 's';
      const pct = Math.min(100, Math.round(((rt.ytWatchedSec || 0) / rt.ytTargetSec) * 100));
      els.progressBar.style.width = pct + '%';
    } else if (rt.surfTargetSec > 0 && rt.surfRemainingSec > 0) {
      const elapsedSurf = rt.surfTargetSec - rt.surfRemainingSec;
      els.countdownText.textContent = rt.surfRemainingSec + 's left (' + rt.surfTargetSec + 's)';
      const pctSurf = Math.min(100, Math.round((elapsedSurf / rt.surfTargetSec) * 100));
      els.progressBar.style.width = pctSurf + '%';
    } else {
      els.countdownText.textContent = '0.0s / 0s';
      els.progressBar.style.width = '0%';
    }

    els.taskCaption.textContent = rt.activeTaskLabel || rt.surfStatusLabel || 'Idle';
    els.ytCountVal.textContent = String(rt.ytCount || 0);
    els.surfCountVal.textContent = String(rt.surfCount || 0);
    els.balanceVal.textContent = rt.balance || '0.00 ₽';

    // Controls
    els.startBtn.classList.toggle('hidden', Boolean(rt.running));
    els.stopHoldBtn.classList.toggle('hidden', !rt.running);

    if (rt.sessionStopAt && rt.running) {
      els.sessionRemainingLabel.textContent = formatRemainingMs(rt.sessionStopAt - Date.now());
    } else {
      els.sessionRemainingLabel.textContent = st.hourLimit === 'nonstop' ? '∞ Non-Stop' : st.hourLimit;
    }

    els.hourSelect.value = st.hourLimit || 'nonstop';
    els.toggleYtBtn.classList.toggle('active', Boolean(st.ytEnabled));
    els.toggleYtBtn.textContent = 'YouTube: ' + (st.ytEnabled ? 'ON' : 'OFF');
    els.toggleSurfBtn.classList.toggle('active', Boolean(st.surfEnabled));
    els.toggleSurfBtn.textContent = 'Surfing: ' + (st.surfEnabled ? 'ON' : 'OFF');

    els.proxyModeSelect.value = st.proxyMode || 'direct';
    updateProxyPanels(els.proxyModeSelect.value);
    if (st.nordUser && !els.nordUserInput.value) els.nordUserInput.value = st.nordUser;
    if (st.nordPass && !els.nordPassInput.value) els.nordPassInput.value = st.nordPass;
    if (st.manualHost && !els.manualHostInput.value) els.manualHostInput.value = st.manualHost;
    if (st.manualPort && !els.manualPortInput.value) els.manualPortInput.value = st.manualPort;

    const vol = typeof st.captchaVolume === 'number' ? st.captchaVolume : 85;
    els.volumeSlider.value = String(vol);
    els.volumePct.textContent = vol + '%';

    if (data.logs) renderLogs(data.logs);
  }

  async function loadNordCountries(selectedId) {
    if (!CFG) return;
    try {
      const resp = await fetch(CFG.NORDVPN_COUNTRIES_URL);
      const list = await resp.json();
      if (!Array.isArray(list)) return;
      els.nordCountrySelect.textContent = '';
      list
        .sort(function (a, b) {
          return String(a.name || '').localeCompare(String(b.name || ''));
        })
        .forEach(function (country) {
          const opt = document.createElement('option');
          opt.value = String(country.id);
          opt.textContent = country.name + ' (' + country.code + ')';
          if (selectedId && String(selectedId) === String(country.id)) {
            opt.selected = true;
          }
          els.nordCountrySelect.appendChild(opt);
        });
    } catch (_e) {
      els.nordCountrySelect.innerHTML = '<option value="228">United States (US)</option><option value="81">Germany (DE)</option>';
    }
  }

  // Fallback direct Web Audio beep in popup if offscreen fails on mobile
  function playPopupBeepFallback(volumePct) {
    try {
      const Ctx = window.AudioContext || window.webkitAudioContext;
      const ctx = new Ctx();
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      osc.type = 'sawtooth';
      osc.frequency.value = 1046;
      gain.gain.value = Math.max(0.01, Math.min(1, volumePct / 100)) * 0.4;
      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start();
      setTimeout(function () {
        osc.stop();
        ctx.close();
      }, 300);
    } catch (_e) {}
  }

  // Event Listeners
  els.loginForm.addEventListener('submit', async function (e) {
    e.preventDefault();
    els.authError.classList.add('hidden');
    els.loginSubmitBtn.disabled = true;
    els.loginSubmitBtn.textContent = 'Verifying Device...';
    const res = await sendMsg({
      type: 'LOGIN_EMAIL',
      email: els.loginEmail.value,
      password: els.loginPassword.value,
    });
    els.loginSubmitBtn.disabled = false;
    els.loginSubmitBtn.textContent = 'Sign In & Verify Plan';
    if (!res.ok) {
      els.authError.textContent = res.error || 'Login failed.';
      els.authError.classList.remove('hidden');
      return;
    }
    const fresh = await sendMsg({ type: 'GET_STATE' });
    renderState(fresh);
  });

  els.logoutBtn.addEventListener('click', async function () {
    await sendMsg({ type: 'LOGOUT' });
    const fresh = await sendMsg({ type: 'GET_STATE' });
    renderState(fresh);
  });

  els.refreshLicenseBtn.addEventListener('click', async function () {
    els.refreshLicenseBtn.textContent = '...';
    await sendMsg({ type: 'VERIFY_LICENSE' });
    els.refreshLicenseBtn.textContent = '↻ Sync';
    const fresh = await sendMsg({ type: 'GET_STATE' });
    renderState(fresh);
  });

  els.hourSelect.addEventListener('change', function () {
    sendMsg({ type: 'UPDATE_SETTINGS', patch: { hourLimit: els.hourSelect.value } });
  });

  els.toggleYtBtn.addEventListener('click', function () {
    sendMsg({ type: 'UPDATE_SETTINGS', patch: { ytEnabled: !currentSettings.ytEnabled } });
  });

  els.toggleSurfBtn.addEventListener('click', function () {
    sendMsg({ type: 'UPDATE_SETTINGS', patch: { surfEnabled: !currentSettings.surfEnabled } });
  });

  els.startBtn.addEventListener('click', async function () {
    const res = await sendMsg({ type: 'START_AUTOMATION' });
    if (!res.ok) {
      alert(res.error || 'Could not start automation.');
    }
  });

  // Anti-Accidental Stop: Hold 2 seconds
  function beginStopHold() {
    if (holdInterval) return;
    holdStartAt = Date.now();
    holdInterval = setInterval(function () {
      const elapsed = Date.now() - holdStartAt;
      const pct = Math.min(100, Math.round((elapsed / 2000) * 100));
      els.stopHoldFill.style.width = pct + '%';
      if (elapsed >= 2000) {
        cancelStopHold();
        sendMsg({ type: 'STOP_AUTOMATION' });
      }
    }, 50);
  }

  function cancelStopHold() {
    if (holdInterval) {
      clearInterval(holdInterval);
      holdInterval = null;
    }
    els.stopHoldFill.style.width = '0%';
  }

  els.stopHoldBtn.addEventListener('mousedown', beginStopHold);
  els.stopHoldBtn.addEventListener('touchstart', beginStopHold);
  els.stopHoldBtn.addEventListener('mouseup', cancelStopHold);
  els.stopHoldBtn.addEventListener('mouseleave', cancelStopHold);
  els.stopHoldBtn.addEventListener('touchend', cancelStopHold);

  els.proxyModeSelect.addEventListener('change', function () {
    updateProxyPanels(els.proxyModeSelect.value);
  });

  els.applyProxyBtn.addEventListener('click', async function () {
    const selectedOpt = els.nordCountrySelect.options[els.nordCountrySelect.selectedIndex];
    await sendMsg({
      type: 'APPLY_PROXY',
      patch: {
        proxyMode: els.proxyModeSelect.value,
        nordCountryId: els.nordCountrySelect.value,
        nordCountryLabel: selectedOpt ? selectedOpt.textContent : '',
        nordUser: els.nordUserInput.value.trim(),
        nordPass: els.nordPassInput.value,
        manualType: els.manualTypeSelect.value,
        manualHost: els.manualHostInput.value.trim(),
        manualPort: els.manualPortInput.value.trim(),
        manualUser: els.manualUserInput.value.trim(),
        manualPass: els.manualPassInput.value,
      },
    });
  });

  els.volumeSlider.addEventListener('input', function () {
    const val = Number(els.volumeSlider.value);
    els.volumePct.textContent = val + '%';
    sendMsg({ type: 'UPDATE_SETTINGS', patch: { captchaVolume: val } });
  });

  els.testSoundBtn.addEventListener('click', async function () {
    const res = await sendMsg({ type: 'TEST_SOUND' });
    if (!res.ok) {
      playPopupBeepFallback(Number(els.volumeSlider.value));
    }
  });

  els.resumeCaptchaBtn.addEventListener('click', function () {
    sendMsg({ type: 'RESUME_AFTER_CAPTCHA' });
  });

  chrome.runtime.onMessage.addListener(function (msg) {
    if (msg && msg.type === 'STATE_UPDATE') {
      sendMsg({ type: 'GET_STATE' }).then(renderState);
    }
  });

  // Initial Load
  sendMsg({ type: 'GET_STATE' }).then(function (data) {
    renderState(data);
    loadNordCountries(data && data.settings ? data.settings.nordCountryId : '');
  });
})();
