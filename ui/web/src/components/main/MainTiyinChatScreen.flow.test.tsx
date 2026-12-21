import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { setLocale } from '../../i18n/index.ts';
import type { WalletCardAccount } from '../../types/mainApp';
import { MainTiyinChatScreen } from './MainTiyinChatScreen';

const { sendCommandMock, sendA2UiActionMock, fetchChatFeedMock, startNativeVoiceMock } = vi.hoisted(() => ({
  sendCommandMock: vi.fn(),
  sendA2UiActionMock: vi.fn(),
  fetchChatFeedMock: vi.fn(),
  startNativeVoiceMock: vi.fn(),
}));

vi.mock('../../api/argonClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../api/argonClient')>();
  return {
    ...actual,
    sendCommandApi: sendCommandMock,
    sendA2UiActionApi: sendA2UiActionMock,
    fetchChatFeedApi: fetchChatFeedMock,
    startNativeVoiceApi: startNativeVoiceMock,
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
    balanceUzs: 500_000,
    monthlyDeltaText: '+0 сум',
    isDefault: true,
  },
];

describe('MainTiyinChatScreen flows', () => {
  beforeEach(() => {
    setLocale('ru');
    sendCommandMock.mockReset();
    sendA2UiActionMock.mockReset();
    fetchChatFeedMock.mockReset();
    startNativeVoiceMock.mockReset();
  });

  it('renders pending payment card from chat command and handles captured credit review accept/dismiss', async () => {
    fetchChatFeedMock.mockResolvedValue({
      items: [
        {
          id: 'ci_rev_1',
          role: 'assistant',
          trigger_kind: 'CAPTURED_CREDIT_REVIEW',
          body_text: 'Обнаружено поступление 50 000 сум (Uzum Bot) — подтвердить зачисление?',
          status: 'ACTIVE',
          created_at: 1_735_000_000,
        },
        {
          id: 'ci_rev_2',
          role: 'assistant',
          trigger_kind: 'CAPTURED_CREDIT_REVIEW',
          body_text: 'Обнаружено поступление 10 000 сум (Other) — подтвердить зачисление?',
          status: 'ACTIVE',
          created_at: 1_735_000_001,
        },
      ],
    });
    sendA2UiActionMock.mockResolvedValue({ ok: true, kind: 'CAPTURED_CREDIT_ACCEPTED' });
    sendCommandMock.mockResolvedValue({
      kind: 'PENDING_PAYMENT',
      summary_ru: 'Подготовлен перевод 50 000 сум для «Папа»',
      pending_tx: {
        id: 'ptx_1',
        source_origin: 'TEXT',
        source_card_id: 'card_1',
        recipient_contact_id: 'c_1',
        recipient_display: 'Папа',
        recipient_token: 'tok_1',
        amount_tiyin: 5_000_000,
        currency: 'UZS',
        requires_biometric: false,
        payload_hash: 'hash_1',
        status: 'AWAITING_CONFIRMATION',
        created_at: 1_735_000_000,
        expires_at: 1_735_000_300,
      },
    });

    render(
      <MainTiyinChatScreen
        platform="android"
        isNativeAndroid={true}
        cards={CARDS}
        activeCardIndex={0}
        initialTrigger={null}
        onConsumeTrigger={() => {}}
        onWalletStateSync={() => {}}
        onBack={() => {}}
      />,
    );

    await waitFor(() => {
      expect(screen.getAllByTestId('chat-captured-credit-review')).toHaveLength(2);
    });

    await act(async () => {
      fireEvent.click(screen.getAllByText('Зачислить')[0]);
    });
    expect(sendA2UiActionMock).toHaveBeenCalledWith({
      name: 'accept_captured_credit',
      sourceComponentId: 'accept_btn',
      context: { chat_item_id: 'ci_rev_1' },
    });
    expect(screen.getByText('Зачисление подтверждено')).toBeTruthy();

    await act(async () => {
      fireEvent.click(screen.getAllByText('Отклонить')[0]);
    });
    expect(sendA2UiActionMock).toHaveBeenCalledWith({
      name: 'dismiss_captured_credit',
      sourceComponentId: 'dismiss_btn',
      context: { chat_item_id: 'ci_rev_2' },
    });
    expect(screen.getByText('Отклонено')).toBeTruthy();

    const input = screen.getByTestId('chat-composer-input') as HTMLInputElement;
    fireEvent.change(input, { target: { value: 'Скинь 50000 сум папе' } });
    await act(async () => {
      fireEvent.submit(input.closest('form')!);
    });

    await waitFor(() => {
      expect(screen.getByTestId('chat-inline-transfer-card')).toBeTruthy();
    });
    expect(screen.getByTestId('chat-inline-transfer-card').textContent).toContain('Папа');
  });

  it('never dispatches a hardcoded transfer when speech recognition is unavailable', async () => {
    fetchChatFeedMock.mockResolvedValue({ items: [] });
    render(
      <MainTiyinChatScreen
        platform="android"
        isNativeAndroid={false}
        cards={CARDS}
        activeCardIndex={0}
        initialTrigger={null}
        onConsumeTrigger={() => {}}
        onWalletStateSync={() => {}}
        onBack={() => {}}
      />,
    );

    fireEvent.click(screen.getByTestId('chat-mic-btn'));
    expect(sendCommandMock).not.toHaveBeenCalled();
    expect(screen.getByText(/Голосовой ввод недоступен/)).toBeTruthy();
  });

  it('renders bill schedule direct metadata, keeps card pending on cancel error, and guards double-confirm', async () => {
    fetchChatFeedMock.mockResolvedValue({ items: [] });
    sendCommandMock
      .mockResolvedValueOnce({
        kind: 'BILL_SCHEDULE',
        summary_ru: 'Создать напоминание',
        title: 'Интернет Uztelecom',
        category: 'INTERNET',
        recipient_display: 'Uztelecom',
        recipient_token: 'tok_uzt',
        amount_tiyin: 15_000_000,
        due_day_of_month: 15,
      })
      .mockResolvedValueOnce({
        kind: 'PENDING_PAYMENT',
        summary_ru: 'Подтвердите перевод',
        pending_tx: {
          id: 'ptx_guard_1',
          source_origin: 'TEXT',
          source_card_id: 'card_1',
          recipient_contact_id: 'c_1',
          recipient_display: 'Папа',
          recipient_token: 'tok_1',
          amount_tiyin: 5_000_000,
          currency: 'UZS',
          requires_biometric: false,
          payload_hash: 'hash_g1',
          status: 'AWAITING_CONFIRMATION',
          created_at: 1_735_000_000,
          expires_at: 1_735_000_300,
        },
      });

    sendA2UiActionMock.mockImplementation((action: { name: string }) => {
      if (action.name === 'cancel_payment') {
        return Promise.reject(new Error('SQLCipher busy'));
      }
      return new Promise((resolve) => {
        setTimeout(() => {
          resolve({
            ok: true,
            kind: 'TRANSFER_HANDOFF',
            demo_mode: false,
            execution_mode: 'SMART_HANDOFF',
            handoff_status: 'LAUNCHED_BANK_APP',
            handoff_bank: 'Payme',
            handoff_message: 'Открыт Payme · ожидает подтверждения',
          });
        }, 50);
      });
    });

    render(
      <MainTiyinChatScreen
        platform="android"
        isNativeAndroid={false}
        railMode="SMART_HANDOFF"
        cards={CARDS}
        activeCardIndex={0}
        initialTrigger={null}
        onConsumeTrigger={() => {}}
        onWalletStateSync={() => {}}
        onBack={() => {}}
      />,
    );

    const input = screen.getByTestId('chat-composer-input') as HTMLInputElement;
    fireEvent.change(input, { target: { value: 'Напомни платить за интернет' } });
    await act(async () => {
      fireEvent.submit(input.closest('form')!);
    });
    await waitFor(() => {
      expect(screen.getByTestId('chat-recurring-widget').textContent).toContain('Интернет Uztelecom');
      expect(screen.getByTestId('chat-recurring-widget').textContent).toContain('15');
    });

    fireEvent.change(input, { target: { value: 'Скинь папе 50000' } });
    await act(async () => {
      fireEvent.submit(input.closest('form')!);
    });
    await waitFor(() => {
      expect(screen.getByTestId('chat-cancel-transfer-btn')).toBeTruthy();
    });
    await act(async () => {
      fireEvent.click(screen.getByTestId('chat-cancel-transfer-btn'));
    });
    await waitFor(() => {
      expect(screen.getByText('SQLCipher busy')).toBeTruthy();
    });
    expect(screen.queryByText('Платёж отменён')).toBeNull();

    vi.useFakeTimers();
    try {
      const confirmBtn = screen.getByTestId('chat-confirm-transfer-btn');
      await act(async () => {
        fireEvent.pointerDown(confirmBtn);
        fireEvent.pointerUp(confirmBtn);
        await vi.advanceTimersByTimeAsync(1_500);
        fireEvent.pointerDown(confirmBtn);
        fireEvent.pointerUp(confirmBtn);
        await vi.advanceTimersByTimeAsync(1_500);
      });
    } finally {
      vi.useRealTimers();
    }
    const confirmCalls = sendA2UiActionMock.mock.calls.filter(
      (call) => (call[0] as { name: string }).name === 'confirm_payment',
    );
    expect(confirmCalls).toHaveLength(1);
    await waitFor(() => {
      expect(screen.getByTestId('chat-transfer-handoff')).toBeTruthy();
    });
    expect(screen.getByTestId('chat-transfer-handoff').textContent).toContain('ожидает подтверждения');
    expect(screen.getByTestId('chat-transfer-handoff').textContent).not.toContain('Перевод выполнен');
  });

  it('prevents delayed confirm response from overriding cancellation and handles denied native mic cleanly', async () => {
    fetchChatFeedMock.mockResolvedValue({ items: [] });
    startNativeVoiceMock.mockResolvedValue({
      ok: false,
      mode: 'permission_requested',
      error: 'Разрешите доступ к микрофону и повторите',
    });
    sendCommandMock.mockResolvedValue({
      kind: 'PENDING_PAYMENT',
      summary_ru: 'Подтвердите перевод',
      pending_tx: {
        id: 'ptx_race_1',
        source_origin: 'TEXT',
        source_card_id: 'card_1',
        recipient_contact_id: 'c_1',
        recipient_display: 'Папа',
        recipient_token: 'tok_1',
        amount_tiyin: 5_000_000,
        currency: 'UZS',
        requires_biometric: false,
        payload_hash: 'hash_race',
        status: 'AWAITING_CONFIRMATION',
        created_at: 1_735_000_000,
        expires_at: 1_735_000_300,
      },
    });

    let resolveDelayedConfirm!: (v: unknown) => void;
    sendA2UiActionMock.mockImplementation((action: { name: string }) => {
      if (action.name === 'confirm_payment') {
        return new Promise((resolve) => {
          resolveDelayedConfirm = resolve;
        });
      }
      return Promise.resolve({ ok: true, kind: 'TRANSFER_CANCELLED' });
    });

    render(
      <MainTiyinChatScreen
        platform="android"
        isNativeAndroid={true}
        railMode="SMART_HANDOFF"
        cards={CARDS}
        activeCardIndex={0}
        initialTrigger={null}
        onConsumeTrigger={() => {}}
        onWalletStateSync={() => {}}
        onBack={() => {}}
      />,
    );

    await act(async () => {
      fireEvent.click(screen.getByTestId('chat-mic-btn'));
    });
    await waitFor(() => {
      expect(screen.getByText('Разрешите доступ к микрофону и повторите')).toBeTruthy();
    });
    expect(sendCommandMock).not.toHaveBeenCalled();

    const input = screen.getByTestId('chat-composer-input') as HTMLInputElement;
    fireEvent.change(input, { target: { value: 'Переведи папе 50000 сум' } });
    await act(async () => {
      fireEvent.submit(input.closest('form')!);
    });
    await waitFor(() => {
      expect(screen.getByTestId('chat-confirm-transfer-btn')).toBeTruthy();
    });

    vi.useFakeTimers();
    try {
      await act(async () => {
        fireEvent.pointerDown(screen.getByTestId('chat-confirm-transfer-btn'));
        fireEvent.pointerUp(screen.getByTestId('chat-confirm-transfer-btn'));
        await vi.advanceTimersByTimeAsync(1_500);
      });
    } finally {
      vi.useRealTimers();
    }

    await act(async () => {
      fireEvent.click(screen.getByTestId('chat-cancel-transfer-btn'));
    });
    await waitFor(() => {
      expect(screen.getByText('Платёж отменён')).toBeTruthy();
    });

    await act(async () => {
      resolveDelayedConfirm({
        ok: true,
        kind: 'TRANSFER_HANDOFF',
        transfer_state: 'BANK_OPENED',
        bank_launched: true,
        handoff_message: 'Открыт Payme · списание ещё не подтверждено',
      });
    });

    expect(screen.getByText('Платёж отменён')).toBeTruthy();
    expect(screen.queryByTestId('chat-transfer-handoff')).toBeNull();
  });

  it('asks for bill details on autopay configure trigger without sending a preset command', async () => {
    fetchChatFeedMock.mockResolvedValue({ items: [] });
    const onConsumeTrigger = vi.fn();

    render(
      <MainTiyinChatScreen
        platform="android"
        isNativeAndroid={true}
        cards={CARDS}
        activeCardIndex={0}
        initialTrigger="goals"
        onConsumeTrigger={onConsumeTrigger}
        onWalletStateSync={() => {}}
        onBack={() => {}}
      />,
    );

    await waitFor(() => {
      expect(onConsumeTrigger).toHaveBeenCalledTimes(1);
    });
    expect(sendCommandMock).not.toHaveBeenCalled();
    expect(document.body.textContent).not.toContain('150000');
    expect(document.body.textContent).toContain('Напишите, за какой счёт нужно напоминать');
  });

  it('formats ALL monthly spending report cleanly in Russian and Uzbek without internal ALL code', async () => {
    fetchChatFeedMock.mockResolvedValue({ items: [] });
    sendCommandMock.mockResolvedValue({
      kind: 'SPEND_REPORT',
      category: 'ALL',
      total_amount_tiyin: 2_509_000,
      summary_ru: 'Расходы в категории «ALL» за этот месяц: 25 090 сум',
    });

    setLocale('uz');
    render(
      <MainTiyinChatScreen
        platform="android"
        isNativeAndroid={true}
        cards={CARDS}
        activeCardIndex={0}
        initialTrigger={null}
        onConsumeTrigger={() => {}}
        onWalletStateSync={() => {}}
        onBack={() => {}}
      />,
    );

    const input = screen.getByTestId('chat-composer-input') as HTMLInputElement;
    fireEvent.change(input, { target: { value: 'Сколько я потратил за месяц?' } });
    await act(async () => {
      fireEvent.submit(input.closest('form')!);
    });

    await waitFor(() => {
      expect(document.body.textContent).toContain('Shu oydagi barcha xarajatlar:');
    });
    expect(document.body.textContent).not.toContain('«ALL»');
  });
});
