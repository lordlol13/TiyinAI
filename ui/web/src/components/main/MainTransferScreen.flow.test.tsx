import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { NativeTimeoutError } from '../../api/argonClient';
import { setLocale } from '../../i18n/index.ts';
import type { TransferRecipient, WalletCardAccount } from '../../types/mainApp';
import { MainTransferScreen } from './MainTransferScreen';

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

const CONTACTS: TransferRecipient[] = [
  {
    id: 'contact_1',
    name: 'Папа',
    initials: 'П',
    cardMask: '8600 •••• •••• 1234',
  },
];

async function tapSubmit(button: HTMLButtonElement) {
  await act(async () => {
    fireEvent.pointerDown(button);
    fireEvent.pointerUp(button);
    await vi.advanceTimersByTimeAsync(1_500);
  });
}

describe('MainTransferScreen flows', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    setLocale('ru');
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('disables submit when amount is zero or exceeds balance', () => {
    render(
      <MainTransferScreen
        platform="android"
        cards={CARDS}
        activeCardIndex={0}
        onSelectCardIndex={() => {}}
        contacts={CONTACTS}
        onExecuteTransfer={async () => {}}
        onAddContact={async () => CONTACTS[0]}
        onBack={() => {}}
      />,
    );

    const submitBtn = screen.getByTestId('transfer-submit-btn') as HTMLButtonElement;
    expect(submitBtn.disabled).toBe(true);

    fireEvent.click(screen.getByTestId('transfer-key-6'));
    for (let i = 0; i < 5; i++) {
      fireEvent.click(screen.getByTestId('transfer-key-0'));
    }
    expect(submitBtn.disabled).toBe(true);
    expect(screen.getByTestId('transfer-balance-line').textContent).toContain('Недостаточно средств');
  });

  it('guards against double submit, reuses idempotency key on timeout retry, and shows awaiting_auth', async () => {
    let rejectFirst!: (err: unknown) => void;
    let resolveSecond!: () => void;
    const keys: string[] = [];

    const onExecuteTransfer = vi.fn(
      (params: { clientRequestId: string }) => {
        keys.push(params.clientRequestId);
        if (keys.length === 1) {
          return new Promise<void>((_, reject) => {
            rejectFirst = reject;
          });
        }
        return new Promise<void>((resolve) => {
          resolveSecond = resolve;
        });
      },
    );

    render(
      <MainTransferScreen
        platform="android"
        cards={CARDS}
        activeCardIndex={0}
        onSelectCardIndex={() => {}}
        contacts={CONTACTS}
        onExecuteTransfer={onExecuteTransfer}
        onAddContact={async () => CONTACTS[0]}
        onBack={() => {}}
      />,
    );

    fireEvent.click(screen.getByTestId('transfer-key-5'));
    for (let i = 0; i < 4; i++) {
      fireEvent.click(screen.getByTestId('transfer-key-0'));
    }

    const submitBtn = screen.getByTestId('transfer-submit-btn') as HTMLButtonElement;
    expect(submitBtn.disabled).toBe(false);

    await tapSubmit(submitBtn);
    expect(onExecuteTransfer).toHaveBeenCalledTimes(1);
    expect(submitBtn.disabled).toBe(true);

    await act(async () => {
      window.__TIYIN_NATIVE_EVENT__?.({ type: 'awaiting_auth', req_id: 'req-1' });
    });
    expect(submitBtn.textContent).toContain('Подтвердите в системном окне');

    await tapSubmit(submitBtn);
    expect(onExecuteTransfer).toHaveBeenCalledTimes(1);

    await act(async () => {
      rejectFirst(new NativeTimeoutError());
    });
    expect(submitBtn.disabled).toBe(false);

    await tapSubmit(submitBtn);
    expect(onExecuteTransfer).toHaveBeenCalledTimes(2);
    expect(keys[1]).toBe(keys[0]);

    await act(async () => {
      resolveSecond();
    });
    expect(screen.getByTestId('transfer-sent-confirmation')).toBeTruthy();
    expect(screen.getByTestId('transfer-sent-status').textContent).toContain('Демо-перевод выполнен');
  });

  it('shows handoff waiting state instead of completed transfer when SMART_HANDOFF returns TRANSFER_HANDOFF', async () => {
    const onExecuteTransfer = vi.fn().mockResolvedValue({
      kind: 'TRANSFER_HANDOFF',
      demo_mode: false,
      execution_mode: 'SMART_HANDOFF',
      handoff_status: 'LAUNCHED_BANK_APP',
      handoff_bank: 'Payme',
      handoff_message: 'Открыт Payme · ожидает подтверждения',
    });

    render(
      <MainTransferScreen
        platform="android"
        railMode="SMART_HANDOFF"
        cards={CARDS}
        activeCardIndex={0}
        onSelectCardIndex={() => {}}
        contacts={CONTACTS}
        onExecuteTransfer={onExecuteTransfer}
        onAddContact={async () => CONTACTS[0]}
        onBack={() => {}}
      />,
    );

    expect(screen.queryByTestId('transfer-demo-badge')).toBeNull();
    fireEvent.click(screen.getByTestId('transfer-key-5'));
    for (let i = 0; i < 4; i++) {
      fireEvent.click(screen.getByTestId('transfer-key-0'));
    }

    const submitBtn = screen.getByTestId('transfer-submit-btn') as HTMLButtonElement;
    await tapSubmit(submitBtn);

    expect(screen.getByTestId('transfer-sent-confirmation')).toBeTruthy();
    const statusText = screen.getByTestId('transfer-sent-status').textContent ?? '';
    expect(statusText).toContain('ожидает подтверждения');
    expect(statusText).not.toContain('Перевод выполнен');
  });

  it('distinguishes PROCESSING, PENDING_CONFIRMATION, NEEDS_BANK_PICKER, LAUNCH_FAILED, and retried DEMO_EXECUTED', async () => {
    const scenarios = [
      {
        result: { kind: 'TRANSFER_PROCESSING', transfer_state: 'PROCESSING', bank_launched: false, settlement_verified: false },
        expectedState: 'processing',
        expectedSubstr: 'обрабатывается',
      },
      {
        result: { kind: 'TRANSFER_HANDOFF', transfer_state: 'PENDING_CONFIRMATION', bank_launched: false, settlement_verified: false },
        expectedState: 'pending',
        expectedSubstr: 'Ожидает подтверждения',
      },
      {
        result: { kind: 'TRANSFER_HANDOFF', transfer_state: 'NEEDS_BANK_PICKER', installed_banks: ['Payme', 'Click'], bank_launched: false },
        expectedState: 'warning',
        expectedSubstr: 'выберите банк',
      },
      {
        result: { kind: 'TRANSFER_HANDOFF_FAILED', transfer_state: 'LAUNCH_FAILED', handoff_message: 'Банк не установлен', bank_launched: false },
        expectedState: 'error',
        expectedSubstr: 'Банк не установлен',
      },
      {
        result: { kind: 'TRANSFER_EXECUTED', transfer_state: 'DEMO_EXECUTED', demo_mode: true, already_executed: true },
        expectedState: 'success',
        expectedSubstr: 'уже выполнен',
      },
    ];

    for (const s of scenarios) {
      const onExecuteTransfer = vi.fn().mockResolvedValue(s.result);
      const { unmount } = render(
        <MainTransferScreen
          platform="android"
          railMode="SMART_HANDOFF"
          cards={CARDS}
          activeCardIndex={0}
          onSelectCardIndex={() => {}}
          contacts={CONTACTS}
          onExecuteTransfer={onExecuteTransfer}
          onAddContact={async () => CONTACTS[0]}
          onBack={() => {}}
        />,
      );
      fireEvent.click(screen.getByTestId('transfer-key-5'));
      for (let i = 0; i < 4; i++) {
        fireEvent.click(screen.getByTestId('transfer-key-0'));
      }
      await tapSubmit(screen.getByTestId('transfer-submit-btn') as HTMLButtonElement);
      const box = screen.getByTestId('transfer-sent-confirmation');
      expect(box.getAttribute('data-state')).toBe(s.expectedState);
      expect(screen.getByTestId('transfer-sent-status').textContent).toContain(s.expectedSubstr);
      unmount();
    }
  });
});
