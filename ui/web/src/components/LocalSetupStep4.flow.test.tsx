import { render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { setLocale } from '../i18n/index.ts';
import { LocalSetupStep4 } from './LocalSetupStep4';

const { fetchPermsMock, requestPinSetupMock, isNativeMock } = vi.hoisted(() => ({
  fetchPermsMock: vi.fn(),
  requestPinSetupMock: vi.fn(async () => ({ ok: true })),
  isNativeMock: vi.fn(() => true),
}));

vi.mock('../api/argonClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../api/argonClient')>();
  return {
    ...actual,
    isNativeAndroidBridge: isNativeMock,
    isAppLockedError: (err: Error) => err.message === 'APP_LOCKED',
    fetchSystemPermissionsApi: fetchPermsMock,
    requestPinSetupApi: requestPinSetupMock,
  };
});

describe('LocalSetupStep4 single native PIN flow', () => {
  beforeEach(() => {
    setLocale('ru');
    fetchPermsMock.mockReset();
    requestPinSetupMock.mockClear();
    isNativeMock.mockReturnValue(true);
  });

  it.each([false, true])('opens the native keypad once, including a locked response (%s)', async (locksEarly) => {
    if (locksEarly) requestPinSetupMock.mockRejectedValueOnce(new Error('APP_LOCKED'));
    fetchPermsMock.mockResolvedValue({
      is_native_android: true,
      notification_access_granted: false,
      battery_optimization_ignored: false,
      microphone_granted: false,
      camera_granted: false,
      oem_vendor: 'SAMSUNG',
      capture_all_apps: false,
      pin_set: false,
      recent_notifications: [],
    });

    render(
      <LocalSetupStep4
        active={true}
        completed={false}
        platform="android"
        onPinBeatActiveChange={() => {}}
        notificationsEnabled={false}
        onNotificationsEnabledChange={() => {}}
        backgroundEnabled={false}
        onBackgroundEnabledChange={() => {}}
        onFinishOnboarding={() => {}}
        onReplayOnboarding={() => {}}
      />,
    );

    await waitFor(() => expect(requestPinSetupMock).toHaveBeenCalledTimes(1));
    expect(screen.queryByTestId('setup-native-pin-btn')).toBeNull();
    expect(screen.queryByTestId('setup-beat-security')).toBeNull();
    expect(screen.getByTestId('local-setup-stage').getAttribute('data-setup-beat')).toBe('permissions');
  });

  it.each([{pin_set: true}, {pin_set: false, demo_skipped: true}])('respects the existing security choice %o', async (choice) => {
    setLocale('uz');
    fetchPermsMock.mockResolvedValue({
      is_native_android: true,
      notification_access_granted: false,
      battery_optimization_ignored: false,
      microphone_granted: false,
      camera_granted: false,
      oem_vendor: 'SAMSUNG',
      capture_all_apps: false,
      ...choice,
      recent_notifications: [],
    });

    render(
      <LocalSetupStep4
        active={true}
        completed={false}
        platform="android"
        onPinBeatActiveChange={() => {}}
        notificationsEnabled={false}
        onNotificationsEnabledChange={() => {}}
        backgroundEnabled={false}
        onBackgroundEnabledChange={() => {}}
        onFinishOnboarding={() => {}}
        onReplayOnboarding={() => {}}
      />,
    );

    await waitFor(() => {
      expect(screen.getByTestId('local-setup-stage').getAttribute('data-setup-beat')).toBe('permissions');
    });
    expect(requestPinSetupMock).not.toHaveBeenCalled();
  });
});
