import { createRoot } from 'react-dom/client';
import App from './App.tsx';
import { initLocale } from './i18n/index.ts';
import './index.css';

initLocale();

export function sanitizeUiErrorMessage(raw: string): string {
  return raw
    .replace(/\b(?:\d[\s-]?){13,19}\b/g, '[REDACTED]')
    .replace(/Bearer\s+\S+/gi, 'Bearer [REDACTED]')
    .replace(/\bsk-[A-Za-z0-9_-]{8,}\b/g, 'sk-[REDACTED]')
    .slice(0, 240);
}

function notifyNativeError(message: string) {
  try {
    window.__TIYIN_NATIVE__?.reportUiError?.(sanitizeUiErrorMessage(message));
  } catch {
  }
}

window.addEventListener('error', (event) => {
  const detail = event.message || String(event.error || 'Unknown script error');
  notifyNativeError(detail);
});

window.addEventListener('unhandledrejection', (event) => {
  const detail =
    event.reason instanceof Error
      ? event.reason.message
      : String(event.reason ?? 'Unhandled promise rejection');
  notifyNativeError(detail);
});

const rootEl = document.getElementById('root');
if (rootEl) {
  createRoot(rootEl).render(<App />);
  window.requestAnimationFrame(() => {
    try {
      window.__TIYIN_NATIVE__?.onUiReady?.();
    } catch {
    }
  });
}
