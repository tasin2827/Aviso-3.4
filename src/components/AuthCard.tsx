import React, { useState } from 'react';
import { KeyRound, Lock, Mail, ShieldCheck, Sparkles, User as UserIcon } from 'lucide-react';
import {
  loginWithEmailPassword,
  sendResetEmail,
  signUpWithEmailPassword,
} from '../services/subscriptionService';

interface AuthCardProps {
  deviceId: string;
  initialNotice?: string | null;
  firebaseReady: boolean;
}

export const AuthCard: React.FC<AuthCardProps> = ({ deviceId, initialNotice, firebaseReady }) => {
  const [mode, setMode] = useState<'login' | 'signup'>('login');
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(initialNotice || null);
  const [info, setInfo] = useState<string | null>(null);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!firebaseReady) {
      setError('Firebase Web Config placeholders detected. Configure src/firebaseConfig.ts first.');
      return;
    }
    setError(null);
    setInfo(null);
    setLoading(true);
    try {
      if (mode === 'login') {
        await loginWithEmailPassword(email, password);
      } else {
        if (password.length < 6) {
          throw new Error('Password must be at least 6 characters long.');
        }
        await signUpWithEmailPassword(email, password, name);
      }
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Authentication failed.';
      setError(msg.replace('Firebase: ', ''));
    } finally {
      setLoading(false);
    }
  };

  const handleForgotPassword = async () => {
    if (!firebaseReady) {
      setError('Configure src/firebaseConfig.ts first.');
      return;
    }
    setError(null);
    setInfo(null);
    try {
      await sendResetEmail(email);
      setInfo('Password reset link sent to your email inbox (check spam if not visible).');
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Could not send reset email.');
    }
  };

  return (
    <div className="mx-auto max-w-md w-full cyber-card rounded-3xl p-6 sm:p-8">
      <div className="flex items-center justify-between mb-6">
        <div className="flex items-center gap-3">
          <div className="h-11 w-11 rounded-2xl bg-gradient-to-br from-violet-600 to-fuchsia-600 flex items-center justify-center shadow-lg shadow-violet-700/40">
            <Sparkles className="h-5 w-5 text-white" />
          </div>
          <div>
            <h2 className="text-xl font-bold tracking-tight text-white">Aviso Pro Portal</h2>
            <p className="text-xs text-violet-300/80">Email & Password Device-Locked Access</p>
          </div>
        </div>
        <span className="inline-flex items-center gap-1 rounded-full bg-violet-950/80 border border-violet-700/40 px-2.5 py-1 text-[11px] font-medium text-violet-200">
          <ShieldCheck className="h-3.5 w-3.5 text-emerald-400" />
          1 Device
        </span>
      </div>

      {/* Login / Sign Up Tabs */}
      <div className="grid grid-cols-2 gap-1.5 p-1 rounded-2xl bg-[#0A0516] border border-violet-800/35 mb-6">
        <button
          type="button"
          onClick={() => {
            setMode('login');
            setError(null);
            setInfo(null);
          }}
          className={`btn-press py-2.5 rounded-xl text-sm font-semibold transition-all ${
            mode === 'login'
              ? 'bg-gradient-to-r from-violet-600 to-purple-600 text-white shadow-md shadow-violet-700/40'
              : 'text-slate-400 hover:text-white'
          }`}
        >
          Login
        </button>
        <button
          type="button"
          onClick={() => {
            setMode('signup');
            setError(null);
            setInfo(null);
          }}
          className={`btn-press py-2.5 rounded-xl text-sm font-semibold transition-all ${
            mode === 'signup'
              ? 'bg-gradient-to-r from-violet-600 to-purple-600 text-white shadow-md shadow-violet-700/40'
              : 'text-slate-400 hover:text-white'
          }`}
        >
          Sign Up
        </button>
      </div>

      <form onSubmit={handleSubmit} className="space-y-4">
        {mode === 'signup' && (
          <div>
            <label className="block text-xs font-medium text-violet-200/85 mb-1.5">Full Name (Optional)</label>
            <div className="relative">
              <UserIcon className="h-4 w-4 text-violet-400 absolute left-3.5 top-1/2 -translate-y-1/2" />
              <input
                type="text"
                value={name}
                onChange={(e) => setName(e.target.value)}
                placeholder="Your display name"
                className="w-full rounded-xl bg-[#0A0516] border border-violet-700/40 pl-10 pr-4 py-3 text-sm text-white placeholder-slate-500 focus:outline-none focus:border-violet-400 transition-colors"
              />
            </div>
          </div>
        )}

        <div>
          <label className="block text-xs font-medium text-violet-200/85 mb-1.5">Email Address</label>
          <div className="relative">
            <Mail className="h-4 w-4 text-violet-400 absolute left-3.5 top-1/2 -translate-y-1/2" />
            <input
              type="email"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="you@example.com"
              className="w-full rounded-xl bg-[#0A0516] border border-violet-700/40 pl-10 pr-4 py-3 text-sm text-white placeholder-slate-500 focus:outline-none focus:border-violet-400 transition-colors"
            />
          </div>
        </div>

        <div>
          <div className="flex items-center justify-between mb-1.5">
            <label className="block text-xs font-medium text-violet-200/85">Password</label>
            {mode === 'login' && (
              <button
                type="button"
                onClick={handleForgotPassword}
                className="text-xs font-medium text-violet-400 hover:text-violet-300 transition-colors"
              >
                Forgot Password?
              </button>
            )}
          </div>
          <div className="relative">
            <Lock className="h-4 w-4 text-violet-400 absolute left-3.5 top-1/2 -translate-y-1/2" />
            <input
              type="password"
              required
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="••••••••"
              className="w-full rounded-xl bg-[#0A0516] border border-violet-700/40 pl-10 pr-4 py-3 text-sm text-white placeholder-slate-500 focus:outline-none focus:border-violet-400 transition-colors"
            />
          </div>
        </div>

        {error && (
          <div className="rounded-xl bg-rose-950/60 border border-rose-500/40 px-3.5 py-2.5 text-xs text-rose-200">
            {error}
          </div>
        )}

        {info && (
          <div className="rounded-xl bg-emerald-950/60 border border-emerald-500/40 px-3.5 py-2.5 text-xs text-emerald-200">
            {info}
          </div>
        )}

        <button
          type="submit"
          disabled={loading}
          className="btn-cyber w-full rounded-xl py-3.5 text-sm font-semibold text-white flex items-center justify-center gap-2 disabled:opacity-60"
        >
          <KeyRound className="h-4 w-4" />
          {loading
            ? mode === 'login'
              ? 'Verifying Device & Signing In...'
              : 'Creating Device-Locked Account...'
            : mode === 'login'
              ? 'Sign In to Portal'
              : 'Create Account'}
        </button>
      </form>

      <div className="mt-5 pt-4 border-t border-violet-800/30 flex items-center justify-between text-[11px] text-slate-400">
        <span>Browser Device ID</span>
        <code className="text-violet-300 font-mono bg-violet-950/60 px-2 py-0.5 rounded-md">
          {deviceId.slice(0, 18)}…
        </code>
      </div>
    </div>
  );
};
