import { useEffect, useState } from 'react';
import { ru, type TranslationDict, type TranslationKey } from './ru.ts';
import { uz } from './uz.ts';

export type Locale = 'ru' | 'uz';

const STORAGE_KEY = 'tiyin_locale';
const DICTIONARIES: Record<Locale, TranslationDict> = { ru, uz };
const listeners = new Set<(locale: Locale) => void>();

function readStoredLocale(): Locale {
  if (typeof window === 'undefined') return 'ru';
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    return raw === 'uz' ? 'uz' : 'ru';
  } catch {
    return 'ru';
  }
}

let currentLocale: Locale = readStoredLocale();

function syncDocumentLang(locale: Locale) {
  if (typeof document !== 'undefined' && document.documentElement) {
    document.documentElement.lang = locale;
  }
}

export function initLocale(): Locale {
  currentLocale = readStoredLocale();
  syncDocumentLang(currentLocale);
  return currentLocale;
}

export function getLocale(): Locale {
  return currentLocale;
}

export function setLocale(locale: Locale): void {
  currentLocale = locale;
  if (typeof window !== 'undefined') {
    try {
      window.localStorage.setItem(STORAGE_KEY, locale);
    } catch {
      // Ignore storage errors
    }
  }
  syncDocumentLang(locale);
  listeners.forEach((fn) => fn(locale));
}

export function t(
  key: TranslationKey,
  params?: Record<string, string | number>,
  locale: Locale = currentLocale,
): string {
  const dict = DICTIONARIES[locale] ?? ru;
  let text = dict[key] ?? ru[key] ?? key;
  if (params) {
    for (const [k, v] of Object.entries(params)) {
      text = text.replaceAll(`{${k}}`, String(v));
    }
  }
  return text;
}

export function useLocale(): [Locale, (next: Locale) => void] {
  const [locale, setLocal] = useState<Locale>(currentLocale);
  useEffect(() => {
    const onChange = (next: Locale) => setLocal(next);
    listeners.add(onChange);
    return () => {
      listeners.delete(onChange);
    };
  }, []);
  return [locale, setLocale];
}

export { ru, uz, type TranslationKey, type TranslationDict };
