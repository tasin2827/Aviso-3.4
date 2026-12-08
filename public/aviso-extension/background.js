// Pure Vanilla JS MV3 Background Service Worker for Aviso Pro Automation
importScripts('config.js');

const CFG = self.AVISO_EXT_CONFIG;

const STORAGE_KEYS = {
  AUTH: 'aviso_auth',
  SETTINGS: 'aviso_settings',
  RUNTIME: 'aviso_runtime',
  LOGS: 'aviso_logs',
  RUNNING_FLAG: 'aviso_running',
};

const HOUR_MS_MAP = {
  '1h': 1 * 3600 * 1000,
  '2h': 2 * 3600 * 1000,
  '4h': 4 * 3600 * 1000,
  '8h': 8 * 3600 * 1000,
  '12h': 12 * 3600 * 1000,
  '24h': 24 * 3600 * 1000,
  nonstop: null,
};

let authState = null;
let settingsState = {
  ytEnabled: true,
  surfEnabled: true,
  hourLimit: 'nonstop',
  proxyMode: 'direct', // 'direct' | 'nordvpn' | 'manual'
  nordCountryId: '',
  nordCountryLabel: '',
  nordUser: '',
  nordPass: '',
  manualType: 'http',
  manualHost: '',
  manualPort: '',
  manualUser: '',
  manualPass: '',
  captchaVolume: 85,
};

let runtimeState = {
  running: false,
  captchaPaused: false,
  captchaReason: '',
  captchaTabId: null,
  sessionStartedAt: null,
  sessionStopAt: null,
  planType: 'none',
  planExpiresAtMs: null,
  serverNowMs: null,
  isPlanActive: false,
  ytCount: 0,
  surfCount: 0,
  likeStreak: 0,
  balance: '0.00 ₽',
  ytMainTabId: null,
  ytViewerTabId: null,
  surfMainTabId: null,
  surfViewerTabId: null,
  activeTaskLabel: 'Idle',
  ytPlaybackState: 'IDLE', // 'IDLE' | 'WAITING' | 'PLAYING' | 'PAUSED' | 'AD' | 'CONFIRMING'
  ytWatchedSec: 0,
  ytTargetSec: 0,
  ytLastVideoTime: -1,
  surfStatusLabel: 'Idle',
  surfRemainingSec: 0,
  surfTargetSec: 0,
};

let activeProxyAuth = { username: '', password: '' };
let stateLoaded = false;
let ytLoopActive = false;
let surfLoopActive = false;

function sleep(ms) {
  return new Promise(function (resolve) {
    setTimeout(resolve, ms);
  });
}

function nowTimeStr() {
  const d = new Date();
  return (
    String(d.getHours()).padStart(2, '0') +
    ':' +
    String(d.getMinutes()).padStart(2, '0') +
    ':' +
    String(d.getSeconds()).padStart(2, '0')
  );
}

async function addLog(message, level) {
  const entry = {
    ts: nowTimeStr(),
    level: level || 'info',
    msg: String(message),
  };
  try {
    const res = await chrome.storage.local.get([STORAGE_KEYS.LOGS]);
    const list = Array.isArray(res[STORAGE_KEYS.LOGS]) ? res[STORAGE_KEYS.LOGS] : [];
    list.push(entry);
    const trimmed = list.slice(-80);
    await chrome.storage.local.set({ [STORAGE_KEYS.LOGS]: trimmed });
  } catch (_e) {}
  broadcastStatus();
}

async function persistRuntime() {
  try {
    await chrome.storage.local.set({
      [STORAGE_KEYS.RUNTIME]: runtimeState,
      [STORAGE_KEYS.RUNNING_FLAG]: Boolean(runtimeState.running),
    });
  } catch (_e) {}
}

function broadcastStatus() {
  try {
    chrome.runtime.sendMessage({
      type: 'STATE_UPDATE',
      runtime: runtimeState,
      settings: settingsState,
      auth: authState
        ? {
            uid: authState.uid,
            email: authState.email,
            extDeviceId: authState.extDeviceId,
          }
        : null,
    });
  } catch (_e) {}
}

async function ensureStateLoaded() {
  if (stateLoaded) return;
  const res = await chrome.storage.local.get([
    STORAGE_KEYS.AUTH,
    STORAGE_KEYS.SETTINGS,
    STORAGE_KEYS.RUNTIME,
  ]);
  if (res[STORAGE_KEYS.AUTH]) {
    authState = res[STORAGE_KEYS.AUTH];
  }
  if (res[STORAGE_KEYS.SETTINGS]) {
    settingsState = Object.assign({}, settingsState, res[STORAGE_KEYS.SETTINGS]);
  }
  if (res[STORAGE_KEYS.RUNTIME]) {
    runtimeState = Object.assign({}, runtimeState, res[STORAGE_KEYS.RUNTIME]);
  }
  stateLoaded = true;
}

function generateDeviceId() {
  const arr = new Uint8Array(12);
  crypto.getRandomValues(arr);
  return (
    'ext_' +
    Array.from(arr, function (b) {
      return b.toString(16).padStart(2, '0');
    }).join('')
  );
}

async function getOrCreateExtDeviceId() {
  await ensureStateLoaded();
  if (authState && authState.extDeviceId) return authState.extDeviceId;
  const res = await chrome.storage.local.get(['aviso_ext_device_id']);
  if (res.aviso_ext_device_id) return res.aviso_ext_device_id;
  const id = generateDeviceId();
  await chrome.storage.local.set({ aviso_ext_device_id: id });
  return id;
}

// ---------------- Firestore REST Helpers ----------------

function decodeFirestoreValue(val) {
  if (!val || typeof val !== 'object') return null;
  if ('stringValue' in val) return val.stringValue;
  if ('integerValue' in val) return Number(val.integerValue);
  if ('doubleValue' in val) return Number(val.doubleValue);
  if ('booleanValue' in val) return Boolean(val.booleanValue);
  if ('timestampValue' in val) {
    const ms = Date.parse(val.timestampValue);
    return Number.isFinite(ms) ? ms : null;
  }
  if ('nullValue' in val) return null;
  if ('arrayValue' in val) {
    return Array.isArray(val.arrayValue.values)
      ? val.arrayValue.values.map(decodeFirestoreValue)
      : [];
  }
  if ('mapValue' in val) {
    return decodeFirestoreFields(val.mapValue.fields || {});
  }
  return null;
}

function decodeFirestoreFields(fields) {
  const out = {};
  if (!fields) return out;
  Object.keys(fields).forEach(function (k) {
    out[k] = decodeFirestoreValue(fields[k]);
  });
  return out;
}

async function ensureFreshIdToken() {
  await ensureStateLoaded();
  if (!authState || !authState.refreshToken) return null;
  if (authState.idToken && authState.tokenExpiresAt && Date.now() < authState.tokenExpiresAt - 180000) {
    return authState.idToken;
  }
  if (!CFG.isConfigured()) return null;

  const body =
    'grant_type=refresh_token&refresh_token=' + encodeURIComponent(authState.refreshToken);
  const resp = await fetch(CFG.AUTH_TOKEN_REFRESH_URL, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: body,
  });
  const data = await resp.json();
  if (!resp.ok || !data.id_token) {
    throw new Error((data.error && data.error.message) || 'Session expired. Please log in again.');
  }
  authState.idToken = data.id_token;
  authState.refreshToken = data.refresh_token || authState.refreshToken;
  authState.tokenExpiresAt = Date.now() + Number(data.expires_in || 3600) * 1000;
  await chrome.storage.local.set({ [STORAGE_KEYS.AUTH]: authState });
  return authState.idToken;
}

async function fetchTrueServerTimeMs(idToken, uid) {
  // Atomic server timestamp write via Firestore REST :commit transform
  const docPath =
    'projects/' +
    CFG.FIREBASE_PROJECT_ID +
    '/databases/(default)/documents/users/' +
    uid +
    '/meta/time';

  const commitResp = await fetch(CFG.FIRESTORE_COMMIT_URL, {
    method: 'POST',
    headers: {
      Authorization: 'Bearer ' + idToken,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({
      writes: [
        {
          transform: {
            document: docPath,
            fieldTransforms: [
              {
                fieldPath: 'serverPing',
                setToServerValue: 'REQUEST_TIME',
              },
            ],
          },
        },
      ],
    }),
  });

  const dateHdr = commitResp.headers.get('Date');
  const headerMs = dateHdr ? Date.parse(dateHdr) : NaN;
  if (commitResp.ok) {
    const commitJson = await commitResp.json();
    const resTs =
      commitJson &&
      commitJson.writeResults &&
      commitJson.writeResults[0] &&
      commitJson.writeResults[0].transformResults &&
      commitJson.writeResults[0].transformResults[0] &&
      commitJson.writeResults[0].transformResults[0].timestampValue;
    if (resTs) {
      const parsed = Date.parse(resTs);
      if (Number.isFinite(parsed) && parsed > 0) return parsed;
    }
  }
  if (Number.isFinite(headerMs) && headerMs > 0) return headerMs;
  throw new Error('Could not obtain server time from Firestore.');
}

async function verifyLicenseWithServer(silent) {
  await ensureStateLoaded();
  if (!authState || !authState.uid) {
    runtimeState.isPlanActive = false;
    runtimeState.planType = 'none';
    runtimeState.planExpiresAtMs = null;
    await persistRuntime();
    broadcastStatus();
    return false;
  }
  if (!CFG.isConfigured()) {
    await addLog('Configure Firebase Web API Key & Project ID in config.js', 'error');
    return false;
  }

  try {
    const idToken = await ensureFreshIdToken();
    if (!idToken) throw new Error('Not signed in.');

    const serverNow = await fetchTrueServerTimeMs(idToken, authState.uid);
    runtimeState.serverNowMs = serverNow;

    const userResp = await fetch(CFG.FIRESTORE_BASE_URL + '/users/' + authState.uid, {
      headers: { Authorization: 'Bearer ' + idToken },
    });
    if (!userResp.ok) {
      throw new Error('Could not read user license (' + userResp.status + ')');
    }
    const userJson = await userResp.json();
    const userData = decodeFirestoreFields(userJson.fields || {});

    const deviceId = await getOrCreateExtDeviceId();
    if (userData.boundDeviceId && userData.boundDeviceId !== deviceId) {
      await stopAutomation('Device lock mismatch: bound to ' + userData.boundDeviceId);
      authState = null;
      await chrome.storage.local.remove(STORAGE_KEYS.AUTH);
      runtimeState.isPlanActive = false;
      await persistRuntime();
      broadcastStatus();
      return false;
    }

    let planType = String(userData.planType || 'none');
    let expiresAtMs = typeof userData.expiresAt === 'number' ? userData.expiresAt : null;

    // Also inspect payment_requests for approved admin requests
    if (!expiresAtMs || expiresAtMs <= serverNow || planType === 'none') {
      const reqQueryResp = await fetch(CFG.FIRESTORE_QUERY_URL, {
        method: 'POST',
        headers: {
          Authorization: 'Bearer ' + idToken,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({
          structuredQuery: {
            from: [{ collectionId: 'payment_requests' }],
            where: {
              fieldFilter: {
                field: { fieldPath: 'uid' },
                op: 'EQUAL',
                value: { stringValue: authState.uid },
              },
            },
          },
        }),
      });
      if (reqQueryResp.ok) {
        const rows = await reqQueryResp.json();
        if (Array.isArray(rows)) {
          rows.forEach(function (item) {
            if (!item || !item.document || !item.document.fields) return;
            const d = decodeFirestoreFields(item.document.fields);
            const st = String(d.status || '').toLowerCase();
            if (['approved', 'accepted', 'active', 'verified', 'completed', 'success'].includes(st)) {
              const candExp = typeof d.expiresAt === 'number' ? d.expiresAt : null;
              if (candExp && candExp > serverNow && (!expiresAtMs || candExp > expiresAtMs)) {
                expiresAtMs = candExp;
                planType = String(d.packageType || 'active');
              }
            }
          });
        }
      }
    }

    const active = Boolean(planType !== 'none' && expiresAtMs && expiresAtMs > serverNow);
    runtimeState.planType = planType;
    runtimeState.planExpiresAtMs = expiresAtMs;
    runtimeState.isPlanActive = active;

    if (!active && runtimeState.running) {
      await stopAutomation('Subscription / 4H Trial expired (server time verified).');
    }

    await persistRuntime();
    broadcastStatus();
    if (!silent) {
      await addLog(
        active
          ? 'License verified: ' + planType + ' (expires ' + new Date(expiresAtMs).toLocaleString() + ')'
          : 'No active plan or trial. Activate on Aviso Pro Web Portal.',
        active ? 'ok' : 'warn'
      );
    }
    return active;
  } catch (err) {
    if (!silent) {
      await addLog('License check error: ' + (err && err.message ? err.message : String(err)), 'error');
    }
    return runtimeState.isPlanActive;
  }
}

async function loginWithEmail(email, password) {
  if (!CFG.isConfigured()) {
    throw new Error('Configure Firebase Web API Key & Project ID inside config.js first.');
  }
  const resp = await fetch(CFG.AUTH_SIGN_IN_URL, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      email: String(email || '').trim(),
      password: String(password || ''),
      returnSecureToken: true,
    }),
  });
  const data = await resp.json();
  if (!resp.ok || !data.idToken) {
    throw new Error((data.error && data.error.message) || 'Invalid email or password.');
  }

  const extDeviceId = await getOrCreateExtDeviceId();
  const idToken = data.idToken;
  const uid = data.localId;

  // Enforce Single-Device Lock on users/{uid}
  const userUrl = CFG.FIRESTORE_BASE_URL + '/users/' + uid;
  const userResp = await fetch(userUrl, {
    headers: { Authorization: 'Bearer ' + idToken },
  });

  if (userResp.status === 404) {
    // Create profile doc cleanly if absent
    await fetch(userUrl, {
      method: 'PATCH',
      headers: {
        Authorization: 'Bearer ' + idToken,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        fields: {
          email: { stringValue: data.email },
          activeDeviceId: { stringValue: extDeviceId },
          boundDeviceId: { stringValue: extDeviceId },
          activeSessionToken: { stringValue: generateDeviceId() },
          planType: { stringValue: 'none' },
          hasUsedTrial: { booleanValue: false },
          createdAt: { timestampValue: new Date().toISOString() },
        },
      }),
    });
  } else if (userResp.ok) {
    const docJson = await userResp.json();
    const uData = decodeFirestoreFields(docJson.fields || {});
    if (uData.boundDeviceId && uData.boundDeviceId !== extDeviceId) {
      throw new Error('Account locked to another device (' + uData.boundDeviceId + ').');
    }
    const patchUrl =
      userUrl +
      '?updateMask.fieldPaths=activeDeviceId&updateMask.fieldPaths=activeSessionToken' +
      (!uData.boundDeviceId ? '&updateMask.fieldPaths=boundDeviceId' : '');
    const patchFields = {
      activeDeviceId: { stringValue: uData.boundDeviceId || extDeviceId },
      activeSessionToken: { stringValue: generateDeviceId() },
    };
    if (!uData.boundDeviceId) {
      patchFields.boundDeviceId = { stringValue: extDeviceId };
    }
    await fetch(patchUrl, {
      method: 'PATCH',
      headers: {
        Authorization: 'Bearer ' + idToken,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ fields: patchFields }),
    });
  }

  authState = {
    uid: uid,
    email: data.email,
    idToken: idToken,
    refreshToken: data.refreshToken,
    tokenExpiresAt: Date.now() + Number(data.expiresIn || 3600) * 1000,
    extDeviceId: extDeviceId,
  };
  await chrome.storage.local.set({ [STORAGE_KEYS.AUTH]: authState });
  await verifyLicenseWithServer(false);
  return authState;
}

// ---------------- Offscreen Captcha Audio ----------------

async function ensureOffscreenDocument() {
  if (!chrome.offscreen) return false;
  try {
    const existing = await chrome.offscreen.hasDocument();
    if (!existing) {
      await chrome.offscreen.createDocument({
        url: 'offscreen.html',
        reasons: ['AUDIO_PLAYBACK'],
        justification: 'Loop audible captcha alert siren when automation pauses on a captcha.',
      });
    }
    return true;
  } catch (_e) {
    return false;
  }
}

async function triggerCaptchaAlarm(play) {
  const ok = await ensureOffscreenDocument();
  if (!ok) return;
  try {
    await chrome.runtime.sendMessage({
      type: play ? 'OFFSCREEN_PLAY_ALARM' : 'OFFSCREEN_STOP_ALARM',
      volume: settingsState.captchaVolume,
    });
  } catch (_e) {}
}

async function testCaptchaSound() {
  const ok = await ensureOffscreenDocument();
  if (ok) {
    try {
      await chrome.runtime.sendMessage({
        type: 'OFFSCREEN_TEST_SOUND',
        volume: settingsState.captchaVolume,
      });
      return true;
    } catch (_e) {}
  }
  return false;
}

// ---------------- Proxy / NordVPN Integration ----------------

try {
  if (chrome.webRequest && chrome.webRequest.onAuthRequired) {
    chrome.webRequest.onAuthRequired.addListener(
      function (_details, callbackFn) {
        if (activeProxyAuth.username && activeProxyAuth.password) {
          callbackFn({
            authCredentials: {
              username: activeProxyAuth.username,
              password: activeProxyAuth.password,
            },
          });
          return;
        }
        callbackFn({});
      },
      { urls: ['<all_urls>'] },
      ['asyncBlocking']
    );
  }
} catch (_e) {}

async function applyProxyConfiguration(nextSettings) {
  settingsState = Object.assign({}, settingsState, nextSettings);
  await chrome.storage.local.set({ [STORAGE_KEYS.SETTINGS]: settingsState });

  if (!chrome.proxy || !chrome.proxy.settings) {
    await addLog('Proxy API unavailable on this mobile browser build; using direct IP.', 'warn');
    broadcastStatus();
    return { ok: false, fallback: true };
  }

  try {
    if (settingsState.proxyMode === 'direct') {
      activeProxyAuth = { username: '', password: '' };
      await chrome.proxy.settings.set({ value: { mode: 'direct' }, scope: 'regular' });
      await addLog('Proxy disabled (Direct connection active).', 'info');
      broadcastStatus();
      return { ok: true };
    }

    if (settingsState.proxyMode === 'nordvpn') {
      if (!settingsState.nordCountryId) {
        throw new Error('Select a NordVPN country first.');
      }
      const url =
        CFG.NORDVPN_RECOMMEND_URL +
        '&filters[country_id]=' +
        encodeURIComponent(settingsState.nordCountryId);
      const resp = await fetch(url);
      const servers = await resp.json();
      const first = Array.isArray(servers) && servers[0];
      if (!first || !first.hostname) {
        throw new Error('No NordVPN proxy_ssl server available for that country.');
      }
      activeProxyAuth = {
        username: settingsState.nordUser || '',
        password: settingsState.nordPass || '',
      };
      await chrome.proxy.settings.set({
        value: {
          mode: 'fixed_servers',
          rules: {
            singleProxy: {
              scheme: 'https',
              host: first.hostname,
              port: 89,
            },
            bypassList: ['localhost', '127.0.0.1'],
          },
        },
        scope: 'regular',
      });
      await addLog('NordVPN Connected: ' + first.hostname + ':89 (' + (settingsState.nordCountryLabel || 'SSL') + ')', 'ok');
      broadcastStatus();
      return { ok: true, hostname: first.hostname };
    }

    if (settingsState.proxyMode === 'manual') {
      const host = String(settingsState.manualHost || '').trim();
      const port = parseInt(settingsState.manualPort, 10);
      if (!host || !port || port < 1 || port > 65535) {
        throw new Error('Enter valid manual proxy host and port.');
      }
      activeProxyAuth = {
        username: settingsState.manualUser || '',
        password: settingsState.manualPass || '',
      };
      await chrome.proxy.settings.set({
        value: {
          mode: 'fixed_servers',
          rules: {
            singleProxy: {
              scheme: settingsState.manualType === 'socks5' ? 'socks5' : 'http',
              host: host,
              port: port,
            },
            bypassList: ['localhost', '127.0.0.1'],
          },
        },
        scope: 'regular',
      });
      await addLog('Manual Proxy Enabled: ' + settingsState.manualType + '://' + host + ':' + port, 'ok');
      broadcastStatus();
      return { ok: true };
    }
  } catch (err) {
    await addLog('Proxy apply error: ' + (err && err.message ? err.message : String(err)), 'error');
    broadcastStatus();
    return { ok: false, error: err && err.message };
  }
  return { ok: true };
}

// ---------------- Tab & Visibility Shield Helpers ----------------

async function injectVisibilityShield(tabId) {
  if (!tabId || !chrome.scripting) return;
  try {
    await chrome.scripting.executeScript({
      target: { tabId: tabId, allFrames: false },
      world: 'MAIN',
      func: function () {
        if (window.__avisoVisibilityShieldApplied) return;
        window.__avisoVisibilityShieldApplied = true;
        try {
          Object.defineProperty(document, 'hidden', { configurable: true, get: function () { return false; } });
          Object.defineProperty(document, 'visibilityState', { configurable: true, get: function () { return 'visible'; } });
          Object.defineProperty(document, 'webkitHidden', { configurable: true, get: function () { return false; } });
          document.hasFocus = function () { return true; };
        } catch (_e) {}
        ['visibilitychange', 'webkitvisibilitychange', 'pagehide'].forEach(function (evtName) {
          document.addEventListener(
            evtName,
            function (ev) {
              ev.stopImmediatePropagation();
            },
            true
          );
        });
      },
    });
  } catch (_e) {}
}

async function getOrOpenMainTab(existingTabId, targetUrl) {
  if (existingTabId) {
    try {
      const tab = await chrome.tabs.get(existingTabId);
      if (tab && tab.id) {
        if (!tab.url || tab.url.indexOf('aviso.bz') === -1) {
          await chrome.tabs.update(tab.id, { url: targetUrl });
          await waitForTabComplete(tab.id, 12000);
        }
        await injectVisibilityShield(tab.id);
        return tab.id;
      }
    } catch (_e) {}
  }

  const allTabs = await chrome.tabs.query({});
  const pathPart = targetUrl.indexOf('tasks-surf') !== -1 ? 'tasks-surf' : 'tasks-youtube';
  const match = allTabs.find(function (t) {
    return t.url && t.url.indexOf('aviso.bz/' + pathPart) !== -1;
  });
  if (match && match.id) {
    await injectVisibilityShield(match.id);
    return match.id;
  }

  const created = await chrome.tabs.create({ url: targetUrl, active: false });
  await waitForTabComplete(created.id, 12000);
  await injectVisibilityShield(created.id);
  return created.id;
}

function waitForTabComplete(tabId, timeoutMs) {
  return new Promise(function (resolve) {
    let done = false;
    const timer = setTimeout(finish, timeoutMs || 10000);

    function finish() {
      if (done) return;
      done = true;
      clearTimeout(timer);
      chrome.tabs.onUpdated.removeListener(onUpdated);
      resolve();
    }

    function onUpdated(updatedId, changeInfo) {
      if (updatedId === tabId && changeInfo.status === 'complete') {
        finish();
      }
    }

    chrome.tabs.onUpdated.addListener(onUpdated);
    chrome.tabs.get(tabId).then(function (tab) {
      if (tab && tab.status === 'complete') finish();
    }).catch(finish);
  });
}

function sendTabMessageSafe(tabId, payload) {
  return new Promise(function (resolve) {
    try {
      chrome.tabs.sendMessage(tabId, payload, function (resp) {
        if (chrome.runtime.lastError) {
          resolve(null);
          return;
        }
        resolve(resp || null);
      });
    } catch (_e) {
      resolve(null);
    }
  });
}

async function safeRemoveTab(tabId) {
  if (!tabId) return;
  try {
    await chrome.tabs.remove(tabId);
  } catch (_e) {}
}

function waitForOpenedTab(openerTabId, urlHintRegex, timeoutMs) {
  return new Promise(function (resolve) {
    let finished = false;
    const beforeIds = new Set();

    chrome.tabs.query({}).then(function (tabs) {
      tabs.forEach(function (t) {
        beforeIds.add(t.id);
      });
    }).catch(function () {});

    function finish(tabId) {
      if (finished) return;
      finished = true;
      clearTimeout(timeoutTimer);
      clearInterval(pollTimer);
      chrome.tabs.onCreated.removeListener(onCreated);
      chrome.tabs.onUpdated.removeListener(onUpdated);
      resolve(tabId || null);
    }

    const timeoutTimer = setTimeout(function () {
      finish(null);
    }, timeoutMs || 5000);

    function onCreated(tab) {
      if (tab && (tab.openerTabId === openerTabId || !beforeIds.has(tab.id))) {
        const u = tab.pendingUrl || tab.url || '';
        if (!u || urlHintRegex.test(u) || u === 'about:blank') {
          finish(tab.id);
        }
      }
    }

    function onUpdated(tabId, _info, tab) {
      if (!beforeIds.has(tabId) && tab && urlHintRegex.test(tab.url || '')) {
        finish(tabId);
      }
    }

    chrome.tabs.onCreated.addListener(onCreated);
    chrome.tabs.onUpdated.addListener(onUpdated);

    const pollTimer = setInterval(async function () {
      try {
        const tabs = await chrome.tabs.query({});
        for (let i = 0; i < tabs.length; i += 1) {
          const t = tabs[i];
          if (!beforeIds.has(t.id) && t.id !== openerTabId) {
            const u = t.pendingUrl || t.url || '';
            if (urlHintRegex.test(u)) {
              finish(t.id);
              return;
            }
          }
        }
      } catch (_e) {}
    }, 250);
  });
}

// ---------------- YouTube Automation Loop (Playback-Gated) ----------------

async function runYouTubeLoop() {
  if (ytLoopActive) return;
  ytLoopActive = true;
  await addLog('YouTube Watch/Like engine started.', 'ok');

  try {
    while (runtimeState.running && settingsState.ytEnabled) {
      if (runtimeState.captchaPaused) {
        runtimeState.ytPlaybackState = 'IDLE';
        await sleep(800);
        continue;
      }

      if (runtimeState.sessionStopAt && Date.now() >= runtimeState.sessionStopAt) {
        await stopAutomation('Hour Timer Lock completed.');
        break;
      }

      // Close any leftover viewer tab cleanly before starting next task (Single-Video Isolation)
      if (runtimeState.ytViewerTabId) {
        await safeRemoveTab(runtimeState.ytViewerTabId);
        runtimeState.ytViewerTabId = null;
      }

      const mainTabId = await getOrOpenMainTab(runtimeState.ytMainTabId, CFG.AVISO_YOUTUBE_URL);
      runtimeState.ytMainTabId = mainTabId;
      await chrome.tabs.update(mainTabId, { active: true }).catch(function () {});
      await waitForTabComplete(mainTabId, 6000);
      await injectVisibilityShield(mainTabId);
      await sleep(300);

      // Periodic Watch Video priority re-check every 5 Likes
      const allowLikeNow = runtimeState.likeStreak < 5;
      const scanResp = await sendTabMessageSafe(mainTabId, {
        type: 'SCAN_OR_START_YT',
        allowLike: allowLikeNow,
      });

      if (!scanResp) {
        await chrome.tabs.reload(mainTabId).catch(function () {});
        await waitForTabComplete(mainTabId, 8000);
        await sleep(800);
        continue;
      }

      if (scanResp.balance) {
        runtimeState.balance = scanResp.balance;
      }

      if (scanResp.redirected) {
        await waitForTabComplete(mainTabId, 6000);
        await sleep(500);
        continue;
      }

      if (scanResp.action === 'CONFIRMED_ORPHAN') {
        await addLog('Confirmed pending orphan YouTube task.', 'ok');
        runtimeState.ytCount += 1;
        await sleep(1800);
        await persistRuntime();
        broadcastStatus();
        continue;
      }

      if (scanResp.action === 'NONE_AVAILABLE') {
        if (runtimeState.likeStreak >= 5 && scanResp.likeCount > 0 && scanResp.watchCount === 0) {
          runtimeState.likeStreak = 0;
          continue;
        }
        await addLog('No YouTube Watch/Like tasks available. Waiting 45s before reload...', 'warn');
        runtimeState.ytPlaybackState = 'IDLE';
        runtimeState.activeTaskLabel = 'YT Cooldown (45s)';
        await persistRuntime();
        broadcastStatus();
        for (let s = 0; s < 45 && runtimeState.running && settingsState.ytEnabled; s += 1) {
          if (runtimeState.captchaPaused) break;
          await sleep(1000);
        }
        if (runtimeState.running && settingsState.ytEnabled && !runtimeState.captchaPaused) {
          await chrome.tabs.update(mainTabId, { url: CFG.AVISO_YOUTUBE_URL }).catch(function () {});
          await waitForTabComplete(mainTabId, 8000);
        }
        continue;
      }

      if (scanResp.action === 'STARTED_WATCH') {
        runtimeState.likeStreak = 0;
        const targetSec = (Number(scanResp.tariffSeconds) || 15) + 3;
        runtimeState.ytTargetSec = targetSec;
        runtimeState.ytWatchedSec = 0;
        runtimeState.ytLastVideoTime = -1;
        runtimeState.ytPlaybackState = 'WAITING';
        runtimeState.activeTaskLabel = 'Watch: ' + (scanResp.title || 'Video') + ' (' + targetSec + 's)';
        await addLog('Started Watch Video (' + scanResp.tariffSeconds + 's + 3s buffer)', 'info');
        await persistRuntime();
        broadcastStatus();

        const viewerTabId = await waitForOpenedTab(mainTabId, /youtube\.com|youtu\.be|aviso\.bz/i, 5000);
        if (!viewerTabId) {
          await addLog('Video tab did not open; checking Aviso state...', 'warn');
          await sleep(1200);
          continue;
        }

        runtimeState.ytViewerTabId = viewerTabId;
        await chrome.tabs.update(viewerTabId, { active: true }).catch(function () {});
        await waitForTabComplete(viewerTabId, 8000);
        await injectVisibilityShield(mainTabId);
        await injectVisibilityShield(viewerTabId);

        // Wait until real playback timer reaches targetSec
        const hardWatchDeadline = Date.now() + Math.max(targetSec * 4000, 90000);
        while (
          runtimeState.running &&
          settingsState.ytEnabled &&
          runtimeState.ytWatchedSec < targetSec &&
          Date.now() < hardWatchDeadline
        ) {
          if (runtimeState.captchaPaused) {
            await sleep(500);
            continue;
          }
          await sleep(300);
        }

        if (!runtimeState.running || !settingsState.ytEnabled) {
          await safeRemoveTab(viewerTabId);
          runtimeState.ytViewerTabId = null;
          break;
        }

        // Switch back to Aviso tab & poll every 200ms until Confirm viewing appears
        runtimeState.ytPlaybackState = 'CONFIRMING';
        await chrome.tabs.update(mainTabId, { active: true }).catch(function () {});
        await persistRuntime();
        broadcastStatus();

        let confirmed = false;
        const confirmStart = Date.now();
        while (
          runtimeState.running &&
          settingsState.ytEnabled &&
          Date.now() - confirmStart < 15000
        ) {
          const cRes = await sendTabMessageSafe(mainTabId, { type: 'TRY_CLICK_CONFIRM_ONCE' });
          if (cRes && cRes.clicked) {
            confirmed = true;
            if (cRes.balance) runtimeState.balance = cRes.balance;
            break;
          }
          await sleep(200);
        }

        await sleep(1800);
        await safeRemoveTab(viewerTabId);
        runtimeState.ytViewerTabId = null;
        runtimeState.ytPlaybackState = 'IDLE';
        if (confirmed) {
          runtimeState.ytCount += 1;
          await addLog('Watch Video confirmed! Total YT: ' + runtimeState.ytCount, 'ok');
        } else {
          await addLog('Confirm button timeout; moving to next task cleanly.', 'warn');
        }
        await persistRuntime();
        broadcastStatus();
        continue;
      }

      if (scanResp.action === 'STARTED_LIKE') {
        runtimeState.likeStreak += 1;
        runtimeState.ytPlaybackState = 'PLAYING';
        runtimeState.ytTargetSec = 4;
        runtimeState.ytWatchedSec = 1;
        runtimeState.activeTaskLabel = 'Like: ' + (scanResp.title || 'YouTube');
        await addLog('WatchVideo=0 -> Running Like task #' + runtimeState.likeStreak, 'info');
        await persistRuntime();
        broadcastStatus();

        const likeTabId = await waitForOpenedTab(mainTabId, /youtube\.com|youtu\.be/i, 5000);
        if (likeTabId) {
          runtimeState.ytViewerTabId = likeTabId;
          await chrome.tabs.update(likeTabId, { active: true }).catch(function () {});
          await waitForTabComplete(likeTabId, 8000);
          await sleep(2600);
          await sendTabMessageSafe(likeTabId, { type: 'YT_CLICK_LIKE' });
          await sleep(1400);
          await chrome.tabs.update(mainTabId, { active: true }).catch(function () {});
          await sleep(900);
          const confirmRes = await sendTabMessageSafe(mainTabId, { type: 'TRY_CLICK_CONFIRM_ONCE' });
          if (confirmRes && confirmRes.clicked) {
            runtimeState.ytCount += 1;
            if (confirmRes.balance) runtimeState.balance = confirmRes.balance;
          }
          await sleep(1500);
          await safeRemoveTab(likeTabId);
          runtimeState.ytViewerTabId = null;
        }
        runtimeState.ytPlaybackState = 'IDLE';
        await persistRuntime();
        broadcastStatus();
      }
    }
  } finally {
    ytLoopActive = false;
  }
}

// ---------------- Surfing Automation Loop (Parallel) ----------------

async function runSurfingLoop() {
  if (surfLoopActive) return;
  surfLoopActive = true;
  await addLog('Surfing engine started.', 'ok');

  try {
    while (runtimeState.running && settingsState.surfEnabled) {
      if (runtimeState.captchaPaused) {
        runtimeState.surfStatusLabel = 'Paused (Captcha)';
        await sleep(800);
        continue;
      }

      if (runtimeState.surfViewerTabId) {
        await safeRemoveTab(runtimeState.surfViewerTabId);
        runtimeState.surfViewerTabId = null;
      }

      const surfTabId = await getOrOpenMainTab(runtimeState.surfMainTabId, CFG.AVISO_SURF_URL);
      runtimeState.surfMainTabId = surfTabId;
      await waitForTabComplete(surfTabId, 6000);
      await injectVisibilityShield(surfTabId);
      await sleep(300);

      const scanResp = await sendTabMessageSafe(surfTabId, { type: 'SCAN_OR_START_SURF' });
      if (!scanResp) {
        await chrome.tabs.reload(surfTabId).catch(function () {});
        await waitForTabComplete(surfTabId, 8000);
        await sleep(800);
        continue;
      }

      if (scanResp.balance) runtimeState.balance = scanResp.balance;

      if (scanResp.action === 'CONFIRMED_ORPHAN') {
        runtimeState.surfCount += 1;
        await addLog('Confirmed pending Surfing task.', 'ok');
        await sleep(2000);
        await persistRuntime();
        broadcastStatus();
        continue;
      }

      if (scanResp.action === 'NONE_AVAILABLE') {
        runtimeState.surfStatusLabel = 'Cooldown 45s';
        await addLog('No Surfing tasks available. Sleeping 45s...', 'warn');
        await persistRuntime();
        broadcastStatus();
        for (let i = 0; i < 45 && runtimeState.running && settingsState.surfEnabled; i += 1) {
          if (runtimeState.captchaPaused) break;
          await sleep(1000);
        }
        if (runtimeState.running && settingsState.surfEnabled && !runtimeState.captchaPaused) {
          await chrome.tabs.update(surfTabId, { url: CFG.AVISO_SURF_URL }).catch(function () {});
          await waitForTabComplete(surfTabId, 8000);
        }
        continue;
      }

      if (scanResp.action === 'STARTED_SURF') {
        const waitTotalSec = (Number(scanResp.tariffSeconds) || 15) + 4;
        runtimeState.surfTargetSec = waitTotalSec;
        runtimeState.surfRemainingSec = waitTotalSec;
        runtimeState.surfStatusLabel = 'Surfing: ' + (scanResp.title || 'Site');
        await addLog('Started Surfing (' + scanResp.tariffSeconds + 's + 4s)', 'info');
        await persistRuntime();
        broadcastStatus();

        const viewTabId = await waitForOpenedTab(surfTabId, /^https?:\/\//i, 5000);
        runtimeState.surfViewerTabId = viewTabId;
        if (viewTabId) {
          await injectVisibilityShield(viewTabId);
        }

        for (let rem = waitTotalSec; rem > 0; rem -= 1) {
          if (!runtimeState.running || !settingsState.surfEnabled) break;
          while (runtimeState.captchaPaused && runtimeState.running) {
            await sleep(500);
          }
          runtimeState.surfRemainingSec = rem;
          broadcastStatus();
          await sleep(1000);
        }
        runtimeState.surfRemainingSec = 0;

        if (!runtimeState.running || !settingsState.surfEnabled) {
          await safeRemoveTab(viewTabId);
          runtimeState.surfViewerTabId = null;
          break;
        }

        await chrome.tabs.update(surfTabId, { active: true }).catch(function () {});
        await sleep(300);

        let confirmed = false;
        const cDeadline = Date.now() + 12000;
        while (runtimeState.running && settingsState.surfEnabled && Date.now() < cDeadline) {
          const cRes = await sendTabMessageSafe(surfTabId, { type: 'TRY_CLICK_CONFIRM_ONCE' });
          if (cRes && cRes.clicked) {
            confirmed = true;
            if (cRes.balance) runtimeState.balance = cRes.balance;
            break;
          }
          await sleep(250);
        }

        await sleep(2500);
        await safeRemoveTab(viewTabId);
        runtimeState.surfViewerTabId = null;
        if (confirmed) {
          runtimeState.surfCount += 1;
          await addLog('Surfing confirmed! Total Surf: ' + runtimeState.surfCount, 'ok');
        }
        runtimeState.surfStatusLabel = 'Idle';
        await persistRuntime();
        broadcastStatus();
      }
    }
  } finally {
    surfLoopActive = false;
  }
}

// ---------------- Start / Stop Orchestration ----------------

async function startAutomation() {
  await ensureStateLoaded();
  const licensed = await verifyLicenseWithServer(false);
  if (!licensed) {
    throw new Error('Active plan or 4H trial required. Activate inside Aviso Pro Portal.');
  }
  if (!settingsState.ytEnabled && !settingsState.surfEnabled) {
    throw new Error('Enable YouTube or Surfing toggle before starting.');
  }

  const limitMs = HOUR_MS_MAP[settingsState.hourLimit] || null;
  runtimeState.running = true;
  runtimeState.captchaPaused = false;
  runtimeState.sessionStartedAt = Date.now();
  runtimeState.sessionStopAt = limitMs ? Date.now() + limitMs : null;
  await persistRuntime();
  broadcastStatus();

  if (settingsState.ytEnabled) {
    runYouTubeLoop();
  }
  if (settingsState.surfEnabled) {
    runSurfingLoop();
  }
}

async function stopAutomation(reason) {
  runtimeState.running = false;
  runtimeState.captchaPaused = false;
  runtimeState.ytPlaybackState = 'IDLE';
  runtimeState.activeTaskLabel = 'Stopped';
  runtimeState.surfStatusLabel = 'Stopped';
  runtimeState.sessionStopAt = null;
  await triggerCaptchaAlarm(false);
  await safeRemoveTab(runtimeState.ytViewerTabId);
  await safeRemoveTab(runtimeState.surfViewerTabId);
  runtimeState.ytViewerTabId = null;
  runtimeState.surfViewerTabId = null;
  await persistRuntime();
  await addLog('Automation stopped' + (reason ? ': ' + reason : '.'), 'warn');
  broadcastStatus();
}

// ---------------- Alarms, Ports & Messages ----------------

chrome.runtime.onInstalled.addListener(function () {
  chrome.alarms.create('heartbeat', { periodInMinutes: 0.5 });
  chrome.alarms.create('licenseCheck', { periodInMinutes: 1 });
});

chrome.runtime.onStartup.addListener(function () {
  chrome.alarms.create('heartbeat', { periodInMinutes: 0.5 });
  chrome.alarms.create('licenseCheck', { periodInMinutes: 1 });
});

chrome.alarms.onAlarm.addListener(async function (alarm) {
  await ensureStateLoaded();
  if (alarm.name === 'heartbeat') {
    if (runtimeState.running) {
      if (runtimeState.sessionStopAt && Date.now() >= runtimeState.sessionStopAt) {
        await stopAutomation('Hour Timer Lock completed.');
        return;
      }
      if (settingsState.ytEnabled && !ytLoopActive) runYouTubeLoop();
      if (settingsState.surfEnabled && !surfLoopActive) runSurfingLoop();
    }
  } else if (alarm.name === 'licenseCheck') {
    await verifyLicenseWithServer(true);
  }
});

chrome.runtime.onConnect.addListener(function (port) {
  if (port.name === 'keepAlive') {
    port.onMessage.addListener(function (msg) {
      if (msg && msg.type === 'ping') {
        try {
          port.postMessage({ type: 'pong', ts: Date.now() });
        } catch (_e) {}
      }
    });
  }
});

chrome.runtime.onMessage.addListener(function (msg, sender, sendResponse) {
  if (!msg || typeof msg !== 'object') return false;

  if (msg.type === 'YT_PLAYBACK_TICK') {
    if (
      !runtimeState.running ||
      !runtimeState.ytViewerTabId ||
      !sender.tab ||
      sender.tab.id !== runtimeState.ytViewerTabId
    ) {
      return false;
    }

    if (msg.isAd) {
      runtimeState.ytPlaybackState = 'AD';
      runtimeState.ytLastVideoTime = -1;
      broadcastStatus();
      return false;
    }

    if (msg.isPaused || !msg.isPlaying) {
      runtimeState.ytPlaybackState = 'PAUSED';
      runtimeState.ytLastVideoTime = Number(msg.currentTime) || 0;
      broadcastStatus();
      return false;
    }

    // Real Playback Advancement ONLY when PLAYING & !AD & !PAUSED
    runtimeState.ytPlaybackState = 'PLAYING';
    const curTime = Number(msg.currentTime) || 0;
    if (runtimeState.ytLastVideoTime >= 0 && curTime > runtimeState.ytLastVideoTime) {
      const delta = Math.min(curTime - runtimeState.ytLastVideoTime, 1.5);
      runtimeState.ytWatchedSec = Math.min(
        runtimeState.ytTargetSec,
        Number((runtimeState.ytWatchedSec + delta).toFixed(2))
      );
    }
    runtimeState.ytLastVideoTime = curTime;
    broadcastStatus();
    return false;
  }

  if (msg.type === 'CAPTCHA_DETECTED') {
    if (!runtimeState.running) return false;
    if (!runtimeState.captchaPaused) {
      runtimeState.captchaPaused = true;
      runtimeState.captchaReason = msg.reason || 'Captcha challenge';
      runtimeState.captchaTabId = sender.tab ? sender.tab.id : null;
      addLog('CAPTCHA DETECTED (' + runtimeState.captchaReason + ') — Automation paused!', 'error');
      if (sender.tab && sender.tab.id) {
        chrome.tabs.update(sender.tab.id, { active: true }).catch(function () {});
      }
      if (chrome.notifications) {
        chrome.notifications.create('aviso_captcha', {
          type: 'basic',
          title: 'Aviso Pro — Captcha Detected!',
          message: 'Solve the captcha in the focused tab to resume automation.',
          priority: 2,
        }).catch(function () {});
      }
      triggerCaptchaAlarm(true);
      persistRuntime();
      broadcastStatus();
    }
    return false;
  }

  if (msg.type === 'CAPTCHA_CLEARED') {
    if (runtimeState.captchaPaused) {
      runtimeState.captchaPaused = false;
      runtimeState.captchaReason = '';
      runtimeState.captchaTabId = null;
      triggerCaptchaAlarm(false);
      addLog('Captcha cleared! Resuming automation.', 'ok');
      persistRuntime();
      broadcastStatus();
    }
    return false;
  }

  if (msg.type === 'GET_STATE') {
    ensureStateLoaded().then(async function () {
      const res = await chrome.storage.local.get([STORAGE_KEYS.LOGS]);
      sendResponse({
        runtime: runtimeState,
        settings: settingsState,
        logs: res[STORAGE_KEYS.LOGS] || [],
        auth: authState
          ? {
              uid: authState.uid,
              email: authState.email,
              extDeviceId: authState.extDeviceId,
            }
          : null,
        configured: CFG.isConfigured(),
      });
    });
    return true;
  }

  if (msg.type === 'LOGIN_EMAIL') {
    loginWithEmail(msg.email, msg.password)
      .then(function (res) {
        sendResponse({ ok: true, email: res.email, extDeviceId: res.extDeviceId });
      })
      .catch(function (err) {
        sendResponse({ ok: false, error: err && err.message ? err.message : 'Login failed' });
      });
    return true;
  }

  if (msg.type === 'LOGOUT') {
    stopAutomation('Signed out').then(async function () {
      authState = null;
      await chrome.storage.local.remove(STORAGE_KEYS.AUTH);
      runtimeState.isPlanActive = false;
      runtimeState.planType = 'none';
      runtimeState.planExpiresAtMs = null;
      await persistRuntime();
      broadcastStatus();
      sendResponse({ ok: true });
    });
    return true;
  }

  if (msg.type === 'VERIFY_LICENSE') {
    verifyLicenseWithServer(false).then(function (ok) {
      sendResponse({ ok: ok, runtime: runtimeState });
    });
    return true;
  }

  if (msg.type === 'START_AUTOMATION') {
    startAutomation()
      .then(function () {
        sendResponse({ ok: true });
      })
      .catch(function (err) {
        sendResponse({ ok: false, error: err && err.message ? err.message : 'Could not start' });
      });
    return true;
  }

  if (msg.type === 'STOP_AUTOMATION') {
    stopAutomation('Stopped by user').then(function () {
      sendResponse({ ok: true });
    });
    return true;
  }

  if (msg.type === 'UPDATE_SETTINGS') {
    ensureStateLoaded().then(async function () {
      settingsState = Object.assign({}, settingsState, msg.patch || {});
      await chrome.storage.local.set({ [STORAGE_KEYS.SETTINGS]: settingsState });
      if (runtimeState.running) {
        if (settingsState.ytEnabled && !ytLoopActive) runYouTubeLoop();
        if (settingsState.surfEnabled && !surfLoopActive) runSurfingLoop();
      }
      broadcastStatus();
      sendResponse({ ok: true, settings: settingsState });
    });
    return true;
  }

  if (msg.type === 'APPLY_PROXY') {
    applyProxyConfiguration(msg.patch || {}).then(function (res) {
      sendResponse(res);
    });
    return true;
  }

  if (msg.type === 'TEST_SOUND') {
    testCaptchaSound().then(function (played) {
      sendResponse({ ok: played });
    });
    return true;
  }

  if (msg.type === 'RESUME_AFTER_CAPTCHA') {
    runtimeState.captchaPaused = false;
    runtimeState.captchaReason = '';
    triggerCaptchaAlarm(false);
    persistRuntime();
    broadcastStatus();
    sendResponse({ ok: true });
    return true;
  }

  return false;
});
