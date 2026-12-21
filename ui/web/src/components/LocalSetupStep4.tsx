import { memo, useEffect, useState } from 'react';
import {
  fetchSystemPermissionsApi,
  isNativeAndroidBridge,
  isAppLockedError,
  openBatterySettingsApi,
  openNotificationAccessApi,
  requestPinSetupApi,
} from '../api/argonClient';
import { leatherFoley } from '../utils/leatherFoleyAudio';
import { t, useLocale } from '../i18n/index.ts';
import type { DevicePlatform } from './DockedCardScene3D';

export interface LocalSetupStep4Props {
  active: boolean;
  completed: boolean;
  platform: DevicePlatform;
  onPinBeatActiveChange: (isPinBeatActive: boolean) => void;
  notificationsEnabled: boolean;
  onNotificationsEnabledChange: (enabled: boolean) => void;
  backgroundEnabled: boolean;
  onBackgroundEnabledChange: (enabled: boolean) => void;
  onFinishOnboarding: () => void;
  onReplayOnboarding: () => void;
}

interface NativeToggleProps {
  checked: boolean;
  isIos: boolean;
  label: string;
  onChange: (next: boolean) => void;
  testId: string;
}

function NativeToggle({ checked, isIos, label, onChange, testId }: NativeToggleProps) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={label}
      data-testid={testId}
      onClick={() => onChange(!checked)}
      className={`relative inline-flex shrink-0 items-center rounded-full p-[2px] transition-colors duration-200 ease-out cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-[#111114]/30 ${
        isIos ? 'h-[28px] w-[48px]' : 'h-[26px] w-[46px]'
      } ${checked ? 'bg-[#111114]' : 'bg-[#E4E4E7]'}`}
    >
      <span
        aria-hidden="true"
        className={`rounded-full bg-white shadow-[0_1px_3px_rgba(15,23,42,0.22)] transition-transform duration-[260ms] ease-[cubic-bezier(0.34,1.56,0.64,1)] ${
          isIos
            ? `h-[24px] w-[24px] ${checked ? 'translate-x-[20px]' : 'translate-x-0'}`
            : `h-[22px] w-[22px] ${checked ? 'translate-x-[20px]' : 'translate-x-0'}`
        }`}
      />
    </button>
  );
}

export const LocalSetupStep4 = memo(function LocalSetupStep4({
  active,
  completed,
  platform,
  onPinBeatActiveChange,
  notificationsEnabled,
  onNotificationsEnabledChange,
  backgroundEnabled,
  onBackgroundEnabledChange,
  onFinishOnboarding,
  onReplayOnboarding,
}: LocalSetupStep4Props) {
  useLocale();
  const isIos = platform === 'ios';
  const isNativeAndroid = isNativeAndroidBridge();

  const [ready, setReady] = useState(false);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);

  // The native overlay owns PIN entry, confirmation, storage and the demo choice.
  useEffect(() => {
    let current = true;
    setReady(false);
    setFailed(false);
    if (!active) return;
    async function start() {
      try {
        if (isNativeAndroid) {
          const permissions = await fetchSystemPermissionsApi();
          if (!current) return;
          onNotificationsEnabledChange(permissions.notification_access_granted);
          onBackgroundEnabledChange(permissions.battery_optimization_ignored);
          if (!permissions.pin_set && !permissions.demo_skipped) {
            try {
              await requestPinSetupApi();
            } catch (err) {
              // The native PIN overlay may lock the bridge before this POST returns.
              if (!isAppLockedError(err)) throw err;
            }
          }
        }
        if (current) setReady(true);
      } catch {
        if (current) setFailed(true);
      }
    }
    void start();
    // Returning from Android settings must reflect the actual grant, including cancellation.
    function syncGrants() {
      if (!isNativeAndroid) return;
      void fetchSystemPermissionsApi().then(perms => {
        if (!current) return;
        onNotificationsEnabledChange(perms.notification_access_granted);
        onBackgroundEnabledChange(perms.battery_optimization_ignored);
      }).catch(() => {});
    }
    window.addEventListener('focus', syncGrants);
    return () => {
      current = false;
      window.removeEventListener('focus', syncGrants);
    };
  }, [active, isNativeAndroid, attempt]);

  useEffect(() => {
    onPinBeatActiveChange(false);
    return () => {
      onPinBeatActiveChange(false);
    };
  }, [onPinBeatActiveChange]);

  const isPermissionsBeat = active && ready && !failed;
  return (
    <>
      <div
        aria-hidden={!active}
        data-testid="local-setup-stage"
        data-setup-beat={ready ? 'permissions' : 'security'}
        className={active ? 'absolute inset-0 z-[38]' : 'hidden'}
      >
        {failed && (
          <div className="absolute inset-0 grid place-items-center">
            <button onClick={() => setAttempt(value => value + 1)}>{t('common.retry')}</button>
          </div>
        )}
        <div
          aria-hidden={!isPermissionsBeat}
          data-testid="setup-beat-permissions"
          className={`absolute inset-0 flex flex-col justify-between transition-all duration-[320ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
            isPermissionsBeat
              ? 'opacity-100 translate-y-0 pointer-events-auto'
              : 'opacity-0 translate-y-4 pointer-events-none'
          }`}
        >
          <div>
            <div className={`px-6 ${isIos ? 'pt-[126px]' : 'pt-[114px]'}`}>
              <h1
                data-testid="setup-permissions-title"
                className="text-[22px] leading-[28px] font-semibold tracking-[-0.02em] text-[#111114]"
              >
                {t('setup.perms.title')}
              </h1>
              <p className="mt-1 text-[13px] leading-[18px] font-normal text-[#71717A]">
                {t('setup.perms.subtitle')}
              </p>
            </div>

            <div className="mt-8 px-6">
              <div className="flex items-center justify-between gap-4 py-4">
                <div className="min-w-0">
                  <p className="text-[15px] leading-[20px] font-medium tracking-[-0.01em] text-[#111114]">
                    {t('setup.perms.notifTitle')}
                  </p>
                  <p className="mt-0.5 text-[12.5px] leading-[17px] text-[#71717A]">
                    {t('setup.perms.notifSubtitle')}
                  </p>
                </div>
                <NativeToggle
                  checked={notificationsEnabled}
                  isIos={isIos}
                  label={t('setup.perms.notifTitle')}
                  onChange={() => {
                    leatherFoley.unlock();
                    void openNotificationAccessApi().catch(() => setFailed(true));
                  }}
                  testId="toggle-notifications"
                />
              </div>

              <div className="h-px w-full bg-[#EFEFF2]" />

              <div className="flex items-center justify-between gap-4 py-4">
                <div className="min-w-0">
                  <p className="text-[15px] leading-[20px] font-medium tracking-[-0.01em] text-[#111114]">
                    {t('setup.perms.bgTitle')}
                  </p>
                  <p className="mt-0.5 text-[12.5px] leading-[17px] text-[#71717A]">
                    {t('setup.perms.bgSubtitle')}
                  </p>
                </div>
                <NativeToggle
                  checked={backgroundEnabled}
                  isIos={isIos}
                  label={t('setup.perms.bgTitle')}
                  onChange={() => {
                    leatherFoley.unlock();
                    void openBatterySettingsApi().catch(() => setFailed(true));
                  }}
                  testId="toggle-background"
                />
              </div>
            </div>
          </div>

          <div className="px-6 pb-8">
            <button
              type="button"
              data-testid="setup-start-work-btn"
              tabIndex={isPermissionsBeat ? 0 : -1}
              onClick={onFinishOnboarding}
              className="h-[50px] w-full rounded-full bg-[#111114] text-[15px] font-medium tracking-[-0.01em] text-white transition-all hover:bg-zinc-800 active:scale-[0.98] whitespace-nowrap cursor-pointer"
            >
              {t('setup.perms.start')}
            </button>
          </div>
        </div>
      </div>

      <div
        aria-hidden={!completed}
        data-testid="onboarding-complete-stage"
        className={`absolute inset-0 z-[38] flex flex-col items-center justify-center px-7 text-center transition-all duration-[300ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
          completed
            ? 'opacity-100 translate-y-0 pointer-events-auto'
            : 'opacity-0 translate-y-3 pointer-events-none'
        }`}
      >
        <h1
          data-testid="onboarding-complete-title"
          className="text-[22px] leading-[28px] font-semibold tracking-[-0.02em] text-[#111114]"
        >
          {t('setup.done.title')}
        </h1>

        <button
          type="button"
          data-testid="replay-onboarding-btn"
          tabIndex={completed ? 0 : -1}
          onClick={onReplayOnboarding}
          className="mt-6 h-[44px] rounded-full bg-[#111114] px-7 text-[14px] font-medium tracking-[-0.01em] text-white transition-all hover:bg-zinc-800 active:scale-[0.97] whitespace-nowrap cursor-pointer"
        >
          {t('common.retry')}
        </button>
      </div>
    </>
  );
});
