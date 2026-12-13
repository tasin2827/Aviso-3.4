// Pure Vanilla JS Background Service Worker for Aviso Pro Automation
importScripts('config.js');

const CFG = self.AVISO_EXT_CONFIG;

const STORAGE_KEYS = {
  AUTH: 'aviso_auth',
  SETTINGS: 'aviso_settings',
  RUNTIME: 'aviso_runtime',
  ENGINE_STATE: 'engineState',
  LOGS: 'aviso_logs',
  RUNNING_FLAG: 'aviso_running',
  EXT_DEVICE_ID: 'aviso_ext_device_id',
  AWAITING_TRIAL: 'aviso_awaiting_telegram_trial',
  PACKAGES: 'aviso_packages_cache',
  LIVE_COUNTDOWN: 'aviso_live_countdown',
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

const APPROVED_PAYMENT_STATUSES = [
  'approved',
  'accepted',
  'active',
  'verified',
  'completed',
  'complete',
  'success',
  'paid',
  'done',
];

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
  currentMode: 'youtube',
  lastHeartbeatMs: 0,
  sessionStartedAt: null,
  sessionStopAt: null,
  planType: 'none',
  planExpiresAtMs: null,
  serverNowMs: null,
  isPlanActive: false,
  hasUsedTrial: false,
  deviceTrialUsed: false,
  awaitingTrial: false,
  awaitingTrialLeftAtMs: null,
  latestPaymentRequest: null,
  ytCount: 0,
  surfCount: 0,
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
let automationLoopActive = false;
let trialClaimInFlight = false;
let pendingPollTimer = null;
let keepAliveIntervalId = null;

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

function buildEngineStateSnapshot() {
  return {
    isRunning: Boolean(runtimeState.running),
    lastHeartbeatMs: Number(runtimeState.lastHeartbeatMs || Date.now()),
    hourEndTimeMs: runtimeState.sessionStopAt || null,
    currentMode: runtimeState.currentMode || 'youtube',
    ytMainTabId: runtimeState.ytMainTabId || null,
    ytViewerTabId: runtimeState.ytViewerTabId || null,
    surfMainTabId: runtimeState.surfMainTabId || null,
    surfViewerTabId: runtimeState.surfViewerTabId || null,
    playedSeconds: Number(runtimeState.ytWatchedSec || 0),
    targetSeconds: Number(runtimeState.ytTargetSec || 0),
    isPausedForCaptcha: Boolean(runtimeState.captchaPaused),
    updatedAt: Date.now(),
  };
}

async function persistRuntime() {
  try {
    await chrome.storage.local.set({
      [STORAGE_KEYS.RUNTIME]: runtimeState,
      [STORAGE_KEYS.ENGINE_STATE]: buildEngineStateSnapshot(),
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
    STORAGE_KEYS.ENGINE_STATE,
    STORAGE_KEYS.AWAITING_TRIAL,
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
  if (res[STORAGE_KEYS.ENGINE_STATE]) {
    const es = res[STORAGE_KEYS.ENGINE_STATE];
    runtimeState.running = Boolean(es.isRunning);
    if (typeof es.lastHeartbeatMs === 'number') runtimeState.lastHeartbeatMs = es.lastHeartbeatMs;
    runtimeState.sessionStopAt = es.hourEndTimeMs || null;
    if (es.currentMode) runtimeState.currentMode = es.currentMode;
    if (es.ytMainTabId) runtimeState.ytMainTabId = es.ytMainTabId;
    if (es.ytViewerTabId) runtimeState.ytViewerTabId = es.ytViewerTabId;
    if (es.surfMainTabId) runtimeState.surfMainTabId = es.surfMainTabId;
    if (es.surfViewerTabId) runtimeState.surfViewerTabId = es.surfViewerTabId;
    if (typeof es.playedSeconds === 'number') runtimeState.ytWatchedSec = es.playedSeconds;
    if (typeof es.targetSeconds === 'number') runtimeState.ytTargetSec = es.targetSeconds;
    runtimeState.captchaPaused = Boolean(es.isPausedForCaptcha);
  }
  if (res[STORAGE_KEYS.AWAITING_TRIAL]) {
    runtimeState.awaitingTrial = true;
    runtimeState.awaitingTrialLeftAtMs = res[STORAGE_KEYS.AWAITING_TRIAL].leftAtMs || null;
  }
  stateLoaded = true;
}

function generateDeviceId(prefix) {
  const arr = new Uint8Array(12);
  crypto.getRandomValues(arr);
  return (
    (prefix || 'ext') +
    '_' +
    Array.from(arr, function (b) {
      return b.toString(16).padStart(2, '0');
    }).join('')
  );
}

async function getOrCreateExtDeviceId() {
  await ensureStateLoaded();
  const res = await chrome.storage.local.get([STORAGE_KEYS.EXT_DEVICE_ID]);
  if (res[STORAGE_KEYS.EXT_DEVICE_ID]) {
    return res[STORAGE_KEYS.EXT_DEVICE_ID];
  }
  if (authState && authState.extDeviceId) {
    await chrome.storage.local.set({ [STORAGE_KEYS.EXT_DEVICE_ID]: authState.extDeviceId });
    return authState.extDeviceId;
  }
  const id = generateDeviceId('ext');
  await chrome.storage.local.set({ [STORAGE_KEYS.EXT_DEVICE_ID]: id });
  return id;
}

function firestoreDocPath(relativePath) {
  return (
    'projects/' +
    CFG.FIREBASE_PROJECT_ID +
    '/databases/(default)/documents/' +
    relativePath.replace(/^\/+/, '')
  );
}

// ---------------- Firestore REST Helpers ----------------

function parseFirestoreValue(field) {
  if (field === null || field === undefined) return null;
  if (typeof field !== 'object') return field;
  if ('timestampValue' in field) {
    const ms = Date.parse(field.timestampValue);
    return Number.isFinite(ms) ? ms : null;
  }
  if ('integerValue' in field) {
    const n = Number(field.integerValue);
    return Number.isFinite(n) ? n : null;
  }
  if ('doubleValue' in field) {
    const d = Number(field.doubleValue);
    return Number.isFinite(d) ? d : null;
  }
  if ('stringValue' in field) return String(field.stringValue);
  if ('booleanValue' in field) return Boolean(field.booleanValue);
  if ('nullValue' in field) return null;
  if ('arrayValue' in field) {
    return Array.isArray(field.arrayValue && field.arrayValue.values)
      ? field.arrayValue.values.map(parseFirestoreValue)
      : [];
  }
  if ('mapValue' in field) {
    return decodeFirestoreFields((field.mapValue && field.mapValue.fields) || {});
  }
  return null;
}

function decodeFirestoreValue(val) {
  return parseFirestoreValue(val);
}

function decodeFirestoreFields(fields) {
  const out = {};
  if (!fields) return out;
  Object.keys(fields).forEach(function (k) {
    out[k] = parseFirestoreValue(fields[k]);
  });
  return out;
}

function parseEpochMs(raw) {
  if (raw == null) return null;
  if (typeof raw === 'number' && Number.isFinite(raw) && raw > 0) {
    return raw < 1000000000000 ? Math.round(raw * 1000) : Math.round(raw);
  }
  if (typeof raw === 'string') {
    const trimmed = raw.trim();
    if (!trimmed) return null;
    const n = Number(trimmed);
    if (Number.isFinite(n) && n > 0) {
      return n < 1000000000000 ? Math.round(n * 1000) : Math.round(n);
    }
    const ms = Date.parse(trimmed);
    return Number.isFinite(ms) && ms > 0 ? ms : null;
  }
  return null;
}

function findField(obj, keys) {
  if (!obj || typeof obj !== 'object') return undefined;
  for (let i = 0; i < keys.length; i += 1) {
    const k = keys[i];
    if (Object.prototype.hasOwnProperty.call(obj, k) && obj[k] !== undefined && obj[k] !== null) {
      return obj[k];
    }
  }
  const normalizedMap = {};
  Object.keys(obj).forEach(function (k) {
    normalizedMap[k.toLowerCase().replace(/[^a-z0-9]/g, '')] = obj[k];
  });
  for (let i = 0; i < keys.length; i += 1) {
    const nk = String(keys[i]).toLowerCase().replace(/[^a-z0-9]/g, '');
    if (Object.prototype.hasOwnProperty.call(normalizedMap, nk) && normalizedMap[nk] != null) {
      return normalizedMap[nk];
    }
  }
  return undefined;
}

function toSafeNum(val, fallback) {
  if (typeof val === 'number' && Number.isFinite(val)) return val;
  if (typeof val === 'string') {
    const m = val.replace(/,/g, '').match(/-?\d+(?:\.\d+)?/);
    if (m) {
      const p = Number(m[0]);
      if (Number.isFinite(p)) return p;
    }
  }
  return fallback;
}

function toSafeBool(val, fallback) {
  if (typeof val === 'boolean') return val;
  if (typeof val === 'number') return val !== 0;
  if (typeof val === 'string') {
    const low = val.trim().toLowerCase();
    if (['true', '1', 'yes', 'active', 'enabled', 'on'].includes(low)) return true;
    if (['false', '0', 'no', 'inactive', 'disabled', 'off'].includes(low)) return false;
  }
  return fallback;
}

function extractDaysText(text) {
  const s = String(text || '');
  const m = s.match(/(\d+)\s*(?:days?|d)\b/i);
  if (m) {
    const d = Number(m[1]);
    if (d > 0 && d <= 365) return d;
  }
  const numOnly = s.match(/^(\d+)$/);
  if (numOnly) {
    const d = Number(numOnly[1]);
    if (d > 0 && d <= 365) return d;
  }
  return null;
}

async function refreshIdToken(forceRefresh) {
  await ensureStateLoaded();
  if (!authState || !authState.refreshToken) return null;
  if (
    !forceRefresh &&
    authState.idToken &&
    authState.tokenExpiresAt &&
    Date.now() < authState.tokenExpiresAt - 300000
  ) {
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

async function ensureFreshIdToken() {
  return refreshIdToken(false);
}

async function authedFetch(url, options) {
  let token = await ensureFreshIdToken();
  if (!token) throw new Error('Not signed in.');
  const opts = Object.assign({}, options || {});
  const hdrs = Object.assign({}, opts.headers || {}, {
    Authorization: 'Bearer ' + token,
  });
  let resp = await fetch(url, Object.assign({}, opts, { headers: hdrs }));
  if (resp.status === 401 && authState && authState.refreshToken) {
    token = await refreshIdToken(true);
    const retryHdrs = Object.assign({}, opts.headers || {}, {
      Authorization: 'Bearer ' + token,
    });
    resp = await fetch(url, Object.assign({}, opts, { headers: retryHdrs }));
  }
  return resp;
}

async function fetchTrueServerTimeMs(idToken, uid) {
  const token = idToken || (await ensureFreshIdToken());
  const docPath = firestoreDocPath('users/' + uid + '/meta/time');

  const commitResp = await fetch(CFG.FIRESTORE_COMMIT_URL, {
    method: 'POST',
    headers: {
      Authorization: 'Bearer ' + token,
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

function formatAuthErrorMessage(codeOrMsg) {
  const s = String(codeOrMsg || '').trim();
  if (s.includes('EMAIL_EXISTS')) return 'An account with this email already exists. Please Login.';
  if (s.includes('INVALID_LOGIN_CREDENTIALS') || s.includes('INVALID_PASSWORD') || s.includes('EMAIL_NOT_FOUND')) {
    return 'Invalid email or password.';
  }
  if (s.includes('INVALID_EMAIL')) return 'Please enter a valid email address.';
  if (s.includes('WEAK_PASSWORD')) return 'Password must be at least 6 characters.';
  if (s.includes('USER_DISABLED')) return 'This account has been disabled.';
  if (s.includes('TOO_MANY_ATTEMPTS_TRY_LATER')) return 'Too many attempts. Wait a minute and try again.';
  return s || 'Authentication failed.';
}

function isApprovedPaymentDoc(d) {
  if (!d) return false;
  const st = String(findField(d, ['status', 'paymentStatus', 'requestStatus', 'state']) || '')
    .trim()
    .toLowerCase();
  if (APPROVED_PAYMENT_STATUSES.includes(st)) return true;
  if (toSafeBool(findField(d, ['approved', 'isApproved', 'accepted', 'isAccepted', 'verified']), false)) {
    return true;
  }
  return false;
}

function computeApprovedRequestExpiryMs(d, serverNow, packagesList) {
  const explicitExp = parseEpochMs(
    findField(d, ['expiresAt', 'expires_at', 'expireAt', 'expiryDate', 'planExpiry', 'validUntil', 'endDate'])
  );
  if (explicitExp && explicitExp > 0) return explicitExp;

  const pkgType = String(findField(d, ['packageType', 'package_type', 'planType', 'plan_type']) || '15d').trim();
  let days = Math.round(toSafeNum(findField(d, ['durationDays', 'duration_days', 'days', 'validityDays']), 0));
  if (days <= 0 && Array.isArray(packagesList)) {
    const matched = packagesList.find(function (p) {
      return p.packageType.toLowerCase() === pkgType.toLowerCase() || p.id.toLowerCase() === pkgType.toLowerCase();
    });
    if (matched) days = matched.durationDays;
  }
  if (days <= 0) days = pkgType.toLowerCase().includes('30') ? 30 : 15;
  const durationMs = days * 86400000;

  const approvedMs = parseEpochMs(findField(d, ['approvedAt', 'approved_at', 'updatedAt', 'updated_at', 'verifiedAt']));
  if (approvedMs) return approvedMs + durationMs;

  const createdMs = parseEpochMs(findField(d, ['createdAt', 'created_at', 'submittedAt']));
  if (createdMs) {
    const endMs = createdMs + durationMs;
    if (endMs > serverNow) return endMs;
    if (serverNow - createdMs <= 30 * 86400000) {
      return serverNow + durationMs;
    }
    return endMs;
  }
  return serverNow + durationMs;
}

async function queryUserPaymentRequests(uid, email) {
  const byId = {};
  const queries = [
    { field: 'uid', value: uid },
    { field: 'userId', value: uid },
  ];
  if (email) {
    queries.push({ field: 'userEmail', value: email });
  }

  let succeededCount = 0;
  for (let q = 0; q < queries.length; q += 1) {
    const item = queries[q];
    try {
      const resp = await authedFetch(CFG.FIRESTORE_QUERY_URL, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          structuredQuery: {
            from: [{ collectionId: 'payment_requests' }],
            where: {
              fieldFilter: {
                field: { fieldPath: item.field },
                op: 'EQUAL',
                value: { stringValue: item.value },
              },
            },
          },
        }),
      });
      if (!resp.ok) continue;
      succeededCount += 1;
      const rows = await resp.json();
      if (Array.isArray(rows)) {
        rows.forEach(function (row) {
          if (!row || !row.document || !row.document.fields) return;
          const parts = String(row.document.name || '').split('/');
          const docId = parts[parts.length - 1] || '';
          if (!docId) return;
          const d = decodeFirestoreFields(row.document.fields);
          byId[docId] = Object.assign({ id: docId }, d);
        });
      }
    } catch (_e) {}
  }

  const items = Object.values(byId).sort(function (a, b) {
    return (parseEpochMs(b.createdAt) || 0) - (parseEpochMs(a.createdAt) || 0);
  });
  return {
    items: items,
    hadNetworkError: succeededCount === 0,
  };
}

function schedulePendingApprovalPoll() {
  if (pendingPollTimer) {
    clearTimeout(pendingPollTimer);
    pendingPollTimer = null;
  }
  const pendingReq =
    runtimeState.latestPaymentRequest &&
    String(runtimeState.latestPaymentRequest.status || '').toLowerCase() === 'pending';
  if (authState && authState.uid && !runtimeState.isPlanActive && pendingReq) {
    pendingPollTimer = setTimeout(function () {
      pendingPollTimer = null;
      verifyLicenseWithServer(true);
    }, 15000);
  }
}

async function verifyLicenseWithServer(silent) {
  await ensureStateLoaded();
  if (!authState || !authState.uid) {
    runtimeState.isPlanActive = false;
    runtimeState.planType = 'none';
    runtimeState.planExpiresAtMs = null;
    runtimeState.latestPaymentRequest = null;
    await persistRuntime();
    broadcastStatus();
    return false;
  }
  if (!CFG.isConfigured()) {
    await addLog('Configure Firebase Web API Key & Project ID in config.js', 'error');
    return false;
  }

  try {
    let idToken = authState.refreshToken
      ? await refreshIdToken(true)
      : await ensureFreshIdToken();
    if (!idToken) throw new Error('Not signed in.');

    const serverNow = await fetchTrueServerTimeMs(idToken, authState.uid);
    const validServerNow = typeof serverNow === 'number' && Number.isFinite(serverNow) && serverNow > 0;
    if (!validServerNow) {
      throw new Error('Invalid server time received.');
    }
    runtimeState.serverNowMs = serverNow;
    idToken = authState.idToken || idToken;

    const userResp = await authedFetch(CFG.FIRESTORE_BASE_URL + '/users/' + authState.uid);
    if (!userResp.ok) {
      throw new Error('Could not read user license (' + userResp.status + ')');
    }
    const userJson = await userResp.json();
    const userFields = userJson.fields || {};
    const userData = decodeFirestoreFields(userFields);

    const deviceId = await getOrCreateExtDeviceId();
    if (userData.boundDeviceId && userData.boundDeviceId !== deviceId) {
      await stopAutomation('Device lock mismatch: bound to ' + userData.boundDeviceId);
      authState = null;
      await chrome.storage.local.remove(STORAGE_KEYS.AUTH);
      runtimeState.isPlanActive = false;
      runtimeState.latestPaymentRequest = null;
      await persistRuntime();
      broadcastStatus();
      return false;
    }

    runtimeState.hasUsedTrial = Boolean(userData.hasUsedTrial === true);
    try {
      const trialResp = await authedFetch(CFG.FIRESTORE_BASE_URL + '/trial_devices/' + deviceId);
      runtimeState.deviceTrialUsed = trialResp.status === 200;
    } catch (_e) {}

    let planType = String(findField(userData, ['planType', 'plan_type', 'plan']) || 'none');
    const rawExpiresField =
      userFields.expiresAt || userFields.expires_at || userFields.expiryDate || null;
    let expiresAtMs = rawExpiresField
      ? parseEpochMs(parseFirestoreValue(rawExpiresField))
      : parseEpochMs(findField(userData, ['expiresAt', 'expires_at', 'expiryDate']));

    const cachedPkgRes = await chrome.storage.local.get([STORAGE_KEYS.PACKAGES]);
    const cachedPkgs = (cachedPkgRes[STORAGE_KEYS.PACKAGES] && cachedPkgRes[STORAGE_KEYS.PACKAGES].items) || [];
    const reqQueryRes = await queryUserPaymentRequests(authState.uid, authState.email || '');
    const requests = reqQueryRes.items;

    let bestApproved = null;
    let bestApprovedExp = 0;
    requests.forEach(function (req) {
      if (!isApprovedPaymentDoc(req)) return;
      const candExp = computeApprovedRequestExpiryMs(req, serverNow, cachedPkgs);
      if (candExp > serverNow && candExp > bestApprovedExp) {
        bestApprovedExp = candExp;
        bestApproved = req;
      }
    });

    if (bestApproved && (!expiresAtMs || expiresAtMs <= serverNow || bestApprovedExp > expiresAtMs || planType === 'none')) {
      expiresAtMs = bestApprovedExp;
      const rawPkg = String(findField(bestApproved, ['packageType', 'package_type', 'planType']) || 'active').trim();
      planType = /^[a-zA-Z0-9_-]{1,64}$/.test(rawPkg) && rawPkg !== 'none' ? rawPkg : 'active';

      if (userData.lastApprovedRequestId !== bestApproved.id) {
        try {
          const patchUrl =
            CFG.FIRESTORE_BASE_URL +
            '/users/' +
            authState.uid +
            '?updateMask.fieldPaths=planType&updateMask.fieldPaths=expiresAt&updateMask.fieldPaths=lastApprovedRequestId';
          await authedFetch(patchUrl, {
            method: 'PATCH',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
              fields: {
                planType: { stringValue: planType },
                expiresAt: { timestampValue: new Date(expiresAtMs).toISOString() },
                lastApprovedRequestId: { stringValue: bestApproved.id },
              },
            }),
          });
        } catch (_syncErr) {}
      }
    }

    const latestReq = requests[0] || null;
    runtimeState.latestPaymentRequest = latestReq
      ? {
          id: latestReq.id,
          status: isApprovedPaymentDoc(latestReq)
            ? 'approved'
            : String(latestReq.status || 'pending').toLowerCase(),
          packageType: String(latestReq.packageType || '15d'),
          paymentMethod: String(latestReq.paymentMethod || 'Nagad'),
          amountBdt: Number(latestReq.amountBdt || latestReq.amount || 0),
          amountUsd: Number(latestReq.amountUsd || 0),
          amountCents: Number(latestReq.amountCents || 0),
          trxId: latestReq.trxId || '',
          senderNumber: latestReq.senderNumber || '',
          senderBinanceId: latestReq.senderBinanceId || '',
          rejectReason: latestReq.rejectReason || '',
          createdAtMs: parseEpochMs(latestReq.createdAt),
        }
      : null;

    const validExpiresAt = typeof expiresAtMs === 'number' && Number.isFinite(expiresAtMs) && expiresAtMs > 0;
    const active = Boolean(planType !== 'none' && validServerNow && validExpiresAt && expiresAtMs > serverNow);
    const wasActive = Boolean(runtimeState.isPlanActive);

    // Never stop automation on transient payment-query failure while user was active
    if (!active && reqQueryRes.hadNetworkError && wasActive) {
      throw new Error('Transient network error querying subscription state; keeping active state.');
    }

    if (runtimeState.running) {
      // STRICT RULE: ONLY stop running engine when BOTH timestamps are valid and trueServerNowMs >= expiresAtMs
      if (validServerNow && validExpiresAt && serverNow >= expiresAtMs) {
        runtimeState.planType = planType;
        runtimeState.planExpiresAtMs = expiresAtMs;
        runtimeState.isPlanActive = false;
        await stopAutomation('Subscription / 4H Trial expired (server time verified).');
      } else if (validExpiresAt && expiresAtMs > serverNow) {
        runtimeState.planType = planType;
        runtimeState.planExpiresAtMs = expiresAtMs;
        runtimeState.isPlanActive = active;
      } else {
        await addLog('License timestamp check inconclusive while running; preserving automation.', 'warn');
      }
    } else {
      runtimeState.planType = planType;
      runtimeState.planExpiresAtMs = expiresAtMs;
      runtimeState.isPlanActive = active;
      if (wasActive && !active) {
        await addLog('Your 4H Trial or Subscription has expired. Please renew to continue.', 'warn');
      }
    }

    await persistRuntime();
    broadcastStatus();
    schedulePendingApprovalPoll();

    if (!silent) {
      await addLog(
        active
          ? 'License verified: ' + planType + ' (expires ' + new Date(expiresAtMs).toLocaleString() + ')'
          : 'No active plan or trial. Claim 4H Free Trial or activate a plan.',
        active ? 'ok' : 'warn'
      );
    }
    return runtimeState.isPlanActive;
  } catch (err) {
    if (!silent) {
      await addLog('License check warning (automation preserved): ' + (err && err.message ? err.message : String(err)), 'warn');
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
    throw new Error(formatAuthErrorMessage(data.error && data.error.message));
  }

  const extDeviceId = await getOrCreateExtDeviceId();
  const idToken = data.idToken;
  const uid = data.localId;

  const userUrl = CFG.FIRESTORE_BASE_URL + '/users/' + uid;
  const userResp = await fetch(userUrl, {
    headers: { Authorization: 'Bearer ' + idToken },
  });

  if (userResp.status === 404) {
    const serverNow = await fetchTrueServerTimeMs(idToken, uid);
    const createResp = await fetch(userUrl, {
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
          activeSessionToken: { stringValue: generateDeviceId('sess') },
          planType: { stringValue: 'none' },
          hasUsedTrial: { booleanValue: false },
          expiresAt: { nullValue: null },
          createdAt: { timestampValue: new Date(serverNow).toISOString() },
        },
      }),
    });
    if (!createResp.ok) {
      throw new Error('Could not initialize user profile in Firestore.');
    }
  } else if (userResp.ok) {
    const docJson = await userResp.json();
    const uData = decodeFirestoreFields(docJson.fields || {});
    if (uData.boundDeviceId && uData.boundDeviceId !== extDeviceId) {
      authState = null;
      await chrome.storage.local.remove(STORAGE_KEYS.AUTH);
      throw new Error('Locked to another device (' + uData.boundDeviceId + ').');
    }
    const patchUrl =
      userUrl +
      '?updateMask.fieldPaths=activeDeviceId&updateMask.fieldPaths=activeSessionToken' +
      (!uData.boundDeviceId ? '&updateMask.fieldPaths=boundDeviceId' : '');
    const patchFields = {
      activeDeviceId: { stringValue: uData.boundDeviceId || extDeviceId },
      activeSessionToken: { stringValue: generateDeviceId('sess') },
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
  fetchLivePackages(true).catch(function () {});
  return authState;
}

async function signUpWithEmail(email, password) {
  if (!CFG.isConfigured()) {
    throw new Error('Configure Firebase Web API Key & Project ID inside config.js first.');
  }
  const cleanEmail = String(email || '').trim();
  const cleanPass = String(password || '');
  if (!cleanEmail) throw new Error('Enter your email address.');
  if (cleanPass.length < 6) throw new Error('Password must be at least 6 characters.');

  const resp = await fetch(CFG.AUTH_SIGN_UP_URL, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      email: cleanEmail,
      password: cleanPass,
      returnSecureToken: true,
    }),
  });
  const data = await resp.json();
  if (!resp.ok || !data.idToken) {
    throw new Error(formatAuthErrorMessage(data.error && data.error.message));
  }

  const extDeviceId = await getOrCreateExtDeviceId();
  const idToken = data.idToken;
  const uid = data.localId;
  const serverNow = await fetchTrueServerTimeMs(idToken, uid);

  const userUrl = CFG.FIRESTORE_BASE_URL + '/users/' + uid;
  const createResp = await fetch(userUrl, {
    method: 'PATCH',
    headers: {
      Authorization: 'Bearer ' + idToken,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({
      fields: {
        email: { stringValue: data.email || cleanEmail },
        boundDeviceId: { stringValue: extDeviceId },
        activeDeviceId: { stringValue: extDeviceId },
        activeSessionToken: { stringValue: generateDeviceId('sess') },
        planType: { stringValue: 'none' },
        hasUsedTrial: { booleanValue: false },
        expiresAt: { nullValue: null },
        createdAt: { timestampValue: new Date(serverNow).toISOString() },
      },
    }),
  });
  if (!createResp.ok) {
    const errTxt = await createResp.text().catch(function () { return ''; });
    throw new Error('Account created, but profile setup failed: ' + errTxt);
  }

  authState = {
    uid: uid,
    email: data.email || cleanEmail,
    idToken: idToken,
    refreshToken: data.refreshToken,
    tokenExpiresAt: Date.now() + Number(data.expiresIn || 3600) * 1000,
    extDeviceId: extDeviceId,
  };
  await chrome.storage.local.set({ [STORAGE_KEYS.AUTH]: authState });
  await verifyLicenseWithServer(false);
  fetchLivePackages(true).catch(function () {});
  return authState;
}

async function sendPasswordReset(email) {
  if (!CFG.isConfigured()) {
    throw new Error('Configure Firebase Web API Key & Project ID inside config.js first.');
  }
  const cleanEmail = String(email || '').trim();
  if (!cleanEmail) throw new Error('Enter your email address first.');

  const resp = await fetch(CFG.AUTH_SEND_OOB_URL, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      requestType: 'PASSWORD_RESET',
      email: cleanEmail,
    }),
  });
  const data = await resp.json();
  if (!resp.ok) {
    throw new Error(formatAuthErrorMessage(data.error && data.error.message));
  }
  return true;
}

async function startTelegramTrialFlow() {
  await ensureStateLoaded();
  if (!authState || !authState.uid) {
    throw new Error('Sign in first to claim your 4-Hour Free Trial.');
  }
  const extDeviceId = await getOrCreateExtDeviceId();
  if (runtimeState.hasUsedTrial || runtimeState.deviceTrialUsed) {
    throw new Error('One-time 4-Hour Free Trial has already been used on this device/account.');
  }

  const trialTab = await chrome.tabs.create({
    url: CFG.PORTAL_TRIAL_URL,
    active: true,
  });
  const leftAtMs = Date.now();
  await chrome.storage.local.set({
    [STORAGE_KEYS.AWAITING_TRIAL]: {
      uid: authState.uid,
      extDeviceId: extDeviceId,
      leftAtMs: leftAtMs,
      telegramTabId: trialTab ? trialTab.id : null,
    },
  });
  runtimeState.awaitingTrial = true;
  runtimeState.awaitingTrialLeftAtMs = leftAtMs;
  await persistRuntime();
  broadcastStatus();
  await addLog('Opened Telegram channel for 4H Free Trial verification (wait >=5s)...', 'info');
  return { ok: true, leftAtMs: leftAtMs };
}

async function checkAndClaimTelegramTrial() {
  if (trialClaimInFlight) return { busy: true };
  trialClaimInFlight = true;
  try {
    await ensureStateLoaded();
    const res = await chrome.storage.local.get([STORAGE_KEYS.AWAITING_TRIAL]);
    const pending = res[STORAGE_KEYS.AWAITING_TRIAL];
    if (!pending || !authState || !authState.uid || pending.uid !== authState.uid) {
      if (runtimeState.awaitingTrial) {
        runtimeState.awaitingTrial = false;
        runtimeState.awaitingTrialLeftAtMs = null;
        await persistRuntime();
      }
      return { awaiting: false, claimed: false };
    }

    const elapsed = Date.now() - Number(pending.leftAtMs || 0);
    if (elapsed < 5000) {
      return { awaiting: true, claimed: false, remainingWaitMs: 5000 - elapsed };
    }

    const extDeviceId = pending.extDeviceId || (await getOrCreateExtDeviceId());
    const idToken = await ensureFreshIdToken();
    const serverNow = await fetchTrueServerTimeMs(idToken, authState.uid);

    const trialDocResp = await authedFetch(CFG.FIRESTORE_BASE_URL + '/trial_devices/' + extDeviceId);
    if (trialDocResp.status === 200) {
      await chrome.storage.local.remove(STORAGE_KEYS.AWAITING_TRIAL);
      runtimeState.awaitingTrial = false;
      runtimeState.awaitingTrialLeftAtMs = null;
      runtimeState.deviceTrialUsed = true;
      await persistRuntime();
      broadcastStatus();
      throw new Error('This device has already claimed its one-time 4-Hour Free Trial.');
    }

    const userResp = await authedFetch(CFG.FIRESTORE_BASE_URL + '/users/' + authState.uid);
    if (!userResp.ok) throw new Error('Could not verify user profile for trial.');
    const userJson = await userResp.json();
    const uData = decodeFirestoreFields(userJson.fields || {});
    if (uData.hasUsedTrial === true) {
      await chrome.storage.local.remove(STORAGE_KEYS.AWAITING_TRIAL);
      runtimeState.awaitingTrial = false;
      runtimeState.awaitingTrialLeftAtMs = null;
      runtimeState.hasUsedTrial = true;
      await persistRuntime();
      broadcastStatus();
      throw new Error('Your account has already used its one-time 4-Hour Free Trial.');
    }

    const expiresAtMs = serverNow + Number(CFG.TRIAL_HOURS || 4) * 3600 * 1000;
    const trialCommitResp = await authedFetch(CFG.FIRESTORE_COMMIT_URL, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        writes: [
          {
            update: {
              name: firestoreDocPath('trial_devices/' + extDeviceId),
              fields: {
                uid: { stringValue: authState.uid },
                usedAt: { timestampValue: new Date(serverNow - 1000).toISOString() },
              },
            },
            currentDocument: { exists: false },
          },
          {
            update: {
              name: firestoreDocPath('users/' + authState.uid),
              fields: {
                hasUsedTrial: { booleanValue: true },
                planType: { stringValue: 'trial' },
                expiresAt: { timestampValue: new Date(expiresAtMs).toISOString() },
              },
            },
            updateMask: {
              fieldPaths: ['hasUsedTrial', 'planType', 'expiresAt'],
            },
          },
        ],
      }),
    });

    if (!trialCommitResp.ok) {
      const errBody = await trialCommitResp.text().catch(function () { return ''; });
      throw new Error('Could not activate 4H trial: ' + (errBody || trialCommitResp.status));
    }

    await chrome.storage.local.remove(STORAGE_KEYS.AWAITING_TRIAL);
    runtimeState.awaitingTrial = false;
    runtimeState.awaitingTrialLeftAtMs = null;
    runtimeState.hasUsedTrial = true;
    runtimeState.deviceTrialUsed = true;
    runtimeState.planType = 'trial';
    runtimeState.planExpiresAtMs = expiresAtMs;
    runtimeState.serverNowMs = serverNow;
    runtimeState.isPlanActive = true;
    await persistRuntime();
    broadcastStatus();
    await addLog('4-Hour Free Trial activated! Automation unlocked.', 'ok');
    return { awaiting: false, claimed: true, expiresAtMs: expiresAtMs };
  } finally {
    trialClaimInFlight = false;
  }
}

function buildDefaultPackagesList(usdRate) {
  const rate = usdRate || (CFG.PORTAL_DEFAULTS && CFG.PORTAL_DEFAULTS.usdRate) || 125;
  function makePkg(id, name, desc, priceBdt, days, sortOrder, features) {
    const usdCents = Math.max(1, Math.round((priceBdt / rate) * 100));
    return {
      id: id,
      packageType: id,
      name: name,
      description: desc,
      priceBdt: priceBdt,
      priceUsd: usdCents / 100,
      usdCents: usdCents,
      durationDays: days,
      durationLabel: days + ' Days',
      features: features,
      active: true,
      sortOrder: sortOrder,
    };
  }
  return [
    makePkg('15d', 'Basic Plan', 'Full YouTube & Surfing automation access for 15 days', 50, 15, 1, [
      'YouTube Watch & Like Automation',
      'Parallel Background Surfing',
      'NordVPN / Proxy + Captcha Alarm',
    ]),
    makePkg('30d', 'Pro Plan', 'Maximum value 30-day license with priority support', 100, 30, 2, [
      'Everything in Basic Plan (30 Days)',
      'Server-Verified Instant Renewal',
      'PC Chrome & Android Kiwi Ready',
    ]),
  ];
}

function parsePackageFields(id, data, defaultUsdRate) {
  const pkgTypeRaw = String(findField(data, ['packageType', 'package_type', 'type', 'code', 'id']) || id).trim();
  const packageType = /^[a-zA-Z0-9_-]{1,64}$/.test(pkgTypeRaw) ? pkgTypeRaw : id;
  const name = String(
    findField(data, ['name', 'title', 'label', 'planName', 'packageName']) ||
      (packageType.includes('30') ? 'Pro Plan' : 'Basic Plan')
  ).trim();
  const description = String(findField(data, ['description', 'subtitle', 'summary', 'desc']) || '').trim();
  const priceBdt = Math.max(
    1,
    Math.round(toSafeNum(findField(data, ['price', 'priceBdt', 'price_bdt', 'bdt', 'amount', 'cost', 'tk']), packageType.includes('30') ? 100 : 50))
  );
  const durationLabelRaw = String(findField(data, ['durationLabel', 'duration_label', 'validityText']) || '').trim();
  let durationDays = Math.round(
    toSafeNum(findField(data, ['durationDays', 'duration_days', 'days', 'validityDays', 'validity', 'duration']), 0)
  );
  if (durationDays <= 0) {
    durationDays =
      extractDaysText(durationLabelRaw) ||
      extractDaysText(packageType) ||
      extractDaysText(name) ||
      (packageType.includes('30') ? 30 : 15);
  }
  const usdRate = Math.max(1, toSafeNum(findField(data, ['usdRate', 'usd_rate', 'rate']), defaultUsdRate));
  const explicitCents = Math.round(toSafeNum(findField(data, ['usdCents', 'usd_cents', 'cents']), 0));
  const explicitUsd = toSafeNum(findField(data, ['priceUsd', 'price_usd', 'usd']), 0);
  let usdCents = explicitCents;
  if (usdCents <= 0 && explicitUsd > 0) usdCents = Math.max(1, Math.round(explicitUsd * 100));
  if (usdCents <= 0) usdCents = Math.max(1, Math.round((priceBdt / usdRate) * 100));

  const visibleVal = findField(data, ['visible', 'isVisible', 'show', 'published']);
  const disabledVal = findField(data, ['disabled', 'isDisabled', 'hidden', 'isHidden']);
  const activeField = findField(data, ['active', 'enabled', 'isActive', 'isEnabled', 'status']);
  const activeFlag =
    typeof activeField === 'string' && activeField.toLowerCase() === 'inactive'
      ? false
      : toSafeBool(activeField, true);
  const active = activeFlag && toSafeBool(visibleVal, true) && !toSafeBool(disabledVal, false);
  const sortOrder = Math.round(toSafeNum(findField(data, ['sortOrder', 'sort_order', 'order', 'priority', 'slot']), 999));

  const featuresRaw = findField(data, ['features', 'benefits', 'highlights', 'items']);
  const features = Array.isArray(featuresRaw)
    ? featuresRaw.map(function (f) { return String(f || '').trim(); }).filter(Boolean)
    : typeof featuresRaw === 'string'
      ? featuresRaw.split(/\n|,|\|/).map(function (f) { return f.trim(); }).filter(Boolean)
      : [];

  return {
    id: id,
    packageType: packageType,
    name: name,
    description: description,
    priceBdt: priceBdt,
    priceUsd: usdCents / 100,
    usdCents: usdCents,
    durationDays: durationDays,
    durationLabel: durationLabelRaw || durationDays + ' Days',
    features: features,
    active: active,
    sortOrder: sortOrder,
  };
}

async function fetchCollectionList(collectionName) {
  try {
    const resp = await authedFetch(CFG.FIRESTORE_BASE_URL + '/' + collectionName + '?pageSize=100');
    if (!resp.ok) return [];
    const json = await resp.json();
    if (!json || !Array.isArray(json.documents)) return [];
    return json.documents.map(function (docObj) {
      const parts = String(docObj.name || '').split('/');
      return {
        id: parts[parts.length - 1] || '',
        data: decodeFirestoreFields(docObj.fields || {}),
      };
    });
  } catch (_e) {
    return [];
  }
}

async function fetchLivePackages(forceRefresh) {
  await ensureStateLoaded();
  if (!authState || !authState.uid || !CFG.isConfigured()) {
    const defaults = CFG.PORTAL_DEFAULTS || {
      nagadNumber: '01905424467',
      bkashNumber: '01586121973',
      binancePayId: '919132377',
      usdRate: 125,
    };
    return {
      items: buildDefaultPackagesList(defaults.usdRate),
      nagadNumber: defaults.nagadNumber,
      bkashNumber: defaults.bkashNumber,
      binancePayId: defaults.binancePayId,
      usdRate: defaults.usdRate,
      isLiveSynced: false,
      sourceName: 'defaults',
    };
  }

  if (!forceRefresh) {
    const cached = await chrome.storage.local.get([STORAGE_KEYS.PACKAGES]);
    if (cached[STORAGE_KEYS.PACKAGES] && Array.isArray(cached[STORAGE_KEYS.PACKAGES].items)) {
      return cached[STORAGE_KEYS.PACKAGES];
    }
  }

  const defaults = CFG.PORTAL_DEFAULTS || {
    nagadNumber: '01905424467',
    bkashNumber: '01586121973',
    binancePayId: '919132377',
    usdRate: 125,
  };
  let nagadNumber = defaults.nagadNumber;
  let bkashNumber = defaults.bkashNumber;
  let binancePayId = defaults.binancePayId;
  let usdRate = defaults.usdRate;

  const [packagesDocs, plansDocs, subDocs, appPkgDocs, appCfgDocs, settingsDocs] = await Promise.all([
    fetchCollectionList('packages'),
    fetchCollectionList('plans'),
    fetchCollectionList('subscription_packages'),
    fetchCollectionList('app_packages'),
    fetchCollectionList('app_config'),
    fetchCollectionList('settings'),
  ]);

  const cfgPackages = [];
  appCfgDocs.concat(settingsDocs).forEach(function (entry) {
    const d = entry.data || {};
    const nagad = String(findField(d, ['nagadNumber', 'nagad_number', 'nagad']) || '').trim();
    const bkash = String(findField(d, ['bkashNumber', 'bkash_number', 'bkash']) || '').trim();
    const binance = String(findField(d, ['binancePayId', 'binance_pay_id', 'binanceId', 'binance']) || '').trim();
    const rate = toSafeNum(findField(d, ['usdRate', 'usd_rate', 'bdtPerUsd']), 0);
    if (/^01\d{9}$/.test(nagad)) nagadNumber = nagad;
    if (/^01\d{9}$/.test(bkash)) bkashNumber = bkash;
    if (binance.length >= 3) binancePayId = binance;
    if (rate > 10) usdRate = rate;

    if (Array.isArray(d.packages)) {
      d.packages.forEach(function (item, idx) {
        if (item && typeof item === 'object') {
          const itemId = String(item.id || item.packageType || 'pkg_' + (idx + 1));
          cfgPackages.push(parsePackageFields(itemId, item, usdRate));
        }
      });
    } else if (d.packages && typeof d.packages === 'object') {
      Object.keys(d.packages).forEach(function (k) {
        if (d.packages[k] && typeof d.packages[k] === 'object') {
          cfgPackages.push(parsePackageFields(k, d.packages[k], usdRate));
        }
      });
    }
  });

  const buckets = [
    { name: 'packages', docs: packagesDocs },
    { name: 'plans', docs: plansDocs },
    { name: 'subscription_packages', docs: subDocs },
    { name: 'app_packages', docs: appPkgDocs },
  ];

  let chosenItems = [];
  let chosenSource = 'defaults';
  for (let i = 0; i < buckets.length; i += 1) {
    if (buckets[i].docs.length > 0) {
      chosenSource = buckets[i].name;
      chosenItems = buckets[i].docs.map(function (docEntry) {
        return parsePackageFields(docEntry.id, docEntry.data, usdRate);
      });
      break;
    }
  }
  if (chosenItems.length === 0 && cfgPackages.length > 0) {
    chosenItems = cfgPackages;
    chosenSource = 'app_config';
  }

  const finalRaw = chosenItems.length > 0 ? chosenItems : buildDefaultPackagesList(usdRate);
  const activeItems = finalRaw
    .filter(function (p) { return p.active; })
    .sort(function (a, b) {
      return a.sortOrder - b.sortOrder || a.priceBdt - b.priceBdt || a.durationDays - b.durationDays;
    });

  const payload = {
    items: activeItems,
    nagadNumber: nagadNumber,
    bkashNumber: bkashNumber,
    binancePayId: binancePayId,
    usdRate: usdRate,
    isLiveSynced: chosenItems.length > 0,
    sourceName: chosenSource,
  };
  await chrome.storage.local.set({ [STORAGE_KEYS.PACKAGES]: payload });
  return payload;
}

async function redeemActivationCode(rawCode, cardPackage) {
  await ensureStateLoaded();
  if (!authState || !authState.uid) throw new Error('Sign in first.');
  const cleanCode = String(rawCode || '').trim();
  if (!/^[a-zA-Z0-9_-]{2,64}$/.test(cleanCode)) {
    throw new Error('Enter a valid secret activation code.');
  }
  if (!cardPackage || !cardPackage.packageType) {
    throw new Error('Invalid target package.');
  }

  const idToken = await ensureFreshIdToken();
  const serverNow = await fetchTrueServerTimeMs(idToken, authState.uid);

  const codeResp = await authedFetch(CFG.FIRESTORE_BASE_URL + '/activation_codes/' + encodeURIComponent(cleanCode));
  if (codeResp.status === 404) {
    throw new Error('Invalid activation code.');
  }
  if (!codeResp.ok) {
    throw new Error('Could not verify activation code (' + codeResp.status + ').');
  }
  const codeJson = await codeResp.json();
  const cData = decodeFirestoreFields(codeJson.fields || {});
  const isActive = cData.active === true;
  const maxUses = typeof cData.maxUses === 'number' ? cData.maxUses : 1;
  const usedCount = typeof cData.usedCount === 'number' ? cData.usedCount : 0;
  const targetPackage = String(cData.targetPackage || '').trim();

  if (!isActive || (maxUses !== -1 && usedCount >= maxUses)) {
    throw new Error('This activation code is expired or reached maximum uses.');
  }
  if (
    targetPackage.toLowerCase() !== 'any' &&
    targetPackage.toLowerCase() !== String(cardPackage.packageType).toLowerCase() &&
    targetPackage.toLowerCase() !== String(cardPackage.id).toLowerCase()
  ) {
    throw new Error('This code is only valid for the "' + targetPackage + '" package.');
  }

  const userResp = await authedFetch(CFG.FIRESTORE_BASE_URL + '/users/' + authState.uid);
  if (!userResp.ok) throw new Error('User record missing.');
  const userJson = await userResp.json();
  const uData = decodeFirestoreFields(userJson.fields || {});

  const codeDays = typeof cData.durationDays === 'number' && cData.durationDays > 0 ? cData.durationDays : null;
  const durationDays =
    targetPackage.toLowerCase() === 'any'
      ? Number(cardPackage.durationDays) || codeDays || 15
      : codeDays || Number(cardPackage.durationDays) || 15;
  const resolvedPlan =
    targetPackage.toLowerCase() === 'any' ? String(cardPackage.packageType) : targetPackage;

  const currExpMs = parseEpochMs(uData.expiresAt);
  const baseMs = currExpMs && currExpMs > serverNow ? currExpMs : serverNow;
  const expiresAtMs = Math.min(
    baseMs + durationDays * 86400000,
    serverNow + 365 * 86400000
  );

  const nextUsedCount = usedCount + 1;
  const nextActive = maxUses === -1 || nextUsedCount < maxUses;

  const commitResp = await authedFetch(CFG.FIRESTORE_COMMIT_URL, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      writes: [
        {
          update: {
            name: firestoreDocPath('activation_codes/' + cleanCode),
            fields: {
              usedCount: { integerValue: String(nextUsedCount) },
              active: { booleanValue: Boolean(nextActive) },
            },
          },
          updateMask: { fieldPaths: ['usedCount', 'active'] },
          currentDocument: codeJson.updateTime ? { updateTime: codeJson.updateTime } : { exists: true },
        },
        {
          update: {
            name: firestoreDocPath('users/' + authState.uid),
            fields: {
              planType: { stringValue: resolvedPlan },
              expiresAt: { timestampValue: new Date(expiresAtMs).toISOString() },
              activatedCode: { stringValue: cleanCode },
            },
          },
          updateMask: { fieldPaths: ['planType', 'expiresAt', 'activatedCode'] },
        },
      ],
    }),
  });

  if (!commitResp.ok) {
    const errText = await commitResp.text().catch(function () { return ''; });
    throw new Error('Activation failed: ' + (errText || commitResp.status));
  }

  await verifyLicenseWithServer(false);
  await addLog('Activation code redeemed! Plan: ' + resolvedPlan + ' (' + durationDays + ' days)', 'ok');
  return { ok: true, planType: resolvedPlan, durationDays: durationDays, expiresAtMs: expiresAtMs };
}

async function submitNagadBkashPayment(params) {
  await ensureStateLoaded();
  if (!authState || !authState.uid) throw new Error('Sign in first.');

  const cleanNumber = String(params.senderNumber || '').trim();
  const cleanTrx = String(params.trxId || '').trim().toUpperCase();
  const pkg = params.pkg;
  const method = params.method === 'bKash' ? 'bKash' : 'Nagad';

  if (!/^01\d{9}$/.test(cleanNumber)) {
    throw new Error('Sender number must be a valid 11-digit BD number starting with 01.');
  }
  if (!/^[A-Z0-9_-]{4,64}$/.test(cleanTrx)) {
    throw new Error('Transaction ID (TrxID) must be 4-64 alphanumeric characters.');
  }
  if (!pkg || !pkg.packageType) throw new Error('Package missing.');

  const idToken = await ensureFreshIdToken();
  const serverNow = await fetchTrueServerTimeMs(idToken, authState.uid);

  const trxCheckResp = await authedFetch(
    CFG.FIRESTORE_BASE_URL + '/used_trx_ids/' + encodeURIComponent(cleanTrx)
  );
  if (trxCheckResp.status === 200) {
    throw new Error('This Transaction ID (TrxID) has already been submitted.');
  }

  const reqId = generateDeviceId('req');
  const createdIso = new Date(serverNow - 1000).toISOString();
  const amountBdt = Math.max(1, Math.round(Number(pkg.priceBdt || 50)));
  const amountUsd = Number(Number(pkg.priceUsd || amountBdt / 125).toFixed(2));
  const amountCents = Math.max(1, Math.round(Number(pkg.usdCents || amountUsd * 100)));
  const durationDays = Math.max(1, Math.min(365, Math.round(Number(pkg.durationDays || 15))));

  const commitResp = await authedFetch(CFG.FIRESTORE_COMMIT_URL, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      writes: [
        {
          update: {
            name: firestoreDocPath('used_trx_ids/' + cleanTrx),
            fields: {
              uid: { stringValue: authState.uid },
              createdAt: { timestampValue: createdIso },
            },
          },
          currentDocument: { exists: false },
        },
        {
          update: {
            name: firestoreDocPath('payment_requests/' + reqId),
            fields: {
              uid: { stringValue: authState.uid },
              userEmail: { stringValue: authState.email || '' },
              packageType: { stringValue: String(pkg.packageType) },
              amount: { integerValue: String(amountBdt) },
              amountBdt: { integerValue: String(amountBdt) },
              amountUsd: { doubleValue: amountUsd },
              amountCents: { integerValue: String(amountCents) },
              durationDays: { integerValue: String(durationDays) },
              paymentMethod: { stringValue: method },
              senderNumber: { stringValue: cleanNumber },
              trxId: { stringValue: cleanTrx },
              status: { stringValue: 'pending' },
              createdAt: { timestampValue: createdIso },
            },
          },
          currentDocument: { exists: false },
        },
      ],
    }),
  });

  if (!commitResp.ok) {
    const errText = await commitResp.text().catch(function () { return ''; });
    throw new Error('Payment submission failed: ' + (errText || commitResp.status));
  }

  await verifyLicenseWithServer(true);
  await addLog(method + ' payment submitted (TrxID: ' + cleanTrx + '). Waiting for Admin approval.', 'info');
  return { ok: true, requestId: reqId };
}

async function submitBinancePayment(params) {
  await ensureStateLoaded();
  if (!authState || !authState.uid) throw new Error('Sign in first.');

  const cleanSender = String(params.senderBinanceId || '').trim();
  const screenshot = String(params.screenshotBase64 || '');
  const receiverId = String(params.binanceReceiverId || '919132377').trim();
  const pkg = params.pkg;

  if (cleanSender.length < 2 || cleanSender.length > 100) {
    throw new Error('Please enter your valid Binance ID / Order ID.');
  }
  if (!screenshot || screenshot.length < 20 || screenshot.length > 220000) {
    throw new Error('Please attach a valid payment screenshot (< 150KB).');
  }
  if (!pkg || !pkg.packageType) throw new Error('Package missing.');

  const idToken = await ensureFreshIdToken();
  const serverNow = await fetchTrueServerTimeMs(idToken, authState.uid);

  const reqId = generateDeviceId('req');
  const createdIso = new Date(serverNow - 1000).toISOString();
  const amountBdt = Math.max(1, Math.round(Number(pkg.priceBdt || 50)));
  const amountUsd = Number(Number(pkg.priceUsd || amountBdt / 125).toFixed(2));
  const amountCents = Math.max(1, Math.round(Number(pkg.usdCents || amountUsd * 100)));
  const durationDays = Math.max(1, Math.min(365, Math.round(Number(pkg.durationDays || 15))));

  const commitResp = await authedFetch(CFG.FIRESTORE_COMMIT_URL, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      writes: [
        {
          update: {
            name: firestoreDocPath('payment_requests/' + reqId),
            fields: {
              uid: { stringValue: authState.uid },
              userEmail: { stringValue: authState.email || '' },
              packageType: { stringValue: String(pkg.packageType) },
              durationDays: { integerValue: String(durationDays) },
              amount: { integerValue: String(amountBdt) },
              amountBdt: { integerValue: String(amountBdt) },
              amountUsd: { doubleValue: amountUsd },
              amountCents: { integerValue: String(amountCents) },
              paymentMethod: { stringValue: 'Binance' },
              binanceReceiverId: { stringValue: receiverId },
              senderBinanceId: { stringValue: cleanSender },
              screenshotBase64: { stringValue: screenshot },
              status: { stringValue: 'pending' },
              createdAt: { timestampValue: createdIso },
            },
          },
          currentDocument: { exists: false },
        },
      ],
    }),
  });

  if (!commitResp.ok) {
    const errText = await commitResp.text().catch(function () { return ''; });
    throw new Error('Binance submission failed: ' + (errText || commitResp.status));
  }

  await verifyLicenseWithServer(true);
  await addLog('Binance Pay screenshot submitted. Waiting for Admin approval.', 'info');
  return { ok: true, requestId: reqId };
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

async function activateSilentKeepAliveAudio() {
  // Always enable native tab-level non-muted micro-audio + MediaSession on main tabs (works natively on Kiwi/Mises Android + Desktop)
  const fallbackTabs = [runtimeState.ytMainTabId, runtimeState.surfMainTabId];
  for (let i = 0; i < fallbackTabs.length; i += 1) {
    if (fallbackTabs[i]) {
      sendTabMessageSafe(fallbackTabs[i], { type: 'START_TAB_KEEPALIVE' });
    }
  }
  const offOk = await ensureOffscreenDocument();
  if (offOk) {
    try {
      await chrome.runtime.sendMessage({ type: 'OFFSCREEN_START_KEEPALIVE' });
      return true;
    } catch (_e) {}
  }
  return false;
}

async function deactivateSilentKeepAliveAudio() {
  try {
    await chrome.runtime.sendMessage({ type: 'OFFSCREEN_STOP_KEEPALIVE' });
  } catch (_e) {}
  const fallbackTabs = [runtimeState.ytMainTabId, runtimeState.surfMainTabId];
  for (let i = 0; i < fallbackTabs.length; i += 1) {
    if (fallbackTabs[i]) {
      sendTabMessageSafe(fallbackTabs[i], { type: 'STOP_TAB_KEEPALIVE' });
    }
  }
}

function startKeepAliveLoop() {
  activateSilentKeepAliveAudio().catch(function () {});
  if (keepAliveIntervalId) return;
  keepAliveIntervalId = setInterval(function () {
    if (!runtimeState.running) {
      stopKeepAliveLoop();
      return;
    }
    activateSilentKeepAliveAudio().catch(function () {});
    runtimeState.lastHeartbeatMs = Date.now();
    persistRuntime();
  }, 15000);
}

function stopKeepAliveLoop() {
  if (keepAliveIntervalId) {
    clearInterval(keepAliveIntervalId);
    keepAliveIntervalId = null;
  }
  deactivateSilentKeepAliveAudio().catch(function () {});
}

// ---------------- Tab & Visibility Shield Helpers ----------------

async function pinTabAlive(tabId) {
  if (!tabId) return;
  try {
    await chrome.tabs.update(tabId, { autoDiscardable: false });
  } catch (_e) {}
}

// ONLY inject visibility spoof on youtube.com (ytViewerTabId) — NEVER on aviso.bz!
async function injectVisibilityShield(tabId) {
  if (!tabId || !chrome.scripting) return;
  try {
    const tab = await chrome.tabs.get(tabId);
    const u = (tab && (tab.url || tab.pendingUrl)) || '';
    if (u.indexOf('aviso.bz') !== -1) {
      return;
    }
  } catch (_e) {}
  const shieldFn = function () {
    if (window.__avisoVisibilityShieldApplied) return;
    window.__avisoVisibilityShieldApplied = true;
    try {
      Object.defineProperty(document, 'hidden', { configurable: true, get: function () { return false; } });
      Object.defineProperty(document, 'visibilityState', { configurable: true, get: function () { return 'visible'; } });
      Object.defineProperty(document, 'webkitHidden', { configurable: true, get: function () { return false; } });
      document.hasFocus = function () { return true; };
    } catch (_e) {}
    ['visibilitychange', 'webkitvisibilitychange', 'pagehide', 'blur', 'freeze'].forEach(function (evtName) {
      document.addEventListener(
        evtName,
        function (ev) {
          ev.stopImmediatePropagation();
        },
        true
      );
      window.addEventListener(
        evtName,
        function (ev) {
          ev.stopImmediatePropagation();
        },
        true
      );
    });
    try {
      const vids = document.querySelectorAll('video');
      for (let i = 0; i < vids.length; i += 1) {
        vids[i].muted = true;
      }
    } catch (_e2) {}
  };
  try {
    await chrome.scripting.executeScript({
      target: { tabId: tabId, allFrames: false },
      world: 'MAIN',
      func: shieldFn,
    });
  } catch (_e) {}
  try {
    await chrome.scripting.executeScript({
      target: { tabId: tabId, allFrames: false },
      world: 'ISOLATED',
      func: shieldFn,
    });
  } catch (_e2) {}
}

async function getOrOpenMainTab(existingTabId, targetUrl) {
  const isSurfTarget = targetUrl.indexOf('tasks-surf') !== -1;
  const pathPart = isSurfTarget ? 'tasks-surf' : 'tasks-youtube';

  function needsRedirect(url) {
    if (!url || url.indexOf('aviso.bz/' + pathPart) === -1) return true;
    if (!isSurfTarget && /tab=(?:lik|sub|exp)/i.test(url)) return true;
    return false;
  }

  if (existingTabId) {
    try {
      const tab = await chrome.tabs.get(existingTabId);
      if (tab && tab.id) {
        await pinTabAlive(tab.id);
        if (needsRedirect(tab.url || '')) {
          await chrome.tabs.update(tab.id, { url: targetUrl });
          await waitForTabComplete(tab.id, 12000);
        }
        await ensureAvisoContentScript(tab.id);
        return tab.id;
      }
    } catch (_e) {}
  }

  const allTabs = await chrome.tabs.query({});
  const match = allTabs.find(function (t) {
    return t.url && t.url.indexOf('aviso.bz/' + pathPart) !== -1;
  });
  if (match && match.id) {
    await pinTabAlive(match.id);
    if (needsRedirect(match.url || '')) {
      await chrome.tabs.update(match.id, { url: targetUrl });
      await waitForTabComplete(match.id, 12000);
    }
    await ensureAvisoContentScript(match.id);
    return match.id;
  }

  const created = await chrome.tabs.create({ url: targetUrl, active: false });
  await pinTabAlive(created.id);
  await waitForTabComplete(created.id, 12000);
  await ensureAvisoContentScript(created.id);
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

async function ensureAvisoContentScript(tabId) {
  if (!tabId) return false;
  const ping = await sendTabMessageSafe(tabId, { type: 'AVISO_PING' });
  if (ping && ping.ok) return true;
  if (!chrome.scripting) return false;
  try {
    await chrome.scripting.executeScript({
      target: { tabId: tabId, allFrames: false },
      files: ['content-aviso.js'],
    });
    try {
      await chrome.scripting.executeScript({
        target: { tabId: tabId, allFrames: false },
        files: ['content-captcha.js'],
      });
    } catch (_capErr) {}
    await sleep(120);
    return true;
  } catch (_e) {
    return false;
  }
}

async function sendAvisoCommand(tabId, payload) {
  let resp = await sendTabMessageSafe(tabId, payload);
  if (resp) return resp;
  const injected = await ensureAvisoContentScript(tabId);
  if (!injected) return null;
  resp = await sendTabMessageSafe(tabId, payload);
  return resp;
}

async function waitForAvisoRowsReady(tabId, mode, maxWaitMs) {
  if (!tabId || !chrome.scripting) {
    await sleep(500);
    return { ready: true, reason: 'no_scripting' };
  }
  const deadline = Date.now() + (maxWaitMs || 6000);
  let settledPolls = 0;

  while (Date.now() < deadline && runtimeState.running) {
    try {
      const results = await chrome.scripting.executeScript({
        target: { tabId: tabId, allFrames: false },
        args: [mode],
        func: function (scanMode) {
          if (document.readyState !== 'complete') {
            return { ready: false, complete: false };
          }
          const bodyTxt = ((document.body && document.body.innerText) || '').toLowerCase();
          if (
            bodyTxt.indexOf('404') !== -1 &&
            (bodyTxt.indexOf('страница не найдена') !== -1 || bodyTxt.indexOf('not found') !== -1)
          ) {
            return { ready: true, reason: '404' };
          }
          const href = window.location.href.toLowerCase();
          if (scanMode === 'youtube' && /tab=(?:lik|sub|exp)/.test(href)) {
            return { ready: true, reason: 'filtered_tab' };
          }

          const btns = document.querySelectorAll('a, button, span[onclick], div[onclick], input[type="button"]');
          for (let b = 0; b < btns.length; b += 1) {
            const bt = (btns[b].innerText || btns[b].value || '').replace(/\s+/g, ' ').trim();
            if (/подтвердить\s+просмотр|confirm\s+viewing|подтвердить\s+лайк|confirm\s+like|продолжить\s+просмотр|continue\s+viewing|начать\s+просмотр|начать\s+выполнение|start\s+execution/i.test(bt)) {
              const r = btns[b].getBoundingClientRect();
              if (r.width > 1 && r.height > 1) {
                return { ready: true, reason: 'action_btn' };
              }
            }
          }

          const tokens =
            scanMode === 'surfing'
              ? ['просмотр сайта', 'view website', 'view site']
              : ['просмотр видеоролика', 'watch the video', 'поставить лайк', 'like it'];
          const nodes = document.querySelectorAll('span, div, td, p, small, b, strong');
          for (let i = 0; i < nodes.length; i += 1) {
            const t = (nodes[i].innerText || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!t || t.length > 90) continue;
            for (let k = 0; k < tokens.length; k += 1) {
              if (t.indexOf(tokens[k]) !== -1) {
                const rect = nodes[i].getBoundingClientRect();
                if (rect.width > 1 && rect.height > 1) {
                  return { ready: true, reason: 'rows_visible' };
                }
              }
            }
          }

          return { ready: false, complete: true };
        },
      });

      const first = results && results[0] && results[0].result;
      if (first && first.ready) {
        return first;
      }
      if (first && first.complete) {
        settledPolls += 1;
        if (settledPolls >= 3) {
          return { ready: true, reason: 'settled_empty' };
        }
      }
    } catch (_e) {}
    await sleep(250);
  }
  return { ready: false, reason: 'timeout' };
}

async function safeRemoveTab(tabId) {
  if (!tabId) return;
  try {
    await chrome.tabs.remove(tabId);
  } catch (_e) {}
}

async function snapshotTabIds() {
  const map = new Set();
  try {
    const tabs = await chrome.tabs.query({});
    tabs.forEach(function (t) {
      if (t && t.id) map.add(t.id);
    });
  } catch (_e) {}
  return map;
}

async function detectNewOpenedTab(beforeSet, openerTabId, timeoutMs) {
  const deadline = Date.now() + (timeoutMs || 6000);
  while (Date.now() < deadline) {
    try {
      const tabs = await chrome.tabs.query({});
      for (let i = 0; i < tabs.length; i += 1) {
        const t = tabs[i];
        if (t && t.id && !beforeSet.has(t.id) && t.id !== openerTabId) {
          const u = t.pendingUrl || t.url || '';
          if (!u || u === 'about:blank' || !/^(?:chrome|edge|kiwi|chrome-extension):/i.test(u)) {
            return t.id;
          }
        }
      }
    } catch (_e) {}
    await sleep(200);
  }
  return null;
}

async function clickWatchIntermediateStartButton(tabId) {
  if (!tabId || !chrome.scripting) return { clicked: false, requiredSeconds: 0 };
  try {
    const res = await chrome.scripting.executeScript({
      target: { tabId: tabId, allFrames: true },
      func: function () {
        function isVis(el) {
          if (!el || !el.getBoundingClientRect) return false;
          const r = el.getBoundingClientRect();
          if (r.width <= 1 || r.height <= 1) return false;
          const s = window.getComputedStyle(el);
          return s.display !== 'none' && s.visibility !== 'hidden' && s.opacity !== '0';
        }
        function parseRequiredSeconds() {
          const txt = ((document.body && document.body.innerText) || '').replace(/\s+/g, ' ').trim();
          if (!txt) return 0;
          const ctxMin = txt.match(
            /(?:for\s+at\s+least|at\s+least|не\s+менее|минимум(?:\s+на)?)\s+(\d+(?:[.,]\d+)?)\s*(?:minutes?|mins?|мин(?:ут[аыу]?)?)\b/i
          );
          if (ctxMin) {
            const mVal = parseFloat(ctxMin[1].replace(',', '.'));
            if (mVal > 0 && mVal <= 120) return Math.round(mVal * 60);
          }
          const ctxSec = txt.match(
            /(?:for\s+at\s+least|at\s+least|не\s+менее|минимум(?:\s+на)?)\s+(\d+)\s*(?:seconds?|secs?|сек(?:унд[аыу]?)?)\b/i
          );
          if (ctxSec) {
            const sVal = parseInt(ctxSec[1], 10);
            if (sVal > 0 && sVal <= 7200) return sVal;
          }
          const anyMin = txt.match(/\b(\d+(?:[.,]\d+)?)\s*(?:minutes?|mins?|минуты|минуту|минута|минут)\b/i);
          if (anyMin) {
            const mVal2 = parseFloat(anyMin[1].replace(',', '.'));
            if (mVal2 > 0 && mVal2 <= 120) return Math.round(mVal2 * 60);
          }
          const anySec = txt.match(/\b(\d+)\s*(?:seconds?|secs?|секунды|секунду|секунда|секунд)\b/i);
          if (anySec) {
            const sVal2 = parseInt(anySec[1], 10);
            if (sVal2 > 0 && sVal2 <= 7200) return sVal2;
          }
          return 0;
        }
        function tapEl(el) {
          el.dataset.avisoStartClicked = '1';
          try { el.scrollIntoView({ block: 'center', inline: 'nearest' }); } catch (_e) {}
          const r = el.getBoundingClientRect();
          const cx = r.left + r.width / 2;
          const cy = r.top + r.height / 2;
          ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click'].forEach(function (evName) {
            try {
              const Ctor = evName.indexOf('pointer') === 0 ? PointerEvent : MouseEvent;
              el.dispatchEvent(
                new Ctor(evName, { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy, button: 0 })
              );
            } catch (_e2) {
              if (evName === 'click' && typeof el.click === 'function') el.click();
            }
          });
          try {
            if (typeof el.click === 'function') el.click();
          } catch (_e3) {}
        }

        const candidates = document.querySelectorAll(
          'a, button, input[type="button"], input[type="submit"], [role="button"], .btn, div.btn, span.btn, span[onclick], div[onclick], span.button, div.button'
        );
        const patterns = [
          /начать\s+просмотр/i,
          /start\s+watching/i,
          /start\s+viewing/i,
          /приступить\s+к\s+просмотру/i,
          /начать\s+выполнение/i,
          /start\s+execution/i,
        ];
        for (let i = 0; i < candidates.length; i += 1) {
          const el = candidates[i];
          if (!isVis(el) || (el.dataset && el.dataset.avisoStartClicked === '1')) continue;
          const txt = (el.innerText || el.value || el.textContent || '').replace(/\s+/g, ' ').trim();
          if (!txt || txt.length > 90) continue;
          if (/отказаться|refuse|жалоба|report|скрыть|hide|инструкция|instruction|подтвердить|confirm/i.test(txt)) {
            continue;
          }
          for (let p = 0; p < patterns.length; p += 1) {
            if (patterns[p].test(txt)) {
              const requiredSeconds = parseRequiredSeconds();
              tapEl(el);
              return { clicked: true, label: txt, requiredSeconds: requiredSeconds };
            }
          }
        }
        return { clicked: false, requiredSeconds: 0 };
      },
    });
    if (Array.isArray(res)) {
      for (let i = 0; i < res.length; i += 1) {
        if (res[i] && res[i].result && res[i].result.clicked) {
          return res[i].result;
        }
      }
    }
    return { clicked: false, requiredSeconds: 0 };
  } catch (_e) {
    return { clicked: false, requiredSeconds: 0 };
  }
}

async function waitForYouTubeViewerLoaded(viewerTabId, timeoutMs) {
  let activeViewerTabId = viewerTabId;
  let detectedRequiredSec = 0;
  const deadline = Date.now() + (timeoutMs || 15000);
  let lastStartAttemptAt = 0;

  while (Date.now() < deadline && runtimeState.running) {
    try {
      const tab = await chrome.tabs.get(activeViewerTabId);
      const u = (tab && (tab.url || tab.pendingUrl)) || '';
      if (u && u !== 'about:blank' && u.indexOf('aviso.bz/go') === -1 && /youtube\.com|youtu\.be/i.test(u)) {
        return { loaded: true, viewerTabId: activeViewerTabId, requiredSeconds: detectedRequiredSec };
      }

      if (u && u !== 'about:blank' && tab.status === 'complete' && Date.now() - lastStartAttemptAt >= 700) {
        lastStartAttemptAt = Date.now();
        const beforeStartTabs = await snapshotTabIds();
        const clickRes = await clickWatchIntermediateStartButton(activeViewerTabId);
        if (clickRes && clickRes.clicked) {
          if (clickRes.requiredSeconds > detectedRequiredSec) {
            detectedRequiredSec = clickRes.requiredSeconds;
          }
          await addLog(
            '[YT] Clicked "' +
              (clickRes.label || 'Start Watching') +
              '"' +
              (detectedRequiredSec > 0 ? ' (read required duration: ' + detectedRequiredSec + 's)' : '') +
              '.',
            'info'
          );
          const spawnedTabId = await detectNewOpenedTab(beforeStartTabs, activeViewerTabId, 2000);
          if (spawnedTabId && spawnedTabId !== activeViewerTabId) {
            const oldInterId = activeViewerTabId;
            activeViewerTabId = spawnedTabId;
            await safeRemoveTab(oldInterId);
            await chrome.tabs.update(activeViewerTabId, { active: true }).catch(function () {});
            continue;
          }
        }
      }
    } catch (_e) {
      return { loaded: false, viewerTabId: activeViewerTabId, requiredSeconds: detectedRequiredSec };
    }
    await sleep(250);
  }
  return { loaded: false, viewerTabId: activeViewerTabId, requiredSeconds: detectedRequiredSec };
}

async function forcePlayYouTubeMainWorld(viewerTabId) {
  if (!viewerTabId || !chrome.scripting) return;
  try {
    await chrome.scripting.executeScript({
      target: { tabId: viewerTabId, allFrames: false },
      world: 'MAIN',
      func: function () {
        const video = document.querySelector('video');
        if (video) {
          video.muted = true;
          if (!video.paused && !video.ended && video.readyState >= 2) {
            return { ok: true, alreadyPlaying: true };
          }
        }
        const mp = document.getElementById('movie_player');
        if (mp) {
          try { if (typeof mp.mute === 'function') mp.mute(); } catch (_e) {}
          try { if (typeof mp.playVideo === 'function') mp.playVideo(); } catch (_e) {}
        }
        if (video) {
          try {
            video.muted = true;
            const p = video.play();
            if (p && typeof p.catch === 'function') p.catch(function () {});
          } catch (_e2) {}
        }

        const stillPaused = !video || video.paused || video.ended || video.readyState < 2;
        if (!stillPaused) {
          return { ok: true, startedByApi: true };
        }

        function isVis(el) {
          if (!el || !el.getBoundingClientRect) return false;
          const r = el.getBoundingClientRect();
          if (r.width <= 1 || r.height <= 1) return false;
          const s = window.getComputedStyle(el);
          return s.display !== 'none' && s.visibility !== 'hidden' && s.opacity !== '0';
        }

        function tapEl(el) {
          const r = el.getBoundingClientRect();
          const cx = r.left + r.width / 2;
          const cy = r.top + r.height / 2;
          ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click'].forEach(function (evName) {
            try {
              const Ctor = evName.indexOf('pointer') === 0 ? PointerEvent : MouseEvent;
              el.dispatchEvent(
                new Ctor(evName, { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy, button: 0 })
              );
            } catch (_e) {
              if (evName === 'click' && typeof el.click === 'function') el.click();
            }
          });
        }

        const candidates = [
          document.querySelector('.ytp-large-play-button'),
          document.querySelector('.ytp-play-button[data-title-no-tooltip="Play"]'),
          document.querySelector('.ytp-play-button[aria-label*="Play" i]'),
          document.querySelector('.ytp-play-button[aria-label*="Воспроизвести" i]'),
          document.querySelector('.ytp-play-button'),
          document.querySelector('button[aria-label*="Play" i]'),
          document.querySelector('button[aria-label*="Воспроизвести" i]'),
          document.querySelector('.ytm-player-controls-overlay button'),
          document.querySelector('.player-controls-content button'),
          mp,
          video,
        ];
        for (let i = 0; i < candidates.length; i += 1) {
          const c = candidates[i];
          if (!c || !isVis(c)) continue;
          const lbl = ((c.getAttribute && (c.getAttribute('aria-label') || c.getAttribute('title'))) || '').toLowerCase();
          if (lbl && (lbl.indexOf('pause') !== -1 || lbl.indexOf('пауза') !== -1)) {
            continue;
          }
          tapEl(c);
          return { ok: true, clickedCandidate: i };
        }
        return { ok: false };
      },
    });
  } catch (_e) {}
}

async function clearAvisoCacheOnly() {
  try {
    if (chrome.browsingData && chrome.browsingData.remove) {
      await chrome.browsingData.remove(
        { origins: ['https://aviso.bz'] },
        { cache: true, cacheStorage: true }
      );
    }
  } catch (_e) {}
}

async function updateFloatingCountdownPill(tabId, opts) {
  if (!tabId || !chrome.scripting) return;
  const payload = opts || {};
  const status = String(payload.status || 'WATCHING');
  const label = String(payload.label || status);
  const elapsedSec = Math.max(0, Number(payload.elapsedSec) || 0);
  const targetSec = Math.max(0, Number(payload.targetSec) || 0);
  const remainingSec = Math.max(0, Number(payload.remainingSec) || 0);
  const counterText = String(payload.counterText || (targetSec > 0 ? Math.floor(elapsedSec) + 's / ' + Math.round(targetSec) + 's' : 'Preparing...'));

  try {
    await chrome.scripting.executeScript({
      target: { tabId: tabId, allFrames: false },
      args: [status, label, elapsedSec, targetSec, remainingSec, counterText],
      func: function (st, lbl, elSec, tgtSec, remSec, cntText) {
        if (!document.body) return;

        // Inject keyframes & widget base styles once per document (Trusted Types safe)
        if (!document.getElementById('aviso-pro-pill-styles')) {
          const styleEl = document.createElement('style');
          styleEl.id = 'aviso-pro-pill-styles';
          styleEl.textContent =
            '@keyframes avisoProPulse{0%,100%{transform:scale(1);opacity:1;}50%{transform:scale(1.38);opacity:0.55;}}' +
            '@keyframes avisoProShimmer{0%{background-position:0% 50%;}100%{background-position:200% 50%;}}';
          (document.head || document.documentElement).appendChild(styleEl);
        }

        let pill = document.getElementById('aviso-pro-countdown-pill');
        if (!pill || !pill.querySelector('#aviso-pro-ring-prog')) {
          if (pill && pill.parentNode) pill.parentNode.removeChild(pill);

          pill = document.createElement('div');
          pill.id = 'aviso-pro-countdown-pill';
          pill.style.cssText =
            'position:fixed;top:12px;right:12px;z-index:2147483647;pointer-events:none;' +
            'background:rgba(10,6,22,0.90);backdrop-filter:blur(12px);-webkit-backdrop-filter:blur(12px);' +
            'border:1px solid rgba(168,85,247,0.55);border-radius:16px;' +
            'box-shadow:0 8px 28px rgba(124,58,237,0.35);' +
            'padding:10px 14px 12px;min-width:196px;max-width:280px;overflow:hidden;' +
            'display:flex;align-items:center;gap:11px;' +
            'font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;color:#f8fafc;';

          // 40px x 40px SVG Ring wrapper
          const ringWrap = document.createElement('div');
          ringWrap.style.cssText =
            'position:relative;width:40px;height:40px;flex-shrink:0;display:flex;align-items:center;justify-content:center;';

          const svgNs = 'http://www.w3.org/2000/svg';
          const svg = document.createElementNS(svgNs, 'svg');
          svg.setAttribute('width', '40');
          svg.setAttribute('height', '40');
          svg.setAttribute('viewBox', '0 0 40 40');
          svg.style.display = 'block';

          const defs = document.createElementNS(svgNs, 'defs');
          const grad = document.createElementNS(svgNs, 'linearGradient');
          grad.setAttribute('id', 'avisoProPillGrad');
          grad.setAttribute('x1', '0%');
          grad.setAttribute('y1', '0%');
          grad.setAttribute('x2', '100%');
          grad.setAttribute('y2', '100%');
          const stop1 = document.createElementNS(svgNs, 'stop');
          stop1.setAttribute('offset', '0%');
          stop1.setAttribute('stop-color', '#A855F7');
          const stop2 = document.createElementNS(svgNs, 'stop');
          stop2.setAttribute('offset', '100%');
          stop2.setAttribute('stop-color', '#EC4899');
          grad.appendChild(stop1);
          grad.appendChild(stop2);
          defs.appendChild(grad);
          svg.appendChild(defs);

          const trackCircle = document.createElementNS(svgNs, 'circle');
          trackCircle.setAttribute('cx', '20');
          trackCircle.setAttribute('cy', '20');
          trackCircle.setAttribute('r', '16');
          trackCircle.setAttribute('fill', 'none');
          trackCircle.setAttribute('stroke', 'rgba(168,85,247,0.18)');
          trackCircle.setAttribute('stroke-width', '3.5');
          svg.appendChild(trackCircle);

          const progCircle = document.createElementNS(svgNs, 'circle');
          progCircle.id = 'aviso-pro-ring-prog';
          progCircle.setAttribute('cx', '20');
          progCircle.setAttribute('cy', '20');
          progCircle.setAttribute('r', '16');
          progCircle.setAttribute('fill', 'none');
          progCircle.setAttribute('stroke', 'url(#avisoProPillGrad)');
          progCircle.setAttribute('stroke-width', '3.5');
          progCircle.setAttribute('stroke-linecap', 'round');
          progCircle.setAttribute('stroke-dasharray', '100.53');
          progCircle.setAttribute('stroke-dashoffset', '100.53');
          progCircle.setAttribute('transform', 'rotate(-90 20 20)');
          progCircle.style.transition = 'stroke-dashoffset 0.35s cubic-bezier(0.4, 0, 0.2, 1)';
          svg.appendChild(progCircle);
          ringWrap.appendChild(svg);

          const ringSec = document.createElement('span');
          ringSec.id = 'aviso-pro-ring-sec';
          ringSec.style.cssText =
            'position:absolute;inset:0;display:flex;align-items:center;justify-content:center;' +
            'font-family:ui-monospace,SFMono-Regular,Menlo,monospace;font-size:11px;font-weight:800;color:#ffffff;';
          ringSec.textContent = '00s';
          ringWrap.appendChild(ringSec);
          pill.appendChild(ringWrap);

          // Right text info column
          const infoCol = document.createElement('div');
          infoCol.style.cssText = 'display:flex;flex-direction:column;gap:3px;min-width:0;flex:1;';

          const statusRow = document.createElement('div');
          statusRow.style.cssText = 'display:flex;align-items:center;gap:6px;';

          const dot = document.createElement('span');
          dot.id = 'aviso-pro-dot';
          dot.style.cssText =
            'width:7px;height:7px;border-radius:999px;flex-shrink:0;' +
            'animation:avisoProPulse 1.3s ease-in-out infinite;';
          statusRow.appendChild(dot);

          const statusLbl = document.createElement('span');
          statusLbl.id = 'aviso-pro-status-lbl';
          statusLbl.style.cssText =
            'font-size:10px;font-weight:800;letter-spacing:0.45px;text-transform:uppercase;white-space:nowrap;';
          statusRow.appendChild(statusLbl);
          infoCol.appendChild(statusRow);

          const counterLbl = document.createElement('div');
          counterLbl.id = 'aviso-pro-counter-lbl';
          counterLbl.style.cssText =
            'font-family:ui-monospace,SFMono-Regular,Menlo,monospace;font-size:12px;font-weight:700;color:#e9d5ff;white-space:nowrap;';
          infoCol.appendChild(counterLbl);

          pill.appendChild(infoCol);

          // Bottom 3px shimmer progress bar
          const barTrack = document.createElement('div');
          barTrack.style.cssText =
            'position:absolute;left:0;right:0;bottom:0;height:3px;background:rgba(168,85,247,0.16);overflow:hidden;';
          const barFill = document.createElement('div');
          barFill.id = 'aviso-pro-bar-fill';
          barFill.style.cssText =
            'height:100%;width:0%;' +
            'background:linear-gradient(90deg,#7c3aed,#a855f7,#ec4899,#a855f7);' +
            'background-size:200% 100%;' +
            'animation:avisoProShimmer 1.8s linear infinite;' +
            'transition:width 0.35s cubic-bezier(0.4, 0, 0.2, 1);';
          barTrack.appendChild(barFill);
          pill.appendChild(barTrack);

          document.body.appendChild(pill);
        }

        // Smoothly mutate existing widget nodes without destroying SVG transitions
        const CIRCUMFERENCE = 100.53096;
        const ratio = tgtSec > 0 ? Math.max(0, Math.min(1, elSec / tgtSec)) : 0;
        const dashOffset = (CIRCUMFERENCE * (1 - ratio)).toFixed(2);
        const pct = Math.min(100, Math.round(ratio * 100));

        const progCircleEl = pill.querySelector('#aviso-pro-ring-prog');
        const ringSecEl = pill.querySelector('#aviso-pro-ring-sec');
        const dotEl = pill.querySelector('#aviso-pro-dot');
        const statusLblEl = pill.querySelector('#aviso-pro-status-lbl');
        const counterLblEl = pill.querySelector('#aviso-pro-counter-lbl');
        const barFillEl = pill.querySelector('#aviso-pro-bar-fill');

        if (progCircleEl) {
          progCircleEl.setAttribute('stroke-dashoffset', dashOffset);
        }
        if (ringSecEl) {
          ringSecEl.textContent = tgtSec > 0 ? String(Math.ceil(remSec)).padStart(2, '0') + 's' : '...';
        }

        let dotColor = '#10B981';
        let lblColor = '#6EE7B7';
        let borderColor = 'rgba(168, 85, 247, 0.55)';
        if (st === 'PAUSED') {
          dotColor = '#F59E0B';
          lblColor = '#FCD34D';
          borderColor = 'rgba(245, 158, 11, 0.60)';
        } else if (st === 'AD') {
          dotColor = '#38BDF8';
          lblColor = '#BAE6FD';
          borderColor = 'rgba(56, 189, 248, 0.60)';
        } else if (st === 'CONFIRMING' || st === 'WAITING') {
          dotColor = '#A855F7';
          lblColor = '#E9D5FF';
        }

        pill.style.borderColor = borderColor;
        if (dotEl) {
          dotEl.style.backgroundColor = dotColor;
          dotEl.style.boxShadow = '0 0 8px ' + dotColor;
        }
        if (statusLblEl) {
          statusLblEl.style.color = lblColor;
          statusLblEl.textContent = lbl;
        }
        if (counterLblEl) {
          counterLblEl.textContent = cntText;
        }
        if (barFillEl) {
          barFillEl.style.width = pct + '%';
        }
      },
    });
  } catch (_e) {}
}

// ---------------- Sequential YouTube Video -> Surfing Engine ----------------

async function wakeBackgroundMainTab(tabId) {
  if (!tabId || !chrome.scripting) return;
  try {
    await chrome.scripting.executeScript({
      target: { tabId: tabId, allFrames: false },
      func: function () {
        window.__avisoWakeTs = Date.now();
        return document.readyState;
      },
    });
  } catch (_e) {}
}

async function returnToAvisoMainTab(preferredTabId, viewerTabIdToClose, pathPart) {
  const safePath = pathPart || 'tasks-youtube';
  const fallbackUrl = safePath === 'tasks-surf' ? CFG.AVISO_SURF_URL : CFG.AVISO_YOUTUBE_URL;

  if (viewerTabIdToClose && viewerTabIdToClose !== preferredTabId) {
    await safeRemoveTab(viewerTabIdToClose);
  }

  let targetTabId = null;
  if (preferredTabId) {
    try {
      const tab = await chrome.tabs.get(preferredTabId);
      const u = (tab && (tab.url || tab.pendingUrl)) || '';
      if (tab && tab.id && u.indexOf('aviso.bz') !== -1) {
        targetTabId = tab.id;
      }
    } catch (_e) {}
  }

  if (!targetTabId) {
    try {
      const allTabs = await chrome.tabs.query({});
      const exact = allTabs.find(function (t) {
        const u = (t && (t.url || t.pendingUrl)) || '';
        return u.indexOf('aviso.bz/' + safePath) !== -1;
      });
      const anyAviso =
        exact ||
        allTabs.find(function (t) {
          const u = (t && (t.url || t.pendingUrl)) || '';
          return u.indexOf('aviso.bz/') !== -1 && u.indexOf('/go/') === -1;
        });
      if (anyAviso && anyAviso.id) {
        targetTabId = anyAviso.id;
      }
    } catch (_e) {}
  }

  if (!targetTabId) {
    const created = await chrome.tabs.create({ url: fallbackUrl, active: true }).catch(function () {
      return null;
    });
    if (created && created.id) {
      targetTabId = created.id;
      await waitForTabComplete(targetTabId, 8000);
    }
  }

  if (!targetTabId) return preferredTabId || null;

  for (let attempt = 0; attempt < 5; attempt += 1) {
    try {
      await chrome.tabs.update(targetTabId, {
        active: true,
        highlighted: true,
        autoDiscardable: false,
      });
    } catch (_e) {
      try {
        await chrome.tabs.update(targetTabId, { active: true });
      } catch (_e2) {}
    }
    await sleep(120);
    try {
      const checkTab = await chrome.tabs.get(targetTabId);
      if (checkTab && checkTab.active) {
        if (checkTab.status !== 'complete') {
          await waitForTabComplete(targetTabId, 6000);
        }
        break;
      }
    } catch (_e) {}
  }

  await ensureAvisoContentScript(targetTabId);
  return targetTabId;
}

async function directClickConfirmOnTab(tabId, likeOnly) {
  if (!tabId || !chrome.scripting) return { clicked: false };
  try {
    const res = await chrome.scripting.executeScript({
      target: { tabId: tabId, allFrames: true },
      args: [Boolean(likeOnly)],
      func: function (onlyLikeFlag) {
        function isVis(el) {
          if (!el || !el.getBoundingClientRect) return false;
          const r = el.getBoundingClientRect();
          if (r.width <= 1 || r.height <= 1) return false;
          const s = window.getComputedStyle(el);
          return s.display !== 'none' && s.visibility !== 'hidden' && s.opacity !== '0';
        }
        const bodyTxt = ((document.body && document.body.innerText) || '').toLowerCase();
        if (bodyTxt.indexOf('задача выполнена') !== -1 || bodyTxt.indexOf('task completed') !== -1) {
          return { clicked: true, completed: true };
        }
        const els = document.querySelectorAll(
          'a, button, input[type="button"], input[type="submit"], [role="button"], .btn, div.btn, span.btn, span[onclick], div[onclick], span.button, div.button'
        );
        const patterns = onlyLikeFlag
          ? [/подтвердить\s+лайк/i, /confirm\s+like/i]
          : [
              /подтвердить\s+просмотр/i,
              /confirm\s+view(?:ing)?/i,
              /подтвердить\s+лайк/i,
              /confirm\s+like/i,
              /подтвердить\s+выполнение/i,
              /^подтвердить$/i,
              /^проверить$/i,
            ];
        for (let i = 0; i < els.length; i += 1) {
          const el = els[i];
          if (!isVis(el) || (el.dataset && el.dataset.avisoClicked === '1')) continue;
          const t = (el.innerText || el.value || el.textContent || '').replace(/\s+/g, ' ').trim();
          if (!t || t.length > 90) continue;
          if (/отказаться|refuse|жалоба|report|скрыть|hide|инструкция|instruction/i.test(t)) continue;
          for (let p = 0; p < patterns.length; p += 1) {
            if (patterns[p].test(t)) {
              el.dataset.avisoClicked = '1';
              try { el.scrollIntoView({ block: 'center', inline: 'nearest' }); } catch (_e) {}
              try {
                if (typeof el.click === 'function') {
                  el.click();
                  return { clicked: true };
                }
              } catch (_e2) {}
              el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: window }));
              return { clicked: true };
            }
          }
        }
        return { clicked: false };
      },
    });
    if (Array.isArray(res)) {
      for (let i = 0; i < res.length; i += 1) {
        if (res[i] && res[i].result && res[i].result.clicked) {
          return res[i].result;
        }
      }
    }
    return { clicked: false };
  } catch (_e) {
    return { clicked: false };
  }
}

async function checkMainTabConfirmState(mainTabId) {
  if (!mainTabId || !chrome.scripting) return { confirmButtonReady: false, remainingSec: null };
  try {
    const res = await chrome.scripting.executeScript({
      target: { tabId: mainTabId, allFrames: true },
      func: function () {
        function isVis(el) {
          if (!el || !el.getBoundingClientRect) return false;
          const r = el.getBoundingClientRect();
          if (r.width <= 1 || r.height <= 1) return false;
          const s = window.getComputedStyle(el);
          return s.display !== 'none' && s.visibility !== 'hidden' && s.opacity !== '0';
        }
        const bodyTxt = ((document.body && document.body.innerText) || '').toLowerCase();
        if (bodyTxt.indexOf('задача выполнена') !== -1 || bodyTxt.indexOf('task completed') !== -1) {
          return { confirmButtonReady: false, alreadyCompleted: true, stuckMessage: false, remainingSec: 0 };
        }
        const remMatch = bodyTxt.match(/(?:осталось|left|remaining)\s*:?\s*(\d+)\s*(?:сек|sec)/i);
        const remainingSec = remMatch ? parseInt(remMatch[1], 10) : null;
        const els = document.querySelectorAll(
          'a, button, input[type="button"], input[type="submit"], [role="button"], .btn, div.btn, span.btn, span[onclick], div[onclick], span.button, div.button'
        );
        for (let i = 0; i < els.length; i += 1) {
          const el = els[i];
          if (!isVis(el)) continue;
          const t = (el.innerText || el.value || el.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
          if (!t || t.length > 90) continue;
          if (/отказаться|refuse|жалоба|report|скрыть|hide|инструкция|instruction/.test(t)) continue;
          if (
            t.indexOf('подтвердить просмотр') !== -1 ||
            /confirm\s+view(?:ing)?/.test(t) ||
            t.indexOf('подтвердить лайк') !== -1 ||
            t.indexOf('confirm like') !== -1 ||
            t.indexOf('подтвердить выполнение') !== -1 ||
            t === 'подтвердить' ||
            t === 'проверить'
          ) {
            return { confirmButtonReady: true, alreadyCompleted: false, stuckMessage: false, remainingSec: 0 };
          }
        }
        const stuck =
          bodyTxt.indexOf('задание не завершено') !== -1 ||
          bodyTxt.indexOf('продолжить просмотр') !== -1 ||
          bodyTxt.indexOf('continue viewing') !== -1;
        return {
          confirmButtonReady: false,
          alreadyCompleted: false,
          stuckMessage: stuck,
          remainingSec: remainingSec,
        };
      },
    });
    if (Array.isArray(res)) {
      for (let i = 0; i < res.length; i += 1) {
        const r = res[i] && res[i].result;
        if (r && (r.confirmButtonReady || r.alreadyCompleted)) return r;
      }
      if (res[0] && res[0].result) return res[0].result;
    }
    return { confirmButtonReady: false, remainingSec: null };
  } catch (_e) {
    return { confirmButtonReady: false, remainingSec: null };
  }
}

async function clickLikeIntermediateButton(tabId, isInterTab) {
  if (!tabId || !chrome.scripting) return { clicked: false };
  try {
    const res = await chrome.scripting.executeScript({
      target: { tabId: tabId, allFrames: false },
      args: [Boolean(isInterTab)],
      func: function (interPageFlag) {
        function isVis(el) {
          if (!el || !el.getBoundingClientRect) return false;
          const r = el.getBoundingClientRect();
          if (r.width <= 1 || r.height <= 1) return false;
          const s = window.getComputedStyle(el);
          return s.display !== 'none' && s.visibility !== 'hidden' && s.opacity !== '0';
        }
        function clickEl(el) {
          el.dataset.avisoClicked = '1';
          try { el.scrollIntoView({ block: 'center', inline: 'nearest' }); } catch (_e) {}
          if (typeof el.click === 'function') {
            el.click();
            return true;
          }
          el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: window }));
          return true;
        }

        const isGoLikePage = interPageFlag || window.location.href.toLowerCase().indexOf('youtube-start-like') !== -1 || window.location.href.toLowerCase().indexOf('/go/') !== -1;
        const els = document.querySelectorAll('a, button, input[type="button"], input[type="submit"], span[onclick], div[onclick], span.button, div.button');

        // Priority A: "Начать выполнение" / "Start execution"
        for (let i = 0; i < els.length; i += 1) {
          const el = els[i];
          if (!isVis(el) || (el.dataset && el.dataset.avisoClicked === '1')) continue;
          const t = (el.innerText || el.value || el.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
          if (!t || t.length > 80) continue;
          if (/отказаться|refuse|жалоба|report|скрыть|hide|инструкция|instruction|подтвердить|confirm/.test(t)) continue;
          if (/начать\s+выполнение|start\s+execution|приступить\s+к\s+выполнению/.test(t)) {
            clickEl(el);
            return { clicked: true, kind: 'start_exec' };
          }
        }

        // Priority B: Blue "Поставить лайк" / "Put like" / "Like" button (on youtube-start-like or inline action panel)
        for (let j = 0; j < els.length; j += 1) {
          const el2 = els[j];
          if (!isVis(el2) || (el2.dataset && el2.dataset.avisoClicked === '1')) continue;
          if (el2.closest && el2.closest('.tabs, .nav-tabs, [role="tablist"], .tasks-nav, .filter')) continue;
          const t2 = (el2.innerText || el2.value || el2.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
          if (!t2 || t2.length > 60) continue;
          if (/отказаться|refuse|жалоба|report|скрыть|hide|инструкция|instruction|подтвердить|confirm/.test(t2)) continue;
          const looksLikeButton =
            isGoLikePage ||
            el2.tagName === 'BUTTON' ||
            el2.tagName === 'INPUT' ||
            (el2.className && /btn|button|go-link|start/i.test(String(el2.className)));
          if (!looksLikeButton) continue;
          if (/^(?:поставить\s+лайк|put\s+like|like\s+video|like\s+it|like)$/i.test(t2)) {
            clickEl(el2);
            return { clicked: true, kind: 'put_like' };
          }
        }

        return { clicked: false };
      },
    });
    return (res && res[0] && res[0].result) || { clicked: false };
  } catch (_e) {
    return { clicked: false };
  }
}

async function clickYouTubeLikeButtonMainWorld(viewerTabId, checkOnly) {
  if (!viewerTabId || !chrome.scripting) return { found: false, pressed: false };
  try {
    const res = await chrome.scripting.executeScript({
      target: { tabId: viewerTabId, allFrames: false },
      world: 'MAIN',
      args: [Boolean(checkOnly)],
      func: function (verifyOnlyFlag) {
        function isVis(el) {
          if (!el || !el.getBoundingClientRect) return false;
          const r = el.getBoundingClientRect();
          if (r.width <= 1 || r.height <= 1) return false;
          const s = window.getComputedStyle(el);
          return s.display !== 'none' && s.visibility !== 'hidden' && s.opacity !== '0';
        }

        function findLeftLikeButton() {
          const prioritySelectors = [
            'ytd-segmented-like-dislike-button-renderer like-button-view-model button',
            'ytm-slim-video-action-bar-renderer like-button-view-model button',
            'like-button-view-model button',
            '#segmented-like-button button',
          ];
          for (let i = 0; i < prioritySelectors.length; i += 1) {
            const btn = document.querySelector(prioritySelectors[i]);
            if (btn && isVis(btn) && !(btn.closest && btn.closest('dislike-button-view-model, #segmented-dislike-button'))) {
              return btn;
            }
          }

          const allBtns = document.querySelectorAll('button');
          for (let j = 0; j < allBtns.length; j += 1) {
            const b = allBtns[j];
            if (!isVis(b)) continue;
            if (b.closest && b.closest('dislike-button-view-model, #segmented-dislike-button')) continue;
            const aria = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('title') || '')).toLowerCase();
            if (!aria) continue;
            if (aria.indexOf('dislike') !== -1 || aria.indexOf('не нравится') !== -1) continue;
            if (aria.indexOf('like') !== -1 || aria.indexOf('нравится') !== -1) {
              return b;
            }
          }
          return null;
        }

        const likeBtn = findLeftLikeButton();
        if (!likeBtn) {
          return { found: false, pressed: false };
        }

        const alreadyPressed = likeBtn.getAttribute('aria-pressed') === 'true';
        if (verifyOnlyFlag || alreadyPressed) {
          return { found: true, pressed: alreadyPressed, alreadyLiked: alreadyPressed, clicked: false };
        }

        try {
          likeBtn.scrollIntoView({ block: 'center', inline: 'nearest' });
        } catch (_e) {}

        const rect = likeBtn.getBoundingClientRect();
        const cx = rect.left + rect.width / 2;
        const cy = rect.top + rect.height / 2;
        ['pointerdown', 'mousedown', 'pointerup', 'mouseup'].forEach(function (evName) {
          try {
            const Ctor = evName.indexOf('pointer') === 0 ? PointerEvent : MouseEvent;
            likeBtn.dispatchEvent(
              new Ctor(evName, { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy, button: 0 })
            );
          } catch (_e2) {}
        });
        try {
          if (typeof likeBtn.click === 'function') {
            likeBtn.click();
          } else {
            likeBtn.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy, button: 0 }));
          }
        } catch (_e3) {}

        return { found: true, pressed: likeBtn.getAttribute('aria-pressed') === 'true', alreadyLiked: false, clicked: true };
      },
    });
    return (res && res[0] && res[0].result) || { found: false, pressed: false };
  } catch (_e) {
    return { found: false, pressed: false };
  }
}

async function skipAdOnLikeViewerIfAny(viewerTabId, maxWaitMs) {
  const deadline = Date.now() + (maxWaitMs || 20000);
  while (runtimeState.running && settingsState.ytEnabled && Date.now() < deadline) {
    try {
      const res = await chrome.scripting.executeScript({
        target: { tabId: viewerTabId, allFrames: false },
        func: function () {
          function isVis(el) {
            if (!el || !el.getBoundingClientRect) return false;
            const r = el.getBoundingClientRect();
            if (r.width <= 1 || r.height <= 1) return false;
            const s = window.getComputedStyle(el);
            return s.display !== 'none' && s.visibility !== 'hidden' && s.opacity !== '0';
          }
          function tap(el) {
            const r = el.getBoundingClientRect();
            const cx = r.left + r.width / 2;
            const cy = r.top + r.height / 2;
            ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click'].forEach(function (evName) {
              try {
                const Ctor = evName.indexOf('pointer') === 0 ? PointerEvent : MouseEvent;
                el.dispatchEvent(new Ctor(evName, { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy, button: 0 }));
              } catch (_e) {
                if (evName === 'click' && typeof el.click === 'function') el.click();
              }
            });
          }
          const v = document.querySelector('video');
          if (v) {
            v.muted = true;
            if (v.paused) v.play().catch(function () {});
          }
          const adShowing = Boolean(
            document.querySelector(
              '.html5-video-player.ad-showing, .html5-video-player.ad-interrupting, .ytp-ad-player-overlay, .ytp-ad-preview-container'
            )
          );
          if (!adShowing) {
            return { adShowing: false };
          }
          const skipSelectors = [
            '.ytp-skip-ad-button',
            '.ytp-ad-skip-button',
            '.ytp-ad-skip-button-modern',
            '.ytp-ad-skip-button-container button',
            'button[id^="skip-button"]',
            '[class*="skip-ad"]',
          ];
          for (let s = 0; s < skipSelectors.length; s += 1) {
            const btn = document.querySelector(skipSelectors[s]);
            if (btn && isVis(btn)) {
              tap(btn);
              break;
            }
          }
          const allB = document.querySelectorAll('button, div[role="button"]');
          for (let b = 0; b < allB.length; b += 1) {
            const txt = (allB[b].innerText || '').trim();
            if (/^(skip|skip ad|skip ads|пропустить|пропустить рекламу|skip\s*▶)$/i.test(txt) && isVis(allB[b])) {
              tap(allB[b]);
              break;
            }
          }
          return { adShowing: true };
        },
      });
      const r = res && res[0] && res[0].result;
      if (r && !r.adShowing) {
        return true;
      }
      updateFloatingCountdownPill(viewerTabId, {
        status: 'AD',
        label: 'SKIPPING AD',
        elapsedSec: 0,
        targetSec: 0,
        remainingSec: 0,
        counterText: 'Skipping Ad...',
      });
    } catch (_e) {
      return false;
    }
    await sleep(500);
  }
  return false;
}

async function executeYouTubeLikeTask(mainTabId, beforeTabs, scanResp) {
  await addLog('[YT LIKE] Clicked Like task: "' + (scanResp.title || 'Like Video') + '"', 'info');
  runtimeState.activeTaskLabel = 'Like: ' + (scanResp.title || 'Like Video');
  runtimeState.ytPlaybackState = 'WAITING';
  runtimeState.lastHeartbeatMs = Date.now();
  await persistRuntime();
  broadcastStatus();

  // 200ms fast poller (up to 5s + extra 3s if intermediate put_like clicked)
  let interTabId = null;
  let viewerTabId = null;
  let putLikeClickedAt = 0;
  let fallbackUsed = false;
  const startedPollAt = Date.now();

  while (runtimeState.running && settingsState.ytEnabled) {
    const elapsed = Date.now() - startedPollAt;
    const maxBudget = putLikeClickedAt > 0 ? Math.max(5000, putLikeClickedAt - startedPollAt + 4000) : 5000;
    if (elapsed >= maxBudget) break;

    try {
      const tabs = await chrome.tabs.query({});
      for (let i = 0; i < tabs.length; i += 1) {
        const t = tabs[i];
        if (!t || !t.id || t.id === mainTabId || beforeTabs.has(t.id)) continue;
        const u = t.pendingUrl || t.url || '';
        if (/youtube\.com|youtu\.be/i.test(u) && u.indexOf('aviso.bz/go') === -1) {
          viewerTabId = t.id;
          break;
        }
        if (!interTabId && (!u || u === 'about:blank' || /aviso\.bz/i.test(u))) {
          interTabId = t.id;
        }
      }
      if (!viewerTabId && interTabId) {
        try {
          const iTab = await chrome.tabs.get(interTabId);
          const iu = (iTab && (iTab.url || iTab.pendingUrl)) || '';
          if (/youtube\.com|youtu\.be/i.test(iu) && iu.indexOf('aviso.bz/go') === -1) {
            viewerTabId = interTabId;
            interTabId = null;
          }
        } catch (_e) {
          interTabId = null;
        }
      }
      if (!viewerTabId) {
        try {
          const mTab = await chrome.tabs.get(mainTabId);
          const mu = (mTab && (mTab.url || mTab.pendingUrl)) || '';
          if (/youtube\.com|youtu\.be/i.test(mu) && mu.indexOf('aviso.bz/go') === -1) {
            viewerTabId = mainTabId;
          }
        } catch (_e) {}
      }
    } catch (_e) {}

    if (viewerTabId) break;

    if (interTabId) {
      await chrome.tabs.update(interTabId, { active: true }).catch(function () {});
      const interRes = await clickLikeIntermediateButton(interTabId, true);
      if (interRes && interRes.clicked && interRes.kind === 'put_like') {
        putLikeClickedAt = Date.now();
      }
    } else {
      const mainRes = await clickLikeIntermediateButton(mainTabId, false);
      if (mainRes && mainRes.clicked && mainRes.kind === 'put_like') {
        putLikeClickedAt = Date.now();
      } else if (!fallbackUsed && elapsed >= 1400) {
        fallbackUsed = true;
        await sendAvisoCommand(mainTabId, { type: 'FALLBACK_CLICK_LINK' });
      }
    }

    await sleep(200);
  }

  if (!viewerTabId) {
    await addLog('[YT LIKE] YouTube video tab did not open; reloading Aviso queue cleanly.', 'warn');
    if (interTabId && interTabId !== mainTabId) await safeRemoveTab(interTabId);
    await clearAvisoCacheOnly();
    await chrome.tabs.reload(mainTabId, { bypassCache: true }).catch(function () {});
    await waitForTabComplete(mainTabId, 10000);
    await waitForAvisoRowsReady(mainTabId, 'youtube', 6000);
    return 'RETRY';
  }

  runtimeState.ytViewerTabId = viewerTabId !== mainTabId ? viewerTabId : null;
  await pinTabAlive(viewerTabId);
  await pinTabAlive(mainTabId);

  if (viewerTabId !== mainTabId) {
    await chrome.tabs.update(viewerTabId, { active: true }).catch(function () {});
  }
  await waitForYouTubeViewerLoaded(viewerTabId, 12000);
  await waitForTabComplete(viewerTabId, 8000);
  await injectVisibilityShield(viewerTabId);

  updateFloatingCountdownPill(viewerTabId, {
    status: 'WAITING',
    label: 'LIKE TASK',
    elapsedSec: 0,
    targetSec: 0,
    remainingSec: 0,
    counterText: 'Loading Video...',
  });

  // Wait 2.5s for YouTube page load & action bar hydration
  await sleep(2500);
  await forcePlayYouTubeMainWorld(viewerTabId);
  await skipAdOnLikeViewerIfAny(viewerTabId, 20000);

  if (!runtimeState.running || !settingsState.ytEnabled) {
    if (viewerTabId !== mainTabId) await safeRemoveTab(viewerTabId);
    if (interTabId && interTabId !== mainTabId && interTabId !== viewerTabId) await safeRemoveTab(interTabId);
    runtimeState.ytViewerTabId = null;
    await persistRuntime();
    return 'STOPPED';
  }

  updateFloatingCountdownPill(viewerTabId, {
    status: 'WATCHING',
    label: 'CLICKING LIKE',
    elapsedSec: 1,
    targetSec: 3,
    remainingSec: 2,
    counterText: 'Clicking Thumbs Up...',
  });

  // Attempt 1: Click left Like thumbs-up button in MAIN world
  let likeState = await clickYouTubeLikeButtonMainWorld(viewerTabId, false);
  await sleep(1500);
  let verifyState = await clickYouTubeLikeButtonMainWorld(viewerTabId, true);

  // Retry once if aria-pressed !== 'true'
  if (!verifyState.pressed) {
    likeState = await clickYouTubeLikeButtonMainWorld(viewerTabId, false);
    await sleep(1500);
    verifyState = await clickYouTubeLikeButtonMainWorld(viewerTabId, true);
  }

  const likedOk = Boolean(verifyState.pressed || likeState.alreadyLiked || likeState.clicked);
  if (likedOk) {
    updateFloatingCountdownPill(viewerTabId, {
      status: 'WATCHING',
      label: 'LIKED',
      elapsedSec: 3,
      targetSec: 3,
      remainingSec: 0,
      counterText: 'Waiting 2s before confirm...',
    });
    await addLog('[YT LIKE] Thumbs-up Like ' + (verifyState.pressed ? 'verified (aria-pressed=true).' : 'clicked.'), 'ok');
    await sleep(2000);
  } else {
    await addLog('[YT LIKE] Like button not found on YouTube page.', 'warn');
  }

  // Keep viewerTabId open, silently poll mainTabId every 300ms (up to 8s) for "Подтвердить лайк" / "Confirm like"
  runtimeState.ytPlaybackState = 'CONFIRMING';
  await persistRuntime();
  broadcastStatus();

  if (viewerTabId === mainTabId) {
    try {
      await chrome.tabs.goBack(mainTabId);
      await waitForTabComplete(mainTabId, 8000);
    } catch (_e) {}
  } else {
    const confirmPollDeadline = Date.now() + 8000;
    while (runtimeState.running && settingsState.ytEnabled && Date.now() < confirmPollDeadline) {
      updateFloatingCountdownPill(viewerTabId, {
        status: 'CONFIRMING',
        label: 'CONFIRMING LIKE',
        elapsedSec: 3,
        targetSec: 3,
        remainingSec: 0,
        counterText: 'Checking Aviso Confirm...',
      });
      const bgCheck = await checkMainTabConfirmState(mainTabId);
      if (bgCheck.confirmButtonReady || bgCheck.alreadyCompleted) break;
      await sleep(300);
    }
  }

  if (interTabId && interTabId !== mainTabId && interTabId !== viewerTabId) {
    await safeRemoveTab(interTabId);
    interTabId = null;
  }

  // Close viewer tab first & reliably return to ytMainTabId to click "Подтвердить лайк"
  let activeMainTabId = mainTabId;
  if (viewerTabId === mainTabId) {
    for (let b = 0; b < 3; b += 1) {
      try {
        const t = await chrome.tabs.get(mainTabId);
        if (t && t.url && t.url.indexOf('aviso.bz') !== -1) break;
        await chrome.tabs.goBack(mainTabId);
        await waitForTabComplete(mainTabId, 6000);
      } catch (_e) {
        break;
      }
    }
    activeMainTabId = await returnToAvisoMainTab(mainTabId, null, 'tasks-youtube');
  } else {
    activeMainTabId = await returnToAvisoMainTab(mainTabId, viewerTabId, 'tasks-youtube');
  }
  runtimeState.ytMainTabId = activeMainTabId;
  runtimeState.ytViewerTabId = null;
  await sleep(200);

  let confirmed = false;
  const clickDeadline = Date.now() + 6000;
  while (runtimeState.running && settingsState.ytEnabled && Date.now() < clickDeadline) {
    const cRes = await sendAvisoCommand(activeMainTabId, { type: 'TRY_CLICK_CONFIRM_ONCE', likeOnly: true });
    if (cRes && cRes.clicked) {
      confirmed = true;
      if (cRes.balance) runtimeState.balance = cRes.balance;
      break;
    }
    const cResAny = await sendAvisoCommand(activeMainTabId, { type: 'TRY_CLICK_CONFIRM_ONCE' });
    if (cResAny && cResAny.clicked) {
      confirmed = true;
      if (cResAny.balance) runtimeState.balance = cResAny.balance;
      break;
    }
    const directRes = await directClickConfirmOnTab(activeMainTabId, false);
    if (directRes && directRes.clicked) {
      confirmed = true;
      break;
    }
    await sleep(250);
  }

  await sleep(2500);
  try {
    const checkRes = await sendAvisoCommand(activeMainTabId, { type: 'CHECK_CONFIRM_COMPLETION' });
    if (checkRes && checkRes.balance) runtimeState.balance = checkRes.balance;
  } catch (_e) {}

  runtimeState.ytViewerTabId = null;
  runtimeState.ytPlaybackState = 'IDLE';
  mainTabId = activeMainTabId;

  if (confirmed) {
    runtimeState.ytCount += 1;
    await addLog('[YT LIKE] Like confirmed! Total YT: ' + runtimeState.ytCount, 'ok');
  } else {
    await addLog('[YT LIKE] Confirm button missing; refusing/refreshing Aviso cleanly.', 'warn');
    await sendAvisoCommand(mainTabId, { type: 'REFUSE_ACTIVE_TASK' });
    await sleep(500);
  }

  await clearAvisoCacheOnly();
  await chrome.tabs.reload(mainTabId, { bypassCache: true }).catch(function () {});
  await waitForTabComplete(mainTabId, 10000);
  await waitForAvisoRowsReady(mainTabId, 'youtube', 6000);
  runtimeState.lastHeartbeatMs = Date.now();
  await persistRuntime();
  broadcastStatus();
  return 'DONE_LIKE';
}

async function executeOneYouTubeStep(watchOnly, skipDoubleReload) {
  if (runtimeState.ytViewerTabId) {
    await safeRemoveTab(runtimeState.ytViewerTabId);
    runtimeState.ytViewerTabId = null;
    await persistRuntime();
  }

  const mainTabId = await getOrOpenMainTab(runtimeState.ytMainTabId, CFG.AVISO_YOUTUBE_URL);
  runtimeState.ytMainTabId = mainTabId;
  runtimeState.currentMode = 'youtube';
  await pinTabAlive(mainTabId);
  await chrome.tabs.update(mainTabId, { active: true }).catch(function () {});
  await waitForAvisoRowsReady(mainTabId, 'youtube', 6000);
  activateSilentKeepAliveAudio().catch(function () {});

  const beforeTabs = await snapshotTabIds();
  let scanResp = await sendAvisoCommand(mainTabId, { type: 'SCAN_OR_START_YT', watchOnly: Boolean(watchOnly) });

  if (!scanResp) {
    await clearAvisoCacheOnly();
    await chrome.tabs.reload(mainTabId, { bypassCache: true }).catch(function () {});
    await waitForTabComplete(mainTabId, 4000);
    await sleep(300);
    return 'RETRY';
  }

  if (scanResp.balance) {
    runtimeState.balance = scanResp.balance;
  }

  if (scanResp.redirected) {
    await waitForTabComplete(mainTabId, 4000);
    await waitForAvisoRowsReady(mainTabId, 'youtube', 4000);
    return 'RETRY';
  }

  if (scanResp.action === 'CONFIRMED_ORPHAN') {
    runtimeState.ytCount += 1;
    await addLog('Confirmed pending orphan YouTube task (' + (scanResp.orphanKind || 'watch') + ').', 'ok');
    await sleep(1500);
    await clearAvisoCacheOnly();
    await chrome.tabs.reload(mainTabId, { bypassCache: true }).catch(function () {});
    await waitForTabComplete(mainTabId, 10000);
    await waitForAvisoRowsReady(mainTabId, 'youtube', 6000);
    await persistRuntime();
    broadcastStatus();
    return scanResp.orphanKind === 'like' ? 'DONE_LIKE' : 'DONE_ONE';
  }

  if (scanResp.action === 'REFUSED_STUCK') {
    await addLog('[YT] Refused stuck incomplete task to unblock queue.', 'warn');
    await sleep(800);
    await clearAvisoCacheOnly();
    await chrome.tabs.reload(mainTabId, { bypassCache: true }).catch(function () {});
    await waitForTabComplete(mainTabId, 8000);
    return 'RETRY';
  }

  // Verify 0 tasks cleanly without blocking fast search mode
  if (scanResp.action === 'NONE_AVAILABLE') {
    if (skipDoubleReload) {
      return 'SWITCH_TO_SURFING';
    }
    await addLog(
      '[YT] Scan 1 found 0 Watch Video & 0 Like tasks (badge=' +
        (scanResp.badgeCount !== null && scanResp.badgeCount !== undefined ? scanResp.badgeCount : 'n/a') +
        '). Clearing cache & hard-reloading to verify...',
      'info'
    );
    await clearAvisoCacheOnly();
    await chrome.tabs.reload(mainTabId, { bypassCache: true }).catch(function () {});
    await waitForTabComplete(mainTabId, 4000);
    await sleep(250);
    await waitForAvisoRowsReady(mainTabId, 'youtube', 2000);

    const beforeTabsRetry = await snapshotTabIds();
    const scanResp2 = await sendAvisoCommand(mainTabId, { type: 'SCAN_OR_START_YT', watchOnly: Boolean(watchOnly) });
    if (scanResp2 && scanResp2.balance) runtimeState.balance = scanResp2.balance;
    if (scanResp2 && scanResp2.redirected) {
      await waitForTabComplete(mainTabId, 6000);
      await waitForAvisoRowsReady(mainTabId, 'youtube', 6000);
      return 'RETRY';
    }
    if (scanResp2 && scanResp2.action === 'CONFIRMED_ORPHAN') {
      runtimeState.ytCount += 1;
      await addLog('Confirmed pending orphan YouTube task on verify scan.', 'ok');
      await sleep(1500);
      await clearAvisoCacheOnly();
      await chrome.tabs.reload(mainTabId, { bypassCache: true }).catch(function () {});
      await waitForTabComplete(mainTabId, 10000);
      await persistRuntime();
      broadcastStatus();
      return scanResp2.orphanKind === 'like' ? 'DONE_LIKE' : 'DONE_ONE';
    }
    if (scanResp2 && scanResp2.action === 'REFUSED_STUCK') {
      await sleep(800);
      await clearAvisoCacheOnly();
      await chrome.tabs.reload(mainTabId, { bypassCache: true }).catch(function () {});
      await waitForTabComplete(mainTabId, 8000);
      return 'RETRY';
    }
    if (scanResp2 && (scanResp2.action === 'STARTED_WATCH' || scanResp2.action === 'STARTED_LIKE')) {
      scanResp = scanResp2;
      beforeTabsRetry.forEach(function (id) {
        if (!beforeTabs.has(id)) beforeTabs.add(id);
      });
    } else {
      return 'SWITCH_TO_SURFING';
    }
  }

  if (scanResp.action === 'STARTED_LIKE') {
    return await executeYouTubeLikeTask(mainTabId, beforeTabs, scanResp);
  }

  if (scanResp.action === 'STARTED_WATCH') {
    const tariffSec = Number(scanResp.tariffSeconds) || 15;
    let targetSec = tariffSec + 3;
    await addLog(
      '[YT] Found & clicked video task: "' + (scanResp.title || 'Video') + '" (' + tariffSec + 's)',
      'info'
    );

    let viewerTabId = await detectNewOpenedTab(beforeTabs, mainTabId, scanResp.verifiedInline ? 4500 : 1200);
    if (!viewerTabId) {
      const beforeMainStart = await snapshotTabIds();
      const mainStartRes = await clickWatchIntermediateStartButton(mainTabId);
      if (mainStartRes && mainStartRes.clicked) {
        if (mainStartRes.requiredSeconds > 0 && mainStartRes.requiredSeconds + 3 > targetSec) {
          targetSec = mainStartRes.requiredSeconds + 3;
        }
        await addLog(
          '[YT] Clicked "' +
            (mainStartRes.label || 'Start Watching') +
            '" on main tab' +
            (mainStartRes.requiredSeconds > 0 ? ' (read duration: ' + mainStartRes.requiredSeconds + 's)' : '') +
            '.',
          'info'
        );
        viewerTabId = await detectNewOpenedTab(beforeMainStart, mainTabId, 4500);
      }
    }
    if (!viewerTabId && !scanResp.verifiedInline) {
      const beforeTabs2 = await snapshotTabIds();
      await sendAvisoCommand(mainTabId, { type: 'FALLBACK_CLICK_LINK' });
      viewerTabId = await detectNewOpenedTab(beforeTabs2, mainTabId, 4500);
    }

    // Single-tab navigation fallback if no new tab was spawned
    if (!viewerTabId) {
      try {
        const curTab = await chrome.tabs.get(mainTabId);
        if (curTab && curTab.url && /youtube\.com|youtu\.be/i.test(curTab.url)) {
          viewerTabId = mainTabId;
        }
      } catch (_e) {}
    }

    if (!viewerTabId) {
      await addLog('[YT] Video tab did not open; re-checking Aviso page...', 'warn');
      await sleep(800);
      return 'RETRY';
    }

    runtimeState.ytTargetSec = targetSec;
    runtimeState.ytWatchedSec = 0;
    runtimeState.ytLastVideoTime = -1;
    runtimeState.ytPlaybackState = 'WAITING';
    runtimeState.activeTaskLabel = 'Watch: ' + (scanResp.title || 'Video') + ' (' + targetSec + 's)';
    runtimeState.ytViewerTabId = viewerTabId !== mainTabId ? viewerTabId : null;
    runtimeState.lastHeartbeatMs = Date.now();
    await persistRuntime();
    broadcastStatus();

    await pinTabAlive(viewerTabId);
    await pinTabAlive(mainTabId);

    // Keep ytMainTabId genuinely hidden in background (NO visibility spoof on aviso.bz!)
    // and activate the window.open'd ytViewerTabId (with visibility spoof on youtube.com only)
    if (viewerTabId !== mainTabId) {
      await chrome.tabs.update(viewerTabId, { active: true }).catch(function () {});
      const loadRes = await waitForYouTubeViewerLoaded(viewerTabId, 15000);
      if (loadRes && loadRes.requiredSeconds > 0 && loadRes.requiredSeconds + 3 > targetSec) {
        targetSec = loadRes.requiredSeconds + 3;
        runtimeState.ytTargetSec = targetSec;
        runtimeState.activeTaskLabel = 'Watch: ' + (scanResp.title || 'Video') + ' (' + targetSec + 's)';
        await persistRuntime();
        broadcastStatus();
      }
      if (loadRes && loadRes.viewerTabId && loadRes.viewerTabId !== viewerTabId) {
        viewerTabId = loadRes.viewerTabId;
        runtimeState.ytViewerTabId = viewerTabId !== mainTabId ? viewerTabId : null;
        await pinTabAlive(viewerTabId);
        await persistRuntime();
      }
      await waitForTabComplete(viewerTabId, 8000);
      await injectVisibilityShield(viewerTabId);
    } else {
      const loadRes = await waitForYouTubeViewerLoaded(viewerTabId, 15000);
      if (loadRes && loadRes.requiredSeconds > 0 && loadRes.requiredSeconds + 3 > targetSec) {
        targetSec = loadRes.requiredSeconds + 3;
        runtimeState.ytTargetSec = targetSec;
        runtimeState.activeTaskLabel = 'Watch: ' + (scanResp.title || 'Video') + ' (' + targetSec + 's)';
        await persistRuntime();
        broadcastStatus();
      }
      if (loadRes && loadRes.viewerTabId && loadRes.viewerTabId !== viewerTabId) {
        viewerTabId = loadRes.viewerTabId;
        runtimeState.ytViewerTabId = viewerTabId !== mainTabId ? viewerTabId : null;
        await pinTabAlive(viewerTabId);
        await persistRuntime();
      }
      await injectVisibilityShield(viewerTabId);
    }

    // 500ms Direct background script injection loop for playback-gated countdown & floating pill
    let lastVideoTime = -1;
    let lastProgressAtMs = Date.now();
    let lastPlayRecoveryAtMs = 0;
    let lastMainWakeAtMs = 0;
    let hardWatchDeadline = Date.now() + Math.max(targetSec * 5000, 110000);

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

      runtimeState.lastHeartbeatMs = Date.now();
      if (viewerTabId !== mainTabId && Date.now() - lastMainWakeAtMs >= 2000) {
        lastMainWakeAtMs = Date.now();
        wakeBackgroundMainTab(mainTabId);
      }

      try {
        const results = await chrome.scripting.executeScript({
          target: { tabId: viewerTabId, allFrames: false },
          func: function () {
            function isVis(el) {
              if (!el || !el.getBoundingClientRect) return false;
              const r = el.getBoundingClientRect();
              if (r.width <= 1 || r.height <= 1) return false;
              const s = window.getComputedStyle(el);
              return s.display !== 'none' && s.visibility !== 'hidden' && s.opacity !== '0';
            }

            function dispatchTap(el) {
              if (!el) return false;
              const r = el.getBoundingClientRect();
              const cx = r.left + r.width / 2;
              const cy = r.top + r.height / 2;
              ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click'].forEach(function (evName) {
                try {
                  const Ctor = evName.indexOf('pointer') === 0 ? PointerEvent : MouseEvent;
                  el.dispatchEvent(
                    new Ctor(evName, { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy, button: 0 })
                  );
                } catch (_e) {
                  if (evName === 'click' && typeof el.click === 'function') el.click();
                }
              });
              return true;
            }

            // Ad check & skipper
            const adShowing = Boolean(
              document.querySelector(
                '.html5-video-player.ad-showing, .html5-video-player.ad-interrupting, .ytp-ad-player-overlay, .ytp-ad-preview-container'
              )
            );
            if (adShowing) {
              const skipSelectors = [
                '.ytp-skip-ad-button',
                '.ytp-ad-skip-button',
                '.ytp-ad-skip-button-modern',
                '.ytp-ad-skip-button-container button',
                'button[id^="skip-button"]',
                '[class*="skip-ad"]',
              ];
              for (let s = 0; s < skipSelectors.length; s += 1) {
                const btn = document.querySelector(skipSelectors[s]);
                if (btn && isVis(btn)) {
                  dispatchTap(btn);
                  break;
                }
              }
              const allB = document.querySelectorAll('button, div[role="button"]');
              for (let b = 0; b < allB.length; b += 1) {
                const txt = (allB[b].innerText || '').trim();
                if (/^(skip|skip ad|skip ads|пропустить|пропустить рекламу|skip\s*▶)$/i.test(txt) && isVis(allB[b])) {
                  dispatchTap(allB[b]);
                  break;
                }
              }
              const v = document.querySelector('video');
              if (v) {
                v.muted = true;
                if (v.paused) v.play().catch(function () {});
              }
              return { status: 'AD', currentTime: v ? v.currentTime : 0, href: window.location.href };
            }

            const video = document.querySelector('video');
            if (video) {
              video.muted = true;
            }
            const ct = video && typeof video.currentTime === 'number' ? video.currentTime : 0;
            const paused = !video || video.paused || video.ended || video.readyState < 2;

            return {
              status: paused ? 'PAUSED' : 'PLAYING',
              currentTime: ct,
              paused: paused,
              href: window.location.href,
            };
          },
        });

        const tickRes = results && results[0] && results[0].result;
        if (tickRes) {
          const onYouTubeHost = /youtube\.com|youtu\.be/i.test(tickRes.href || '');
          const nowMs = Date.now();

          if (!onYouTubeHost) {
            runtimeState.ytPlaybackState = 'WAITING';
            const interBefore = await snapshotTabIds();
            const interRes = await clickWatchIntermediateStartButton(viewerTabId);
            if (interRes && interRes.clicked) {
              if (interRes.requiredSeconds > 0 && interRes.requiredSeconds + 3 > targetSec) {
                targetSec = interRes.requiredSeconds + 3;
                runtimeState.ytTargetSec = targetSec;
                runtimeState.activeTaskLabel = 'Watch: ' + (scanResp.title || 'Video') + ' (' + targetSec + 's)';
                hardWatchDeadline = Date.now() + Math.max(targetSec * 5000, 110000);
              }
              const nextTabId = await detectNewOpenedTab(interBefore, viewerTabId, 1500);
              if (nextTabId && nextTabId !== viewerTabId) {
                const oldInter = viewerTabId;
                viewerTabId = nextTabId;
                runtimeState.ytViewerTabId = viewerTabId !== mainTabId ? viewerTabId : null;
                await safeRemoveTab(oldInter);
                await pinTabAlive(viewerTabId);
                await chrome.tabs.update(viewerTabId, { active: true }).catch(function () {});
                await injectVisibilityShield(viewerTabId);
              }
            }
            broadcastStatus();
          } else if (tickRes.status === 'AD') {
            runtimeState.ytPlaybackState = 'AD';
            lastProgressAtMs = nowMs;
            updateFloatingCountdownPill(viewerTabId, {
              status: 'AD',
              label: 'SKIPPING AD',
              elapsedSec: runtimeState.ytWatchedSec,
              targetSec: targetSec,
              remainingSec: Math.max(0, targetSec - runtimeState.ytWatchedSec),
            });
            broadcastStatus();
          } else if (tickRes.status === 'PAUSED') {
            runtimeState.ytPlaybackState = 'PAUSED';
            try {
              chrome.storage.local.set({
                [STORAGE_KEYS.LIVE_COUNTDOWN]: {
                  status: 'PAUSED',
                  playedSeconds: runtimeState.ytWatchedSec,
                  targetSeconds: targetSec,
                  remainingSeconds: Math.max(0, targetSec - runtimeState.ytWatchedSec),
                  taskTitle: scanResp.title || 'Video',
                  updatedAt: nowMs,
                },
              });
            } catch (_e) {}
            updateFloatingCountdownPill(viewerTabId, {
              status: 'PAUSED',
              label: 'PAUSED \u2022 CLICKING PLAY',
              elapsedSec: runtimeState.ytWatchedSec,
              targetSec: targetSec,
              remainingSec: Math.max(0, targetSec - runtimeState.ytWatchedSec),
            });
            if (nowMs - lastPlayRecoveryAtMs >= 400) {
              lastPlayRecoveryAtMs = nowMs;
              await forcePlayYouTubeMainWorld(viewerTabId);
            }
            broadcastStatus();
          } else {
            const curTime = Number(tickRes.currentTime) || 0;
            const advanced =
              curTime > 0 && (lastVideoTime < 0 || curTime > lastVideoTime + 0.02);

            if (advanced) {
              runtimeState.ytPlaybackState = 'PLAYING';
              const delta = lastVideoTime < 0 ? 0.5 : Math.min(curTime - lastVideoTime, 1.2);
              runtimeState.ytWatchedSec = Math.min(
                targetSec,
                Number((runtimeState.ytWatchedSec + delta).toFixed(2))
              );
              lastVideoTime = curTime;
              lastProgressAtMs = nowMs;
            } else if (nowMs - lastProgressAtMs >= 3000) {
              runtimeState.ytPlaybackState = 'PAUSED';
              updateFloatingCountdownPill(viewerTabId, {
                status: 'PAUSED',
                label: 'PAUSED \u2022 CLICKING PLAY',
                elapsedSec: runtimeState.ytWatchedSec,
                targetSec: targetSec,
                remainingSec: Math.max(0, targetSec - runtimeState.ytWatchedSec),
              });
              if (nowMs - lastPlayRecoveryAtMs >= 400) {
                lastPlayRecoveryAtMs = nowMs;
                await forcePlayYouTubeMainWorld(viewerTabId);
              }
              try {
                chrome.storage.local.set({
                  [STORAGE_KEYS.LIVE_COUNTDOWN]: {
                    status: 'PAUSED',
                    playedSeconds: runtimeState.ytWatchedSec,
                    targetSeconds: targetSec,
                    remainingSeconds: Math.max(0, targetSec - runtimeState.ytWatchedSec),
                    taskTitle: scanResp.title || 'Video',
                    updatedAt: nowMs,
                  },
                });
              } catch (_e) {}
              await persistRuntime();
              broadcastStatus();
              await sleep(500);
              continue;
            } else {
              runtimeState.ytPlaybackState = 'WAITING';
            }

            const remSec = Math.max(0, targetSec - runtimeState.ytWatchedSec);
            const badgeText = Math.ceil(remSec) + 's';
            try {
              chrome.action.setBadgeText({ text: badgeText });
              chrome.action.setBadgeBackgroundColor({ color: '#7c3aed' });
            } catch (_e) {}

            try {
              chrome.storage.local.set({
                [STORAGE_KEYS.LIVE_COUNTDOWN]: {
                  status: runtimeState.ytPlaybackState === 'PLAYING' ? 'PLAYING' : 'WAITING',
                  playedSeconds: runtimeState.ytWatchedSec,
                  targetSeconds: targetSec,
                  remainingSeconds: remSec,
                  taskTitle: scanResp.title || 'Video',
                  updatedAt: nowMs,
                },
              });
            } catch (_e) {}

            updateFloatingCountdownPill(viewerTabId, {
              status: runtimeState.ytPlaybackState === 'PLAYING' ? 'WATCHING' : 'WAITING',
              label: runtimeState.ytPlaybackState === 'PLAYING' ? 'WATCHING' : 'BUFFERING',
              elapsedSec: runtimeState.ytWatchedSec,
              targetSec: targetSec,
              remainingSec: remSec,
            });
            broadcastStatus();
          }
        }
      } catch (_tickErr) {}

      await persistRuntime();
      await sleep(500);
    }

    try {
      chrome.action.setBadgeText({ text: '' });
      chrome.storage.local.remove(STORAGE_KEYS.LIVE_COUNTDOWN).catch(function () {});
    } catch (_e) {}

    if (!runtimeState.running || !settingsState.ytEnabled) {
      if (viewerTabId !== mainTabId) await safeRemoveTab(viewerTabId);
      runtimeState.ytViewerTabId = null;
      await persistRuntime();
      return 'STOPPED';
    }

    // FIX A: DO NOT switch to ytMainTabId before "Confirm viewing" actually exists!
    runtimeState.ytPlaybackState = 'CONFIRMING';
    await persistRuntime();
    broadcastStatus();

    let readyToSwitch = false;
    let alreadyDone = false;

    if (viewerTabId === mainTabId) {
      for (let b = 0; b < 3; b += 1) {
        try {
          const curM = await chrome.tabs.get(mainTabId);
          if (curM && curM.url && curM.url.indexOf('aviso.bz/tasks-youtube') !== -1) break;
          await chrome.tabs.goBack(mainTabId);
          await waitForTabComplete(mainTabId, 6000);
        } catch (_e) {
          break;
        }
      }
      readyToSwitch = true;
    } else {
      const hardPreSwitchCap = Date.now() + 75000;
      let preSwitchDeadline = Date.now() + 20000;
      let lastPrePlayAt = 0;
      while (
        runtimeState.running &&
        settingsState.ytEnabled &&
        Date.now() < preSwitchDeadline &&
        Date.now() < hardPreSwitchCap
      ) {
        runtimeState.lastHeartbeatMs = Date.now();
        updateFloatingCountdownPill(viewerTabId, {
          status: 'CONFIRMING',
          label: 'CHECKING CONFIRM',
          elapsedSec: targetSec,
          targetSec: targetSec,
          remainingSec: 0,
          counterText: 'Unlocking Confirm...',
        });
        if (Date.now() - lastPrePlayAt >= 1500) {
          lastPrePlayAt = Date.now();
          await forcePlayYouTubeMainWorld(viewerTabId);
          wakeBackgroundMainTab(mainTabId);
        }
        const bgCheck = await checkMainTabConfirmState(mainTabId);
        if (bgCheck.confirmButtonReady) {
          readyToSwitch = true;
          break;
        }
        if (bgCheck.alreadyCompleted) {
          readyToSwitch = true;
          alreadyDone = true;
          break;
        }
        if (typeof bgCheck.remainingSec === 'number' && bgCheck.remainingSec > 0 && bgCheck.remainingSec <= 120) {
          preSwitchDeadline = Math.max(
            preSwitchDeadline,
            Date.now() + Math.min((bgCheck.remainingSec + 10) * 1000, 65000)
          );
        }
        await persistRuntime();
        await sleep(500);
      }
    }

    // Close viewer tab first (once watch + confirm unlock finished) & reliably return to ytMainTabId
    let activeMainTabId = await returnToAvisoMainTab(
      mainTabId,
      viewerTabId !== mainTabId ? viewerTabId : null,
      'tasks-youtube'
    );
    runtimeState.ytMainTabId = activeMainTabId;
    runtimeState.ytViewerTabId = null;
    await sleep(200);

    let confirmed = alreadyDone;
    if (!confirmed) {
      const confirmDeadline = Date.now() + (readyToSwitch ? 6500 : 3500);
      while (runtimeState.running && settingsState.ytEnabled && Date.now() < confirmDeadline) {
        const cRes = await sendAvisoCommand(activeMainTabId, { type: 'TRY_CLICK_CONFIRM_ONCE' });
        if (cRes && cRes.clicked) {
          confirmed = true;
          if (cRes.balance) runtimeState.balance = cRes.balance;
          break;
        }
        const directRes = await directClickConfirmOnTab(activeMainTabId, false);
        if (directRes && directRes.clicked) {
          confirmed = true;
          break;
        }
        await sleep(250);
      }
    }

    if (!readyToSwitch && !confirmed && viewerTabId !== mainTabId) {
      await addLog('[YT] Confirm viewing unavailable after returning to Aviso — refusing stuck task & hard reloading.', 'warn');
      await sendAvisoCommand(activeMainTabId, { type: 'REFUSE_ACTIVE_TASK' });
      await sleep(800);
      runtimeState.ytPlaybackState = 'IDLE';
      await clearAvisoCacheOnly();
      await chrome.tabs.reload(activeMainTabId, { bypassCache: true }).catch(function () {});
      await waitForTabComplete(activeMainTabId, 10000);
      await waitForAvisoRowsReady(activeMainTabId, 'youtube', 6000);
      await persistRuntime();
      broadcastStatus();
      return 'RETRY';
    }

    await sleep(2500); // Wait 2.5s for green completion notice ("Задача выполнена") & balance update
    try {
      const checkRes = await sendAvisoCommand(activeMainTabId, { type: 'CHECK_CONFIRM_COMPLETION' });
      if (checkRes && checkRes.balance) {
        runtimeState.balance = checkRes.balance;
      }
    } catch (_e) {}

    runtimeState.ytViewerTabId = null;
    runtimeState.ytPlaybackState = 'IDLE';

    if (confirmed) {
      runtimeState.ytCount += 1;
      await addLog('Watch Video confirmed! Total YT: ' + runtimeState.ytCount, 'ok');
    } else {
      await addLog('Confirm button missing on focused tab; refreshing Aviso cleanly.', 'warn');
    }

    // MANDATORY POST-CONFIRM CACHE CLEAR + HARD REFRESH ONCE before next task
    await clearAvisoCacheOnly();
    await chrome.tabs.reload(activeMainTabId, { bypassCache: true }).catch(function () {});
    await waitForTabComplete(activeMainTabId, 10000);
    await waitForAvisoRowsReady(activeMainTabId, 'youtube', 6000);
    runtimeState.lastHeartbeatMs = Date.now();
    await persistRuntime();
    broadcastStatus();
    return 'DONE_ONE';
  }

  return 'RETRY';
}

async function checkYouTubeHasVideoTasks() {
  try {
    const mainTabId = await getOrOpenMainTab(runtimeState.ytMainTabId, CFG.AVISO_YOUTUBE_URL);
    runtimeState.ytMainTabId = mainTabId;
    await pinTabAlive(mainTabId);
    await chrome.tabs.update(mainTabId, { active: true }).catch(function () {});
    await waitForAvisoRowsReady(mainTabId, 'youtube', 6000);
    const res = await sendAvisoCommand(mainTabId, { type: 'SCAN_OR_START_YT', scanOnly: true });
    if (res && res.redirected) {
      await waitForTabComplete(mainTabId, 6000);
      await waitForAvisoRowsReady(mainTabId, 'youtube', 6000);
      const resAfterRedirect = await sendAvisoCommand(mainTabId, { type: 'SCAN_OR_START_YT', scanOnly: true });
      const totalAfterRedirect =
        Number((resAfterRedirect && resAfterRedirect.watchCount) || 0) +
        Number((resAfterRedirect && resAfterRedirect.likeCount) || 0);
      if (totalAfterRedirect > 0) {
        return totalAfterRedirect;
      }
    } else if (res) {
      const total1 = Number(res.watchCount || 0) + Number(res.likeCount || 0);
      if (total1 > 0) return total1;
    }

    // Fast double-check: cache clear + bypassCache reload + 250ms + 2nd scan before concluding 0
    await clearAvisoCacheOnly();
    await chrome.tabs.reload(mainTabId, { bypassCache: true }).catch(function () {});
    await waitForTabComplete(mainTabId, 4000);
    await sleep(250);
    await waitForAvisoRowsReady(mainTabId, 'youtube', 2000);
    const res2 = await sendAvisoCommand(mainTabId, { type: 'SCAN_OR_START_YT', scanOnly: true });
    return Number((res2 && res2.watchCount) || 0) + Number((res2 && res2.likeCount) || 0);
  } catch (_e) {
    return 0;
  }
}

async function executeOneSurfingStep() {
  if (runtimeState.surfViewerTabId) {
    await safeRemoveTab(runtimeState.surfViewerTabId);
    runtimeState.surfViewerTabId = null;
    await persistRuntime();
  }

  const surfTabId = await getOrOpenMainTab(runtimeState.surfMainTabId, CFG.AVISO_SURF_URL);
  runtimeState.surfMainTabId = surfTabId;
  runtimeState.currentMode = 'surfing';
  await pinTabAlive(surfTabId);
  await chrome.tabs.update(surfTabId, { active: true }).catch(function () {});
  await waitForAvisoRowsReady(surfTabId, 'surfing', 6000);
  activateSilentKeepAliveAudio().catch(function () {});

  const beforeTabs = await snapshotTabIds();
  const scanResp = await sendAvisoCommand(surfTabId, { type: 'SCAN_OR_START_SURF' });

  if (!scanResp) {
    await clearAvisoCacheOnly();
    await chrome.tabs.reload(surfTabId, { bypassCache: true }).catch(function () {});
    await waitForTabComplete(surfTabId, 8000);
    await sleep(600);
    return 'RETRY';
  }

  if (scanResp.balance) runtimeState.balance = scanResp.balance;

  if (scanResp.redirected) {
    await waitForTabComplete(surfTabId, 4000);
    await waitForAvisoRowsReady(surfTabId, 'surfing', 4000);
    return 'RETRY';
  }

  if (scanResp.action === 'CONFIRMED_ORPHAN') {
    runtimeState.surfCount += 1;
    await addLog('Confirmed pending Surfing task.', 'ok');
    await sleep(1800);
    await clearAvisoCacheOnly();
    await chrome.tabs.reload(surfTabId, { bypassCache: true }).catch(function () {});
    await waitForTabComplete(surfTabId, 8000);
    await persistRuntime();
    broadcastStatus();
    return 'DONE_ONE';
  }

  if (scanResp.action === 'REFUSED_STUCK') {
    await addLog('[SURF] Refused stuck incomplete task.', 'warn');
    await sleep(800);
    await clearAvisoCacheOnly();
    await chrome.tabs.reload(surfTabId, { bypassCache: true }).catch(function () {});
    await waitForTabComplete(surfTabId, 8000);
    return 'RETRY';
  }

  if (scanResp.action === 'NONE_AVAILABLE') {
    return 'NONE_AVAILABLE';
  }

  if (scanResp.action === 'STARTED_SURF') {
    const surfSeconds = Number(scanResp.tariffSeconds) || 15;
    const waitTotalSec = surfSeconds + 4;
    await addLog(
      '[SURF] Found & clicked site: "' + (scanResp.title || 'Website') + '" (' + surfSeconds + 's + 4s)',
      'info'
    );

    let viewTabId = await detectNewOpenedTab(beforeTabs, surfTabId, scanResp.verifiedInline ? 4500 : 1200);
    let fbVerified = false;
    if (!viewTabId && !scanResp.verifiedInline) {
      const beforeTabs2 = await snapshotTabIds();
      const fbRes = await sendAvisoCommand(surfTabId, { type: 'FALLBACK_CLICK_LINK' });
      fbVerified = Boolean(fbRes && fbRes.verifiedInline);
      viewTabId = await detectNewOpenedTab(beforeTabs2, surfTabId, 4500);
    }

    if (!viewTabId && !scanResp.verifiedInline && !fbVerified) {
      await addLog('[SURF] Site tab did not open; re-checking Surfing list...', 'warn');
      await sleep(800);
      return 'RETRY';
    }

    runtimeState.surfTargetSec = waitTotalSec;
    runtimeState.surfRemainingSec = waitTotalSec;
    runtimeState.surfStatusLabel = 'Surfing: ' + (scanResp.title || 'Website');
    runtimeState.activeTaskLabel = 'Surf: ' + (scanResp.title || 'Website') + ' (' + waitTotalSec + 's)';
    runtimeState.surfViewerTabId = viewTabId;
    await persistRuntime();
    broadcastStatus();

    if (viewTabId) {
      await pinTabAlive(viewTabId);
      await injectVisibilityShield(viewTabId);
    }

    for (let rem = waitTotalSec; rem > 0; rem -= 1) {
      if (!runtimeState.running || !settingsState.surfEnabled) break;
      while (runtimeState.captchaPaused && runtimeState.running) {
        await sleep(500);
      }
      runtimeState.surfRemainingSec = rem;
      runtimeState.lastHeartbeatMs = Date.now();
      if (rem % 2 === 0) {
        wakeBackgroundMainTab(surfTabId);
        await persistRuntime();
      }
      const elapsedSurf = Math.max(0, waitTotalSec - rem);
      try {
        chrome.action.setBadgeText({ text: rem + 's' });
        chrome.action.setBadgeBackgroundColor({ color: '#7c3aed' });
      } catch (_e) {}
      if (viewTabId) {
        updateFloatingCountdownPill(viewTabId, {
          status: 'SURFING',
          label: 'SURFING',
          elapsedSec: elapsedSurf,
          targetSec: waitTotalSec,
          remainingSec: rem,
        });
      }
      broadcastStatus();
      await sleep(1000);
    }
    runtimeState.surfRemainingSec = 0;
    try {
      chrome.action.setBadgeText({ text: '' });
    } catch (_e) {}

    if (!runtimeState.running || !settingsState.surfEnabled) {
      await safeRemoveTab(viewTabId);
      runtimeState.surfViewerTabId = null;
      await persistRuntime();
      return 'STOPPED';
    }

    const activeSurfTabId = await returnToAvisoMainTab(surfTabId, viewTabId, 'tasks-surf');
    runtimeState.surfMainTabId = activeSurfTabId;
    runtimeState.surfViewerTabId = null;
    await sleep(200);

    let confirmed = false;
    const cDeadline = Date.now() + 12000;
    while (runtimeState.running && settingsState.surfEnabled && Date.now() < cDeadline) {
      const cRes = await sendAvisoCommand(activeSurfTabId, { type: 'TRY_CLICK_CONFIRM_ONCE' });
      if (cRes && cRes.clicked) {
        confirmed = true;
        if (cRes.balance) runtimeState.balance = cRes.balance;
        break;
      }
      const directSurfRes = await directClickConfirmOnTab(activeSurfTabId, false);
      if (directSurfRes && directSurfRes.clicked) {
        confirmed = true;
        break;
      }
      await sleep(250);
    }

    await sleep(2500);
    if (confirmed) {
      runtimeState.surfCount += 1;
      await addLog('Surfing confirmed! Total Surf: ' + runtimeState.surfCount, 'ok');
    } else {
      await addLog('Surfing confirm timeout; refreshing Surfing tab cleanly.', 'warn');
    }
    await clearAvisoCacheOnly();
    await chrome.tabs.reload(activeSurfTabId, { bypassCache: true }).catch(function () {});
    await waitForTabComplete(activeSurfTabId, 8000);
    runtimeState.surfStatusLabel = 'Idle';
    runtimeState.lastHeartbeatMs = Date.now();
    await persistRuntime();
    broadcastStatus();
    return 'DONE_ONE';
  }

  return 'RETRY';
}

async function runAutomationLoop() {
  if (automationLoopActive) return;
  automationLoopActive = true;
  startKeepAliveLoop();
  let mode = runtimeState.currentMode || (settingsState.ytEnabled ? 'youtube' : 'surfing');
  if (mode === 'youtube' && !settingsState.ytEnabled) mode = 'surfing';
  if (mode === 'surfing' && !settingsState.surfEnabled) mode = 'youtube';
  runtimeState.currentMode = mode;
  runtimeState.lastHeartbeatMs = Date.now();
  await persistRuntime();

  let likeStreak = 0;
  let surfSinceYtCheck = 0;
  let lastYtCheckAtMs = Date.now();
  let emptySearchActive = false;
  let emptySearchCycle = 0;
  await addLog('Sequential Automation active (Mode: ' + mode.toUpperCase() + '; Priority: YouTube Watch -> Like -> Surfing).', 'ok');

  try {
    while (runtimeState.running && (settingsState.ytEnabled || settingsState.surfEnabled)) {
      runtimeState.lastHeartbeatMs = Date.now();
      await persistRuntime();

      if (runtimeState.captchaPaused) {
        runtimeState.ytPlaybackState = 'IDLE';
        runtimeState.surfStatusLabel = 'Paused (Captcha)';
        await sleep(800);
        continue;
      }

      if (runtimeState.sessionStopAt && Date.now() >= runtimeState.sessionStopAt) {
        await stopAutomation('Hour Timer Lock completed.');
        break;
      }

      try {
        if (mode === 'youtube') {
          if (!settingsState.ytEnabled) {
            mode = 'surfing';
            runtimeState.currentMode = mode;
            await persistRuntime();
            continue;
          }
          if (likeStreak >= 5) {
            likeStreak = 0;
            await addLog('[AUTO] Completed 5 Like tasks -> Checking for new Watch Video tasks...', 'info');
            if (runtimeState.ytMainTabId) {
              await clearAvisoCacheOnly();
              await chrome.tabs.reload(runtimeState.ytMainTabId, { bypassCache: true }).catch(function () {});
              await waitForTabComplete(runtimeState.ytMainTabId, 4000);
            }
          }
          const ytOutcome = await executeOneYouTubeStep(false, emptySearchActive);
          if (ytOutcome === 'DONE_LIKE') {
            likeStreak += 1;
            emptySearchActive = false;
            emptySearchCycle = 0;
          } else if (ytOutcome === 'DONE_ONE') {
            likeStreak = 0;
            emptySearchActive = false;
            emptySearchCycle = 0;
          }
          if (ytOutcome === 'SWITCH_TO_SURFING') {
            if (settingsState.surfEnabled) {
              if (!emptySearchActive) {
                await addLog('[AUTO] Confirmed 0 Watch Video & 0 Like tasks -> Switching to Surfing!', 'info');
              }
              await safeRemoveTab(runtimeState.ytViewerTabId);
              runtimeState.ytViewerTabId = null;
              runtimeState.ytPlaybackState = 'IDLE';
              mode = 'surfing';
              runtimeState.currentMode = mode;
              likeStreak = 0;
              surfSinceYtCheck = 0;
              lastYtCheckAtMs = Date.now();
              await persistRuntime();
              broadcastStatus();
              if (emptySearchActive && runtimeState.surfMainTabId) {
                await sleep(2000);
                runtimeState.lastHeartbeatMs = Date.now();
                await persistRuntime();
                if (runtimeState.running && !runtimeState.captchaPaused) {
                  await clearAvisoCacheOnly();
                  await chrome.tabs.reload(runtimeState.surfMainTabId, { bypassCache: true }).catch(function () {});
                  await waitForTabComplete(runtimeState.surfMainTabId, 4000);
                  await sleep(200);
                }
              }
              continue;
            }

            // Fast 2-second continuous search cycle (YouTube only)
            emptySearchActive = true;
            emptySearchCycle += 1;
            if (emptySearchCycle === 1 || emptySearchCycle % 15 === 0) {
              await addLog('[SEARCH] 0 Watch/Like tasks found. Checking again every 2s...', 'info');
            }
            runtimeState.ytPlaybackState = 'IDLE';
            runtimeState.activeTaskLabel = 'Searching Tasks (2s)';
            runtimeState.lastHeartbeatMs = Date.now();
            await persistRuntime();
            broadcastStatus();
            await sleep(2000);
            runtimeState.lastHeartbeatMs = Date.now();
            await persistRuntime();
            if (runtimeState.running && settingsState.ytEnabled && !runtimeState.captchaPaused && runtimeState.ytMainTabId) {
              await clearAvisoCacheOnly();
              await chrome.tabs.reload(runtimeState.ytMainTabId, { bypassCache: true }).catch(function () {});
              await waitForTabComplete(runtimeState.ytMainTabId, 4000);
              await sleep(200);
            }
          }
          continue;
        }

        if (!settingsState.surfEnabled) {
          mode = 'youtube';
          runtimeState.currentMode = mode;
          await persistRuntime();
          continue;
        }

        if (
          !emptySearchActive &&
          settingsState.ytEnabled &&
          (surfSinceYtCheck >= 5 || Date.now() - lastYtCheckAtMs >= 5 * 60 * 1000)
        ) {
          await addLog('[AUTO] Checking YouTube for new Watch Video / Like tasks...', 'info');
          const newYtCount = await checkYouTubeHasVideoTasks();
          surfSinceYtCheck = 0;
          lastYtCheckAtMs = Date.now();
          if (newYtCount > 0) {
            await addLog(
              '[AUTO] Found ' + newYtCount + ' new YouTube task(s) -> Switching back to YouTube mode!',
              'ok'
            );
            await safeRemoveTab(runtimeState.surfViewerTabId);
            runtimeState.surfViewerTabId = null;
            runtimeState.surfStatusLabel = 'Idle';
            mode = 'youtube';
            runtimeState.currentMode = mode;
            likeStreak = 0;
            await persistRuntime();
            broadcastStatus();
            continue;
          }
          await addLog('[AUTO] Still 0 Watch Video & 0 Like tasks -> Continuing Surfing ONLY.', 'info');
        }

        const surfOutcome = await executeOneSurfingStep();
        if (surfOutcome === 'DONE_ONE') {
          surfSinceYtCheck += 1;
          emptySearchActive = false;
          emptySearchCycle = 0;
          continue;
        }

        if (surfOutcome === 'NONE_AVAILABLE') {
          // Fast 2-second continuous alternating search cycle
          emptySearchActive = true;
          emptySearchCycle += 1;
          if (emptySearchCycle === 1 || emptySearchCycle % 15 === 0) {
            await addLog(
              settingsState.ytEnabled
                ? '[SEARCH] Both Video & Surfing have 0 tasks. Fast 2s alternating search active...'
                : '[SEARCH] 0 Surfing tasks found. Fast 2s search active...',
              'info'
            );
          }
          runtimeState.surfStatusLabel = 'Searching (2s)';
          runtimeState.activeTaskLabel = 'Searching Tasks (2s)';
          runtimeState.lastHeartbeatMs = Date.now();
          await persistRuntime();
          broadcastStatus();

          await sleep(2000);
          runtimeState.lastHeartbeatMs = Date.now();
          await persistRuntime();

          if (runtimeState.running && !runtimeState.captchaPaused) {
            if (settingsState.ytEnabled) {
              mode = 'youtube';
              runtimeState.currentMode = mode;
              surfSinceYtCheck = 0;
              lastYtCheckAtMs = Date.now();
              await persistRuntime();
              const ytTabId = await getOrOpenMainTab(runtimeState.ytMainTabId, CFG.AVISO_YOUTUBE_URL);
              runtimeState.ytMainTabId = ytTabId;
              await clearAvisoCacheOnly();
              await chrome.tabs.reload(ytTabId, { bypassCache: true }).catch(function () {});
              await waitForTabComplete(ytTabId, 4000);
              await sleep(200);
            } else if (runtimeState.surfMainTabId) {
              await clearAvisoCacheOnly();
              await chrome.tabs.reload(runtimeState.surfMainTabId, { bypassCache: true }).catch(function () {});
              await waitForTabComplete(runtimeState.surfMainTabId, 4000);
              await sleep(200);
            }
          }
        }
      } catch (stepErr) {
        await addLog(
          'Transient step warning (automation preserved): ' +
            (stepErr && stepErr.message ? stepErr.message : String(stepErr)),
          'warn'
        );
        await sleep(1500);
      }
    }
  } finally {
    automationLoopActive = false;
  }
}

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
  runtimeState.currentMode = settingsState.ytEnabled ? 'youtube' : 'surfing';
  runtimeState.lastHeartbeatMs = Date.now();
  runtimeState.sessionStartedAt = Date.now();
  runtimeState.sessionStopAt = limitMs ? Date.now() + limitMs : null;
  await persistRuntime();
  broadcastStatus();
  startKeepAliveLoop();

  runAutomationLoop();
}

async function stopAutomation(reason) {
  const stopReason = reason || 'Manual stop';
  runtimeState.running = false;
  runtimeState.captchaPaused = false;
  runtimeState.ytPlaybackState = 'IDLE';
  runtimeState.activeTaskLabel = 'Stopped';
  runtimeState.surfStatusLabel = 'Stopped';
  runtimeState.sessionStopAt = null;
  stopKeepAliveLoop();
  try {
    chrome.action.setBadgeText({ text: '' });
    chrome.storage.local.remove(STORAGE_KEYS.LIVE_COUNTDOWN).catch(function () {});
  } catch (_e) {}
  await triggerCaptchaAlarm(false);
  await safeRemoveTab(runtimeState.ytViewerTabId);
  await safeRemoveTab(runtimeState.surfViewerTabId);
  runtimeState.ytViewerTabId = null;
  runtimeState.surfViewerTabId = null;
  await persistRuntime();
  await addLog('[ENGINE STOP] Reason: ' + stopReason, 'warn');
  broadcastStatus();
}

function registerCoreAlarms() {
  chrome.alarms.create('avisoHeartbeat', { periodInMinutes: 0.5 });
  chrome.alarms.create('licenseCheck', { periodInMinutes: 1 });
  chrome.alarms.create('tokenRefresh', { periodInMinutes: 45 });
}

async function resumeEngineIfActive(requireStaleHeartbeat) {
  await ensureStateLoaded();
  if (!runtimeState.running) return;
  if (runtimeState.sessionStopAt && Date.now() >= runtimeState.sessionStopAt) {
    await stopAutomation('Hour Timer Lock completed.');
    return;
  }
  startKeepAliveLoop();
  const staleOk =
    !requireStaleHeartbeat ||
    !runtimeState.lastHeartbeatMs ||
    Date.now() - Number(runtimeState.lastHeartbeatMs) > 12000;
  if (
    staleOk &&
    !runtimeState.captchaPaused &&
    (settingsState.ytEnabled || settingsState.surfEnabled) &&
    !automationLoopActive
  ) {
    runAutomationLoop();
  }
}

registerCoreAlarms();
resumeEngineIfActive(false);

chrome.runtime.onInstalled.addListener(function () {
  registerCoreAlarms();
  resumeEngineIfActive(false);
});

chrome.runtime.onStartup.addListener(function () {
  registerCoreAlarms();
  resumeEngineIfActive(true);
});

chrome.alarms.onAlarm.addListener(async function (alarm) {
  await ensureStateLoaded();
  if (alarm.name === 'avisoHeartbeat') {
    await resumeEngineIfActive(true);
  } else if (alarm.name === 'licenseCheck') {
    if (runtimeState.awaitingTrial) {
      await checkAndClaimTelegramTrial().catch(function () {});
    }
    await verifyLicenseWithServer(true);
  } else if (alarm.name === 'tokenRefresh') {
    if (authState && authState.refreshToken) {
      try {
        await refreshIdToken(true);
      } catch (err) {
        await addLog('Background token refresh warning: ' + (err && err.message ? err.message : err), 'warn');
      }
    }
  }
});

chrome.tabs.onActivated.addListener(async function (activeInfo) {
  try {
    const res = await chrome.storage.local.get([STORAGE_KEYS.AWAITING_TRIAL]);
    const pending = res[STORAGE_KEYS.AWAITING_TRIAL];
    if (pending && (!pending.telegramTabId || activeInfo.tabId !== pending.telegramTabId)) {
      await checkAndClaimTelegramTrial().catch(function () {});
    }
  } catch (_e) {}
});

chrome.tabs.onRemoved.addListener(async function (tabId) {
  try {
    const res = await chrome.storage.local.get([STORAGE_KEYS.AWAITING_TRIAL]);
    const pending = res[STORAGE_KEYS.AWAITING_TRIAL];
    if (pending && (!pending.telegramTabId || tabId === pending.telegramTabId)) {
      await checkAndClaimTelegramTrial().catch(function () {});
    }
  } catch (_e) {}
});

chrome.runtime.onConnect.addListener(function (port) {
  if (port.name === 'keepAlive') {
    port.onMessage.addListener(function (msg) {
      if (msg && msg.type === 'ping') {
        if (runtimeState.running) {
          runtimeState.lastHeartbeatMs = Date.now();
          persistRuntime();
        }
        try {
          port.postMessage({ type: 'pong', ts: Date.now() });
        } catch (_e) {}
      }
    });
  }
});

chrome.runtime.onMessage.addListener(function (msg, sender, sendResponse) {
  if (!msg || typeof msg !== 'object') return false;

  if (msg.type === 'CAPTCHA_DETECTED') {
    if (!runtimeState.running) return false;
    if (!runtimeState.captchaPaused) {
      runtimeState.captchaPaused = true;
      runtimeState.captchaReason = msg.reason || 'Captcha challenge';
      runtimeState.captchaTabId = sender.tab ? sender.tab.id : null;
      addLog('[ENGINE PAUSE] Reason: Captcha detected (' + runtimeState.captchaReason + ')', 'error');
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
      const res = await chrome.storage.local.get([STORAGE_KEYS.LOGS, STORAGE_KEYS.LIVE_COUNTDOWN]);
      sendResponse({
        runtime: runtimeState,
        settings: settingsState,
        logs: res[STORAGE_KEYS.LOGS] || [],
        liveCountdown: res[STORAGE_KEYS.LIVE_COUNTDOWN] || null,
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

  if (msg.type === 'SIGNUP_EMAIL') {
    signUpWithEmail(msg.email, msg.password)
      .then(function (res) {
        sendResponse({ ok: true, email: res.email, extDeviceId: res.extDeviceId });
      })
      .catch(function (err) {
        sendResponse({ ok: false, error: err && err.message ? err.message : 'Sign up failed' });
      });
    return true;
  }

  if (msg.type === 'FORGOT_PASSWORD') {
    sendPasswordReset(msg.email)
      .then(function () {
        sendResponse({ ok: true });
      })
      .catch(function (err) {
        sendResponse({ ok: false, error: err && err.message ? err.message : 'Reset failed' });
      });
    return true;
  }

  if (msg.type === 'LOGOUT') {
    stopAutomation('Signed out').then(async function () {
      authState = null;
      await chrome.storage.local.remove([STORAGE_KEYS.AUTH, STORAGE_KEYS.AWAITING_TRIAL, STORAGE_KEYS.LIVE_COUNTDOWN]);
      runtimeState.isPlanActive = false;
      runtimeState.planType = 'none';
      runtimeState.planExpiresAtMs = null;
      runtimeState.latestPaymentRequest = null;
      runtimeState.awaitingTrial = false;
      runtimeState.awaitingTrialLeftAtMs = null;
      if (pendingPollTimer) {
        clearTimeout(pendingPollTimer);
        pendingPollTimer = null;
      }
      await persistRuntime();
      broadcastStatus();
      sendResponse({ ok: true });
    });
    return true;
  }

  if (msg.type === 'VERIFY_LICENSE') {
    verifyLicenseWithServer(Boolean(msg.silent)).then(function (ok) {
      sendResponse({ ok: ok, runtime: runtimeState });
    });
    return true;
  }

  if (msg.type === 'START_TELEGRAM_TRIAL') {
    startTelegramTrialFlow()
      .then(function (r) {
        sendResponse(r);
      })
      .catch(function (err) {
        sendResponse({ ok: false, error: err && err.message ? err.message : 'Trial error' });
      });
    return true;
  }

  if (msg.type === 'CHECK_TELEGRAM_TRIAL') {
    checkAndClaimTelegramTrial()
      .then(function (r) {
        sendResponse(Object.assign({ ok: true }, r));
      })
      .catch(function (err) {
        sendResponse({ ok: false, error: err && err.message ? err.message : 'Trial check failed' });
      });
    return true;
  }

  if (msg.type === 'FETCH_PACKAGES') {
    fetchLivePackages(Boolean(msg.force))
      .then(function (pkgs) {
        sendResponse({ ok: true, packages: pkgs });
      })
      .catch(function (err) {
        sendResponse({ ok: false, error: err && err.message ? err.message : 'Failed to load packages' });
      });
    return true;
  }

  if (msg.type === 'REDEEM_ACTIVATION_CODE') {
    redeemActivationCode(msg.code, msg.pkg)
      .then(function (r) {
        sendResponse(r);
      })
      .catch(function (err) {
        sendResponse({ ok: false, error: err && err.message ? err.message : 'Activation code invalid' });
      });
    return true;
  }

  if (msg.type === 'SUBMIT_PAYMENT') {
    const fn =
      msg.method === 'Binance'
        ? submitBinancePayment(msg)
        : submitNagadBkashPayment(msg);
    fn.then(function (r) {
      sendResponse(r);
    }).catch(function (err) {
      sendResponse({ ok: false, error: err && err.message ? err.message : 'Payment submission failed' });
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
        if ((settingsState.ytEnabled || settingsState.surfEnabled) && !automationLoopActive) {
          runAutomationLoop();
        }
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
