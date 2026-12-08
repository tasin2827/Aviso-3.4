import React, { useState } from 'react';
import { Check, Copy, ImagePlus, Loader2, ShieldCheck, X } from 'lucide-react';
import type { PaymentMethod, SubscriptionPackage } from '../types/subscription';
import {
  compressImageToBase64,
  submitBinancePayment,
  submitNagadBkashPayment,
} from '../services/subscriptionService';

interface BuyModalProps {
  pkg: SubscriptionPackage;
  uid: string;
  userEmail: string;
  nagadNumber: string;
  bkashNumber: string;
  binancePayId: string;
  onClose: () => void;
  onSuccess: (message: string) => void;
}

export const BuyModal: React.FC<BuyModalProps> = ({
  pkg,
  uid,
  userEmail,
  nagadNumber,
  bkashNumber,
  binancePayId,
  onClose,
  onSuccess,
}) => {
  const [method, setMethod] = useState<PaymentMethod>('Nagad');
  const [copiedField, setCopiedField] = useState<string | null>(null);
  const [senderNumber, setSenderNumber] = useState('');
  const [trxId, setTrxId] = useState('');
  const [senderBinanceId, setSenderBinanceId] = useState('');
  const [screenshotBase64, setScreenshotBase64] = useState('');
  const [screenshotBytes, setScreenshotBytes] = useState(0);
  const [compressing, setCompressing] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const handleCopy = async (label: string, value: string) => {
    try {
      await navigator.clipboard.writeText(value);
      setCopiedField(label);
      setTimeout(() => setCopiedField(null), 1800);
    } catch {
      setError('Clipboard permission denied. Please copy manually.');
    }
  };

  const handleFileChange = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    setError(null);
    setCompressing(true);
    try {
      const result = await compressImageToBase64(file);
      setScreenshotBase64(result.base64DataUrl);
      setScreenshotBytes(result.byteLength);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Screenshot processing failed.');
    } finally {
      setCompressing(false);
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      if (method === 'Binance') {
        await submitBinancePayment({
          uid,
          userEmail,
          pkg,
          binanceReceiverId: binancePayId,
          senderBinanceId,
          screenshotBase64,
        });
      } else {
        await submitNagadBkashPayment({
          uid,
          userEmail,
          pkg,
          method,
          senderNumber,
          trxId,
        });
      }
      onSuccess(`${method} payment request submitted! Waiting for admin verification.`);
      onClose();
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Payment submission failed.');
    } finally {
      setSubmitting(false);
    }
  };

  const activeReceiver =
    method === 'Nagad' ? nagadNumber : method === 'bKash' ? bkashNumber : binancePayId;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 backdrop-blur-md p-4">
      <div className="cyber-card w-full max-w-lg rounded-3xl p-6 max-h-[92vh] overflow-y-auto">
        <div className="flex items-start justify-between gap-4 mb-5">
          <div>
            <h3 className="text-xl font-bold text-white">Purchase {pkg.name}</h3>
            <p className="text-xs text-violet-300 mt-0.5">
              {pkg.durationLabel} • {pkg.priceBdt} ৳ (${pkg.priceUsd.toFixed(2)} / {pkg.usdCents} Cents)
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="btn-press rounded-xl p-2 bg-violet-950/70 border border-violet-700/40 text-slate-300 hover:text-white"
            aria-label="Close payment modal"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* Payment Method Selector */}
        <div className="grid grid-cols-3 gap-2 p-1.5 rounded-2xl bg-[#0A0516] border border-violet-800/40 mb-5">
          {(['Nagad', 'bKash', 'Binance'] as PaymentMethod[]).map((m) => (
            <button
              key={m}
              type="button"
              onClick={() => {
                setMethod(m);
                setError(null);
              }}
              className={`btn-press py-2.5 rounded-xl text-xs font-bold transition-all ${
                method === m
                  ? 'bg-gradient-to-r from-violet-600 to-purple-600 text-white shadow-md shadow-violet-700/40'
                  : 'text-slate-400 hover:text-white'
              }`}
            >
              {m === 'Binance' ? 'Binance Pay' : `${m} (Personal)`}
            </button>
          ))}
        </div>

        {/* Receiver Instruction Card */}
        <div className="rounded-2xl bg-[#0A0516] border border-violet-700/45 p-4 mb-5">
          <div className="text-[11px] uppercase tracking-wider font-semibold text-violet-300/80 mb-1.5">
            {method === 'Binance'
              ? `Send $${pkg.priceUsd.toFixed(2)} (${pkg.usdCents} Cents) to Binance Pay ID`
              : `Send Money (${pkg.priceBdt} ৳) to ${method} Personal`}
          </div>
          <div className="flex items-center justify-between gap-3">
            <code className="text-lg font-extrabold tracking-wide text-white font-mono">{activeReceiver}</code>
            <button
              type="button"
              onClick={() => handleCopy(method, activeReceiver)}
              className="btn-press inline-flex items-center gap-1.5 rounded-xl bg-violet-700/80 hover:bg-violet-600 px-3 py-1.5 text-xs font-semibold text-white"
            >
              {copiedField === method ? <Check className="h-3.5 w-3.5 text-emerald-300" /> : <Copy className="h-3.5 w-3.5" />}
              {copiedField === method ? 'Copied' : 'Copy'}
            </button>
          </div>
        </div>

        <form onSubmit={handleSubmit} className="space-y-4">
          {method !== 'Binance' ? (
            <>
              <div>
                <label className="block text-xs font-medium text-violet-200 mb-1.5">
                  Your {method} Sender Number
                </label>
                <input
                  type="tel"
                  required
                  value={senderNumber}
                  onChange={(e) => setSenderNumber(e.target.value)}
                  placeholder="01XXXXXXXXX"
                  className="w-full rounded-xl bg-[#0A0516] border border-violet-700/40 px-4 py-3 text-sm text-white placeholder-slate-500 focus:outline-none focus:border-violet-400"
                />
              </div>
              <div>
                <label className="block text-xs font-medium text-violet-200 mb-1.5">
                  Unique Transaction ID (TrxID)
                </label>
                <input
                  type="text"
                  required
                  value={trxId}
                  onChange={(e) => setTrxId(e.target.value.toUpperCase())}
                  placeholder="e.g., BKD8X92MP1"
                  className="w-full rounded-xl bg-[#0A0516] border border-violet-700/40 px-4 py-3 text-sm font-mono uppercase text-white placeholder-slate-500 focus:outline-none focus:border-violet-400"
                />
              </div>
            </>
          ) : (
            <>
              <div>
                <label className="block text-xs font-medium text-violet-200 mb-1.5">
                  Your Binance Pay ID / Order ID
                </label>
                <input
                  type="text"
                  required
                  value={senderBinanceId}
                  onChange={(e) => setSenderBinanceId(e.target.value)}
                  placeholder="Enter your Binance ID"
                  className="w-full rounded-xl bg-[#0A0516] border border-violet-700/40 px-4 py-3 text-sm text-white placeholder-slate-500 focus:outline-none focus:border-violet-400"
                />
              </div>
              <div>
                <label className="block text-xs font-medium text-violet-200 mb-1.5">
                  Payment Screenshot (Auto-Compressed &lt; 150KB)
                </label>
                <label className="flex flex-col items-center justify-center rounded-2xl border-2 border-dashed border-violet-700/50 bg-[#0A0516]/80 p-4 cursor-pointer hover:border-violet-500 transition-colors">
                  {compressing ? (
                    <Loader2 className="h-6 w-6 text-violet-400 animate-spin" />
                  ) : screenshotBase64 ? (
                    <div className="flex flex-col items-center gap-2">
                      <img
                        src={screenshotBase64}
                        alt="Compressed Binance payment proof"
                        className="max-h-32 rounded-xl border border-violet-700/40"
                      />
                      <span className="text-[11px] text-emerald-300 font-medium">
                        Compressed Ready ({Math.round(screenshotBytes / 1024)} KB) — Click to replace
                      </span>
                    </div>
                  ) : (
                    <>
                      <ImagePlus className="h-6 w-6 text-violet-400 mb-1.5" />
                      <span className="text-xs text-slate-300 font-medium">Click to choose screenshot</span>
                    </>
                  )}
                  <input type="file" accept="image/*" onChange={handleFileChange} className="hidden" />
                </label>
              </div>
            </>
          )}

          {error && (
            <div className="rounded-xl bg-rose-950/60 border border-rose-500/40 px-3.5 py-2.5 text-xs text-rose-200">
              {error}
            </div>
          )}

          <button
            type="submit"
            disabled={submitting || compressing}
            className="btn-cyber w-full rounded-xl py-3.5 text-sm font-semibold text-white flex items-center justify-center gap-2 disabled:opacity-60"
          >
            {submitting ? (
              <>
                <Loader2 className="h-4 w-4 animate-spin" />
                Submitting Verification Request...
              </>
            ) : (
              <>
                <ShieldCheck className="h-4 w-4" />
                Submit {method} Payment
              </>
            )}
          </button>
        </form>
      </div>
    </div>
  );
};
