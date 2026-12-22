import { Component, type ErrorInfo, lazy, type ReactNode, Suspense, useCallback, useState } from 'react';
import { isNativeAndroidBridge } from './api/argonClient';
import { TiyinMainApp } from './components/main/TiyinMainApp';
import { detectDevicePlatform, DeviceShell } from './components/DeviceShell';
import { t } from './i18n/index.ts';

const ONBOARDING_DONE_KEY = 'tiyin_onboarding_done';

const LazyWelcomePart1View = lazy(() =>
  import('./components/WelcomePart1View').then((m) => ({ default: m.WelcomePart1View })),
);

type AppViewMode = 'main' | 'onboarding' | 'add-card';

function sanitizeErrorForNative(raw: string): string {
  return raw
    .replace(/\b(?:\d[\s-]?){13,19}\b/g, '[REDACTED]')
    .replace(/Bearer\s+\S+/gi, 'Bearer [REDACTED]')
    .replace(/\bsk-[A-Za-z0-9_-]{8,}\b/g, 'sk-[REDACTED]')
    .slice(0, 240);
}

class UiErrorBoundary extends Component<
  { children: ReactNode; onRecoverToWallet: () => void },
  { errorMessage: string | null }
> {
  state = { errorMessage: null as string | null };

  static getDerivedStateFromError(err: Error) {
    return { errorMessage: err?.message || t('app.error.interface') };
  }

  componentDidCatch(error: Error, _info: ErrorInfo) {
    try {
      window.__TIYIN_NATIVE__?.reportUiError?.(
        sanitizeErrorForNative(error.message || 'Render error'),
      );
    } catch {
    }
  }

  render() {
    if (this.state.errorMessage) {
      return (
        <div className="flex h-dvh w-screen flex-col items-center justify-center bg-[#FAFAFC] px-6 text-center">
          <p className="text-[17px] font-semibold text-[#111114]">{t('app.error.renderFailed')}</p>
          <p className="mt-2 max-w-[300px] text-[12.5px] text-[#71717A]">{this.state.errorMessage}</p>
          <button
            type="button"
            onClick={() => {
              this.setState({ errorMessage: null });
              this.props.onRecoverToWallet();
            }}
            className="mt-5 h-[44px] rounded-full bg-[#111114] px-6 text-[13.5px] font-medium text-white cursor-pointer"
          >
            {t('app.error.openWallet')}
          </button>
        </div>
      );
    }
    return this.props.children;
  }
}

export default function App() {
  const [platform] = useState(detectDevicePlatform);
  const isNativeAndroid = isNativeAndroidBridge();
  const [statusBarTone, setStatusBarTone] = useState<'dark' | 'light'>('dark');
  const [flowNonce, setFlowNonce] = useState(0);
  const [viewMode, setViewMode] = useState<AppViewMode>(() => {
    try {
      if (typeof window !== 'undefined' && window.localStorage.getItem(ONBOARDING_DONE_KEY) === '1') {
        return 'main';
      }
    } catch {
    }
    return 'onboarding';
  });

  const handleEnterMainWallet = useCallback(() => {
    try {
      if (typeof window !== 'undefined') {
        window.localStorage.setItem(ONBOARDING_DONE_KEY, '1');
      }
    } catch {
    }
    setViewMode('main');
  }, []);

  const handleOpenAddCard = useCallback(() => {
    setFlowNonce((n) => n + 1);
    setViewMode('add-card');
  }, []);

  const handleReplayOnboarding = useCallback(() => {
    setFlowNonce((n) => n + 1);
    setViewMode('onboarding');
  }, []);

  return (
    <UiErrorBoundary onRecoverToWallet={handleEnterMainWallet}>
      <main className="relative h-dvh w-screen overflow-hidden">
        {viewMode === 'main' ? (
          <DeviceShell
            platform={platform}
            statusBarTone={statusBarTone}
            backgroundClassName="bg-[#FAFAFC]"
            dataAttributes={{ 'data-onboarding-complete': '1' }}
          >
            <TiyinMainApp
              active
              platform={platform}
              isNativeAndroid={isNativeAndroid}
              onStatusBarToneChange={setStatusBarTone}
              onOpenAddCard={handleOpenAddCard}
              onReplayOnboarding={handleReplayOnboarding}
            />
          </DeviceShell>
        ) : (
          <Suspense fallback={null}>
            <LazyWelcomePart1View
              key={`${viewMode}-${flowNonce}`}
              initialMode={viewMode === 'add-card' ? 'add-card' : 'onboarding'}
              onEnterMainWallet={handleEnterMainWallet}
            />
          </Suspense>
        )}
      </main>
    </UiErrorBoundary>
  );
}
