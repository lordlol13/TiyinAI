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

// A short tap runs the 380 ms fill animation, confirms 240 ms after it completes and resets the
// button 950 ms after completing (~1.33 s after the tap); wait out the whole sequence.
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

    // Enter 600000 (> 500000 balance)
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

    // Enter 50000
    fireEvent.click(screen.getByTestId('transfer-key-5'));
    for (let i = 0; i < 4; i++) {
      fireEvent.click(screen.getByTestId('transfer-key-0'));
    }

    const submitBtn = screen.getByTestId('transfer-submit-btn') as HTMLButtonElement;
    expect(submitBtn.disabled).toBe(false);

    // First submit via short tap on HoldToConfirmButton
    await tapSubmit(submitBtn);
    expect(onExecuteTransfer).toHaveBeenCalledTimes(1);
    expect(submitBtn.disabled).toBe(true);

    // Native emits awaiting_auth -> shows "Подтвердите в системном окне"
    await act(async () => {
      window.__TIYIN_NATIVE_EVENT__?.({ type: 'awaiting_auth', req_id: 'req-1' });
    });
    expect(submitBtn.textContent).toContain('Подтвердите в системном окне');

    // Second tap while in-flight is ignored
    await tapSubmit(submitBtn);
    expect(onExecuteTransfer).toHaveBeenCalledTimes(1);

    // First attempt times out -> retry must reuse the exact same idempotency key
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
  });
});
