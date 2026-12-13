import JSZip from 'jszip';

export const EXTENSION_FILES = [
  'manifest.json',
  'config.js',
  'popup.html',
  'popup.css',
  'popup.js',
  'background.js',
  'content-aviso.js',
  'content-youtube.js',
  'content-captcha.js',
  'offscreen.html',
  'offscreen.js',
] as const;

export async function downloadExtensionZip(): Promise<void> {
  const zip = new JSZip();
  const rootFolder = zip.folder('aviso-extension');
  if (!rootFolder) {
    throw new Error('Could not initialize ZIP archive.');
  }
  const archiveDate = new Date();

  await Promise.all(
    EXTENSION_FILES.map(async (filename) => {
      const response = await fetch(`/aviso-extension/${filename}?v=${Date.now()}`, {
        cache: 'no-store',
      });
      if (!response.ok) {
        throw new Error(`Missing extension file: ${filename} (${response.status})`);
      }
      const buffer = await response.arrayBuffer();
      if (buffer.byteLength === 0) {
        throw new Error(`Empty extension file: ${filename}`);
      }
      if (filename !== 'popup.html' && filename !== 'offscreen.html') {
        const headText = new TextDecoder().decode(buffer.slice(0, 64)).trimStart().toLowerCase();
        if (headText.startsWith('<!doctype') || headText.startsWith('<html')) {
          throw new Error(`Unexpected HTML fallback received for ${filename}`);
        }
      }
      rootFolder.file(filename, buffer, { date: archiveDate });
    })
  );

  const blob = await zip.generateAsync({
    type: 'blob',
    mimeType: 'application/zip',
    compression: 'DEFLATE',
    compressionOptions: { level: 6 },
  });
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = 'aviso-extension.zip';
  anchor.rel = 'noopener';
  document.body.appendChild(anchor);
  anchor.click();
  document.body.removeChild(anchor);
  window.setTimeout(() => {
    URL.revokeObjectURL(url);
  }, 60000);
}
