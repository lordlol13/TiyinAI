import { useEffect, useRef, useState } from 'react';
import {
  Check,
  ChevronDown,
  ChevronLeft,
  Delete,
  MessageSquare,
  Plus,
  Users,
  X,
} from 'lucide-react';
import { NativeTimeoutError, subscribeNativeEvents } from '../../api/argonClient';
import type { DevicePlatform } from '../DockedCardScene3D';
import { t } from '../../i18n/index.ts';
import {
  formatUzs,
  formatUzsNumberOnly,
  type TransferRecipient,
  type WalletCardAccount,
} from '../../types/mainApp';
import { RealBankCardThumb } from './BankCardArtwork';
import { MerchantBrandIcon, PaymentNetworkSvg } from './BrandIcons';
import { HoldToConfirmButton } from './HoldToConfirmButton';

export interface TransferExecutionFeedback {
  kind?: string;
  transfer_state?: string;
  demo_mode?: boolean;
  execution_mode?: string;
  handoff_status?: string;
  handoff_bank?: string;
  handoff_message?: string;
  bank_launched?: boolean;
  settlement_verified?: boolean;
  installed_banks?: string[];
  already_executed?: boolean;
  already_submitted?: boolean;
  summary_ru?: string;
}

export interface MainTransferScreenProps {
  platform: DevicePlatform;
  isNativeAndroid?: boolean;
  railMode?: 'DEMO' | 'SMART_HANDOFF';
  cards: WalletCardAccount[];
  activeCardIndex: number;
  contacts: TransferRecipient[];
  onSelectCardIndex: (idx: number) => void;
  onExecuteTransfer: (payload: {
    cardId: string;
    recipient: TransferRecipient;
    amountUzs: number;
    note: string;
    clientRequestId: string;
  }) => Promise<TransferExecutionFeedback | void>;
  onAddContact: (payload: {
    display_name: string;
    raw_card_pan: string;
  }) => Promise<TransferRecipient>;
  prefill?: { amountDigits: string; note: string; nonce: number } | null;
  visitKey?: number;
  onBack: () => void;
}

const KEYPAD_DIGITS = ['1', '2', '3', '4', '5', '6', '7', '8', '9'] as const;

export function MainTransferScreen({
  platform,
  isNativeAndroid = false,
  railMode = 'DEMO',
  cards,
  activeCardIndex,
  contacts,
  onSelectCardIndex,
  onExecuteTransfer,
  onAddContact,
  prefill = null,
  visitKey = 0,
  onBack,
}: MainTransferScreenProps) {
  const isIos = platform === 'ios';
  const topInsetClass = isNativeAndroid
    ? 'pt-4'
    : isIos
      ? 'pt-4 sm:pt-[50px]'
      : 'pt-4 sm:pt-[38px]';
  const activeCard = cards[activeCardIndex] ?? cards[0];

  const [selectedContactId, setSelectedContactId] = useState<string>('');
  const [pickerOpen, setPickerOpen] = useState(false);
  const [newContactName, setNewContactName] = useState('');
  const [newContactPan, setNewContactPan] = useState('');
  const [addingContactBusy, setAddingContactBusy] = useState(false);
  const [contactError, setContactError] = useState<string | null>(null);

  const [amountDigits, setAmountDigits] = useState('');
  const [note, setNote] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [awaitingAuth, setAwaitingAuth] = useState(false);
  const [transferError, setTransferError] = useState<string | null>(null);
  const attemptRef = useRef<{ key: string; signature: string } | null>(null);
  const [sentFeedback, setSentFeedback] = useState<{
    amount: number;
    recipientName: string;
    stateKind: 'success' | 'handoff' | 'processing' | 'pending' | 'warning' | 'error';
    statusText: string;
    subText?: string;
  } | null>(null);
  const mountedRef = useRef(true);
  const submittingRef = useRef(false);
  const feedbackTimerRef = useRef<number | null>(null);
  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      if (feedbackTimerRef.current !== null) {
        window.clearTimeout(feedbackTimerRef.current);
      }
    };
  }, []);

  useEffect(() => {
    if (!submitting) {
      setAwaitingAuth(false);
      return;
    }
    return subscribeNativeEvents((ev) => {
      if (ev.type === 'awaiting_auth') {
        setAwaitingAuth(true);
      }
    });
  }, [submitting]);

  useEffect(() => {
    if (contacts.length > 0 && !contacts.some((c) => c.id === selectedContactId)) {
      setSelectedContactId(contacts[0].id);
    }
  }, [contacts, selectedContactId]);

  useEffect(() => {
    if (!prefill) return;
    setSentFeedback(null);
    setTransferError(null);
    setAmountDigits(prefill.amountDigits);
    setNote(prefill.note);
  }, [prefill]);

  const recipient = contacts.find((c) => c.id === selectedContactId) ?? contacts[0] ?? null;
  const amountValue = amountDigits ? Number(amountDigits) : 0;
  const exceedsBalance = amountValue > activeCard.balanceUzs;
  const canSubmit =
    Boolean(recipient) && amountValue > 0 && !exceedsBalance && sentFeedback === null && !submitting;

  const handleCycleCard = () => {
    if (cards.length <= 1) return;
    onSelectCardIndex((activeCardIndex + 1) % cards.length);
  };

  const handlePressDigit = (digit: string) => {
    if (sentFeedback !== null || submitting) return;
    setTransferError(null);
    setAmountDigits((prev) => {
      if (prev.length >= 9) return prev;
      if (prev === '' && digit === '0') return '';
      return prev + digit;
    });
  };

  const handleBackspace = () => {
    if (sentFeedback !== null || submitting) return;
    setTransferError(null);
    setAmountDigits((prev) => prev.slice(0, -1));
  };

  const handleSubmit = async () => {
    if (!canSubmit || !recipient || submittingRef.current) return;
    submittingRef.current = true;
    setSubmitting(true);
    setTransferError(null);
    const signature = `${activeCard.id}|${recipient.id}|${amountValue}`;
    if (attemptRef.current?.signature !== signature) {
      attemptRef.current = { key: newAttemptKey(), signature };
    }
    try {
      const result = await onExecuteTransfer({
        cardId: activeCard.id,
        recipient,
        amountUzs: amountValue,
        note: note.trim(),
        clientRequestId: attemptRef.current.key,
      });
      if (!mountedRef.current) return;
      const tState = result?.transfer_state;
      const isFailed = tState === 'LAUNCH_FAILED' || result?.kind === 'TRANSFER_HANDOFF_FAILED';
      const isProcessing = tState === 'PROCESSING' || result?.kind === 'TRANSFER_PROCESSING';
      const isPendingConf =
        tState === 'PENDING_CONFIRMATION' || result?.handoff_status === 'PENDING_CONFIRMATION';
      const isNeedsPicker =
        tState === 'NEEDS_BANK_PICKER' || result?.handoff_status === 'NEEDS_BANK_PICKER';
      const isBankOpened =
        tState === 'BANK_OPENED' ||
        (result?.kind === 'TRANSFER_HANDOFF' && result?.bank_launched === true);
      const isRetriedDemo = Boolean(result?.already_executed || result?.already_submitted);

      if (isFailed) {
        attemptRef.current = null;
        setSentFeedback({
          amount: amountValue,
          recipientName: recipient.name,
          stateKind: 'error',
          statusText: result?.handoff_message || t('transfer.handoffFailed'),
        });
        return;
      }

      attemptRef.current = null;
      let stateKind: 'success' | 'handoff' | 'processing' | 'pending' | 'warning' = 'success';
      let statusText = t('transfer.done');
      let subText: string | undefined;

      if (isProcessing) {
        stateKind = 'processing';
        statusText = result?.summary_ru || t('transfer.processing');
      } else if (isPendingConf) {
        stateKind = 'pending';
        statusText = result?.summary_ru || t('transfer.pendingConfirmation');
      } else if (isNeedsPicker) {
        stateKind = 'warning';
        statusText = result?.handoff_message || t('transfer.handoffNeedsBank');
        if (result?.installed_banks && result.installed_banks.length > 0) {
          subText = result.installed_banks.join(', ');
        }
      } else if (isBankOpened || result?.kind === 'TRANSFER_HANDOFF' || result?.execution_mode === 'SMART_HANDOFF') {
        stateKind = 'handoff';
        statusText =
          result?.handoff_message ||
          (result?.handoff_bank
            ? t('transfer.handoffBank', { bank: result.handoff_bank })
            : t('transfer.handoffOpened'));
      } else if (result?.demo_mode === true || result?.execution_mode === 'DEMO' || railMode === 'DEMO') {
        stateKind = 'success';
        statusText = isRetriedDemo ? t('transfer.demoRetried') : t('transfer.doneDemo');
        subText = 'DEMO';
      }

      setSentFeedback({
        amount: amountValue,
        recipientName: recipient.name,
        stateKind,
        statusText,
        subText,
      });
      setAmountDigits('');
      setNote('');
      if (feedbackTimerRef.current !== null) {
        window.clearTimeout(feedbackTimerRef.current);
      }
      feedbackTimerRef.current = window.setTimeout(() => {
        if (mountedRef.current) setSentFeedback(null);
      }, 2400);
    } catch (err) {
      if (!mountedRef.current) return;
      if (!(err instanceof NativeTimeoutError)) {
        attemptRef.current = null;
      }
      setTransferError(
        err instanceof NativeTimeoutError
          ? t('transfer.error.timeout')
          : err instanceof Error
            ? err.message
            : t('transfer.error.failed'),
      );
    } finally {
      submittingRef.current = false;
      setSubmitting(false);
    }
  };

  const handleCreateContact = async (e: React.FormEvent) => {
    e.preventDefault();
    if (addingContactBusy) return;
    const name = newContactName.trim();
    const pan = newContactPan.replace(/\D/g, '');
    if (!name || pan.length < 16) {
      setContactError(t('transfer.error.contactInvalid'));
      return;
    }
    setAddingContactBusy(true);
    setContactError(null);
    try {
      const created = await onAddContact({ display_name: name, raw_card_pan: pan });
      setSelectedContactId(created.id);
      setNewContactName('');
      setNewContactPan('');
      setPickerOpen(false);
    } catch (err) {
      setContactError(err instanceof Error ? err.message : t('transfer.error.contactAdd'));
    } finally {
      setAddingContactBusy(false);
    }
  };

  return (
    <div
      data-testid="main-transfer-screen"
      className="relative flex h-full w-full flex-col bg-[#FAFAFC] overflow-hidden"
    >
      <div className={`flex shrink-0 items-center justify-between px-4 ${topInsetClass}`}>
        <button
          type="button"
          data-testid="transfer-back-btn"
          aria-label={t('common.back')}
          onClick={onBack}
          className="flex h-9 w-9 items-center justify-center rounded-full text-[#111114] transition-colors hover:bg-black/5 active:scale-95 cursor-pointer"
        >
          <ChevronLeft className="h-[21px] w-[21px]" strokeWidth={2} />
        </button>

          <h1 className="text-[15.5px] font-semibold tracking-[-0.02em] text-[#111114]">
            {t('transfer.title')}
          </h1>
          {railMode === 'DEMO' && (
            <span
              data-testid="transfer-demo-badge"
              className="mt-0.5 rounded-full bg-[#FEF3C7] px-2 py-0.5 text-[9.5px] font-semibold tracking-[0.02em] text-[#92400E]"
            >
              {t('transfer.demoBadge')}
            </span>
          )}

        <button
          type="button"
          data-testid="transfer-contacts-btn"
          aria-label={t('transfer.selectRecipientAria')}
          onClick={() => setPickerOpen(true)}
          className="flex h-9 w-9 items-center justify-center rounded-full text-[#111114] transition-colors hover:bg-black/5 active:scale-95 cursor-pointer"
        >
          <Users className="h-[18px] w-[18px]" strokeWidth={1.9} />
        </button>
      </div>

      <div className="flex flex-1 flex-col justify-between px-5 pt-2 pb-[86px]">
        <div>
          <div className="flex justify-center">
            <button
              type="button"
              data-testid="transfer-card-selector"
              onClick={handleCycleCard}
              className="inline-flex h-[32px] items-center gap-2 rounded-full bg-[#111114] px-3 text-[12px] font-medium text-white shadow-[0_6px_18px_rgba(17,17,20,0.14)] transition-transform active:scale-[0.96] cursor-pointer"
            >
              <RealBankCardThumb bankId={activeCard.bankId} size="pill" />
              <span className="tabular-nums">•••• {activeCard.last4}</span>
              <PaymentNetworkSvg network={activeCard.network} className="opacity-80" />
              <ChevronDown className="h-3.5 w-3.5 text-white/70" strokeWidth={2.2} />
            </button>
          </div>

          <div className="mt-3.5 flex items-center justify-between border-b border-[#EFEFF3] pb-2.5">
            {recipient ? (
              <div className="flex min-w-0 items-center gap-3">
                <MerchantBrandIcon
                  brand="contact"
                  initials={recipient.initials}
                  size={36}
                />
                <div className="min-w-0">
                  <p
                    data-testid="transfer-recipient-name"
                    className="truncate text-[14px] leading-[18px] font-semibold tracking-[-0.015em] text-[#111114]"
                  >
                    {recipient.name}
                  </p>
                  <p className="mt-0.5 text-[11.5px] leading-[14px] text-[#71717A] tabular-nums">
                    {recipient.cardMask}
                  </p>
                </div>
              </div>
            ) : (
              <p className="text-[13px] text-[#71717A]">{t('transfer.addRecipientPrompt')}</p>
            )}

            <button
              type="button"
              data-testid="transfer-change-recipient-btn"
              onClick={() => setPickerOpen(true)}
              className="text-[12.5px] font-medium text-[#71717A] transition-colors hover:text-[#111114] cursor-pointer"
            >
              {recipient ? t('transfer.change') : t('transfer.add')}
            </button>
          </div>
        </div>

        <div className="flex flex-col items-center justify-center py-1 text-center">
          {sentFeedback ? (
            <div
              data-testid="transfer-sent-confirmation"
              data-state={sentFeedback.stateKind}
              className="spring-check-pop flex flex-col items-center"
            >
              <span
                className={`flex h-10 w-10 items-center justify-center rounded-full shadow-sm ${
                  sentFeedback.stateKind === 'error'
                    ? 'bg-[#DC2626] text-white'
                    : sentFeedback.stateKind === 'warning' || sentFeedback.stateKind === 'pending' || sentFeedback.stateKind === 'processing'
                      ? 'bg-[#FEF3C7] text-[#92400E]'
                      : 'bg-[#111114] text-white'
                }`}
              >
                {sentFeedback.stateKind === 'error' ? (
                  <X className="h-5 w-5" strokeWidth={2.5} />
                ) : (
                  <Check className="h-5 w-5" strokeWidth={2.5} />
                )}
              </span>
              <p
                data-testid="transfer-sent-status"
                className={`mt-2 text-[15.5px] font-semibold tracking-[-0.02em] tabular-nums ${
                  sentFeedback.stateKind === 'error' ? 'text-[#DC2626]' : 'text-[#111114]'
                }`}
              >
                {sentFeedback.statusText}
              </p>
              <p className="mt-0.5 text-[12px] text-[#71717A] tabular-nums">
                {formatUzs(sentFeedback.amount)} → {sentFeedback.recipientName}
                {sentFeedback.subText ? ` · ${sentFeedback.subText}` : ''}
              </p>
              {sentFeedback.stateKind === 'error' && (
                <button
                  type="button"
                  data-testid="transfer-dismiss-error-btn"
                  onClick={() => setSentFeedback(null)}
                  className="mt-2 rounded-full bg-[#F4F4F6] px-3 py-1 text-[11.5px] font-medium text-[#111114] cursor-pointer"
                >
                  {t('common.cancel')}
                </button>
              )}
            </div>
          ) : (
            <>
              <p
                data-testid="transfer-live-amount"
                className={`text-[32px] leading-[36px] font-semibold tracking-[-0.03em] tabular-nums transition-colors ${
                  exceedsBalance ? 'text-[#DC2626]' : 'text-[#111114]'
                }`}
              >
                {formatUzsNumberOnly(amountValue)}{' '}
                <span className="text-[19px] font-medium text-[#71717A]">UZS</span>
              </p>
              <p
                data-testid="transfer-balance-line"
                className={`mt-1 text-[11.5px] leading-[15px] tabular-nums ${
                  transferError || exceedsBalance ? 'font-medium text-[#DC2626]' : 'text-[#71717A]'
                }`}
              >
                {transferError
                  ? transferError
                  : exceedsBalance
                    ? t('transfer.insufficientFunds', { balance: formatUzs(activeCard.balanceUzs) })
                    : t('transfer.balance', { balance: formatUzs(activeCard.balanceUzs) })}
              </p>
            </>
          )}
        </div>

        <div>
          <div className="flex h-[38px] items-center gap-2 rounded-[12px] bg-[#F4F4F5] px-3.5">
            <MessageSquare className="h-3.5 w-3.5 shrink-0 text-[#9CA3AF]" strokeWidth={1.9} />
            <input
              type="text"
              data-testid="transfer-note-input"
              value={note}
              onChange={(e) => setNote(e.target.value)}
              placeholder={t('transfer.notePlaceholder')}
              aria-label={t('transfer.noteAria')}
              className="w-full bg-transparent text-[13px] text-[#111114] placeholder:text-[#9CA3AF] outline-none"
            />
          </div>

          <div
            key={`keypad-visit-${visitKey}`}
            className="mt-2.5 grid grid-cols-3 gap-x-2 gap-y-1"
          >
            {KEYPAD_DIGITS.map((digit, idx) => (
              <button
                key={digit}
                type="button"
                data-testid={`transfer-key-${digit}`}
                style={{ animationDelay: `${idx * 25}ms` }}
                onClick={() => handlePressDigit(digit)}
                className="stagger-item-in flex h-[40px] items-center justify-center rounded-full bg-transparent text-[21px] font-normal text-[#111114] tabular-nums transition-colors duration-100 hover:bg-[#EFEFF2] active:scale-[0.94] active:bg-[#E4E4E9] cursor-pointer"
              >
                {digit}
              </button>
            ))}

            <div aria-hidden="true" />

            <button
              type="button"
              data-testid="transfer-key-0"
              style={{ animationDelay: '240ms' }}
              onClick={() => handlePressDigit('0')}
              className="stagger-item-in flex h-[40px] items-center justify-center rounded-full bg-transparent text-[21px] font-normal text-[#111114] tabular-nums transition-colors duration-100 hover:bg-[#EFEFF2] active:scale-[0.94] active:bg-[#E4E4E9] cursor-pointer"
            >
              0
            </button>

            <button
              type="button"
              data-testid="transfer-key-backspace"
              aria-label={t('setup.pin.deleteDigitAria')}
              style={{ animationDelay: '270ms' }}
              onClick={handleBackspace}
              className="stagger-item-in flex h-[40px] items-center justify-center rounded-full bg-transparent text-[#52525B] transition-colors duration-100 hover:bg-[#EFEFF2] active:scale-[0.94] cursor-pointer"
            >
              <Delete className="h-[18px] w-[18px]" strokeWidth={1.75} />
            </button>
          </div>

          <HoldToConfirmButton
            data-testid="transfer-submit-btn"
            label={
              submitting
                ? awaitingAuth
                  ? t('transfer.awaitingAuth')
                  : t('transfer.submitting')
                : t('transfer.submit')
            }
            holdHint={t('transfer.holdHint')}
            completedLabel={t('transfer.done')}
            disabled={!canSubmit}
            onConfirm={() => void handleSubmit()}
            heightClass="h-[46px]"
            className="mt-2.5"
          />
        </div>
      </div>

      {pickerOpen && (
        <div
          data-testid="transfer-contact-picker"
          className="absolute inset-0 z-[50] flex flex-col bg-[#FAFAFC]"
        >
          <div className={`flex items-center justify-between px-4 ${topInsetClass}`}>
            <button
              type="button"
              aria-label={t('transfer.closeContactsAria')}
              onClick={() => {
                setPickerOpen(false);
                setContactError(null);
              }}
              className="flex h-9 w-9 items-center justify-center rounded-full text-[#111114] hover:bg-black/5 cursor-pointer"
            >
              <X className="h-5 w-5" />
            </button>
            <h2 className="text-[15.5px] font-semibold tracking-[-0.02em] text-[#111114]">
              {t('transfer.recipients')}
            </h2>
            <div className="w-9" />
          </div>

          <div className="flex-1 overflow-y-auto px-5 pt-4 pb-8">
            <div className="divide-y divide-[#F1F1F4] rounded-[20px] bg-white px-4 ring-1 ring-[#EAEAEF]">
              {contacts.map((c) => {
                const selected = c.id === recipient?.id;
                return (
                  <button
                    key={c.id}
                    type="button"
                    data-testid={`transfer-contact-item-${c.id}`}
                    onClick={() => {
                      setSelectedContactId(c.id);
                      setPickerOpen(false);
                    }}
                    className="flex h-[58px] w-full items-center justify-between gap-3 text-left cursor-pointer"
                  >
                    <div className="flex min-w-0 items-center gap-3">
                      <MerchantBrandIcon brand="contact" initials={c.initials} size={34} />
                      <div className="min-w-0">
                        <p className="truncate text-[14px] font-medium text-[#111114]">{c.name}</p>
                        <p className="truncate text-[11.5px] text-[#71717A] tabular-nums">
                          {c.cardMask}
                        </p>
                      </div>
                    </div>
                    {selected && <Check className="h-4 w-4 shrink-0 text-[#111114]" />}
                  </button>
                );
              })}
            </div>

            <form
              onSubmit={(e) => void handleCreateContact(e)}
              className="mt-5 rounded-[20px] bg-white p-4 ring-1 ring-[#EAEAEF]"
            >
              <p className="text-[13px] font-semibold text-[#111114]">{t('transfer.newContact')}</p>
              <input
                type="text"
                value={newContactName}
                onChange={(e) => setNewContactName(e.target.value)}
                placeholder={t('transfer.recipientNamePlaceholder')}
                className="mt-2.5 h-[40px] w-full rounded-[12px] bg-[#F4F4F5] px-3 text-[13px] text-[#111114] outline-none"
              />
              <input
                type="text"
                inputMode="numeric"
                value={newContactPan}
                onChange={(e) => setNewContactPan(e.target.value.replace(/[^\d\s]/g, '').slice(0, 19))}
                placeholder={t('transfer.cardPanPlaceholder')}
                className="mt-2 h-[40px] w-full rounded-[12px] bg-[#F4F4F5] px-3 text-[13px] text-[#111114] tabular-nums outline-none"
              />
              {contactError && (
                <p className="mt-2 text-[12px] font-medium text-[#DC2626]">{contactError}</p>
              )}
              <button
                type="submit"
                disabled={addingContactBusy}
                className="mt-3 flex h-[40px] w-full items-center justify-center gap-1.5 rounded-full bg-[#111114] text-[13px] font-medium text-white disabled:opacity-50 cursor-pointer"
              >
                <Plus className="h-4 w-4" />
                <span>{addingContactBusy ? t('transfer.saving') : t('transfer.saveContact')}</span>
              </button>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}

function newAttemptKey(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}-${Math.random().toString(36).slice(2)}`;
}
