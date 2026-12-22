import { forwardRef, useEffect, useImperativeHandle, useRef, useState } from 'react';
import {
  isNativeAndroidBridge,
  startNativeVoiceApi,
  stopNativeVoiceApi,
} from '../../api/argonClient';
import { RealTiyinCoinImg } from './BankCardArtwork';
import { getLocale, t } from '../../i18n/index.ts';

export interface VoiceCoinOverlayHandle {
  finishAndGetTranscript: () => Promise<string | undefined>;
}

export interface VoiceCoinOverlayProps {
  open: boolean;
  onReleaseComplete: (spokenText?: string) => void;
  onCancel: () => void;
}

interface SpeechRecognitionAlternativeLike {
  transcript: string;
}

interface SpeechRecognitionResultLike {
  0: SpeechRecognitionAlternativeLike;
}

interface SpeechRecognitionEventLike {
  results: ArrayLike<SpeechRecognitionResultLike>;
}

interface SpeechRecognitionInstance {
  lang: string;
  interimResults: boolean;
  continuous: boolean;
  onresult: ((ev: SpeechRecognitionEventLike) => void) | null;
  onerror: (() => void) | null;
  start: () => void;
  stop: () => void;
}

type SpeechRecognitionCtor = new () => SpeechRecognitionInstance;

function getSpeechRecognitionCtor(): SpeechRecognitionCtor | null {
  if (typeof window === 'undefined') return null;
  const win = window as unknown as {
    SpeechRecognition?: SpeechRecognitionCtor;
    webkitSpeechRecognition?: SpeechRecognitionCtor;
  };
  return win.SpeechRecognition ?? win.webkitSpeechRecognition ?? null;
}

export const VoiceCoinOverlay = forwardRef<VoiceCoinOverlayHandle, VoiceCoinOverlayProps>(
function VoiceCoinOverlay({
  open,
  onReleaseComplete,
  onCancel,
}, ref) {
  const [liveTranscript, setLiveTranscript] = useState('');
  const [voiceErrorHint, setVoiceErrorHint] = useState<string | null>(null);
  const recognitionRef = useRef<SpeechRecognitionInstance | null>(null);
  const latestTranscriptRef = useRef('');
  const wasOpenRef = useRef(false);
  const isNative = isNativeAndroidBridge();

  useEffect(() => {
    if (!open) {
      const wasOpen = wasOpenRef.current;
      wasOpenRef.current = false;
      if (!wasOpen) {
        return;
      }
      setLiveTranscript('');
      setVoiceErrorHint(null);
      latestTranscriptRef.current = '';
      if (typeof window !== 'undefined') {
        window.__tiyinNativeVoiceEvent = undefined;
      }
      if (isNative) {
        void stopNativeVoiceApi().catch(() => {});
      }
      if (recognitionRef.current) {
        try {
          recognitionRef.current.stop();
        } catch {
        }
        recognitionRef.current = null;
      }
      return;
    }

    wasOpenRef.current = true;

    if (isNative) {
      let cancelled = false;
      window.__tiyinNativeVoiceEvent = (eventType, text) => {
        if (cancelled) return;
        const clean = text.trim();
        if (eventType === 'error') {
          setVoiceErrorHint(clean || t('voice.error.unrecognized'));
          return;
        }
        if (clean) {
          setVoiceErrorHint(null);
          latestTranscriptRef.current = clean;
          setLiveTranscript(clean);
        }
      };

      void startNativeVoiceApi(getLocale())
        .then((res) => {
          if (!cancelled && !res.ok && res.error) {
            setVoiceErrorHint(res.error);
          }
        })
        .catch((err) => {
          if (!cancelled) {
            setVoiceErrorHint(err instanceof Error ? err.message : t('voice.error.mic'));
          }
        });

      return () => {
        cancelled = true;
        window.__tiyinNativeVoiceEvent = undefined;
        void stopNativeVoiceApi().catch(() => {});
      };
    }

    const Ctor = getSpeechRecognitionCtor();
    if (Ctor) {
      try {
        const rec = new Ctor();
        rec.lang = getLocale() === 'uz' ? 'uz-UZ' : 'ru-RU';
        rec.interimResults = true;
        rec.continuous = false;
        rec.onresult = (ev) => {
          const parts: string[] = [];
          for (let i = 0; i < ev.results.length; i++) {
            const item = ev.results[i]?.[0]?.transcript;
            if (item) parts.push(item);
          }
          const combined = parts.join(' ').trim();
          if (combined) {
            latestTranscriptRef.current = combined;
            setLiveTranscript(combined);
          }
        };
        rec.onerror = () => {
          setVoiceErrorHint(t('voice.error.mic'));
        };
        rec.start();
        recognitionRef.current = rec;
      } catch {
        recognitionRef.current = null;
        setVoiceErrorHint(t('voice.error.unavailable'));
      }
    } else {
      setVoiceErrorHint(t('voice.error.unavailable'));
    }

    return () => {
      if (recognitionRef.current) {
        try {
          recognitionRef.current.stop();
        } catch {
        }
        recognitionRef.current = null;
      }
    };
  }, [open, isNative]);

  const finishAndGetTranscript = async (): Promise<string | undefined> => {
    if (isNative) {
      try {
        const res = await stopNativeVoiceApi();
        const nativeFinal = res.transcript?.trim() || latestTranscriptRef.current.trim();
        return nativeFinal || undefined;
      } catch {
        const cached = latestTranscriptRef.current.trim();
        return cached || undefined;
      }
    }
    const spoken = latestTranscriptRef.current.trim();
    return spoken || undefined;
  };

  useImperativeHandle(ref, () => ({
    finishAndGetTranscript,
  }));

  const handleConfirmRelease = async () => {
    if (isNative) {
      try {
        const res = await stopNativeVoiceApi();
        const nativeFinal = res.transcript?.trim() || latestTranscriptRef.current.trim();
        if (!nativeFinal) {
          setVoiceErrorHint(t('voice.error.empty'));
          onReleaseComplete(undefined);
          return;
        }
        onReleaseComplete(nativeFinal);
        return;
      } catch {
        const cached = latestTranscriptRef.current.trim();
        if (!cached) {
          setVoiceErrorHint(t('voice.error.mic'));
          onReleaseComplete(undefined);
          return;
        }
        onReleaseComplete(cached);
        return;
      }
    }
    const spoken = latestTranscriptRef.current.trim();
    if (!spoken) {
      setVoiceErrorHint(t('voice.error.empty'));
      onReleaseComplete(undefined);
      return;
    }
    onReleaseComplete(spoken);
  };

  return (
    <div
      aria-hidden={!open}
      data-testid="voice-coin-overlay"
      onClick={onCancel}
      className={`absolute inset-0 z-[51] flex flex-col items-center justify-center px-7 transition-all duration-[280ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
        open
          ? 'opacity-100 pointer-events-auto bg-[#0B0B0E]/42'
          : 'opacity-0 pointer-events-none bg-transparent'
      }`}
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className={`flex flex-col items-center text-center transition-transform duration-[320ms] ease-[cubic-bezier(0.22,1.15,0.36,1)] ${
          open ? 'translate-y-0 scale-100' : 'translate-y-10 scale-90'
        }`}
      >
        <div className="relative flex h-[176px] w-[176px] items-center justify-center">
          <div
            aria-hidden="true"
            style={{
              background:
                'radial-gradient(circle, rgba(243,220,139,0.58) 0%, rgba(212,175,55,0.34) 44%, rgba(180,138,34,0) 74%)',
              filter: 'blur(18px)',
            }}
            className="voice-gold-halo-outer pointer-events-none absolute inset-0 rounded-full"
          />
          <div
            aria-hidden="true"
            style={{
              background:
                'conic-gradient(from 0deg, rgba(243,220,139,0.72), rgba(212,175,55,0.22), rgba(255,244,199,0.78), rgba(180,138,34,0.24), rgba(243,220,139,0.72))',
              filter: 'blur(12px)',
            }}
            className="voice-gold-halo pointer-events-none absolute inset-5 rounded-full"
          />
          <div className="relative z-10 flex h-[96px] w-[96px] items-center justify-center rounded-full shadow-[0_14px_34px_rgba(180,138,34,0.45)]">
            <RealTiyinCoinImg size={88} />
          </div>
        </div>

        <p className="mt-2 text-[12px] font-medium tracking-[0.01em] text-[#F3DC8B]">
          {t('voice.listening')}
        </p>

        <p
          data-testid="voice-coin-transcript"
          className="mt-3 min-h-[32px] text-[21px] leading-[28px] font-semibold tracking-[-0.02em] text-white drop-shadow-[0_2px_10px_rgba(0,0,0,0.35)]"
        >
          {liveTranscript ? (
            `«${liveTranscript}»`
          ) : voiceErrorHint ? (
            <span className="text-[15px] leading-[22px] text-[#FCA5A5]">{voiceErrorHint}</span>
          ) : (
            <span className="text-[17px] leading-[24px] text-white/85">
              {t('voice.promptRu')}
            </span>
          )}
        </p>

        <button
          type="button"
          data-testid="voice-coin-release-btn"
          onClick={() => void handleConfirmRelease()}
          className="mt-6 rounded-full bg-white/14 px-4 py-2 text-[12px] font-medium text-white/90 backdrop-blur-md transition-colors hover:bg-white/22 cursor-pointer"
        >
          {t('voice.releaseHint')}
        </button>
      </div>
    </div>
  );
});
