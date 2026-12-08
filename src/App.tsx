import React, { useEffect, useMemo, useRef, useState } from 'react';
import { onAuthStateChanged, type User } from 'firebase/auth';
import {
  AlertTriangle,
  Clock,
  Download,
  ExternalLink,
  Gift,
  LogOut,
  Receipt,
  RefreshCw,
  ShieldAlert,
  Sparkles,
} from 'lucide-react';
import { auth, isFirebaseConfigured, PORTAL_DEFAULTS } from './firebaseConfig';
import {
  buildDefaultPackages,
  claimFourHourFreeTrial,
  getOrCreateWebDeviceId,
  getTrustedServerNowMs,
  isDeviceTrialAvailable,
  logoutAccount,
  redeemActivationCodeForPackage,
  subscribeLivePackages,
  subscribeUserSubscription,
  syncServerTime,
} from './services/subscriptionService';
import type {
  PackagesState,
  PaymentRequestRecord,
  SubscriptionPackage,
  UserProfile,
} from './types/subscription';
import { AuthCard } from './components/AuthCard';
import { PackageCard } from './components/PackageCard';
import { BuyModal } from './components/BuyModal';
import { Dashboard } from './components/Dashboard';
import { downloadExtensionZip } from './utils/extensionZip';

function formatCountdown(ms: number): string {
  if (ms <= 0) return '00:00:00';
  const totalSec = Math.floor(ms / 1000);
  const days = Math.floor(totalSec / 86400);
  const hrs = Math.floor((totalSec % 86400) / 3600);
  const mins = Math.floor((totalSec % 3600) / 60);
  const secs = totalSec % 60;
  const hms = [hrs, mins, secs].map((n) => String(n).padStart(2, '0')).join(':');
  return days > 0 ? `${days}d ${hms}` : hms;
}

export function App() {
  const firebaseReady = isFirebaseConfigured();
  const webDeviceId = useMemo(() => getOrCreateWebDeviceId(), []);

  const [currentUser, setCurrentUser] = useState<User | null>(null);
  const [authInitialized, setAuthInitialized] = useState(!firebaseReady || !auth);
  const [profile, setProfile] = useState<UserProfile | null>(null);
  const [payments, setPayments] = useState<PaymentRequestRecord[]>([]);
  const [packagesState, setPackagesState] = useState<PackagesState>(() => buildDefaultPackages());
  const [trialAvailableDevice, setTrialAvailableDevice] = useState(true);
  const [awaitingTelegramReturn, setAwaitingTelegramReturn] = useState(false);
  const [claimingTrial, setClaimingTrial] = useState(false);
  const [buyModalPkg, setBuyModalPkg] = useState<SubscriptionPackage | null>(null);
  const [nowServerMs, setNowServerMs] = useState<number | null>(null);
  const [toast, setToast] = useState<{ type: 'ok' | 'err'; text: string } | null>(null);
  const [conflictNotice, setConflictNotice] = useState<string | null>(null);
  const [downloadingPublicZip, setDownloadingPublicZip] = useState(false);

  const telegramOpenedAtRef = useRef<number | null>(null);

  const showToast = (type: 'ok' | 'err', text: string) => {
    setToast({ type, text });
    setTimeout(() => {
      setToast((prev) => (prev?.text === text ? null : prev));
    }, 5500);
  };

  // Auth listener
  useEffect(() => {
    if (!firebaseReady || !auth) {
      setAuthInitialized(true);
      return;
    }
    const unsub = onAuthStateChanged(auth, (user) => {
      setCurrentUser(user);
      setAuthInitialized(true);
      if (!user) {
        setProfile(null);
        setPayments([]);
      }
    });
    return () => unsub();
  }, [firebaseReady]);

  // Live packages listener (when authenticated)
  useEffect(() => {
    if (!firebaseReady || !currentUser) return;
    const unsub = subscribeLivePackages(
      (nextState) => setPackagesState(nextState),
      (err) => console.warn('Packages snapshot warning:', err.message)
    );
    return () => unsub();
  }, [firebaseReady, currentUser]);

  // Live user profile, approved payment sync & device trial availability
  useEffect(() => {
    if (!firebaseReady || !currentUser) return;

    let active = true;
    syncServerTime(currentUser.uid)
      .then((ms) => {
        if (active) setNowServerMs(ms);
      })
      .catch(() => {});

    isDeviceTrialAvailable()
      .then((avail) => {
        if (active) setTrialAvailableDevice(avail);
      })
      .catch(() => {});

    const unsub = subscribeUserSubscription(
      currentUser.uid,
      currentUser.email || '',
      packagesState.items,
      {
        onProfile: (p) => setProfile(p),
        onPayments: (reqs) => setPayments(reqs),
        onDeviceConflict: async (reason) => {
          setConflictNotice(reason);
          await logoutAccount().catch(() => {});
        },
      }
    );

    const ticker = window.setInterval(() => {
      const trusted = getTrustedServerNowMs();
      if (trusted) setNowServerMs(trusted);
    }, 1000);

    const resync = window.setInterval(() => {
      syncServerTime(currentUser.uid)
        .then((ms) => setNowServerMs(ms))
        .catch(() => {});
    }, 60_000);

    return () => {
      active = false;
      window.clearInterval(ticker);
      window.clearInterval(resync);
      unsub();
    };
  }, [firebaseReady, currentUser, packagesState.items]);

  // 4-Hour Trial Telegram visibility/focus return handler (>= 5 seconds away)
  useEffect(() => {
    if (!awaitingTelegramReturn || !currentUser) return;

    const handleReturn = async () => {
      if (document.visibilityState === 'hidden') return;
      const openedAt = telegramOpenedAtRef.current;
      if (!openedAt) return;
      const elapsedSec = (Date.now() - openedAt) / 1000;
      if (elapsedSec < 5) {
        return;
      }
      telegramOpenedAtRef.current = null;
      setAwaitingTelegramReturn(false);
      setClaimingTrial(true);
      try {
        await claimFourHourFreeTrial(currentUser.uid);
        setTrialAvailableDevice(false);
        const ms = await syncServerTime(currentUser.uid);
        setNowServerMs(ms);
        showToast('ok', '4-Hour Free Trial activated! Extension download unlocked.');
      } catch (err: unknown) {
        showToast('err', err instanceof Error ? err.message : 'Trial activation failed.');
      } finally {
        setClaimingTrial(false);
      }
    };

    document.addEventListener('visibilitychange', handleReturn);
    window.addEventListener('focus', handleReturn);
    return () => {
      document.removeEventListener('visibilitychange', handleReturn);
      window.removeEventListener('focus', handleReturn);
    };
  }, [awaitingTelegramReturn, currentUser]);

  const handleStartTrial = () => {
    if (!currentUser) return;
    if (!trialAvailableDevice || profile?.hasUsedTrial) {
      showToast('err', '1 Device = 1 Trial Ever. Free trial already claimed on this device/account.');
      return;
    }
    telegramOpenedAtRef.current = Date.now();
    setAwaitingTelegramReturn(true);
    window.open(PORTAL_DEFAULTS.telegramTrialUrl, '_blank', 'noopener,noreferrer');
    showToast('ok', 'Telegram channel opened. Stay >= 5 seconds, then return here to unlock your 4H Trial!');
  };

  const handleRedeemCode = async (pkg: SubscriptionPackage, code: string) => {
    if (!currentUser) throw new Error('Sign in first.');
    const res = await redeemActivationCodeForPackage({
      uid: currentUser.uid,
      rawCode: code,
      cardPackage: pkg,
    });
    const ms = await syncServerTime(currentUser.uid);
    setNowServerMs(ms);
    showToast('ok', `Code redeemed! ${res.durationDays}-day ${res.planType} access active.`);
  };

  const handleDirectZipDownload = async () => {
    setDownloadingPublicZip(true);
    try {
      await downloadExtensionZip();
      showToast('ok', 'Downloaded aviso-extension.zip');
    } catch (err: unknown) {
      showToast('err', err instanceof Error ? err.message : 'Download failed');
    } finally {
      setDownloadingPublicZip(false);
    }
  };

  const trustedNow = nowServerMs || getTrustedServerNowMs();
  const expiresAtMs = profile?.expiresAtMs || null;
  const remainingMs = trustedNow && expiresAtMs ? expiresAtMs - trustedNow : 0;
  const hasActivePlan = Boolean(
    profile &&
      profile.planType &&
      profile.planType !== 'none' &&
      expiresAtMs &&
      trustedNow &&
      expiresAtMs > trustedNow
  );

  const planBadgeLabel = useMemo(() => {
    if (!profile) return 'No Plan';
    if (profile.planType === 'trial') return '4H Free Trial';
    const matched = packagesState.items.find(
      (p) => p.packageType.toLowerCase() === profile.planType.toLowerCase()
    );
    return matched ? matched.name : `${profile.planType.toUpperCase()} Plan`;
  }, [profile, packagesState.items]);

  const trialEligible = Boolean(trialAvailableDevice && !profile?.hasUsedTrial);

  return (
    <div className="min-h-screen bg-[#06030D] bg-cyber-grid text-slate-100 flex flex-col">
      {/* Top Navbar */}
      <header className="sticky top-0 z-30 border-b border-violet-900/40 bg-[#06030D]/80 backdrop-blur-xl">
        <div className="max-w-6xl mx-auto px-4 sm:px-6 h-16 flex items-center justify-between gap-4">
          <div className="flex items-center gap-3">
            <div className="h-9 w-9 rounded-xl bg-gradient-to-br from-violet-600 to-fuchsia-600 flex items-center justify-center shadow-lg shadow-violet-700/40">
              <Sparkles className="h-4 w-4 text-white" />
            </div>
            <div>
              <span className="text-lg font-extrabold tracking-tight text-white">Aviso Pro</span>
              <span className="ml-2 hidden sm:inline-block rounded-full bg-violet-950/90 border border-violet-700/40 px-2.5 py-0.5 text-[11px] font-semibold text-violet-300">
                Web Portal + MV3 Extension
              </span>
            </div>
          </div>

          <div className="flex items-center gap-2.5">
            {currentUser && (
              <div className="hidden sm:flex items-center gap-2 rounded-xl bg-[#140D26] border border-violet-700/40 px-3 py-1.5 text-xs">
                <span className={`h-2 w-2 rounded-full ${hasActivePlan ? 'bg-emerald-400 animate-pulse' : 'bg-amber-400'}`} />
                <span className="text-slate-300">{currentUser.email}</span>
              </div>
            )}

            {hasActivePlan && (
              <button
                type="button"
                onClick={handleDirectZipDownload}
                disabled={downloadingPublicZip}
                className="btn-cyber rounded-xl px-3.5 py-2 text-xs font-bold text-white flex items-center gap-1.5"
              >
                <Download className="h-3.5 w-3.5" />
                <span className="hidden sm:inline">Download Extension (.zip)</span>
                <span className="sm:hidden">Extension ZIP</span>
              </button>
            )}

            {currentUser && (
              <button
                type="button"
                onClick={() => logoutAccount()}
                className="btn-press rounded-xl bg-[#140D26] border border-violet-700/40 hover:border-rose-500/50 px-3 py-2 text-xs font-semibold text-slate-300 hover:text-white flex items-center gap-1.5"
              >
                <LogOut className="h-3.5 w-3.5" />
                <span className="hidden sm:inline">Logout</span>
              </button>
            )}
          </div>
        </div>
      </header>

      <main className="flex-1 max-w-6xl w-full mx-auto px-4 sm:px-6 py-8 sm:py-10 space-y-8">
        {!firebaseReady && (
          <div className="rounded-2xl bg-amber-950/50 border border-amber-500/45 p-4 flex items-start gap-3 text-xs text-amber-200">
            <AlertTriangle className="h-5 w-5 text-amber-400 shrink-0 mt-0.5" />
            <div>
              <p className="font-bold text-amber-100">Firebase Configuration Placeholders Active</p>
              <p className="mt-1 leading-relaxed">
                Add your Firebase Web App credentials in <code className="text-white">src/firebaseConfig.ts</code> (or{' '}
                <code className="text-white">VITE_FIREBASE_*</code> env vars) and{' '}
                <code className="text-white">public/aviso-extension/config.js</code> before deploying or authenticating.
              </p>
            </div>
          </div>
        )}

        {toast && (
          <div
            className={`rounded-2xl px-4 py-3 text-xs font-medium border flex items-center justify-between gap-3 ${
              toast.type === 'ok'
                ? 'bg-emerald-950/70 border-emerald-500/45 text-emerald-200'
                : 'bg-rose-950/70 border-rose-500/45 text-rose-200'
            }`}
          >
            <span>{toast.text}</span>
            <button type="button" onClick={() => setToast(null)} className="text-xs opacity-75 hover:opacity-100">
              Dismiss
            </button>
          </div>
        )}

        {!authInitialized ? (
          <div className="py-24 flex flex-col items-center justify-center gap-3 text-sm text-violet-300">
            <RefreshCw className="h-6 w-6 animate-spin" />
            Connecting to Aviso Pro Server...
          </div>
        ) : !currentUser ? (
          <div className="py-6 sm:py-10 space-y-6">
            <div className="text-center max-w-2xl mx-auto space-y-3">
              <h1 className="text-3xl sm:text-5xl font-black tracking-tight text-white">
                Automate Smarter with{' '}
                <span className="bg-gradient-to-r from-violet-400 via-fuchsia-400 to-purple-400 bg-clip-text text-transparent">
                  Aviso Pro
                </span>
              </h1>
              <p className="text-sm sm:text-base text-slate-300/90">
                Real-playback YouTube Watch &amp; Like engine, parallel Background Surfing, NordVPN Proxy, and
                Captcha Alarm — synced seamlessly across PC Chrome and Android Kiwi Browser.
              </p>
            </div>

            <AuthCard
              deviceId={webDeviceId}
              initialNotice={conflictNotice}
              firebaseReady={firebaseReady}
            />
          </div>
        ) : (
          <>
            {/* Active Portal Dashboard when active */}
            {hasActivePlan ? (
              <Dashboard
                planLabel={planBadgeLabel}
                remainingFormatted={formatCountdown(remainingMs)}
                expiresAtLabel={expiresAtMs ? new Date(expiresAtMs).toLocaleString() : ''}
                userEmail={currentUser.email || ''}
              />
            ) : (
              /* Free Trial & Activation Banner when expired or no plan */
              <div className="cyber-card rounded-3xl p-6 sm:p-8 flex flex-col md:flex-row md:items-center justify-between gap-6">
                <div className="space-y-2 max-w-xl">
                  <div className="inline-flex items-center gap-1.5 rounded-full bg-violet-950/90 border border-violet-600/45 px-3 py-1 text-xs font-semibold text-violet-200">
                    <Gift className="h-3.5 w-3.5 text-fuchsia-400" />
                    {trialEligible ? '4-Hour Free Trial Available' : 'Trial Already Claimed'}
                  </div>
                  <h2 className="text-2xl font-extrabold text-white">
                    {profile?.planType && profile.planType !== 'none'
                      ? 'Your Subscription Has Expired'
                      : 'Unlock Extension Access'}
                  </h2>
                  <p className="text-xs sm:text-sm text-slate-300 leading-relaxed">
                    {trialEligible
                      ? 'Join our Telegram channel (@autoearn25) and stay for 5+ seconds, then return here to automatically unlock a server-verified 4-hour Free Trial (strictly 1 Device = 1 Trial Ever).'
                      : 'Choose any subscription package below or redeem a secret activation code to unlock instant extension download.'}
                  </p>
                  {awaitingTelegramReturn && (
                    <div className="inline-flex items-center gap-2 rounded-xl bg-fuchsia-950/60 border border-fuchsia-500/40 px-3 py-1.5 text-xs text-fuchsia-200">
                      <Clock className="h-3.5 w-3.5 animate-pulse" />
                      Waiting for return from Telegram (@autoearn25) after 5s…
                    </div>
                  )}
                </div>

                <div className="flex flex-col sm:flex-row gap-3 shrink-0">
                  <button
                    type="button"
                    disabled={!trialEligible || claimingTrial}
                    onClick={handleStartTrial}
                    className={`rounded-2xl px-6 py-4 text-sm font-bold flex items-center justify-center gap-2 ${
                      trialEligible
                        ? 'btn-cyber text-white'
                        : 'bg-slate-900/70 border border-slate-700/50 text-slate-500 cursor-not-allowed'
                    }`}
                  >
                    <ExternalLink className="h-4 w-4" />
                    {claimingTrial
                      ? 'Activating 4H Trial...'
                      : trialEligible
                        ? 'Get 4-Hour Free Trial'
                        : 'Trial Used on Device'}
                  </button>
                </div>
              </div>
            )}

            {/* Dynamic Live Packages Section */}
            <section className="space-y-4">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div>
                  <h2 className="text-xl font-extrabold text-white">Subscription Packages</h2>
                  <p className="text-xs text-slate-400">
                    Live synced from server ({packagesState.isLiveSynced ? packagesState.sourceName : 'default rates'}) • 125 BDT = $1.00 USD
                  </p>
                </div>
                <div className="text-xs text-violet-300 bg-[#140D26] border border-violet-800/40 px-3 py-1.5 rounded-xl flex items-center gap-2">
                  <ShieldAlert className="h-3.5 w-3.5 text-violet-400" />
                  Server Time Verified
                </div>
              </div>

              <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-6">
                {packagesState.items.map((pkg) => (
                  <PackageCard
                    key={pkg.id}
                    pkg={pkg}
                    onBuyNow={(chosen) => setBuyModalPkg(chosen)}
                    onRedeemCode={handleRedeemCode}
                  />
                ))}
              </div>
            </section>

            {/* Recent Payment Requests Status */}
            {payments.length > 0 && (
              <section className="cyber-card rounded-3xl p-6 space-y-4">
                <div className="flex items-center gap-2">
                  <Receipt className="h-4 w-4 text-violet-400" />
                  <h3 className="text-base font-bold text-white">Your Payment Requests</h3>
                </div>
                <div className="space-y-2.5">
                  {payments.slice(0, 5).map((req) => (
                    <div
                      key={req.id}
                      className="rounded-2xl bg-[#0A0516]/85 border border-violet-800/35 px-4 py-3 flex flex-wrap items-center justify-between gap-3 text-xs"
                    >
                      <div>
                        <span className="font-bold text-white uppercase">{req.packageType}</span>
                        <span className="text-slate-400 mx-2">•</span>
                        <span className="text-violet-300 font-medium">
                          {req.paymentMethod} ({req.amountBdt} ৳ / ${req.amountUsd.toFixed(2)})
                        </span>
                        {req.trxId && (
                          <span className="ml-2 font-mono text-slate-400">Trx: {req.trxId}</span>
                        )}
                      </div>
                      <span
                        className={`rounded-full px-2.5 py-0.5 font-bold uppercase text-[10px] ${
                          req.status === 'approved'
                            ? 'bg-emerald-500/20 text-emerald-300 border border-emerald-500/40'
                            : req.status === 'rejected'
                              ? 'bg-rose-500/20 text-rose-300 border border-rose-500/40'
                              : 'bg-amber-500/20 text-amber-300 border border-amber-500/40'
                        }`}
                      >
                        {req.status}
                      </span>
                    </div>
                  ))}
                </div>
              </section>
            )}
          </>
        )}
      </main>

      {buyModalPkg && currentUser && (
        <BuyModal
          pkg={buyModalPkg}
          uid={currentUser.uid}
          userEmail={currentUser.email || ''}
          nagadNumber={packagesState.nagadNumber}
          bkashNumber={packagesState.bkashNumber}
          binancePayId={packagesState.binancePayId}
          onClose={() => setBuyModalPkg(null)}
          onSuccess={(msg) => showToast('ok', msg)}
        />
      )}
    </div>
  );
}

export default App;
