import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { setLocale } from '../../i18n/index.ts';
import type { WalletCardAccount, WalletTransaction } from '../../types/mainApp';
import { MainWalletHome } from './MainWalletHome';

const mockPermissions = {
  is_native_android: true,
  notification_access_granted: true,
  battery_optimization_ignored: true,
  microphone_granted: true,
  camera_granted: true,
  oem_vendor: 'GOOGLE',
  capture_all_apps: false,
  pin_set: false,
  recent_notifications: [],
};

vi.mock('../../api/argonClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../api/argonClient')>();
  return {
    ...actual,
    fetchAiStatusApi: vi.fn(async () => ({
      is_native_android: true,
      llm_status: 'not_loaded',
      loaded_model_id: null,
      llm_error: null,
      recommended_model_id: null,
      available_models: [],
      all_models: [],
      recommended_bundle_ids: [],
      vad_installed: false,
      vad_model_id: null,
      stt_installed: false,
      stt_ready: false,
      stt_model_id: null,
      speaker_onnx_installed: false,
      speaker_onnx_ready: false,
      speaker_model_id: null,
      ocr_installed: false,
      ocr_ready: false,
      download_state: 'idle',
      download_model_id: null,
      downloaded_bytes: 0,
      total_bytes: 0,
      download_error: null,
      queue_index: 0,
      queue_total: 0,
      download_speed_bps: 0,
      network_state: 'UNMETERED',
      storage_available_bytes: 1_000_000_000,
      storage_required_bytes: 0,
      storage_sufficient: true,
      cloud_configured: false,
      cloud_consent_enabled: false,
      cloud_base_url: 'https://coarena.ai/api/v1',
      cloud_model: 'gemini-3-8-flash',
      cloud_key_masked: '',
    })),
    fetchSpeakerStatusApi: vi.fn(async () => ({
      enrolled: false,
      profile: null,
      onnx_installed: false,
      onnx_ready: false,
      active_model_id: '',
    })),
    fetchSystemPermissionsApi: vi.fn(async () => mockPermissions),
    requestPinSetupApi: vi.fn(async () => ({ ok: true })),
  };
});

const CARDS: WalletCardAccount[] = [
  {
    id: 'card_1',
    bankId: 'uzum',
    label: 'Uzum Bank',
    network: 'uzcard',
    last4: '4911',
    cardNumber: '8600 **** **** 4911',
    balanceUzs: 1_250_000,
    monthlyDeltaText: '+0 сум',
    isDefault: true,
  },
];

const TRANSACTIONS: WalletTransaction[] = [
  {
    id: 'tx_1',
    cardId: 'card_1',
    merchant: 'Korzinka',
    amountUzs: -45_000,
    time: '14:20',
    group: 'Сегодня',
    status: 'Оплачено',
    brand: 'korzinka',
    category: 'GROCERIES',
    occurredAt: Math.floor(Date.now() / 1000) - 3600,
  },
];

describe('MainWalletHome flows', () => {
  beforeEach(() => {
    setLocale('ru');
    mockPermissions.pin_set = false;
  });

  it('renders wallet balance, active card, action buttons, and demo-mode PIN setup button', async () => {
    render(
      <MainWalletHome
        platform="android"
        isNativeAndroid={true}
        cards={CARDS}
        activeCardIndex={0}
        onSelectCardIndex={() => {}}
        totalBalanceUzs={1_250_000}
        transactions={TRANSACTIONS}
        recurringBills={[]}
        privacyContextShared={false}
        railMode="DEMO"
        onChangeRailMode={async () => {}}
        onTopUpCard={async () => {}}
        onOpenTransactions={() => {}}
        onOpenTransfer={() => {}}
        onOpenChatWithPrompt={() => {}}
        onOpenAddCard={() => {}}
        onReplayOnboarding={() => {}}
      />,
    );

    expect(screen.getByTestId('wallet-balance-amount').textContent).toContain('1 250 000');
    expect(screen.getByTestId('wallet-action-transfer')).toBeTruthy();
    expect(screen.getByTestId('wallet-action-qr')).toBeTruthy();
    expect(screen.getByTestId('wallet-action-topup')).toBeTruthy();

    await act(async () => {
      fireEvent.click(screen.getByTestId('wallet-settings-btn'));
    });

    await waitFor(() => {
      expect(screen.getByTestId('settings-set-pin-btn')).toBeTruthy();
    });
    expect(screen.getByTestId('settings-set-pin-btn').textContent).toContain('Установить код-пароль');
  });

  it('keeps cloud consent off by default and surfaces interrupted model download error offline', async () => {
    const client = await import('../../api/argonClient');
    vi.mocked(client.fetchAiStatusApi).mockResolvedValueOnce({
      is_native_android: true,
      llm_status: 'not_loaded',
      loaded_model_id: null,
      llm_error: null,
      recommended_model_id: null,
      available_models: [],
      all_models: [],
      recommended_bundle_ids: [],
      vad_installed: false,
      vad_model_id: null,
      stt_installed: false,
      stt_ready: false,
      stt_model_id: null,
      speaker_onnx_installed: false,
      speaker_onnx_ready: false,
      speaker_model_id: null,
      ocr_installed: false,
      ocr_ready: false,
      download_state: 'error',
      download_model_id: 'qwen3.5-0.8b-q4_k_m',
      downloaded_bytes: 120_000,
      total_bytes: 500_000,
      download_error: 'Загрузка прервана: нет подключения к сети',
      queue_index: 0,
      queue_total: 0,
      download_speed_bps: 0,
      network_state: 'OFFLINE',
      storage_available_bytes: 1_000_000_000,
      storage_required_bytes: 0,
      storage_sufficient: true,
      cloud_configured: false,
      cloud_consent_enabled: false,
      cloud_base_url: 'https://coarena.ai/api/v1',
      cloud_model: 'gemini-3-8-flash',
      cloud_key_masked: '',
    });

    render(
      <MainWalletHome
        platform="android"
        isNativeAndroid={true}
        cards={CARDS}
        activeCardIndex={0}
        onSelectCardIndex={() => {}}
        totalBalanceUzs={1_250_000}
        transactions={TRANSACTIONS}
        recurringBills={[]}
        privacyContextShared={false}
        railMode="DEMO"
        onChangeRailMode={async () => {}}
        onTopUpCard={async () => {}}
        onOpenTransactions={() => {}}
        onOpenTransfer={() => {}}
        onOpenChatWithPrompt={() => {}}
        onOpenAddCard={() => {}}
        onReplayOnboarding={() => {}}
      />,
    );

    await act(async () => {
      fireEvent.click(screen.getByTestId('wallet-settings-btn'));
    });

    await waitFor(() => {
      expect(screen.getByText('Загрузка прервана: нет подключения к сети')).toBeTruthy();
    });

    const consentBox = screen.getByTestId('cloud-ai-consent-checkbox') as HTMLInputElement;
    expect(consentBox.checked).toBe(false);
    expect(screen.getByTestId('wallet-demo-badge')).toBeTruthy();
  });

  it('localizes settings title, SMS parser control, and voice section in Uzbek and runs SMS test in dry-run mode', async () => {
    setLocale('uz');
    const client = await import('../../api/argonClient');
    const testIngestSpy = vi.spyOn(client, 'testNotificationIngestApi').mockResolvedValueOnce({
      ok: true,
      dry_run: true,
      persisted: false,
      parsed_amount_tiyin: 2_499_000,
      summary_ru: 'dry run',
      permissions: mockPermissions,
      state: {
        cards: [],
        contacts: [],
        transactions: [],
        recurring_bills: [],
        total_balance_tiyin: 0,
        privacy_context_shared: false,
        demo_mode: true,
      },
    });
    const onWalletStateSync = vi.fn();

    render(
      <MainWalletHome
        platform="android"
        isNativeAndroid={true}
        cards={CARDS}
        activeCardIndex={0}
        onSelectCardIndex={() => {}}
        totalBalanceUzs={1_250_000}
        transactions={TRANSACTIONS}
        recurringBills={[]}
        privacyContextShared={false}
        railMode="DEMO"
        onChangeRailMode={async () => {}}
        onTopUpCard={async () => {}}
        onWalletStateSync={onWalletStateSync}
        onOpenTransactions={() => {}}
        onOpenTransfer={() => {}}
        onOpenChatWithPrompt={() => {}}
        onOpenAddCard={() => {}}
        onReplayOnboarding={() => {}}
      />,
    );

    await act(async () => {
      fireEvent.click(screen.getByTestId('wallet-settings-btn'));
    });

    await waitFor(() => {
      expect(screen.getByTestId('settings-screen-title').textContent).toBe('Tiyin sozlamalari');
    });
    expect(screen.getByTestId('settings-voice-title').textContent).toBe('Egasi ovozi (CAM++)');
    expect(screen.getByTestId('notif-test-ingest-btn').textContent).toBe('SMS parser testi');
    expect(screen.getByTestId('settings-pin-status-badge').textContent).toBe('Demo · PIN siz');

    await act(async () => {
      fireEvent.click(screen.getByTestId('notif-test-ingest-btn'));
    });

    await waitFor(() => {
      expect(testIngestSpy).toHaveBeenCalledTimes(1);
    });
    expect(onWalletStateSync).not.toHaveBeenCalled();
    expect(screen.getByTestId('notif-test-notice').textContent).toContain('tarix va tahlilga qo‘shilmadi');
    testIngestSpy.mockRestore();
  });
});
