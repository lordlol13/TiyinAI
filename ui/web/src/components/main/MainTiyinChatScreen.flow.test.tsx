import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { setLocale } from '../../i18n/index.ts';
import type { WalletCardAccount } from '../../types/mainApp';
import { MainTiyinChatScreen } from './MainTiyinChatScreen';

const { sendCommandMock, sendA2UiActionMock, fetchChatFeedMock } = vi.hoisted(() => ({
  sendCommandMock: vi.fn(),
  sendA2UiActionMock: vi.fn(),
  fetchChatFeedMock: vi.fn(),
}));

vi.mock('../../api/argonClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../api/argonClient')>();
  return {
    ...actual,
    sendCommandApi: sendCommandMock,
    sendA2UiActionApi: sendA2UiActionMock,
    fetchChatFeedApi: fetchChatFeedMock,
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

    // 1. Captured credit review cards appear from feed
    await waitFor(() => {
      expect(screen.getAllByTestId('chat-captured-credit-review')).toHaveLength(2);
    });

    // Accept first card, dismiss second card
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

    // 2. Submit chat command -> renders pending payment card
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
});
