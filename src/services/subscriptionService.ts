import {
  createUserWithEmailAndPassword,
  sendPasswordResetEmail,
  signInWithEmailAndPassword,
  signOut,
  type User,
} from 'firebase/auth';
import {
  collection,
  doc,
  getDocFromServer,
  onSnapshot,
  query,
  runTransaction,
  serverTimestamp,
  setDoc,
  Timestamp,
  where,
  type DocumentData,
  type Unsubscribe,
} from 'firebase/firestore';
import { auth, db, PORTAL_DEFAULTS } from '../firebaseConfig';
import type {
  PackagesState,
  PaymentMethod,
  PaymentRequestRecord,
  PaymentStatus,
  SubscriptionPackage,
  UserProfile,
} from '../types/subscription';

const WEB_DEVICE_ID_KEY = 'aviso_pro_web_device_id';
const WEB_SESSION_TOKEN_KEY = 'aviso_pro_web_session_token';

function requireFirebase(): { auth: NonNullable<typeof auth>; db: NonNullable<typeof db> } {
  if (!auth || !db) {
    throw new Error('Firebase is not configured yet. Please update src/firebaseConfig.ts.');
  }
  return { auth, db };
}

function generateCompactId(prefix: string, len = 22): string {
  const bytes = new Uint8Array(Math.ceil(len / 2));
  if (typeof crypto !== 'undefined' && crypto.getRandomValues) {
    crypto.getRandomValues(bytes);
  } else {
    for (let i = 0; i < bytes.length; i += 1) {
      bytes[i] = Math.floor(Math.random() * 256);
    }
  }
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0'))
    .join('')
    .slice(0, len);
  return `${prefix}_${hex}`;
}

export function getOrCreateWebDeviceId(): string {
  const existing = localStorage.getItem(WEB_DEVICE_ID_KEY);
  if (existing && /^[a-zA-Z0-9_-]{8,64}$/.test(existing)) {
    return existing;
  }
  const created = generateCompactId('web', 24);
  localStorage.setItem(WEB_DEVICE_ID_KEY, created);
  return created;
}

export function getCurrentSessionToken(): string {
  const existing = localStorage.getItem(WEB_SESSION_TOKEN_KEY);
  if (existing && /^[a-zA-Z0-9_-]{8,64}$/.test(existing)) {
    return existing;
  }
  const token = generateCompactId('sess', 24);
  localStorage.setItem(WEB_SESSION_TOKEN_KEY, token);
  return token;
}

function rotateSessionToken(): string {
  const token = generateCompactId('sess', 24);
  localStorage.setItem(WEB_SESSION_TOKEN_KEY, token);
  return token;
}

// Monotonic server time tracking so changing local PC clock cannot extend expiration
let serverTimeBaseMs: number | null = null;
let monotonicAtSyncMs = 0;

export function getTrustedServerNowMs(): number | null {
  if (serverTimeBaseMs === null) return null;
  const elapsed = Math.max(0, performance.now() - monotonicAtSyncMs);
  return Math.round(serverTimeBaseMs + elapsed);
}

export async function syncServerTime(uid: string): Promise<number> {
  const { db: firestore } = requireFirebase();
  const timeRef = doc(firestore, 'users', uid, 'meta', 'time');
  await setDoc(timeRef, { serverPing: serverTimestamp() });
  const snap = await getDocFromServer(timeRef);
  const ts = snap.get('serverPing');
  const millis = parseEpochMillis(ts);
  if (!millis) {
    throw new Error('Failed to synchronize server clock.');
  }
  serverTimeBaseMs = millis;
  monotonicAtSyncMs = performance.now();
  return millis;
}

export function parseEpochMillis(raw: unknown): number | null {
  if (raw == null) return null;
  if (raw instanceof Timestamp) {
    const ms = raw.toMillis();
    return ms > 0 ? ms : null;
  }
  if (raw instanceof Date) {
    const ms = raw.getTime();
    return ms > 0 ? ms : null;
  }
  if (typeof raw === 'object' && raw !== null && 'toMillis' in raw && typeof (raw as { toMillis: () => number }).toMillis === 'function') {
    const ms = (raw as { toMillis: () => number }).toMillis();
    return ms > 0 ? ms : null;
  }
  if (typeof raw === 'object' && raw !== null && 'seconds' in raw) {
    const sec = Number((raw as { seconds: number }).seconds);
    if (!Number.isNaN(sec) && sec > 0) return Math.round(sec * 1000);
  }
  if (typeof raw === 'number' && Number.isFinite(raw) && raw > 0) {
    return raw < 1_000_000_000_000 ? Math.round(raw * 1000) : Math.round(raw);
  }
  if (typeof raw === 'string') {
    const trimmed = raw.trim();
    if (!trimmed) return null;
    const num = Number(trimmed);
    if (Number.isFinite(num) && num > 0) {
      return num < 1_000_000_000_000 ? Math.round(num * 1000) : Math.round(num);
    }
    const parsed = Date.parse(trimmed);
    return Number.isFinite(parsed) && parsed > 0 ? parsed : null;
  }
  return null;
}

function findField(data: DocumentData | undefined, ...keys: string[]): unknown {
  if (!data) return undefined;
  for (const key of keys) {
    if (key in data && data[key] !== undefined && data[key] !== null) {
      return data[key];
    }
  }
  const lowerMap = new Map<string, unknown>();
  for (const [k, v] of Object.entries(data)) {
    lowerMap.set(k.toLowerCase().replace(/[^a-z0-9]/g, ''), v);
  }
  for (const key of keys) {
    const normalized = key.toLowerCase().replace(/[^a-z0-9]/g, '');
    if (lowerMap.has(normalized)) {
      const val = lowerMap.get(normalized);
      if (val !== undefined && val !== null) return val;
    }
  }
  return undefined;
}

function toSafeNumber(val: unknown, fallback = 0): number {
  if (typeof val === 'number' && Number.isFinite(val)) return val;
  if (typeof val === 'string') {
    const match = val.replace(/,/g, '').match(/-?\d+(?:\.\d+)?/);
    if (match) {
      const parsed = Number(match[0]);
      if (Number.isFinite(parsed)) return parsed;
    }
  }
  return fallback;
}

function toSafeBoolean(val: unknown, fallback = true): boolean {
  if (typeof val === 'boolean') return val;
  if (typeof val === 'number') return val !== 0;
  if (typeof val === 'string') {
    const low = val.trim().toLowerCase();
    if (['true', '1', 'yes', 'active', 'enabled', 'on'].includes(low)) return true;
    if (['false', '0', 'no', 'inactive', 'disabled', 'off'].includes(low)) return false;
  }
  return fallback;
}

function extractDaysFromText(text: string): number | null {
  const m = text.match(/(\d+)\s*(?:days?|d)\b/i);
  if (m) {
    const d = Number(m[1]);
    if (d > 0 && d <= 365) return d;
  }
  const numOnly = text.match(/^(\d+)$/);
  if (numOnly) {
    const d = Number(numOnly[1]);
    if (d > 0 && d <= 365) return d;
  }
  return null;
}

export function buildDefaultPackages(): PackagesState {
  const rate = PORTAL_DEFAULTS.usdRate;
  const makePkg = (
    id: string,
    name: string,
    description: string,
    priceBdt: number,
    durationDays: number,
    sortOrder: number,
    features: string[]
  ): SubscriptionPackage => {
    const usdCents = Math.max(1, Math.round((priceBdt / rate) * 100));
    return {
      id,
      packageType: id,
      name,
      description,
      priceBdt,
      priceUsd: usdCents / 100,
      usdCents,
      durationDays,
      durationLabel: `${durationDays} Days`,
      features,
      active: true,
      sortOrder,
    };
  };

  return {
    items: [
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
    ],
    nagadNumber: PORTAL_DEFAULTS.nagadNumber,
    bkashNumber: PORTAL_DEFAULTS.bkashNumber,
    binancePayId: PORTAL_DEFAULTS.binancePayId,
    usdRate: rate,
    isLiveSynced: false,
    sourceName: 'defaults',
  };
}

function parsePackageDoc(id: string, data: DocumentData, defaultUsdRate: number): SubscriptionPackage {
  const pkgTypeRaw = String(findField(data, 'packageType', 'package_type', 'type', 'code', 'id') || id).trim();
  const packageType = /^[a-zA-Z0-9_-]{1,64}$/.test(pkgTypeRaw) ? pkgTypeRaw : id;
  const name = String(findField(data, 'name', 'title', 'label', 'planName') || (packageType.includes('30') ? 'Pro Plan' : 'Basic Plan')).trim();
  const description = String(findField(data, 'description', 'subtitle', 'summary', 'desc') || '').trim();

  const priceRaw = findField(data, 'price', 'priceBdt', 'price_bdt', 'bdt', 'amount', 'cost');
  const priceBdt = Math.max(1, Math.round(toSafeNumber(priceRaw, packageType.includes('30') ? 100 : 50)));

  const durationRaw = findField(data, 'durationDays', 'duration_days', 'days', 'validityDays', 'validity');
  const durationLabelRaw = String(findField(data, 'durationLabel', 'duration_label', 'duration') || '').trim();
  let durationDays = Math.round(toSafeNumber(durationRaw, 0));
  if (durationDays <= 0) {
    durationDays =
      extractDaysFromText(durationLabelRaw) ||
      extractDaysFromText(packageType) ||
      extractDaysFromText(name) ||
      (packageType.includes('30') ? 30 : 15);
  }

  const usdRate = Math.max(1, toSafeNumber(findField(data, 'usdRate', 'usd_rate', 'rate'), defaultUsdRate));
  const explicitCents = Math.round(toSafeNumber(findField(data, 'usdCents', 'usd_cents', 'cents'), 0));
  const explicitUsd = toSafeNumber(findField(data, 'priceUsd', 'price_usd', 'usd'), 0);

  let usdCents = explicitCents;
  if (usdCents <= 0 && explicitUsd > 0) {
    usdCents = Math.max(1, Math.round(explicitUsd * 100));
  }
  if (usdCents <= 0) {
    usdCents = Math.max(1, Math.round((priceBdt / usdRate) * 100));
  }

  const activeField = findField(data, 'active', 'enabled', 'isActive', 'visible', 'status');
  const active = typeof activeField === 'string' && activeField.toLowerCase() === 'inactive'
    ? false
    : toSafeBoolean(activeField, true);

  const sortOrder = Math.round(toSafeNumber(findField(data, 'sortOrder', 'sort_order', 'order', 'priority'), 999));

  const featuresRaw = findField(data, 'features', 'benefits', 'items');
  const features = Array.isArray(featuresRaw)
    ? featuresRaw.map((f) => String(f).trim()).filter(Boolean)
    : typeof featuresRaw === 'string'
      ? featuresRaw.split(/\n|,/).map((f) => f.trim()).filter(Boolean)
      : [];

  return {
    id,
    packageType,
    name,
    description,
    priceBdt,
    priceUsd: usdCents / 100,
    usdCents,
    durationDays,
    durationLabel: durationLabelRaw || `${durationDays} Days`,
    features,
    active,
    sortOrder,
  };
}

export function subscribeLivePackages(
  onUpdate: (state: PackagesState) => void,
  onError?: (err: Error) => void
): Unsubscribe {
  const { db: firestore } = requireFirebase();
  const collectionBuckets = new Map<string, SubscriptionPackage[]>();
  const configMeta = {
    nagadNumber: PORTAL_DEFAULTS.nagadNumber,
    bkashNumber: PORTAL_DEFAULTS.bkashNumber,
    binancePayId: PORTAL_DEFAULTS.binancePayId,
    usdRate: PORTAL_DEFAULTS.usdRate,
  };
  let anyLiveSynced = false;

  const emitMerged = () => {
    // Priority order for package collections
    const priorityCollections = ['packages', 'plans', 'subscription_packages', 'app_packages'];
    let chosenItems: SubscriptionPackage[] = [];
    let chosenSource = 'defaults';

    for (const colName of priorityCollections) {
      const list = collectionBuckets.get(colName);
      if (list && list.length > 0) {
        chosenItems = list;
        chosenSource = colName;
        break;
      }
    }

    if (chosenItems.length === 0) {
      const cfgList = collectionBuckets.get('config_packages');
      if (cfgList && cfgList.length > 0) {
        chosenItems = cfgList;
        chosenSource = 'app_config';
      }
    }

    const fallbackState = buildDefaultPackages();
    const rawItems = chosenItems.length > 0 ? chosenItems : fallbackState.items;

    const sorted = [...rawItems]
      .filter((pkg) => pkg.active)
      .sort((a, b) => a.sortOrder - b.sortOrder || a.priceBdt - b.priceBdt || a.durationDays - b.durationDays);

    onUpdate({
      items: sorted,
      nagadNumber: configMeta.nagadNumber,
      bkashNumber: configMeta.bkashNumber,
      binancePayId: configMeta.binancePayId,
      usdRate: configMeta.usdRate,
      isLiveSynced: anyLiveSynced && chosenItems.length > 0,
      sourceName: chosenSource,
    });
  };

  const unsubs: Unsubscribe[] = [];

  for (const colName of ['packages', 'plans', 'subscription_packages', 'app_packages']) {
    unsubs.push(
      onSnapshot(
        collection(firestore, colName),
        (snap) => {
          anyLiveSynced = true;
          const parsed: SubscriptionPackage[] = [];
          snap.forEach((docSnap) => {
            parsed.push(parsePackageDoc(docSnap.id, docSnap.data(), configMeta.usdRate));
          });
          collectionBuckets.set(colName, parsed);
          emitMerged();
        },
        (err) => {
          if (onError) onError(err);
        }
      )
    );
  }

  for (const cfgCol of ['app_config', 'settings']) {
    unsubs.push(
      onSnapshot(
        collection(firestore, cfgCol),
        (snap) => {
          anyLiveSynced = true;
          const extractedCfgPkgs: SubscriptionPackage[] = [];
          snap.forEach((docSnap) => {
            const d = docSnap.data();
            const nagad = String(findField(d, 'nagadNumber', 'nagad_number', 'nagad') || '').trim();
            const bkash = String(findField(d, 'bkashNumber', 'bkash_number', 'bkash') || '').trim();
            const binance = String(findField(d, 'binancePayId', 'binance_pay_id', 'binanceId', 'binance') || '').trim();
            const rate = toSafeNumber(findField(d, 'usdRate', 'usd_rate', 'bdtPerUsd'), 0);
            if (/^01\d{9}$/.test(nagad)) configMeta.nagadNumber = nagad;
            if (/^01\d{9}$/.test(bkash)) configMeta.bkashNumber = bkash;
            if (binance.length >= 3) configMeta.binancePayId = binance;
            if (rate > 10) configMeta.usdRate = rate;

            if (Array.isArray(d.packages)) {
              d.packages.forEach((entry: unknown, idx: number) => {
                if (entry && typeof entry === 'object') {
                  const rec = entry as DocumentData;
                  const id = String(rec.id || rec.packageType || `pkg_${idx + 1}`);
                  extractedCfgPkgs.push(parsePackageDoc(id, rec, configMeta.usdRate));
                }
              });
            }
          });
          if (extractedCfgPkgs.length > 0) {
            collectionBuckets.set('config_packages', extractedCfgPkgs);
          }
          emitMerged();
        },
        () => {
          // Non-fatal if optional config collection absent
        }
      )
    );
  }

  return () => {
    unsubs.forEach((u) => u());
  };
}

export async function loginWithEmailPassword(email: string, password: string): Promise<User> {
  const { auth: firebaseAuth, db: firestore } = requireFirebase();
  const cred = await signInWithEmailAndPassword(firebaseAuth, email.trim(), password);
  const user = cred.user;
  const deviceId = getOrCreateWebDeviceId();
  const sessionToken = rotateSessionToken();
  const userRef = doc(firestore, 'users', user.uid);

  const snap = await getDocFromServer(userRef);
  if (!snap.exists()) {
    await setDoc(userRef, {
      email: user.email || email.trim(),
      activeDeviceId: deviceId,
      boundDeviceId: deviceId,
      activeSessionToken: sessionToken,
      planType: 'none',
      hasUsedTrial: false,
      expiresAt: null,
      createdAt: serverTimestamp(),
    });
  } else {
    const data = snap.data();
    const existingBound = String(data.boundDeviceId || '').trim();
    if (existingBound && existingBound !== deviceId) {
      await signOut(firebaseAuth);
      throw new Error(
        `Account locked to another device (${existingBound}). Sign in from your registered browser/device.`
      );
    }
    const updatePayload: Record<string, unknown> = {
      activeDeviceId: existingBound || deviceId,
      activeSessionToken: sessionToken,
      serverPing: serverTimestamp(),
    };
    if (!existingBound) {
      updatePayload.boundDeviceId = deviceId;
    }
    await setDoc(userRef, updatePayload, { merge: true });
  }

  await syncServerTime(user.uid);
  return user;
}

export async function signUpWithEmailPassword(email: string, password: string, name?: string): Promise<User> {
  const { auth: firebaseAuth, db: firestore } = requireFirebase();
  const cred = await createUserWithEmailAndPassword(firebaseAuth, email.trim(), password);
  const user = cred.user;
  const deviceId = getOrCreateWebDeviceId();
  const sessionToken = rotateSessionToken();
  const cleanName = (name || '').trim();

  const userPayload: Record<string, unknown> = {
    email: user.email || email.trim(),
    activeDeviceId: deviceId,
    boundDeviceId: deviceId,
    activeSessionToken: sessionToken,
    planType: 'none',
    hasUsedTrial: false,
    expiresAt: null,
    createdAt: serverTimestamp(),
  };
  if (cleanName) {
    userPayload.name = cleanName.slice(0, 100);
  }

  await setDoc(doc(firestore, 'users', user.uid), userPayload);
  await syncServerTime(user.uid);
  return user;
}

export async function sendResetEmail(email: string): Promise<void> {
  const { auth: firebaseAuth } = requireFirebase();
  const clean = email.trim();
  if (!clean) {
    throw new Error('Enter your email address first.');
  }
  await sendPasswordResetEmail(firebaseAuth, clean);
}

export async function logoutAccount(): Promise<void> {
  const { auth: firebaseAuth } = requireFirebase();
  await signOut(firebaseAuth);
}

function parseUserProfile(uid: string, data: DocumentData): UserProfile {
  return {
    uid,
    email: String(findField(data, 'email', 'userEmail') || ''),
    name: findField(data, 'name') ? String(findField(data, 'name')) : undefined,
    boundDeviceId: String(findField(data, 'boundDeviceId', 'bound_device_id') || ''),
    activeDeviceId: String(findField(data, 'activeDeviceId', 'active_device_id') || ''),
    activeSessionToken: String(findField(data, 'activeSessionToken', 'active_session_token') || ''),
    planType: String(findField(data, 'planType', 'plan_type', 'plan') || 'none'),
    expiresAtMs: parseEpochMillis(findField(data, 'expiresAt', 'expires_at', 'expiryDate')),
    hasUsedTrial: toSafeBoolean(findField(data, 'hasUsedTrial', 'has_used_trial'), false),
    lastApprovedRequestId: findField(data, 'lastApprovedRequestId')
      ? String(findField(data, 'lastApprovedRequestId'))
      : undefined,
    activatedCode: findField(data, 'activatedCode') ? String(findField(data, 'activatedCode')) : undefined,
    createdAtMs: parseEpochMillis(findField(data, 'createdAt', 'created_at')),
  };
}

function parsePaymentStatus(raw: unknown): PaymentStatus {
  const s = String(raw || 'pending').trim().toLowerCase();
  if (['approved', 'accepted', 'active', 'verified', 'completed', 'success'].includes(s)) {
    return 'approved';
  }
  if (['rejected', 'declined', 'failed', 'cancelled'].includes(s)) {
    return 'rejected';
  }
  return 'pending';
}

function parsePaymentRequest(id: string, data: DocumentData): PaymentRequestRecord {
  const amountBdt = Math.round(toSafeNumber(findField(data, 'amountBdt', 'amount'), 0));
  const amountUsd = Number(toSafeNumber(findField(data, 'amountUsd'), Number((amountBdt / 125).toFixed(2))));
  const amountCents = Math.round(toSafeNumber(findField(data, 'amountCents'), Math.round(amountUsd * 100)));
  return {
    id,
    uid: String(findField(data, 'uid', 'userId') || ''),
    userEmail: String(findField(data, 'userEmail', 'email') || ''),
    packageType: String(findField(data, 'packageType', 'package_type', 'planType') || '15d'),
    amountBdt,
    amountUsd,
    amountCents,
    durationDays: Math.round(toSafeNumber(findField(data, 'durationDays', 'days'), 15)),
    paymentMethod: String(findField(data, 'paymentMethod', 'method') || 'Nagad'),
    senderNumber: findField(data, 'senderNumber') ? String(findField(data, 'senderNumber')) : undefined,
    trxId: findField(data, 'trxId') ? String(findField(data, 'trxId')) : undefined,
    binanceReceiverId: findField(data, 'binanceReceiverId') ? String(findField(data, 'binanceReceiverId')) : undefined,
    senderBinanceId: findField(data, 'senderBinanceId') ? String(findField(data, 'senderBinanceId')) : undefined,
    status: parsePaymentStatus(data.status),
    rejectReason: findField(data, 'rejectReason') ? String(findField(data, 'rejectReason')) : undefined,
    expiresAtMs: parseEpochMillis(findField(data, 'expiresAt', 'expires_at')),
    createdAtMs: parseEpochMillis(findField(data, 'createdAt', 'created_at')),
  };
}

export function subscribeUserSubscription(
  uid: string,
  userEmail: string,
  packages: SubscriptionPackage[],
  callbacks: {
    onProfile: (profile: UserProfile | null) => void;
    onPayments: (requests: PaymentRequestRecord[]) => void;
    onDeviceConflict: (reason: string) => void;
  }
): Unsubscribe {
  const { db: firestore } = requireFirebase();
  const deviceId = getOrCreateWebDeviceId();
  const sessionToken = getCurrentSessionToken();

  let latestProfile: UserProfile | null = null;
  let latestRequests: PaymentRequestRecord[] = [];
  let syncingApprovedId: string | null = null;

  const tryAutoSyncApprovedPayment = async () => {
    if (!latestProfile || latestRequests.length === 0) return;
    const approved = latestRequests.find((r) => r.status === 'approved');
    if (!approved) return;
    if (latestProfile.lastApprovedRequestId === approved.id) return;
    if (syncingApprovedId === approved.id) return;

    const serverNow = getTrustedServerNowMs();
    if (!serverNow) return;

    const matchedPkg = packages.find(
      (p) => p.packageType.toLowerCase() === approved.packageType.toLowerCase() || p.id === approved.packageType
    );
    const days = approved.durationDays > 0 ? approved.durationDays : matchedPkg?.durationDays || 15;
    const candidateExpiryMs = approved.expiresAtMs && approved.expiresAtMs > serverNow
      ? approved.expiresAtMs
      : serverNow + days * 24 * 60 * 60 * 1000;

    if (candidateExpiryMs <= serverNow) return;
    if (latestProfile.expiresAtMs && latestProfile.expiresAtMs >= candidateExpiryMs && latestProfile.planType !== 'none') {
      return;
    }

    const safePlanType = /^[a-zA-Z0-9_-]{1,64}$/.test(approved.packageType) && approved.packageType !== 'none'
      ? approved.packageType
      : `${days}d`;

    syncingApprovedId = approved.id;
    try {
      await setDoc(
        doc(firestore, 'users', uid),
        {
          planType: safePlanType,
          expiresAt: Timestamp.fromMillis(candidateExpiryMs),
          lastApprovedRequestId: approved.id,
        },
        { merge: true }
      );
    } catch (err) {
      console.warn('Approved payment sync deferred:', err);
    } finally {
      syncingApprovedId = null;
    }
  };

  const unsubUser = onSnapshot(doc(firestore, 'users', uid), (snap) => {
    if (!snap.exists()) {
      latestProfile = null;
      callbacks.onProfile(null);
      return;
    }
    const profile = parseUserProfile(uid, snap.data());
    if (profile.boundDeviceId && profile.boundDeviceId !== deviceId) {
      callbacks.onDeviceConflict(`This account is bound to device ${profile.boundDeviceId}.`);
      return;
    }
    if (profile.activeSessionToken && profile.activeSessionToken !== sessionToken) {
      callbacks.onDeviceConflict('You signed in from another browser session on this account.');
      return;
    }
    latestProfile = profile;
    callbacks.onProfile(profile);
    void tryAutoSyncApprovedPayment();
  });

  const reqMap = new Map<string, PaymentRequestRecord>();
  const emitRequests = () => {
    latestRequests = Array.from(reqMap.values()).sort((a, b) => (b.createdAtMs || 0) - (a.createdAtMs || 0));
    callbacks.onPayments(latestRequests);
    void tryAutoSyncApprovedPayment();
  };

  const unsubByUid = onSnapshot(query(collection(firestore, 'payment_requests'), where('uid', '==', uid)), (snap) => {
    snap.forEach((d) => reqMap.set(d.id, parsePaymentRequest(d.id, d.data())));
    emitRequests();
  });

  const unsubs: Unsubscribe[] = [unsubUser, unsubByUid];
  if (userEmail) {
    unsubs.push(
      onSnapshot(query(collection(firestore, 'payment_requests'), where('userEmail', '==', userEmail)), (snap) => {
        snap.forEach((d) => reqMap.set(d.id, parsePaymentRequest(d.id, d.data())));
        emitRequests();
      })
    );
  }

  return () => {
    unsubs.forEach((u) => u());
  };
}

export async function isDeviceTrialAvailable(): Promise<boolean> {
  const { db: firestore } = requireFirebase();
  const deviceId = getOrCreateWebDeviceId();
  const snap = await getDocFromServer(doc(firestore, 'trial_devices', deviceId));
  return !snap.exists();
}

export async function claimFourHourFreeTrial(uid: string): Promise<number> {
  const { db: firestore } = requireFirebase();
  const deviceId = getOrCreateWebDeviceId();
  const serverNow = await syncServerTime(uid);
  const trialDurationMs = PORTAL_DEFAULTS.trialDurationHours * 60 * 60 * 1000;
  const expiresAtMs = serverNow + trialDurationMs;

  const userRef = doc(firestore, 'users', uid);
  const trialRef = doc(firestore, 'trial_devices', deviceId);

  await runTransaction(firestore, async (tx) => {
    const [userSnap, trialSnap] = await Promise.all([tx.get(userRef), tx.get(trialRef)]);
    if (trialSnap.exists()) {
      throw new Error('This device has already claimed its one-time 4-hour free trial.');
    }
    if (!userSnap.exists()) {
      throw new Error('User profile missing. Please sign out and sign back in.');
    }
    if (userSnap.data().hasUsedTrial === true) {
      throw new Error('Your account has already used its one-time 4-hour free trial.');
    }
    tx.set(trialRef, {
      uid,
      usedAt: serverTimestamp(),
    });
    tx.update(userRef, {
      hasUsedTrial: true,
      planType: 'trial',
      expiresAt: Timestamp.fromMillis(expiresAtMs),
    });
  });

  return expiresAtMs;
}

export async function compressImageToBase64(file: File): Promise<{ base64DataUrl: string; byteLength: number }> {
  if (!file.type.startsWith('image/')) {
    throw new Error('Please choose a valid image screenshot (PNG/JPG/WebP).');
  }
  const objectUrl = URL.createObjectURL(file);
  try {
    const img = await new Promise<HTMLImageElement>((resolve, reject) => {
      const el = new Image();
      el.onload = () => resolve(el);
      el.onerror = () => reject(new Error('Failed to decode selected screenshot.'));
      el.src = objectUrl;
    });

    const maxSide = 800;
    let width = img.naturalWidth || img.width;
    let height = img.naturalHeight || img.height;
    if (width > maxSide || height > maxSide) {
      if (width >= height) {
        height = Math.round((height * maxSide) / width);
        width = maxSide;
      } else {
        width = Math.round((width * maxSide) / height);
        height = maxSide;
      }
    }

    const canvas = document.createElement('canvas');
    canvas.width = Math.max(1, width);
    canvas.height = Math.max(1, height);
    const ctx = canvas.getContext('2d');
    if (!ctx) throw new Error('Browser canvas unavailable for image compression.');
    ctx.drawImage(img, 0, 0, canvas.width, canvas.height);

    let quality = 0.65;
    let dataUrl = canvas.toDataURL('image/jpeg', quality);
    while (dataUrl.length > 150_000 && quality > 0.35) {
      quality -= 0.1;
      dataUrl = canvas.toDataURL('image/jpeg', quality);
    }

    if (dataUrl.length > 190_000) {
      throw new Error('Compressed screenshot still exceeds size limit. Please upload a cropped screenshot.');
    }

    return { base64DataUrl: dataUrl, byteLength: dataUrl.length };
  } finally {
    URL.revokeObjectURL(objectUrl);
  }
}

export async function submitNagadBkashPayment(params: {
  uid: string;
  userEmail: string;
  pkg: SubscriptionPackage;
  method: Extract<PaymentMethod, 'Nagad' | 'bKash'>;
  senderNumber: string;
  trxId: string;
}): Promise<void> {
  const { db: firestore } = requireFirebase();
  const cleanNumber = params.senderNumber.trim();
  const cleanTrx = params.trxId.trim().toUpperCase();

  if (!/^01\d{9}$/.test(cleanNumber)) {
    throw new Error('Sender number must be a valid 11-digit BD number starting with 01.');
  }
  if (!/^[A-Z0-9_-]{4,64}$/.test(cleanTrx)) {
    throw new Error('Transaction ID (TrxID) must be 4-64 alphanumeric characters.');
  }

  const reqId = generateCompactId('req', 20);
  const trxRef = doc(firestore, 'used_trx_ids', cleanTrx);
  const reqRef = doc(firestore, 'payment_requests', reqId);

  await runTransaction(firestore, async (tx) => {
    const trxSnap = await tx.get(trxRef);
    if (trxSnap.exists()) {
      throw new Error('This Transaction ID (TrxID) has already been submitted.');
    }
    tx.set(trxRef, {
      uid: params.uid,
      createdAt: serverTimestamp(),
    });
    tx.set(reqRef, {
      uid: params.uid,
      userEmail: params.userEmail,
      packageType: params.pkg.packageType,
      amount: params.pkg.priceBdt,
      amountBdt: params.pkg.priceBdt,
      amountUsd: params.pkg.priceUsd,
      amountCents: params.pkg.usdCents,
      durationDays: params.pkg.durationDays,
      paymentMethod: params.method,
      senderNumber: cleanNumber,
      trxId: cleanTrx,
      status: 'pending',
      createdAt: serverTimestamp(),
    });
  });
}

export async function submitBinancePayment(params: {
  uid: string;
  userEmail: string;
  pkg: SubscriptionPackage;
  binanceReceiverId: string;
  senderBinanceId: string;
  screenshotBase64: string;
}): Promise<void> {
  const { db: firestore } = requireFirebase();
  const cleanSender = params.senderBinanceId.trim();
  if (cleanSender.length < 2 || cleanSender.length > 100) {
    throw new Error('Please enter your valid Binance ID / Nickname.');
  }
  if (!params.screenshotBase64 || params.screenshotBase64.length < 20 || params.screenshotBase64.length > 220_000) {
    throw new Error('Please attach a valid payment screenshot (< 150KB).');
  }

  const reqId = generateCompactId('req', 20);
  await setDoc(doc(firestore, 'payment_requests', reqId), {
    uid: params.uid,
    userEmail: params.userEmail,
    packageType: params.pkg.packageType,
    durationDays: params.pkg.durationDays,
    amount: params.pkg.priceBdt,
    amountBdt: params.pkg.priceBdt,
    amountUsd: params.pkg.priceUsd,
    amountCents: params.pkg.usdCents,
    paymentMethod: 'Binance',
    binanceReceiverId: params.binanceReceiverId,
    senderBinanceId: cleanSender,
    screenshotBase64: params.screenshotBase64,
    status: 'pending',
    createdAt: serverTimestamp(),
  });
}

export async function redeemActivationCodeForPackage(params: {
  uid: string;
  rawCode: string;
  cardPackage: SubscriptionPackage;
}): Promise<{ planType: string; expiresAtMs: number; durationDays: number }> {
  const { db: firestore } = requireFirebase();
  const cleanCode = params.rawCode.trim();
  if (!/^[a-zA-Z0-9_-]{2,64}$/.test(cleanCode)) {
    throw new Error('Enter a valid secret activation code.');
  }

  const serverNow = await syncServerTime(params.uid);
  const codeRef = doc(firestore, 'activation_codes', cleanCode);
  const userRef = doc(firestore, 'users', params.uid);

  // Query ONLY the single document via server (firestore.rules forbids collection list)
  const preSnap = await getDocFromServer(codeRef);
  if (!preSnap.exists()) {
    throw new Error('Invalid activation code.');
  }

  const result = await runTransaction(firestore, async (tx) => {
    const [codeSnap, userSnap] = await Promise.all([tx.get(codeRef), tx.get(userRef)]);
    if (!codeSnap.exists()) {
      throw new Error('Activation code not found.');
    }
    if (!userSnap.exists()) {
      throw new Error('User record missing.');
    }
    const cData = codeSnap.data();
    const isActive = cData.active === true;
    const maxUses = typeof cData.maxUses === 'number' ? cData.maxUses : 1;
    const usedCount = typeof cData.usedCount === 'number' ? cData.usedCount : 0;
    const targetPackage = String(cData.targetPackage || '').trim();

    if (!isActive || (maxUses !== -1 && usedCount >= maxUses)) {
      throw new Error('This activation code is expired or reached maximum uses.');
    }
    if (
      targetPackage.toLowerCase() !== 'any' &&
      targetPackage.toLowerCase() !== params.cardPackage.packageType.toLowerCase() &&
      targetPackage.toLowerCase() !== params.cardPackage.id.toLowerCase()
    ) {
      throw new Error(`This code is only valid for the "${targetPackage}" package.`);
    }

    const codeDays = typeof cData.durationDays === 'number' && cData.durationDays > 0 ? cData.durationDays : null;
    const durationDays = codeDays || params.cardPackage.durationDays;
    const resolvedPlan =
      targetPackage.toLowerCase() === 'any' ? params.cardPackage.packageType : targetPackage;

    const currentExpMs = parseEpochMillis(userSnap.data().expiresAt);
    const baseMs = currentExpMs && currentExpMs > serverNow ? currentExpMs : serverNow;
    const expiresAtMs = baseMs + durationDays * 24 * 60 * 60 * 1000;

    const nextUsedCount = usedCount + 1;
    const nextActive = maxUses === -1 || nextUsedCount < maxUses;

    tx.update(codeRef, {
      usedCount: nextUsedCount,
      active: nextActive,
    });
    tx.update(userRef, {
      planType: resolvedPlan,
      expiresAt: Timestamp.fromMillis(expiresAtMs),
      activatedCode: cleanCode,
    });

    return { planType: resolvedPlan, expiresAtMs, durationDays };
  });

  return result;
}
