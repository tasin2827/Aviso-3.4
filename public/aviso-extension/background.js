// Pure Vanilla JS MV3 Background Service Worker for Aviso Pro Automation
importScripts('config.js');

const CFG = self.AVISO_EXT_CONFIG;

const STORAGE_KEYS = {
  AUTH: 'aviso_auth',
  SETTINGS: 'aviso_settings',
  RUNTIME: 'aviso_runtime',
  LOGS: 'aviso_logs',
  RUNNING_FLAG: 'aviso_running',
  EXT_DEVICE_ID: 'aviso_ext_device_id',
  AWAITING_TRIAL: 'aviso_awaiting_telegram_trial',
  PACKAGES: 'aviso_packages_cache',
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
let trialClaimInFlight = false;
let pendingPollTimer = null;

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

  return Object.values(byId).sort(function (a, b) {
    return (parseEpochMs(b.createdAt) || 0) - (parseEpochMs(a.createdAt) || 0);
  });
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
    let idToken = await ensureFreshIdToken();
    if (!idToken) throw new Error('Not signed in.');

    const serverNow = await fetchTrueServerTimeMs(idToken, authState.uid);
    runtimeState.serverNowMs = serverNow;
    idToken = authState.idToken || idToken;

    const userResp = await authedFetch(CFG.FIRESTORE_BASE_URL + '/users/' + authState.uid);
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
      runtimeState.latestPaymentRequest = null;
      await persistRuntime();
      broadcastStatus();
      return false;
    }

    // Check trial status on device and user
    runtimeState.hasUsedTrial = Boolean(userData.hasUsedTrial === true);
    try {
      const trialResp = await authedFetch(CFG.FIRESTORE_BASE_URL + '/trial_devices/' + deviceId);
      runtimeState.deviceTrialUsed = trialResp.status === 200;
    } catch (_e) {}

    let planType = String(findField(userData, ['planType', 'plan_type', 'plan']) || 'none');
    let expiresAtMs = parseEpochMs(findField(userData, ['expiresAt', 'expires_at', 'expiryDate']));

    // Check payment_requests (uid, userId, userEmail) for pending/approved/rejected
    const cachedPkgRes = await chrome.storage.local.get([STORAGE_KEYS.PACKAGES]);
    const cachedPkgs = (cachedPkgRes[STORAGE_KEYS.PACKAGES] && cachedPkgRes[STORAGE_KEYS.PACKAGES].items) || [];
    const requests = await queryUserPaymentRequests(authState.uid, authState.email || '');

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

      // Self-healing sync back to users/{uid} when approved payment isn't synced yet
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

    const active = Boolean(planType !== 'none' && expiresAtMs && expiresAtMs > serverNow);
    const wasActive = Boolean(runtimeState.isPlanActive);
    runtimeState.planType = planType;
    runtimeState.planExpiresAtMs = expiresAtMs;
    runtimeState.isPlanActive = active;

    if (!active && runtimeState.running) {
      await stopAutomation('Subscription / 4H Trial expired (server time verified).');
    } else if (wasActive && !active) {
      await addLog('Your 4H Trial or Subscription has expired. Please renew to continue.', 'warn');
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
    throw new Error(formatAuthErrorMessage(data.error && data.error.message));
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

// ---------------- 4-Hour Free Trial Flow ----------------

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

    // Verify trial_devices/{extDeviceId} does NOT exist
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

    // Verify user has not used trial yet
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

// ---------------- Dynamic Packages, Payments & Activation Codes ----------------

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

  // Single-doc GET only (firestore.rules forbids collection list on activation_codes)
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

function registerCoreAlarms() {
  chrome.alarms.create('heartbeat', { periodInMinutes: 0.5 });
  chrome.alarms.create('licenseCheck', { periodInMinutes: 1 });
  chrome.alarms.create('tokenRefresh', { periodInMinutes: 45 });
}

registerCoreAlarms();

chrome.runtime.onInstalled.addListener(function () {
  registerCoreAlarms();
});

chrome.runtime.onStartup.addListener(function () {
  registerCoreAlarms();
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

// Auto-claim 4H Free Trial when returning from Telegram tab (survives popup auto-close)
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
      await chrome.storage.local.remove([STORAGE_KEYS.AUTH, STORAGE_KEYS.AWAITING_TRIAL]);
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
