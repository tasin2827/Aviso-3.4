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

  await Promise.all(
    EXTENSION_FILES.map(async (filename) => {
      const response = await fetch(`/aviso-extension/${filename}?v=${Date.now()}`, {
        cache: 'no-store',
      });
      if (!response.ok) {
        throw new Error(`Missing extension file: ${filename} (${response.status})`);
      }
      const text = await response.text();
      if (filename !== 'popup.html' && filename !== 'offscreen.html' && text.trimStart().startsWith('<!doctype')) {
        throw new Error(`Unexpected HTML fallback received for ${filename}`);
      }
      rootFolder.file(filename, text);
    })
  );

  const blob = await zip.generateAsync({ type: 'blob' });
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = 'aviso-extension.zip';
  document.body.appendChild(anchor);
  anchor.click();
  document.body.removeChild(anchor);
  URL.revokeObjectURL(url);
}
