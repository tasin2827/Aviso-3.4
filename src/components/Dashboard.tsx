import React, { useState } from 'react';
import {
  CheckCircle2,
  Clock,
  Download,
  FolderArchive,
  Laptop,
  Loader2,
  Smartphone,
} from 'lucide-react';
import { downloadExtensionZip } from '../utils/extensionZip';

interface DashboardProps {
  planLabel: string;
  remainingFormatted: string;
  expiresAtLabel: string;
  userEmail: string;
}

export const Dashboard: React.FC<DashboardProps> = ({
  planLabel,
  remainingFormatted,
  expiresAtLabel,
  userEmail,
}) => {
  const [downloading, setDownloading] = useState(false);
  const [downloadStatus, setDownloadStatus] = useState<string | null>(null);
  const [downloadError, setDownloadError] = useState<string | null>(null);

  const handleDownloadZip = async () => {
    setDownloading(true);
    setDownloadError(null);
    setDownloadStatus(null);
    try {
      await downloadExtensionZip();
      setDownloadStatus('Downloaded aviso-extension.zip! Extract (on PC) or import ZIP directly in Kiwi Browser.');
    } catch (err: unknown) {
      setDownloadError(err instanceof Error ? err.message : 'ZIP generation failed.');
    } finally {
      setDownloading(false);
    }
  };

  return (
    <div className="space-y-6">
      {/* Active License Hero Card */}
      <div className="cyber-card rounded-3xl p-6 sm:p-8 border-emerald-500/40 relative overflow-hidden">
        <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-6">
          <div className="space-y-2">
            <div className="inline-flex items-center gap-2 rounded-full bg-emerald-500/15 border border-emerald-400/35 px-3 py-1 text-xs font-bold text-emerald-300">
              <CheckCircle2 className="h-3.5 w-3.5" />
              ACTIVE SUBSCRIPTION VERIFIED
            </div>
            <h2 className="text-2xl sm:text-3xl font-extrabold text-white tracking-tight">
              {planLabel} Unlocked
            </h2>
            <p className="text-sm text-slate-300">
              Signed in as <span className="text-violet-300 font-medium">{userEmail}</span> • Expires {expiresAtLabel}
            </p>
          </div>

          <div className="flex flex-col sm:flex-row items-stretch sm:items-center gap-4">
            <div className="rounded-2xl bg-[#0A0516]/90 border border-violet-600/45 px-5 py-3.5 text-center">
              <div className="flex items-center justify-center gap-1.5 text-[11px] font-semibold uppercase tracking-wider text-violet-300/80">
                <Clock className="h-3.5 w-3.5" />
                Server Remaining Time
              </div>
              <div className="text-2xl font-black font-mono text-white mt-0.5">{remainingFormatted}</div>
            </div>

            <button
              type="button"
              onClick={handleDownloadZip}
              disabled={downloading}
              className="btn-cyber rounded-2xl px-6 py-4 text-sm font-bold text-white flex items-center justify-center gap-2.5 disabled:opacity-60"
            >
              {downloading ? (
                <Loader2 className="h-5 w-5 animate-spin" />
              ) : (
                <Download className="h-5 w-5" />
              )}
              {downloading ? 'Building ZIP...' : 'Download Extension (.zip)'}
            </button>
          </div>
        </div>

        {downloadStatus && (
          <div className="mt-4 rounded-xl bg-emerald-950/60 border border-emerald-500/40 px-4 py-2.5 text-xs text-emerald-200 flex items-center gap-2">
            <FolderArchive className="h-4 w-4 shrink-0" />
            {downloadStatus}
          </div>
        )}
        {downloadError && (
          <div className="mt-4 rounded-xl bg-rose-950/60 border border-rose-500/40 px-4 py-2.5 text-xs text-rose-200">
            {downloadError}
          </div>
        )}
      </div>

      {/* Installation Instructions */}
      <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
        <div className="cyber-card rounded-3xl p-6">
          <div className="flex items-center gap-2.5 mb-4">
            <div className="h-9 w-9 rounded-xl bg-violet-600/20 border border-violet-500/40 flex items-center justify-center text-violet-300">
              <Laptop className="h-4 w-4" />
            </div>
            <div>
              <h3 className="text-base font-bold text-white">PC Google Chrome Install</h3>
              <p className="text-xs text-slate-400">Windows / macOS / Linux</p>
            </div>
          </div>
          <ol className="space-y-2.5 text-xs text-slate-300 list-decimal list-inside leading-relaxed">
            <li>Click <strong className="text-white">Download Extension (.zip)</strong> above and extract the folder.</li>
            <li>Open <code className="text-violet-300 bg-violet-950/70 px-1.5 py-0.5 rounded">chrome://extensions</code> in Chrome.</li>
            <li>Enable <strong className="text-white">Developer mode</strong> in the top-right corner.</li>
            <li>Click <strong className="text-white">Load unpacked</strong> and select the extracted <code className="text-violet-300">aviso-extension</code> folder.</li>
            <li>Pin the extension icon, sign in with your Email & Password, and press <strong className="text-white">Start</strong>.</li>
          </ol>
        </div>

        <div className="cyber-card rounded-3xl p-6">
          <div className="flex items-center gap-2.5 mb-4">
            <div className="h-9 w-9 rounded-xl bg-fuchsia-600/20 border border-fuchsia-500/40 flex items-center justify-center text-fuchsia-300">
              <Smartphone className="h-4 w-4" />
            </div>
            <div>
              <h3 className="text-base font-bold text-white">Android Kiwi / Mises Browser</h3>
              <p className="text-xs text-slate-400">Mobile 24/7 Background Extension</p>
            </div>
          </div>
          <ol className="space-y-2.5 text-xs text-slate-300 list-decimal list-inside leading-relaxed">
            <li>Download <strong className="text-white">aviso-extension.zip</strong> directly on your Android phone.</li>
            <li>Open <strong className="text-white">Kiwi Browser</strong> or <strong className="text-white">Mises Browser</strong> and go to Menu → Extensions.</li>
            <li>Turn ON <strong className="text-white">Developer mode</strong>.</li>
            <li>Tap <strong className="text-white">+(from .zip/.crx/.user.js)</strong> and pick <code className="text-violet-300">aviso-extension.zip</code>.</li>
            <li>Open the Aviso Pro extension popup tab, log in once, toggle YouTube/Surfing ON, and run!</li>
          </ol>
        </div>
      </div>
    </div>
  );
};
