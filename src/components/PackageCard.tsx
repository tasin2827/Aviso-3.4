import React, { useState } from 'react';
import { CheckCircle2, Crown, Key, Sparkles, Zap } from 'lucide-react';
import type { SubscriptionPackage } from '../types/subscription';

interface PackageCardProps {
  pkg: SubscriptionPackage;
  onBuyNow: (pkg: SubscriptionPackage) => void;
  onRedeemCode: (pkg: SubscriptionPackage, code: string) => Promise<void>;
  disabled?: boolean;
}

export const PackageCard: React.FC<PackageCardProps> = ({
  pkg,
  onBuyNow,
  onRedeemCode,
  disabled,
}) => {
  const [secretCode, setSecretCode] = useState('');
  const [redeeming, setRedeeming] = useState(false);
  const [codeFeedback, setCodeFeedback] = useState<{ type: 'ok' | 'err'; text: string } | null>(null);

  const isPro = pkg.durationDays >= 25 || pkg.packageType.toLowerCase().includes('pro') || pkg.packageType.includes('30');

  const handleActivateCode = async (e: React.FormEvent) => {
    e.preventDefault();
    const trimmed = secretCode.trim();
    if (!trimmed) return;
    setRedeeming(true);
    setCodeFeedback(null);
    try {
      await onRedeemCode(pkg, trimmed);
      setSecretCode('');
      setCodeFeedback({ type: 'ok', text: `Activated ${pkg.name} successfully!` });
    } catch (err: unknown) {
      setCodeFeedback({
        type: 'err',
        text: err instanceof Error ? err.message : 'Activation code failed.',
      });
    } finally {
      setRedeeming(false);
    }
  };

  return (
    <div
      className={`cyber-card rounded-3xl p-6 flex flex-col justify-between relative overflow-hidden transition-transform duration-200 hover:-translate-y-0.5 ${
        isPro ? 'border-violet-500/70 ring-1 ring-fuchsia-500/30' : ''
      }`}
    >
      {isPro && (
        <div className="absolute top-4 right-4 inline-flex items-center gap-1 rounded-full bg-gradient-to-r from-violet-600/90 to-fuchsia-600/90 px-3 py-1 text-[11px] font-bold uppercase tracking-wider text-white shadow-md">
          <Crown className="h-3 w-3" />
          Best Value
        </div>
      )}

      <div>
        <div className="flex items-center gap-2.5 mb-2">
          <div className="h-9 w-9 rounded-xl bg-violet-600/20 border border-violet-500/40 flex items-center justify-center text-violet-300">
            <Zap className="h-4 w-4" />
          </div>
          <div>
            <h3 className="text-lg font-bold text-white">{pkg.name}</h3>
            <span className="text-xs font-medium text-violet-300/80">{pkg.durationLabel}</span>
          </div>
        </div>

        {pkg.description && <p className="text-xs text-slate-300/85 mt-2 mb-4">{pkg.description}</p>}

        {/* BDT + USD/Cents Pricing */}
        <div className="rounded-2xl bg-[#0A0516]/90 border border-violet-800/40 p-4 my-4">
          <div className="flex items-baseline gap-2">
            <span className="text-3xl font-extrabold text-white">{pkg.priceBdt} ৳</span>
            <span className="text-xs font-semibold uppercase tracking-wide text-violet-300">BDT</span>
          </div>
          <div className="mt-1 text-xs font-medium text-fuchsia-300/90">
            ${pkg.priceUsd.toFixed(2)} ({pkg.usdCents} Cents) USD
          </div>
        </div>

        {pkg.features.length > 0 && (
          <ul className="space-y-2 mb-5">
            {pkg.features.map((feat, idx) => (
              <li key={idx} className="flex items-start gap-2 text-xs text-slate-200/90">
                <CheckCircle2 className="h-4 w-4 text-emerald-400 shrink-0 mt-0.5" />
                <span>{feat}</span>
              </li>
            ))}
          </ul>
        )}
      </div>

      <div className="space-y-3 pt-2">
        <button
          type="button"
          disabled={disabled}
          onClick={() => onBuyNow(pkg)}
          className="btn-cyber w-full rounded-xl py-3 text-sm font-semibold text-white flex items-center justify-center gap-2 disabled:opacity-60"
        >
          <Sparkles className="h-4 w-4" />
          Buy Now ({pkg.priceBdt} ৳ / ${pkg.priceUsd.toFixed(2)})
        </button>

        {/* Per-Package Secret Activation Code Box */}
        <form onSubmit={handleActivateCode} className="rounded-2xl bg-[#0A0516]/75 border border-violet-800/35 p-2.5">
          <label className="flex items-center gap-1.5 text-[11px] font-medium text-violet-300/85 mb-1.5 px-1">
            <Key className="h-3 w-3" />
            Have a Secret Activation Code?
          </label>
          <div className="flex gap-2">
            <input
              type="text"
              value={secretCode}
              onChange={(e) => setSecretCode(e.target.value)}
              placeholder="Enter secret code"
              disabled={disabled || redeeming}
              className="min-w-0 flex-1 rounded-xl bg-[#130A26] border border-violet-700/40 px-3 py-2 text-xs text-white placeholder-slate-500 focus:outline-none focus:border-violet-400"
            />
            <button
              type="submit"
              disabled={disabled || redeeming || !secretCode.trim()}
              className="btn-press shrink-0 rounded-xl bg-violet-700/80 hover:bg-violet-600 px-3.5 py-2 text-xs font-semibold text-white disabled:opacity-50"
            >
              {redeeming ? 'Checking...' : 'Activate'}
            </button>
          </div>
          {codeFeedback && (
            <p
              className={`mt-1.5 px-1 text-[11px] font-medium ${
                codeFeedback.type === 'ok' ? 'text-emerald-300' : 'text-rose-300'
              }`}
            >
              {codeFeedback.text}
            </p>
          )}
        </form>
      </div>
    </div>
  );
};
