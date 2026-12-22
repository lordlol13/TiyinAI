import { useCallback, useEffect, useRef, useState } from 'react';
import {
  ArrowUp,
  Check,
  ChevronLeft,
  ChevronRight,
  Mic,
  Plus,
  QrCode,
  RotateCcw,
  Settings,
  X,
} from 'lucide-react';
import type { DevicePlatform } from '../DockedCardScene3D';
import {
  type ArgonContactCandidate,
  type ArgonPendingTx,
  type ArgonWalletState,
  fetchChatFeedApi,
  sendA2UiActionApi,
  sendCommandApi,
  startNativeQrScanApi,
  startNativeVoiceApi,
  stopNativeVoiceApi,
  tiyinToUzs,
} from '../../api/argonClient';
import {
  formatUzs,
  MAIN_BANK_THEMES,
  type WalletCardAccount,
} from '../../types/mainApp';
import { RealBankCardThumb, RealTiyinCoinImg } from './BankCardArtwork';
import { HoldToConfirmButton } from './HoldToConfirmButton';
import { getLocale, t } from '../../i18n/index.ts';

export type ChatQuickTrigger = 'daycare' | 'goals' | 'spending' | 'voice_papa' | null;

export interface MainTiyinChatScreenProps {
  platform: DevicePlatform;
  isNativeAndroid?: boolean;
  railMode?: 'DEMO' | 'SMART_HANDOFF';
  cards: WalletCardAccount[];
  activeCardIndex: number;
  initialTrigger: ChatQuickTrigger;
  initialVoiceCommand?: string | null;
  onConsumeTrigger: () => void;
  onConsumeVoiceCommand?: () => void;
  onWalletStateSync: (state: ArgonWalletState) => void;
  onBack: () => void;
}

interface BillScheduleContext {
  title: string;
  category: string;
  recipient_display: string;
  recipient_token: string;
  amount_tiyin: number;
  due_day_of_month: number;
}

type ChatMessage =
  | {
      id: string;
      role: 'user';
      text: string;
    }
  | {
      id: string;
      role: 'assistant';
      kind: 'text';
      text: string;
      badge?: string;
      isError?: boolean;
    }
  | {
      id: string;
      role: 'assistant';
      kind: 'pending_payment';
      introText: string;
      pendingTx: ArgonPendingTx;
      status: 'pending' | 'confirmed' | 'handoff' | 'processing' | 'pending_confirmation' | 'needs_bank_picker' | 'failed' | 'cancelled';
      statusDetail?: string;
      isDemo?: boolean;
      isRetried?: boolean;
      installedBanks?: string[];
      errorText?: string;
    }
  | {
      id: string;
      role: 'assistant';
      kind: 'disambiguation';
      introText: string;
      amountTiyin: number;
      candidates: ArgonContactCandidate[];
      sourceCardId: string;
      resolved: boolean;
    }
  | {
      id: string;
      role: 'assistant';
      kind: 'bill_schedule';
      introText: string;
      billCtx: BillScheduleContext;
      status: 'pending' | 'confirmed' | 'cancelled';
      errorText?: string;
    }
  | {
      id: string;
      role: 'assistant';
      kind: 'captured_credit_review';
      chatItemId: string;
      bodyText: string;
      status: 'pending' | 'accepted' | 'dismissed';
      errorText?: string;
    };

const QUICK_PROMPTS = [
  { id: 'spend_month', labelKey: 'chat.quick.spendMonth' as const, rawRu: 'Сколько я потратил за месяц?', rawUz: 'Bu oy qancha sarfladim?' },
  { id: 'most_used_card', labelKey: 'chat.quick.mostUsedCard' as const, rawRu: 'Какой картой я пользовался чаще всего?', rawUz: "Qaysi kartadan eng ko'p foydalandim?" },
  { id: 'largest_expense', labelKey: 'chat.quick.largestExpense' as const, rawRu: 'Какая была самая крупная трата?', rawUz: 'Eng katta xarajat qaysi edi?' },
  { id: 'compare_month', labelKey: 'chat.quick.compareMonth' as const, rawRu: 'Сравни траты с прошлым месяцем', rawUz: "Xarajatlarni o'tgan oy bilan taqqosla" },
  { id: 'upcoming_bills', labelKey: 'chat.quick.upcomingBills' as const, rawRu: 'Какие платежи предстоят?', rawUz: "Yaqinlashayotgan to'lovlar qaysilar?" },
] as const;

interface SpeechRecInstance {
  lang: string;
  interimResults: boolean;
  onresult: ((ev: { results: ArrayLike<ArrayLike<{ transcript: string }>> }) => void) | null;
  onerror: (() => void) | null;
  onend: (() => void) | null;
  start: () => void;
  stop: () => void;
}

function getSpeechRecCtor(): (new () => SpeechRecInstance) | null {
  if (typeof window === 'undefined') return null;
  const win = window as unknown as {
    SpeechRecognition?: new () => SpeechRecInstance;
    webkitSpeechRecognition?: new () => SpeechRecInstance;
  };
  return win.SpeechRecognition ?? win.webkitSpeechRecognition ?? null;
}

function extractBillContextFromA2Ui(
  a2uiMessages: unknown[] | undefined,
  summaryRu: string,
): BillScheduleContext {
  const ctx: BillScheduleContext = {
    title: t('chat.bill.defaultTitle'),
    category: 'OTHER',
    recipient_display: t('chat.bill.defaultTitle'),
    recipient_token: 'bill_token:other',
    amount_tiyin: 0,
    due_day_of_month: 1,
  };

  if (!Array.isArray(a2uiMessages)) return ctx;

  for (const msg of a2uiMessages) {
    if (!msg || typeof msg !== 'object') continue;
    const su = (msg as { surfaceUpdate?: { components?: unknown[] } }).surfaceUpdate;
    if (!su || !Array.isArray(su.components)) continue;
    for (const comp of su.components) {
      if (!comp || typeof comp !== 'object') continue;
      const c = comp as { id?: string; component?: { Button?: { action?: { context?: unknown[] } } } };
      if (c.id !== 'confirm_bill_btn') continue;
      const items = c.component?.Button?.action?.context;
      if (!Array.isArray(items)) continue;
      for (const item of items) {
        if (!item || typeof item !== 'object') continue;
        const entry = item as {
          key?: string;
          value?: { literalString?: string; literalNumber?: number };
        };
        if (entry.key === 'title' && entry.value?.literalString) {
          ctx.title = entry.value.literalString;
        } else if (entry.key === 'category' && entry.value?.literalString) {
          ctx.category = entry.value.literalString;
        } else if (entry.key === 'recipient_display' && entry.value?.literalString) {
          ctx.recipient_display = entry.value.literalString;
        } else if (entry.key === 'recipient_token' && entry.value?.literalString) {
          ctx.recipient_token = entry.value.literalString;
        } else if (entry.key === 'amount_tiyin' && typeof entry.value?.literalNumber === 'number') {
          ctx.amount_tiyin = entry.value.literalNumber;
        } else if (
          entry.key === 'due_day_of_month' &&
          typeof entry.value?.literalNumber === 'number'
        ) {
          ctx.due_day_of_month = entry.value.literalNumber;
        }
      }
    }
  }

  if (ctx.amount_tiyin <= 0) {
    const match = summaryRu.replace(/\s/g, '').match(/(\d{4,})/);
    if (match) ctx.amount_tiyin = Number(match[1]) * 100;
  }
  return ctx;
}

export function MainTiyinChatScreen({
  platform,
  isNativeAndroid = false,
  railMode = 'DEMO',
  cards,
  activeCardIndex,
  initialTrigger,
  initialVoiceCommand = null,
  onConsumeTrigger,
  onConsumeVoiceCommand,
  onWalletStateSync,
  onBack,
}: MainTiyinChatScreenProps) {
  const isIos = platform === 'ios';
  const topInsetClass = isNativeAndroid
    ? 'pt-4'
    : isIos
      ? 'pt-4 sm:pt-[54px]'
      : 'pt-4 sm:pt-[42px]';

  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [isThinking, setIsThinking] = useState(false);
  const [inputText, setInputText] = useState('');
  const [showClearPill, setShowClearPill] = useState(false);
  const [usedChips, setUsedChips] = useState<string[]>([]);
  const [isMicListening, setIsMicListening] = useState(false);
  const [busyActionIds, setBusyActionIds] = useState<Set<string>>(() => new Set());
  const busyActionIdsRef = useRef<Set<string>>(new Set());
  const cancelledMsgIdsRef = useRef<Set<string>>(new Set());
  const cancellingMsgIdsRef = useRef<Set<string>>(new Set());

  const beginBusyAction = (key: string): boolean => {
    if (busyActionIdsRef.current.has(key)) return false;
    busyActionIdsRef.current.add(key);
    setBusyActionIds(new Set(busyActionIdsRef.current));
    return true;
  };

  const endBusyAction = (key: string) => {
    busyActionIdsRef.current.delete(key);
    setBusyActionIds(new Set(busyActionIdsRef.current));
  };

  const seqRef = useRef(0);
  const dispatchingRef = useRef(false);
  const scrollRef = useRef<HTMLDivElement>(null);
  const composerInputRef = useRef<HTMLInputElement>(null);
  const speechRecRef = useRef<SpeechRecInstance | null>(null);
  const messagesRef = useRef<ChatMessage[]>(messages);
  messagesRef.current = messages;

  const nextId = () => `msg-${++seqRef.current}`;

  const scrollToBottom = useCallback(() => {
    window.requestAnimationFrame(() => {
      if (scrollRef.current) {
        scrollRef.current.scrollTop = scrollRef.current.scrollHeight;
      }
    });
  }, []);

  useEffect(() => {
    scrollToBottom();
  }, [messages, isThinking, scrollToBottom]);

  useEffect(() => {
    return () => {
      if (isNativeAndroid && typeof window !== 'undefined') {
        window.__tiyinNativeVoiceEvent = undefined;
        void stopNativeVoiceApi().catch(() => {});
      }
      if (speechRecRef.current) {
        try {
          speechRecRef.current.stop();
        } catch {
        }
      }
    };
  }, [isNativeAndroid]);

  const activeCard = cards[activeCardIndex] ?? cards[0];

  const dispatchCommand = useCallback(
    async (commandText: string) => {
      const trimmed = commandText.trim();
      if (!trimmed || !activeCard || dispatchingRef.current) return;

      dispatchingRef.current = true;
      setShowClearPill(false);
      setMessages((prev) => [...prev, { id: nextId(), role: 'user', text: trimmed }]);
      setIsThinking(true);

      try {
        const activeLocale = getLocale();
        const history = messagesRef.current
          .filter((m): m is Extract<typeof m, { text: string }> => 'text' in m && typeof m.text === 'string' && !('isError' in m && m.isError))
          .slice(-6)
          .map((m) => ({
            role: (m.role === 'assistant' ? 'assistant' : 'user') as 'user' | 'assistant',
            content: m.text,
          }));
        const res = await sendCommandApi({
          source_card_id: activeCard.id,
          command_ru: trimmed,
          locale: activeLocale,
          history,
        });
        setIsThinking(false);

        if (res.kind === 'PENDING_PAYMENT' && res.pending_tx) {
          const pendingTx = res.pending_tx;
          setMessages((prev) => [
            ...prev,
            {
              id: nextId(),
              role: 'assistant',
              kind: 'pending_payment',
              introText: t('chat.pendingPayment.intro', {
                amount: formatUzs(tiyinToUzs(pendingTx.amount_tiyin)),
                recipient: pendingTx.recipient_display,
              }),
              pendingTx,
              status: 'pending',
            },
          ]);
          return;
        }

        if (res.kind === 'DISAMBIGUATION' && Array.isArray(res.candidates)) {
          setMessages((prev) => [
            ...prev,
            {
              id: nextId(),
              role: 'assistant',
              kind: 'disambiguation',
              introText: res.alias
                ? t('chat.disambiguation.prompt', { alias: res.alias })
                : res.summary_ru,
              amountTiyin: res.amount_tiyin ?? 0,
              candidates: res.candidates ?? [],
              sourceCardId: activeCard.id,
              resolved: false,
            },
          ]);
          return;
        }

        if (res.kind === 'BILL_SCHEDULE') {
          const fallbackCtx = extractBillContextFromA2Ui(res.a2ui_messages, res.summary_ru);
          const billCtx: BillScheduleContext = {
            title: res.title?.trim() || fallbackCtx.title,
            category: res.category?.trim() || fallbackCtx.category,
            recipient_display: res.recipient_display?.trim() || fallbackCtx.recipient_display,
            recipient_token: res.recipient_token?.trim() || fallbackCtx.recipient_token,
            amount_tiyin:
              typeof res.amount_tiyin === 'number' && res.amount_tiyin > 0
                ? res.amount_tiyin
                : fallbackCtx.amount_tiyin,
            due_day_of_month:
              typeof res.due_day_of_month === 'number' && res.due_day_of_month >= 1
                ? res.due_day_of_month
                : fallbackCtx.due_day_of_month,
          };
          setMessages((prev) => [
            ...prev,
            {
              id: nextId(),
              role: 'assistant',
              kind: 'bill_schedule',
              introText: t('chat.billSchedule.intro', {
                title: billCtx.title,
                day: billCtx.due_day_of_month,
              }),
              billCtx,
              status: 'pending',
            },
          ]);
          return;
        }

        const isSpendReport = res.kind === 'SPEND_REPORT' && typeof res.total_amount_tiyin === 'number';
        const formattedAmount = isSpendReport
          ? formatUzs(tiyinToUzs(res.total_amount_tiyin!))
          : undefined;
        const localizedSpendText = isSpendReport
          ? (() => {
              const rawCat = (res.category ?? '').trim();
              const upper = rawCat.toUpperCase();
              if (upper === 'BALANCE') {
                return t('chat.spend.balance', { amount: formattedAmount! });
              }
              if (!upper || upper === 'ALL') {
                return t('chat.spend.allMonth', { amount: formattedAmount! });
              }
              const catMap: Record<string, Parameters<typeof t>[0]> = {
                GROCERIES: 'spend.cat.groceries',
                FOOD: 'spend.cat.dining',
                DINING: 'spend.cat.dining',
                TRANSPORT: 'spend.cat.transport',
                TAXI: 'spend.cat.transport',
                TELECOM: 'spend.cat.telecom',
                INTERNET: 'spend.cat.telecom',
                TRANSFERS: 'spend.cat.transfers',
                TRANSFER: 'spend.cat.transfers',
                BILLS: 'chat.spend.cat.bills',
                UTILITIES: 'chat.spend.cat.bills',
                RENT: 'chat.spend.cat.bills',
                EDUCATION: 'chat.spend.cat.education',
                HEALTH: 'chat.spend.cat.health',
                SHOPPING: 'chat.spend.cat.shopping',
                ENTERTAINMENT: 'chat.spend.cat.entertainment',
                OTHER: 'chat.spend.cat.other',
              };
              const catKey = catMap[upper];
              const categoryLabel = catKey ? t(catKey) : rawCat;
              return t('chat.spend.categoryMonth', {
                category: categoryLabel,
                amount: formattedAmount!,
              });
            })()
          : res.kind === 'NEEDS_CLARIFICATION' && res.reason
            ? (() => {
                const reasonMap: Record<string, Parameters<typeof t>[0]> = {
                  MISSING_PARAMETER: 'chat.clarify.missingParameter',
                  AMBIGUOUS: 'chat.clarify.ambiguous',
                  POLICY_BLOCKED: 'chat.clarify.policyBlocked',
                  UNCLEAR_INTENT: 'chat.clarify.unclear',
                };
                const key = reasonMap[res.reason.toUpperCase()];
                return key ? t(key) : res.summary_ru;
              })()
            : res.summary_ru;

        setMessages((prev) => [
          ...prev,
          {
            id: nextId(),
            role: 'assistant',
            kind: 'text',
            text: localizedSpendText,
            badge: formattedAmount,
          },
        ]);
      } catch (err) {
        setIsThinking(false);
        setMessages((prev) => [
          ...prev,
          {
            id: nextId(),
            role: 'assistant',
            kind: 'text',
            text: err instanceof Error ? err.message : t('chat.error.command'),
            isError: true,
          },
        ]);
      } finally {
        dispatchingRef.current = false;
      }
    },
    [activeCard],
  );

  useEffect(() => {
    if (!initialTrigger) return;
    onConsumeTrigger();
    if (initialTrigger === 'voice_papa') {
      setUsedChips((prev) => (prev.includes('send_papa') ? prev : [...prev, 'send_papa']));
      void dispatchCommand('Скинь 50000 сум папе');
    } else if (initialTrigger === 'daycare') {
      void dispatchCommand(
        getLocale() === 'uz'
          ? "Yaqinlashayotgan to'lovlar qaysilar?"
          : 'Какие платежи предстоят?',
      );
    } else if (initialTrigger === 'goals') {
      setShowClearPill(false);
      setMessages((prev) => [
        ...prev,
        {
          id: nextId(),
          role: 'assistant',
          kind: 'text',
          text: t('chat.autopay.prompt'),
        },
      ]);
      window.requestAnimationFrame(() => {
        composerInputRef.current?.focus();
      });
    } else if (initialTrigger === 'spending') {
      void dispatchCommand('Сколько я потратил за месяц?');
    }
  }, [dispatchCommand, initialTrigger, onConsumeTrigger]);

  useEffect(() => {
    if (!initialVoiceCommand) return;
    onConsumeVoiceCommand?.();
    void dispatchCommand(initialVoiceCommand);
  }, [dispatchCommand, initialVoiceCommand, onConsumeVoiceCommand]);

  useEffect(() => {
    let cancelled = false;
    fetchChatFeedApi()
      .then((res) => {
        if (cancelled || !Array.isArray(res.items) || res.items.length === 0) return;
        setMessages((prev) => {
          const existingIds = new Set(prev.map((m) => m.id));
          const additions: ChatMessage[] = res.items
            .slice(0, 5)
            .filter((item) => item.body_text && !existingIds.has(`feed-${item.id}`))
            .map((item) => {
              if (item.trigger_kind === 'CAPTURED_CREDIT_REVIEW' && item.status === 'ACTIVE') {
                return {
                  id: `feed-${item.id}`,
                  role: 'assistant' as const,
                  kind: 'captured_credit_review' as const,
                  chatItemId: item.id,
                  bodyText: item.body_text,
                  status: 'pending' as const,
                };
              }
              return {
                id: `feed-${item.id}`,
                role: 'assistant' as const,
                kind: 'text' as const,
                text: item.body_text,
                badge: t('chat.badge.reminder'),
              };
            });
          return additions.length > 0 ? [...prev, ...additions] : prev;
        });
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, []);

  const handleScanQrInChat = async () => {
    if (isThinking) return;
    try {
      const scan = await startNativeQrScanApi(activeCard?.id);
      if (scan.cancelled || !scan.ok) return;
      const summary = scan.summary_ru || scan.raw_text || scan.raw_qr || t('chat.qr.recognized');
      if (scan.raw_text && scan.raw_text.trim().length > 0) {
        void dispatchCommand(scan.raw_text.trim());
      } else {
        void dispatchCommand(summary);
      }
    } catch {
    }
  };

  const handleSubmitText = (e: React.FormEvent) => {
    e.preventDefault();
    const trimmed = inputText.trim();
    if (!trimmed || isThinking) return;
    setInputText('');
    void dispatchCommand(trimmed);
  };

  const showVoiceErrorNotice = (text: string) => {
    setMessages((prev) => [
      ...prev,
      {
        id: nextId(),
        role: 'assistant',
        kind: 'text',
        text,
        isError: true,
      },
    ]);
  };

  const handleToggleMic = () => {
    if (isThinking) return;
    if (isNativeAndroid) {
      if (isMicListening) {
        setIsMicListening(false);
        void stopNativeVoiceApi()
          .then((res) => {
            const finalText = res.transcript?.trim();
            if (finalText) {
              setInputText('');
              void dispatchCommand(finalText);
            }
          })
          .catch(() => {
            showVoiceErrorNotice(t('voice.error.mic'));
          })
          .finally(() => {
            if (typeof window !== 'undefined') {
              window.__tiyinNativeVoiceEvent = undefined;
            }
          });
        return;
      }

      if (typeof window !== 'undefined') {
        window.__tiyinNativeVoiceEvent = (eventType, text) => {
          const clean = text.trim();
          if (eventType === 'partial' && clean) {
            setInputText(clean);
          } else if (eventType === 'final') {
            setIsMicListening(false);
            window.__tiyinNativeVoiceEvent = undefined;
            if (clean) {
              setInputText('');
              void dispatchCommand(clean);
            } else {
              showVoiceErrorNotice(t('voice.error.empty'));
            }
          } else if (eventType === 'error') {
            setIsMicListening(false);
            window.__tiyinNativeVoiceEvent = undefined;
            showVoiceErrorNotice(clean || t('voice.error.unrecognized'));
          }
        };
      }

      setIsMicListening(true);
      void startNativeVoiceApi(getLocale())
        .then((res) => {
          if (!res.ok) {
            setIsMicListening(false);
            if (typeof window !== 'undefined') {
              window.__tiyinNativeVoiceEvent = undefined;
            }
            showVoiceErrorNotice(res.error || t('voice.error.unavailable'));
          }
        })
        .catch(() => {
          setIsMicListening(false);
          if (typeof window !== 'undefined') {
            window.__tiyinNativeVoiceEvent = undefined;
          }
          showVoiceErrorNotice(t('voice.error.mic'));
        });
      return;
    }

    if (isMicListening && speechRecRef.current) {
      try {
        speechRecRef.current.stop();
      } catch {
      }
      setIsMicListening(false);
      return;
    }

    const Ctor = getSpeechRecCtor();
    if (!Ctor) {
      showVoiceErrorNotice(t('voice.error.unavailable'));
      return;
    }

    try {
      const rec = new Ctor();
      rec.lang = getLocale() === 'uz' ? 'uz-UZ' : 'ru-RU';
      rec.interimResults = false;
      rec.onresult = (ev) => {
        const transcript = ev.results?.[0]?.[0]?.transcript?.trim();
        if (transcript) {
          void dispatchCommand(transcript);
        } else {
          showVoiceErrorNotice(t('voice.error.empty'));
        }
      };
      rec.onerror = () => {
        setIsMicListening(false);
        showVoiceErrorNotice(t('voice.error.mic'));
      };
      rec.onend = () => {
        setIsMicListening(false);
        speechRecRef.current = null;
      };
      speechRecRef.current = rec;
      setIsMicListening(true);
      rec.start();
    } catch {
      setIsMicListening(false);
      showVoiceErrorNotice(t('voice.error.unavailable'));
    }
  };

  const handleConfirmPendingPayment = async (msgId: string, pendingTx: ArgonPendingTx) => {
    if (cancelledMsgIdsRef.current.has(msgId) || cancellingMsgIdsRef.current.has(msgId)) return;
    if (!beginBusyAction(msgId)) return;
    try {
      const resp = await sendA2UiActionApi({
        name: 'confirm_payment',
        sourceComponentId: 'confirm_btn',
        context: {
          pending_tx_id: pendingTx.id,
          payload_hash: pendingTx.payload_hash,
        },
      });
      if (resp.state) {
        onWalletStateSync(resp.state);
      }
      if (cancelledMsgIdsRef.current.has(msgId) || cancellingMsgIdsRef.current.has(msgId)) return;

      const tState = resp.transfer_state;
      if (tState === 'PROCESSING' || resp.kind === 'TRANSFER_PROCESSING') {
        setMessages((prev) =>
          prev.map((m) =>
            m.id === msgId && m.role === 'assistant' && m.kind === 'pending_payment'
              ? {
                  ...m,
                  status: 'processing',
                  statusDetail: resp.summary_ru || t('transfer.processing'),
                  errorText: undefined,
                }
              : m,
          ),
        );
        return;
      }
      if (tState === 'PENDING_CONFIRMATION' || resp.handoff_status === 'PENDING_CONFIRMATION') {
        setMessages((prev) =>
          prev.map((m) =>
            m.id === msgId && m.role === 'assistant' && m.kind === 'pending_payment'
              ? {
                  ...m,
                  status: 'pending_confirmation',
                  statusDetail: resp.summary_ru || t('transfer.pendingConfirmation'),
                  errorText: undefined,
                }
              : m,
          ),
        );
        return;
      }
      if (tState === 'NEEDS_BANK_PICKER' || resp.handoff_status === 'NEEDS_BANK_PICKER') {
        setMessages((prev) =>
          prev.map((m) =>
            m.id === msgId && m.role === 'assistant' && m.kind === 'pending_payment'
              ? {
                  ...m,
                  status: 'needs_bank_picker',
                  statusDetail: resp.handoff_message || t('transfer.handoffNeedsBank'),
                  installedBanks: resp.installed_banks,
                  errorText: undefined,
                }
              : m,
          ),
        );
        return;
      }
      if (tState === 'LAUNCH_FAILED' || resp.kind === 'TRANSFER_HANDOFF_FAILED') {
        setMessages((prev) =>
          prev.map((m) =>
            m.id === msgId && m.role === 'assistant' && m.kind === 'pending_payment'
              ? {
                  ...m,
                  status: 'failed',
                  statusDetail: resp.handoff_message || t('transfer.handoffFailed'),
                  errorText: resp.handoff_message || t('transfer.handoffFailed'),
                }
              : m,
          ),
        );
        return;
      }
      const isHandoff =
        tState === 'BANK_OPENED' ||
        resp.kind === 'TRANSFER_HANDOFF' ||
        resp.execution_mode === 'SMART_HANDOFF';
      const isDemo =
        !isHandoff && (resp.demo_mode === true || resp.execution_mode === 'DEMO' || railMode === 'DEMO');
      const statusDetail = isHandoff
        ? resp.handoff_message ||
          (resp.handoff_bank
            ? t('transfer.handoffBank', { bank: resp.handoff_bank })
            : t('transfer.handoffOpened'))
        : undefined;
      setMessages((prev) =>
        prev.map((m) =>
          m.id === msgId && m.role === 'assistant' && m.kind === 'pending_payment'
            ? {
                ...m,
                status: isHandoff ? 'handoff' : 'confirmed',
                statusDetail,
                isDemo,
                isRetried: Boolean(resp.already_executed || resp.already_submitted),
                errorText: undefined,
              }
            : m,
        ),
      );
    } catch (err) {
      if (cancelledMsgIdsRef.current.has(msgId) || cancellingMsgIdsRef.current.has(msgId)) return;
      setMessages((prev) =>
        prev.map((m) =>
          m.id === msgId && m.role === 'assistant' && m.kind === 'pending_payment'
            ? {
                ...m,
                errorText: err instanceof Error ? err.message : t('chat.error.confirm'),
              }
            : m,
        ),
      );
    } finally {
      endBusyAction(msgId);
    }
  };

  const handleCancelPendingPayment = async (msgId: string, pendingTxId: string) => {
    if (cancellingMsgIdsRef.current.has(msgId) || cancelledMsgIdsRef.current.has(msgId)) return;
    cancellingMsgIdsRef.current.add(msgId);
    try {
      await sendA2UiActionApi({
        name: 'cancel_payment',
        sourceComponentId: 'cancel_btn',
        context: { pending_tx_id: pendingTxId },
      });
      cancelledMsgIdsRef.current.add(msgId);
      setMessages((prev) =>
        prev.map((m) =>
          m.id === msgId && m.role === 'assistant' && m.kind === 'pending_payment'
            ? { ...m, status: 'cancelled', errorText: undefined }
            : m,
        ),
      );
    } catch (err) {
      setMessages((prev) =>
        prev.map((m) =>
          m.id === msgId && m.role === 'assistant' && m.kind === 'pending_payment'
            ? {
                ...m,
                errorText: err instanceof Error ? err.message : t('chat.error.cancel'),
              }
            : m,
        ),
      );
    } finally {
      cancellingMsgIdsRef.current.delete(msgId);
    }
  };

  const handleSelectCandidate = async (
    msgId: string,
    cand: ArgonContactCandidate,
    amountTiyin: number,
    sourceCardId: string,
  ) => {
    if (!beginBusyAction(msgId)) return;
    try {
      const resp = await sendA2UiActionApi({
        name: 'select_contact',
        sourceComponentId: 'candidate_btn',
        context: {
          contact_id: cand.contact_id,
          source_card_id: sourceCardId,
          amount_tiyin: amountTiyin,
          display_name: cand.display_name,
        },
      });
      setMessages((prev) => [
        ...prev.map((m) =>
          m.id === msgId && m.role === 'assistant' && m.kind === 'disambiguation'
            ? { ...m, resolved: true }
            : m,
        ),
        ...(resp.pending_tx
          ? [
              {
                id: nextId(),
                role: 'assistant' as const,
                kind: 'pending_payment' as const,
                introText: resp.summary_ru ?? t('chat.confirmTransferFor', { name: cand.display_name }),
                pendingTx: resp.pending_tx,
                status: 'pending' as const,
              },
            ]
          : []),
      ]);
    } catch (err) {
      setMessages((prev) => [
        ...prev,
        {
          id: nextId(),
          role: 'assistant',
          kind: 'text',
          text: err instanceof Error ? err.message : t('chat.error.selectContact'),
          isError: true,
        },
      ]);
    } finally {
      endBusyAction(msgId);
    }
  };

  const handleConfirmBill = async (msgId: string, billCtx: BillScheduleContext) => {
    if (!beginBusyAction(msgId)) return;
    try {
      const resp = await sendA2UiActionApi({
        name: 'confirm_bill_schedule',
        sourceComponentId: 'confirm_bill_btn',
        context: {
          title: billCtx.title,
          category: billCtx.category,
          recipient_display: billCtx.recipient_display,
          recipient_token: billCtx.recipient_token,
          amount_tiyin: billCtx.amount_tiyin,
          due_day_of_month: billCtx.due_day_of_month,
        },
      });
      if (resp.state) {
        onWalletStateSync(resp.state);
      }
      setMessages((prev) =>
        prev.map((m) =>
          m.id === msgId && m.role === 'assistant' && m.kind === 'bill_schedule'
            ? { ...m, status: 'confirmed', errorText: undefined }
            : m,
        ),
      );
    } catch (err) {
      setMessages((prev) =>
        prev.map((m) =>
          m.id === msgId && m.role === 'assistant' && m.kind === 'bill_schedule'
            ? {
                ...m,
                errorText: err instanceof Error ? err.message : t('chat.error.saveBill'),
              }
            : m,
        ),
      );
    } finally {
      endBusyAction(msgId);
    }
  };

  const handleCancelBill = (msgId: string) => {
    setMessages((prev) =>
      prev.map((m) =>
        m.id === msgId && m.role === 'assistant' && m.kind === 'bill_schedule'
          ? { ...m, status: 'cancelled' }
          : m,
      ),
    );
  };

  const handleCapturedCreditDecision = async (
    msgId: string,
    chatItemId: string,
    decision: 'accept' | 'dismiss',
  ) => {
    if (!beginBusyAction(msgId)) return;
    try {
      const resp = await sendA2UiActionApi({
        name: decision === 'accept' ? 'accept_captured_credit' : 'dismiss_captured_credit',
        sourceComponentId: decision === 'accept' ? 'accept_btn' : 'dismiss_btn',
        context: { chat_item_id: chatItemId },
      });
      if (resp.state) {
        onWalletStateSync(resp.state);
      }
      setMessages((prev) =>
        prev.map((m) =>
          m.id === msgId && m.role === 'assistant' && m.kind === 'captured_credit_review'
            ? { ...m, status: decision === 'accept' ? 'accepted' : 'dismissed', errorText: undefined }
            : m,
        ),
      );
    } catch (err) {
      setMessages((prev) =>
        prev.map((m) =>
          m.id === msgId && m.role === 'assistant' && m.kind === 'captured_credit_review'
            ? { ...m, errorText: err instanceof Error ? err.message : t('chat.error.process') }
            : m,
        ),
      );
    } finally {
      endBusyAction(msgId);
    }
  };

  return (
    <div
      data-testid="main-tiyin-chat-screen"
      className="relative flex h-full w-full flex-col bg-[#FFFFFF] overflow-hidden"
    >
      <div
        className={`flex shrink-0 items-center justify-between border-b border-[#F1F1F4] px-4 pb-2.5 ${topInsetClass}`}
      >
        <button
          type="button"
          data-testid="chat-back-btn"
          aria-label={t('common.back')}
          onClick={onBack}
          className="flex h-9 w-9 items-center justify-center rounded-full text-[#111114] transition-colors hover:bg-black/5 active:scale-95 cursor-pointer"
        >
          <ChevronLeft className="h-[21px] w-[21px]" strokeWidth={2} />
        </button>

        <h1 className="text-[15.5px] font-semibold tracking-[-0.02em] text-[#111114]">
          Tiyin
        </h1>

        <button
          type="button"
          data-testid="chat-settings-btn"
          aria-label={t('chat.settingsAria')}
          onClick={() => setShowClearPill((prev) => !prev)}
          className="flex h-9 w-9 items-center justify-center rounded-full text-[#111114] transition-colors hover:bg-black/5 active:scale-95 cursor-pointer"
        >
          <Settings className="h-[18px] w-[18px]" strokeWidth={1.85} />
        </button>
      </div>

      {showClearPill && (
        <div className="flex items-center justify-between border-b border-[#F1F1F4] bg-[#FAFAFC] px-5 py-2">
          <span className="text-[12px] text-[#71717A]">{t('chat.coreLabel')}</span>
          <button
            type="button"
            onClick={() => {
              setMessages([]);
              setIsThinking(false);
              setShowClearPill(false);
              setUsedChips([]);
            }}
            className="inline-flex items-center gap-1.5 text-[12px] font-medium text-[#111114] hover:opacity-75 cursor-pointer"
          >
            <RotateCcw className="h-3.5 w-3.5" />
            <span>{t('chat.clear')}</span>
          </button>
        </div>
      )}

      <div ref={scrollRef} className="flex-1 overflow-y-auto px-5 pt-4 pb-3">
        {messages.length === 0 && !isThinking ? (
          <div
            data-testid="chat-empty-greeting"
            className="flex h-full flex-col items-center justify-center pb-10 text-center"
          >
            <RealTiyinCoinImg size={56} />
            <h2 className="mt-4 text-[20px] leading-[26px] font-semibold tracking-[-0.02em] text-[#111114]">
              {t('chat.greeting.title')}
            </h2>
            <p className="mt-1.5 max-w-[244px] text-[13px] leading-[18px] text-[#71717A]">
              {t('chat.greeting.subtitle')}
            </p>
          </div>
        ) : (
          <div className="flex flex-col gap-4">
            {messages.map((msg) => {
              if (msg.role === 'user') {
                return (
                  <div key={msg.id} className="chat-bubble-pop flex justify-end">
                    <div className="max-w-[82%] rounded-[18px] rounded-br-[6px] bg-[#F2F2F4] px-3.5 py-2.5 text-[13.5px] leading-[18px] text-[#111114]">
                      {msg.text}
                    </div>
                  </div>
                );
              }

              if (msg.kind === 'text') {
                return (
                  <div key={msg.id} className="chat-bubble-pop flex flex-col items-start">
                    <span className="mb-1 text-[11px] font-medium text-[#8A8A93]">Tiyin</span>
                    <p
                      className={`text-[13.5px] leading-[19.5px] ${
                        msg.isError ? 'font-medium text-[#DC2626]' : 'text-[#111114]'
                      }`}
                    >
                      {msg.text}
                    </p>
                    {msg.badge && (
                      <span className="mt-2 inline-flex rounded-full bg-[#FAFAFC] px-3 py-1 text-[12px] font-semibold text-[#111114] ring-1 ring-[#EAEAEF] tabular-nums">
                        {msg.badge}
                      </span>
                    )}
                  </div>
                );
              }

              if (msg.kind === 'pending_payment') {
                const sourceCard =
                  cards.find((c) => c.id === msg.pendingTx.source_card_id) ?? cards[0];
                const sourceTheme = MAIN_BANK_THEMES[sourceCard.bankId];
                const amountUzs = tiyinToUzs(msg.pendingTx.amount_tiyin);

                return (
                  <div
                    key={msg.id}
                    data-testid="chat-inline-transfer-card"
                    className="chat-bubble-pop flex flex-col items-start"
                  >
                    <span className="mb-1 text-[11px] font-medium text-[#8A8A93]">Tiyin</span>
                    <p className="text-[13.5px] leading-[19.5px] text-[#111114]">
                      {msg.introText}
                    </p>

                    <div className="mt-3 w-full rounded-[20px] bg-[#FAFAFC] p-4 ring-1 ring-[#EAEAEF]">
                      {msg.status === 'confirmed' ? (
                        <div
                          data-testid="chat-transfer-confirmed"
                          className="spring-check-pop flex flex-col items-center py-2 text-center"
                        >
                          <span className="flex h-10 w-10 items-center justify-center rounded-full bg-[#111114] text-white">
                            <Check className="h-5 w-5" strokeWidth={2.5} />
                          </span>
                          <p className="mt-2.5 text-[15px] font-semibold tracking-[-0.015em] text-[#111114]">
                            {msg.isDemo
                              ? msg.isRetried
                                ? t('transfer.demoRetried')
                                : t('transfer.doneDemo')
                              : t('transfer.done')}
                          </p>
                          <p className="mt-0.5 text-[12.5px] text-[#71717A] tabular-nums">
                            {formatUzs(amountUzs)} → {msg.pendingTx.recipient_display}
                          </p>
                        </div>
                      ) : msg.status === 'handoff' ? (
                        <div
                          data-testid="chat-transfer-handoff"
                          className="spring-check-pop flex flex-col items-center py-2 text-center"
                        >
                          <span className="flex h-10 w-10 items-center justify-center rounded-full bg-[#111114] text-white">
                            <ArrowUp className="h-5 w-5" strokeWidth={2.3} />
                          </span>
                          <p className="mt-2.5 text-[14.5px] font-semibold tracking-[-0.015em] text-[#111114]">
                            {msg.statusDetail || t('transfer.handoffOpened')}
                          </p>
                          <p className="mt-0.5 text-[12.5px] text-[#71717A] tabular-nums">
                            {formatUzs(amountUzs)} → {msg.pendingTx.recipient_display}
                          </p>
                        </div>
                      ) : msg.status === 'processing' || msg.status === 'pending_confirmation' ? (
                        <div
                          data-testid={msg.status === 'processing' ? 'chat-transfer-processing' : 'chat-transfer-pending-confirmation'}
                          className="flex flex-col items-center py-2 text-center"
                        >
                          <span className="flex h-10 w-10 items-center justify-center rounded-full bg-[#FEF3C7] text-[#92400E]">
                            <RotateCcw className="h-4.5 w-4.5" strokeWidth={2.3} />
                          </span>
                          <p className="mt-2.5 text-[14px] font-semibold tracking-[-0.015em] text-[#111114]">
                            {msg.statusDetail ||
                              (msg.status === 'processing'
                                ? t('transfer.processing')
                                : t('transfer.pendingConfirmation'))}
                          </p>
                          <p className="mt-0.5 text-[12.5px] text-[#71717A] tabular-nums">
                            {formatUzs(amountUzs)} → {msg.pendingTx.recipient_display}
                          </p>
                        </div>
                      ) : msg.status === 'needs_bank_picker' ? (
                        <div
                          data-testid="chat-transfer-needs-bank-picker"
                          className="flex flex-col items-center py-2 text-center"
                        >
                          <p className="text-[14px] font-semibold text-[#92400E]">
                            {msg.statusDetail || t('transfer.handoffNeedsBank')}
                          </p>
                          {msg.installedBanks && msg.installedBanks.length > 0 && (
                            <p className="mt-1 text-[12px] text-[#52525B]">
                              {msg.installedBanks.join(' · ')}
                            </p>
                          )}
                          <button
                            type="button"
                            onClick={() => void handleCancelPendingPayment(msg.id, msg.pendingTx.id)}
                            className="mt-2.5 rounded-full bg-[#F4F4F6] px-3 py-1 text-[12px] font-medium text-[#111114] cursor-pointer"
                          >
                            {t('common.cancel')}
                          </button>
                        </div>
                      ) : msg.status === 'failed' ? (
                        <div
                          data-testid="chat-transfer-failed"
                          className="flex flex-col items-center py-2 text-center"
                        >
                          <span className="flex h-10 w-10 items-center justify-center rounded-full bg-[#DC2626] text-white">
                            <X className="h-5 w-5" strokeWidth={2.5} />
                          </span>
                          <p className="mt-2 text-[14px] font-semibold text-[#DC2626]">
                            {msg.statusDetail || t('transfer.handoffFailed')}
                          </p>
                          <div className="mt-2.5 flex gap-2">
                            <button
                              type="button"
                              onClick={() =>
                                setMessages((prev) =>
                                  prev.map((m) =>
                                    m.id === msg.id && m.role === 'assistant' && m.kind === 'pending_payment'
                                      ? { ...m, status: 'pending', errorText: undefined }
                                      : m,
                                  ),
                                )
                              }
                              className="rounded-full bg-[#111114] px-3 py-1 text-[12px] font-medium text-white cursor-pointer"
                            >
                              {t('chat.transfer.confirm')}
                            </button>
                            <button
                              type="button"
                              onClick={() => void handleCancelPendingPayment(msg.id, msg.pendingTx.id)}
                              className="rounded-full bg-[#F4F4F6] px-3 py-1 text-[12px] font-medium text-[#111114] cursor-pointer"
                            >
                              {t('common.cancel')}
                            </button>
                          </div>
                        </div>
                      ) : msg.status === 'cancelled' ? (
                        <div className="flex items-center justify-center gap-2 py-2 text-[13px] text-[#71717A]">
                          <X className="h-4 w-4" />
                          <span>{t('chat.transfer.cancelled')}</span>
                        </div>
                      ) : (
                        <>
                          <div className="flex items-center justify-between">
                            <p className="text-[12px] font-medium text-[#71717A]">
                              {t('chat.transfer.title')}
                            </p>
                            <button
                              type="button"
                              data-testid="chat-cancel-transfer-btn"
                              onClick={() => void handleCancelPendingPayment(msg.id, msg.pendingTx.id)}
                              className="text-[11.5px] font-medium text-[#71717A] hover:text-[#111114] disabled:opacity-40 cursor-pointer"
                            >
                              {t('common.cancel')}
                            </button>
                          </div>
                          <p className="mt-0.5 text-[13px] font-medium text-[#111114]">
                            {msg.pendingTx.recipient_display}
                          </p>
                          <p className="mt-1.5 text-[26px] leading-[30px] font-semibold tracking-[-0.03em] text-[#111114] tabular-nums">
                            {formatUzs(amountUzs)}
                          </p>

                          <div
                            data-testid="chat-source-card-row"
                            className="mt-3 flex h-[56px] w-full items-center justify-between rounded-[14px] bg-white px-3 ring-1 ring-[#EAEAEF]"
                          >
                            <div className="flex min-w-0 items-center gap-3">
                              <RealBankCardThumb bankId={sourceCard.bankId} size="row" />
                              <div className="min-w-0 text-left">
                                <p className="truncate text-[13px] leading-[16px] font-semibold text-[#111114]">
                                  {sourceCard.label || sourceTheme.fullName} · {sourceCard.last4}
                                </p>
                                <p className="mt-0.5 text-[11.5px] leading-[14px] text-[#71717A] tabular-nums">
                                  {t('transfer.balance', { balance: formatUzs(sourceCard.balanceUzs) })}
                                </p>
                              </div>
                            </div>
                            <ChevronRight className="h-4 w-4 shrink-0 text-[#9CA3AF]" strokeWidth={2} />
                          </div>

                          {msg.errorText && (
                            <p className="mt-2 text-[12px] font-medium text-[#DC2626]">
                              {msg.errorText}
                            </p>
                          )}

                          <HoldToConfirmButton
                            data-testid="chat-confirm-transfer-btn"
                            disabled={busyActionIds.has(msg.id)}
                            label={t('chat.transfer.confirm')}
                            holdHint={t('hold.hint')}
                            completedLabel={railMode === 'DEMO' ? t('transfer.doneDemo') : t('transfer.handoffOpened')}
                            onConfirm={() => void handleConfirmPendingPayment(msg.id, msg.pendingTx)}
                            heightClass="h-[44px]"
                            className="mt-3"
                          />
                        </>
                      )}
                    </div>
                  </div>
                );
              }

              if (msg.kind === 'disambiguation') {
                return (
                  <div
                    key={msg.id}
                    data-testid="chat-disambiguation-card"
                    className="chat-bubble-pop flex flex-col items-start"
                  >
                    <span className="mb-1 text-[11px] font-medium text-[#8A8A93]">Tiyin</span>
                    <p className="text-[13.5px] leading-[19.5px] text-[#111114]">
                      {msg.introText}
                    </p>
                    <div className="mt-2.5 flex w-full flex-col gap-2">
                      {msg.candidates.map((cand) => (
                        <button
                          key={cand.contact_id}
                          type="button"
                          disabled={msg.resolved || busyActionIds.has(msg.id)}
                          onClick={() =>
                            void handleSelectCandidate(
                              msg.id,
                              cand,
                              msg.amountTiyin,
                              msg.sourceCardId,
                            )
                          }
                          className="flex h-[46px] w-full items-center justify-between rounded-[14px] bg-[#FAFAFC] px-3.5 text-left ring-1 ring-[#EAEAEF] transition-colors hover:bg-[#F4F4F6] disabled:opacity-50 cursor-pointer"
                        >
                          <span className="text-[13px] font-semibold text-[#111114]">
                            {cand.display_name}
                          </span>
                          <span className="text-[11.5px] text-[#71717A] tabular-nums">
                            {cand.card_pan_masked}
                          </span>
                        </button>
                      ))}
                    </div>
                  </div>
                );
              }

              if (msg.kind === 'captured_credit_review') {
                return (
                  <div
                    key={msg.id}
                    data-testid="chat-captured-credit-review"
                    className="chat-bubble-pop flex flex-col items-start"
                  >
                    <span className="mb-1 text-[11px] font-medium text-[#8A8A93]">Tiyin</span>
                    <div className="w-full rounded-[20px] bg-[#FAFAFC] p-4 ring-1 ring-[#EAEAEF]">
                      {msg.status === 'accepted' ? (
                        <div className="spring-check-pop flex items-center justify-center gap-2 py-2 text-[13.5px] font-semibold text-[#111114]">
                          <Check className="h-4 w-4" />
                          <span>{t('chat.review.accepted')}</span>
                        </div>
                      ) : msg.status === 'dismissed' ? (
                        <div className="flex items-center justify-center gap-2 py-2 text-[13px] text-[#71717A]">
                          <X className="h-4 w-4" />
                          <span>{t('chat.review.dismissed')}</span>
                        </div>
                      ) : (
                        <>
                          <p className="text-[12px] text-[#71717A]">{t('chat.review.title')}</p>
                          <p className="mt-1.5 text-[14px] leading-[20px] font-medium text-[#111114]">
                            {msg.bodyText}
                          </p>
                          {msg.errorText && (
                            <p className="mt-2 text-[12px] font-medium text-[#DC2626]">
                              {msg.errorText}
                            </p>
                          )}
                          <div className="mt-3 flex gap-2">
                            <button
                              type="button"
                              disabled={busyActionIds.has(msg.id)}
                              onClick={() => void handleCapturedCreditDecision(msg.id, msg.chatItemId, 'accept')}
                              className="flex-1 h-[40px] rounded-[12px] bg-[#111114] text-[13px] font-semibold text-white disabled:opacity-50 cursor-pointer"
                            >
                              {t('chat.review.accept')}
                            </button>
                            <button
                              type="button"
                              disabled={busyActionIds.has(msg.id)}
                              onClick={() => void handleCapturedCreditDecision(msg.id, msg.chatItemId, 'dismiss')}
                              className="h-[40px] px-4 rounded-[12px] bg-[#EFEFF4] text-[13px] font-medium text-[#111114] disabled:opacity-50 cursor-pointer"
                            >
                              {t('chat.review.dismiss')}
                            </button>
                          </div>
                        </>
                      )}
                    </div>
                  </div>
                );
              }

              const billAmountUzs = tiyinToUzs(msg.billCtx.amount_tiyin);
              return (
                <div
                  key={msg.id}
                  data-testid="chat-recurring-widget"
                  className="chat-bubble-pop flex flex-col items-start"
                >
                  <span className="mb-1 text-[11px] font-medium text-[#8A8A93]">Tiyin</span>
                  <p className="text-[13.5px] leading-[19.5px] text-[#111114]">{msg.introText}</p>

                  <div className="mt-3 w-full rounded-[20px] bg-[#FAFAFC] p-4 ring-1 ring-[#EAEAEF]">
                    {msg.status === 'confirmed' ? (
                      <div
                        data-testid="chat-recurring-confirmed"
                        className="spring-check-pop flex flex-col items-center py-2 text-center"
                      >
                        <span className="flex h-10 w-10 items-center justify-center rounded-full bg-[#111114] text-white">
                          <Check className="h-5 w-5" strokeWidth={2.5} />
                        </span>
                        <p className="mt-2.5 text-[15px] font-semibold text-[#111114]">
                          {t('chat.bill.saved')}
                        </p>
                        <p className="mt-1 text-[12px] text-[#71717A] tabular-nums">
                          {t('chat.bill.dueDay', { title: msg.billCtx.title, day: msg.billCtx.due_day_of_month })} ·{' '}
                          {formatUzs(billAmountUzs)}
                        </p>
                      </div>
                    ) : msg.status === 'cancelled' ? (
                      <div className="flex items-center justify-center gap-2 py-2 text-[13px] text-[#71717A]">
                        <X className="h-4 w-4" />
                        <span>{t('chat.bill.cancelled')}</span>
                      </div>
                    ) : (
                      <>
                        <div className="flex items-center justify-between">
                          <p className="text-[12px] text-[#71717A]">{t('chat.bill.title')}</p>
                          <button
                            type="button"
                            onClick={() => handleCancelBill(msg.id)}
                            className="text-[11.5px] font-medium text-[#71717A] hover:text-[#111114] cursor-pointer"
                          >
                            {t('common.cancel')}
                          </button>
                        </div>
                        <p className="mt-1 text-[14px] font-semibold text-[#111114]">
                          {t('chat.bill.dueDay', { title: msg.billCtx.title, day: msg.billCtx.due_day_of_month })}
                        </p>
                        <p className="mt-1 text-[24px] leading-[28px] font-semibold text-[#111114] tabular-nums">
                          {formatUzs(billAmountUzs)}
                        </p>
                        {msg.errorText && (
                          <p className="mt-2 text-[12px] font-medium text-[#DC2626]">
                            {msg.errorText}
                          </p>
                        )}
                        <HoldToConfirmButton
                          data-testid="chat-recurring-confirm-btn"
                          disabled={busyActionIds.has(msg.id)}
                          label={t('common.save')}
                          holdHint={t('hold.hint')}
                          completedLabel={t('chat.bill.saved')}
                          onConfirm={() => void handleConfirmBill(msg.id, msg.billCtx)}
                          heightClass="h-[44px]"
                          className="mt-3"
                        />
                      </>
                    )}
                  </div>
                </div>
              );
            })}

            {isThinking && (
              <div
                data-testid="chat-thinking-indicator"
                className="chat-bubble-pop flex items-center gap-2.5 py-1"
              >
                <RealTiyinCoinImg size={20} spinning />
                <span className="text-[13px] font-medium text-[#71717A]">{t('chat.thinking')}</span>
              </div>
            )}
          </div>
        )}
      </div>

      <div
        className={`no-scrollbar flex shrink-0 items-center overflow-x-auto px-4 transition-all duration-300 ease-[cubic-bezier(0.22,1,0.36,1)] ${
          usedChips.length >= QUICK_PROMPTS.length
            ? 'h-0 pb-0 pt-0 opacity-0 pointer-events-none'
            : 'gap-1.5 pb-2 pt-1 opacity-100'
        }`}
      >
        {QUICK_PROMPTS.map((chip) => {
          const isUsed = usedChips.includes(chip.id);
          return (
            <button
              key={chip.id}
              type="button"
              data-testid={`chat-chip-${chip.id}`}
              disabled={isThinking || isUsed}
              aria-hidden={isUsed}
              tabIndex={isUsed ? -1 : 0}
              onClick={() => {
                setUsedChips((prev) => (prev.includes(chip.id) ? prev : [...prev, chip.id]));
                void dispatchCommand(getLocale() === 'uz' ? chip.rawUz : chip.rawRu);
              }}
              className={`shrink-0 overflow-hidden whitespace-nowrap rounded-full text-[11.5px] font-medium transition-all duration-300 ease-[cubic-bezier(0.22,1,0.36,1)] ${
                isUsed
                  ? 'max-w-0 scale-90 border-0 px-0 py-0 opacity-0 pointer-events-none'
                  : 'max-w-[290px] scale-100 border border-[#E4E4E7] bg-[#FAFAFC] px-3 py-1.5 text-[#111114] opacity-100 hover:bg-[#111114] hover:border-[#111114] hover:text-white active:scale-[0.97] disabled:opacity-50 cursor-pointer'
              }`}
            >
              {t(chip.labelKey)}
            </button>
          );
        })}
      </div>

      <form onSubmit={handleSubmitText} className="shrink-0 bg-white px-4 pb-[22px] pt-1">
        <div className="flex h-[46px] items-center gap-2 rounded-full border border-[#E4E4E7] bg-white px-2.5 shadow-[0_2px_10px_rgba(17,17,20,0.04)]">
          <button
            type="button"
            disabled={isThinking}
            aria-label={t('chat.spendSummaryAria')}
            onClick={() => void dispatchCommand('Сколько я потратил за месяц?')}
            className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full text-[#71717A] transition-colors hover:bg-[#F4F4F5] hover:text-[#111114] disabled:opacity-40 cursor-pointer disabled:cursor-not-allowed"
          >
            <Plus className="h-[17px] w-[17px]" strokeWidth={1.9} />
          </button>

          {isNativeAndroid && (
            <button
              type="button"
              data-testid="chat-qr-scan-btn"
              aria-label={t('chat.scanQrAria')}
              onClick={() => void handleScanQrInChat()}
              className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full text-[#71717A] transition-colors hover:bg-[#F4F4F5] hover:text-[#111114] cursor-pointer"
            >
              <QrCode className="h-[16px] w-[16px]" strokeWidth={1.9} />
            </button>
          )}

          <input
            ref={composerInputRef}
            type="text"
            data-testid="chat-composer-input"
            value={inputText}
            onChange={(e) => setInputText(e.target.value)}
            placeholder={isMicListening ? t('chat.listeningPlaceholder') : t('chat.askPlaceholder')}
            aria-label={t('chat.askAria')}
            className="w-full bg-transparent text-[13.5px] text-[#111114] placeholder:text-[#9CA3AF] outline-none"
          />

          {inputText.trim().length > 0 ? (
            <button
              type="submit"
              data-testid="chat-send-btn"
              aria-label={t('chat.sendAria')}
              className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-[#111114] text-white transition-transform active:scale-95 cursor-pointer"
            >
              <ArrowUp className="h-4 w-4" strokeWidth={2.2} />
            </button>
          ) : (
            <button
              type="button"
              data-testid="chat-mic-btn"
              aria-label={t('chat.voiceAria')}
              onClick={handleToggleMic}
              className={`flex h-8 w-8 shrink-0 items-center justify-center rounded-full transition-colors cursor-pointer ${
                isMicListening
                  ? 'bg-[#111114] text-[#F3DC8B]'
                  : 'text-[#52525B] hover:bg-[#F4F4F5] hover:text-[#111114]'
              }`}
            >
              <Mic className="h-[17px] w-[17px]" strokeWidth={1.9} />
            </button>
          )}
        </div>
      </form>
    </div>
  );
}
