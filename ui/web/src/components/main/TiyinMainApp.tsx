import { lazy, Suspense, useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { PieChart, RefreshCw, Wallet } from 'lucide-react';
import { t, useLocale } from '../../i18n/index.ts';
import type { DevicePlatform } from '../DockedCardScene3D';
import {
  addContactApi,
  type ArgonAnalyticsResponse,
  type ArgonRecurringBill,
  type ArgonWalletState,
  executeTransferApi,
  fetchAnalyticsApi,
  fetchWalletState,
  getNativeLockEpoch,
  isAppLockedError,
  isNativeAppLocked,
  mapArgonCardToWalletCard,
  mapArgonContactToRecipient,
  mapArgonTxToWalletTx,
  selectActiveCard,
  setRailModeApi,
  tiyinToUzs,
  topUpCardApi,
  uzsToTiyin,
} from '../../api/argonClient';
import {
  MAIN_BANK_THEMES,
  type MainAppScreen,
  type TransferRecipient,
  type WalletCardAccount,
  type WalletTransaction,
} from '../../types/mainApp';
import { MainWalletHome } from './MainWalletHome';
import { MainTransactionsScreen } from './MainTransactionsScreen';
import { MainTransferScreen } from './MainTransferScreen';
import { type ChatQuickTrigger, MainTiyinChatScreen } from './MainTiyinChatScreen';
import { RealTiyinCoinImg } from './BankCardArtwork';
import { VoiceCoinOverlay, type VoiceCoinOverlayHandle } from './VoiceCoinOverlay';

const MainAnalyticsScreen = lazy(() =>
  import('./MainAnalyticsScreen').then((m) => ({ default: m.MainAnalyticsScreen })),
);

export interface TiyinMainAppProps {
  active: boolean;
  platform: DevicePlatform;
  isNativeAndroid?: boolean;
  onStatusBarToneChange: (tone: 'dark' | 'light') => void;
  onOpenAddCard: () => void;
  onReplayOnboarding: () => void;
}

type NavTabKey = 'wallet' | 'chat' | 'analytics';

export function TiyinMainApp({
  active,
  platform,
  isNativeAndroid = false,
  onStatusBarToneChange,
  onOpenAddCard,
  onReplayOnboarding,
}: TiyinMainAppProps) {
  useLocale();
  const [screen, setScreen] = useState<MainAppScreen>('wallet');
  const [screenVisitKeys, setScreenVisitKeys] = useState<Record<MainAppScreen, number>>({
    wallet: 1,
    transactions: 0,
    transfer: 0,
    analytics: 0,
    chat: 0,
  });
  const [walletSubViewOpen, setWalletSubViewOpen] = useState(false);

  const [walletLoading, setWalletLoading] = useState(true);
  const [walletError, setWalletError] = useState<string | null>(null);
  const [nativeLocked, setNativeLocked] = useState<boolean>(() => isNativeAppLocked());
  const [unlockNonce, setUnlockNonce] = useState(0);
  const nativeLockedRef = useRef<boolean>(isNativeAppLocked());
  const authEpochRef = useRef<number>(0);
  const lastNativeEpochRef = useRef<number | null>(getNativeLockEpoch() ?? null);
  const inFlightEpochRef = useRef<number | null>(null);
  const stale423RetriedEpochRef = useRef<number | null>(null);
  const loadSeqRef = useRef(0);
  const wasActiveRef = useRef(false);
  const [cards, setCards] = useState<WalletCardAccount[]>([]);
  const [activeCardIndex, setActiveCardIndex] = useState(0);
  const [totalBalanceUzs, setTotalBalanceUzs] = useState(0);
  const [privacyContextShared, setPrivacyContextShared] = useState(false);
  const [railMode, setRailMode] = useState<'DEMO' | 'SMART_HANDOFF'>('DEMO');
  const [contacts, setContacts] = useState<TransferRecipient[]>([]);
  const [transactions, setTransactions] = useState<WalletTransaction[]>([]);
  const [recurringBills, setRecurringBills] = useState<ArgonRecurringBill[]>([]);
  const [analytics, setAnalytics] = useState<ArgonAnalyticsResponse | null>(null);

  const [openHistoryWithSearch, setOpenHistoryWithSearch] = useState(false);
  const [historyCardFilter, setHistoryCardFilter] = useState<'all' | string>('all');
  const [analyticsCardFilter, setAnalyticsCardFilter] = useState<'all' | string>('all');
  const [chatTrigger, setChatTrigger] = useState<ChatQuickTrigger>(null);
  const [voiceCommandDraft, setVoiceCommandDraft] = useState<string | null>(null);
  const [transferPrefill, setTransferPrefill] = useState<{
    amountDigits: string;
    note: string;
    nonce: number;
  } | null>(null);

  const [coinFlipKey, setCoinFlipKey] = useState(0);
  const [voiceOverlayOpen, setVoiceOverlayOpen] = useState(false);
  const voiceOverlayRef = useRef<VoiceCoinOverlayHandle>(null);
  const [closeSubViewNonce, setCloseSubViewNonce] = useState(0);
  const voiceHoldTimerRef = useRef<number | null>(null);
  const voiceTriggeredRef = useRef(false);
  const coinTapTimerRef = useRef<number | null>(null);
  const activeCardIdRef = useRef<string | null>(null);

  const navTrackRef = useRef<HTMLDivElement | null>(null);
  const navBtnRefs = useRef<Record<NavTabKey, HTMLButtonElement | null>>({
    wallet: null,
    chat: null,
    analytics: null,
  });
  const [capsuleRect, setCapsuleRect] = useState<{ left: number; width: number }>({
    left: 6,
    width: 108,
  });

  const applyArgonState = useCallback((state: ArgonWalletState) => {
    const mappedCards = state.cards.map(mapArgonCardToWalletCard);
    const mappedContacts = state.contacts.map(mapArgonContactToRecipient);
    const mappedTxs = state.transactions.map((tx) => mapArgonTxToWalletTx(tx, mappedCards));

    setCards(mappedCards);
    setContacts(mappedContacts);
    setTransactions(mappedTxs);
    setRecurringBills(state.recurring_bills);
    setTotalBalanceUzs(tiyinToUzs(state.total_balance_tiyin));
    setPrivacyContextShared(state.privacy_context_shared);
    setRailMode(state.rail_mode ?? (state.demo_mode ? 'DEMO' : 'SMART_HANDOFF'));

    setActiveCardIndex((prevIdx) => {
      if (mappedCards.length === 0) return 0;
      const prevId = activeCardIdRef.current;
      if (prevId) {
        const matchIdx = mappedCards.findIndex((c) => c.id === prevId);
        if (matchIdx >= 0) return matchIdx;
      }
      const defIdx = mappedCards.findIndex((c) => c.isDefault);
      if (defIdx >= 0) {
        activeCardIdRef.current = mappedCards[defIdx].id;
        return defIdx;
      }
      const clamped = Math.max(0, Math.min(prevIdx, mappedCards.length - 1));
      activeCardIdRef.current = mappedCards[clamped]?.id ?? null;
      return clamped;
    });
  }, []);

  const refreshAnalytics = useCallback(async () => {
    if (isNativeAppLocked()) return;
    const epoch = authEpochRef.current;
    try {
      const next = await fetchAnalyticsApi();
      if (epoch !== authEpochRef.current || isNativeAppLocked()) return;
      setAnalytics(next);
    } catch {
    }
  }, []);

  const loadWalletData = useCallback(async () => {
    if (isNativeAppLocked()) {
      nativeLockedRef.current = true;
      inFlightEpochRef.current = null;
      setNativeLocked(true);
      setWalletError(null);
      setWalletLoading(true);
      return;
    }
    const epoch = authEpochRef.current;
    if (inFlightEpochRef.current === epoch) {
      return;
    }
    inFlightEpochRef.current = epoch;
    const seq = ++loadSeqRef.current;
    setWalletLoading(true);
    setWalletError(null);
    try {
      const [state, analyticsRes] = await Promise.all([
        fetchWalletState(),
        fetchAnalyticsApi().catch(() => null),
      ]);
      if (seq !== loadSeqRef.current || epoch !== authEpochRef.current || isNativeAppLocked()) {
        return;
      }
      nativeLockedRef.current = false;
      setNativeLocked(false);
      setWalletError(null);
      applyArgonState(state);
      if (analyticsRes) {
        setAnalytics(analyticsRes);
      }
    } catch (err) {
      if (seq !== loadSeqRef.current || epoch !== authEpochRef.current) {
        return;
      }
      if (isAppLockedError(err)) {
        inFlightEpochRef.current = null;
        if (isNativeAppLocked()) {
          nativeLockedRef.current = true;
          setNativeLocked(true);
          setWalletError(null);
          setWalletLoading(true);
          return;
        }
        // Authoritative native bridge reports unlocked: retry once for this epoch only.
        if (stale423RetriedEpochRef.current !== epoch) {
          stale423RetriedEpochRef.current = epoch;
          void loadWalletData();
        }
        return;
      }
      setWalletError(err instanceof Error ? err.message : t('main.error.connect'));
    } finally {
      if (seq === loadSeqRef.current && epoch === authEpochRef.current && !nativeLockedRef.current) {
        inFlightEpochRef.current = null;
        setWalletLoading(false);
      }
    }
  }, [applyArgonState]);

  const navigateTo = useCallback((next: MainAppScreen) => {
    setScreen(next);
    setScreenVisitKeys((prev) => ({ ...prev, [next]: prev[next] + 1 }));
  }, []);

  useEffect(() => {
    if (typeof window === 'undefined') return;
    const initialLocked = isNativeAppLocked();
    nativeLockedRef.current = initialLocked;
    setNativeLocked(initialLocked);
    const initialEpoch = getNativeLockEpoch();
    if (typeof initialEpoch === 'number') {
      lastNativeEpochRef.current = initialEpoch;
    }

    window.__tiyinLockStateChanged = (locked: boolean, nativeEpoch?: number) => {
      const isLocked = Boolean(locked);
      if (typeof nativeEpoch === 'number' && Number.isFinite(nativeEpoch)) {
        if (lastNativeEpochRef.current !== null && nativeEpoch < lastNativeEpochRef.current) {
          return;
        }
        if (
          lastNativeEpochRef.current === nativeEpoch &&
          nativeLockedRef.current === isLocked
        ) {
          return;
        }
        lastNativeEpochRef.current = nativeEpoch;
      }

      nativeLockedRef.current = isLocked;
      authEpochRef.current += 1;
      loadSeqRef.current += 1;
      inFlightEpochRef.current = null;
      stale423RetriedEpochRef.current = null;
      setNativeLocked(isLocked);
      setWalletError(null);
      if (isLocked) {
        setWalletLoading(true);
      } else {
        setUnlockNonce((n) => n + 1);
      }
    };
    return () => {
      window.__tiyinLockStateChanged = undefined;
    };
  }, []);

  useEffect(() => {
    if (active && !wasActiveRef.current) {
      navigateTo('wallet');
      setWalletSubViewOpen(false);
      setVoiceOverlayOpen(false);
    }
    wasActiveRef.current = active;
    if (active && !nativeLocked) {
      void loadWalletData();
    }
  }, [active, nativeLocked, unlockNonce, loadWalletData, navigateTo]);

  useEffect(() => {
    if (!active || typeof window === 'undefined') return;
    window.__tiyinVaultUpdated = () => {
      if (isNativeAppLocked()) return;
      const epoch = authEpochRef.current;
      void fetchWalletState()
        .then((next) => {
          if (epoch !== authEpochRef.current || isNativeAppLocked()) return;
          nativeLockedRef.current = false;
          setNativeLocked(false);
          setWalletError(null);
          setWalletLoading(false);
          applyArgonState(next);
          void refreshAnalytics();
        })
        .catch((err) => {
          if (epoch !== authEpochRef.current) return;
          if (isAppLockedError(err) && isNativeAppLocked()) {
            nativeLockedRef.current = true;
            inFlightEpochRef.current = null;
            setNativeLocked(true);
            setWalletError(null);
            setWalletLoading(true);
          }
        });
    };
    window.__tiyinSharedText = (payloadJson: string) => {
      try {
        const parsed = JSON.parse(payloadJson) as { text?: string };
        const txt = (parsed.text ?? '').trim();
        if (txt) {
          setVoiceCommandDraft(txt);
          navigateTo('chat');
        }
      } catch {
      }
    };
    return () => {
      window.__tiyinVaultUpdated = undefined;
      window.__tiyinSharedText = undefined;
    };
  }, [active, applyArgonState, navigateTo, refreshAnalytics]);

  useEffect(() => {
    return () => {
      if (voiceHoldTimerRef.current !== null) window.clearTimeout(voiceHoldTimerRef.current);
      if (coinTapTimerRef.current !== null) window.clearTimeout(coinTapTimerRef.current);
    };
  }, []);

  useEffect(() => {
    if (!active || typeof window === 'undefined') return;
    window.__tiyinHandleBack = () => {
      if (voiceOverlayOpen) {
        setVoiceOverlayOpen(false);
        return 'handled';
      }
      if (walletSubViewOpen) {
        setCloseSubViewNonce((n) => n + 1);
        return 'handled';
      }
      if (screen !== 'wallet') {
        navigateTo('wallet');
        return 'handled';
      }
      return 'exit';
    };
    return () => {
      window.__tiyinHandleBack = undefined;
    };
  }, [active, navigateTo, screen, voiceOverlayOpen, walletSubViewOpen]);

  useEffect(() => {
    if (!active) {
      onStatusBarToneChange('dark');
      return;
    }
    if (voiceOverlayOpen) {
      onStatusBarToneChange('light');
      return;
    }
    if (screen === 'wallet' && !walletSubViewOpen && cards.length > 0) {
      const current = cards[activeCardIndex] ?? cards[0];
      onStatusBarToneChange(MAIN_BANK_THEMES[current.bankId].headerTone);
    } else {
      onStatusBarToneChange('dark');
    }
  }, [active, activeCardIndex, cards, onStatusBarToneChange, screen, voiceOverlayOpen, walletSubViewOpen]);

  const showFloatingTabBar = screen !== 'chat' && !walletSubViewOpen && cards.length > 0;
  const highlightedNavTab: NavTabKey =
    screen === 'analytics' ? 'analytics' : screen === 'chat' ? 'chat' : 'wallet';

  const measureCapsule = useCallback(() => {
    const btn = navBtnRefs.current[highlightedNavTab];
    if (!btn) return;
    setCapsuleRect({
      left: btn.offsetLeft,
      width: btn.offsetWidth,
    });
  }, [highlightedNavTab]);

  useLayoutEffect(() => {
    if (!active || !showFloatingTabBar) return;
    measureCapsule();
    const raf = window.requestAnimationFrame(measureCapsule);
    return () => window.cancelAnimationFrame(raf);
  }, [active, showFloatingTabBar, measureCapsule]);

  const handleSelectCardIndex = useCallback(
    (idx: number) => {
      setActiveCardIndex(idx);
      const card = cards[idx];
      if (card) {
        activeCardIdRef.current = card.id;
        void selectActiveCard(card.id)
          .then((res) => applyArgonState(res.state))
          .catch(() => {});
      }
    },
    [applyArgonState, cards],
  );

  const handleWalletStateSync = useCallback(
    (nextState: ArgonWalletState) => {
      applyArgonState(nextState);
      void refreshAnalytics();
    },
    [applyArgonState, refreshAnalytics],
  );

  const handleExecuteTransfer = useCallback(
    async (payload: {
      cardId: string;
      recipient: TransferRecipient;
      amountUzs: number;
      note: string;
      clientRequestId: string;
    }) => {
      const res = await executeTransferApi({
        source_card_id: payload.cardId,
        contact_id: payload.recipient.id,
        amount_tiyin: uzsToTiyin(payload.amountUzs),
        note: payload.note.trim() || undefined,
        client_request_id: payload.clientRequestId,
      });
      applyArgonState(res.state);
      void refreshAnalytics();
      return {
        kind: res.kind,
        transfer_state: res.transfer_state,
        demo_mode: res.demo_mode,
        execution_mode: res.execution_mode,
        handoff_status: res.handoff_status,
        handoff_bank: res.handoff_bank,
        handoff_message: res.handoff_message,
        bank_launched: res.bank_launched,
        settlement_verified: res.settlement_verified,
        installed_banks: res.installed_banks,
        already_executed: res.already_executed,
        already_submitted: res.already_submitted,
        summary_ru: res.summary_ru,
      };
    },
    [applyArgonState, refreshAnalytics],
  );

  const handleTopUpCard = useCallback(
    async (cardId: string, amountUzs: number) => {
      const res = await topUpCardApi({
        card_id: cardId,
        amount_tiyin: uzsToTiyin(amountUzs),
      });
      applyArgonState(res.state);
      void refreshAnalytics();
    },
    [applyArgonState, refreshAnalytics],
  );

  const handleAddContact = useCallback(
    async (payload: { display_name: string; raw_card_pan: string }) => {
      const res = await addContactApi({
        display_name: payload.display_name,
        raw_card_pan: payload.raw_card_pan,
      });
      applyArgonState(res.state);
      return mapArgonContactToRecipient(res.contact);
    },
    [applyArgonState],
  );

  const handleChangeRailMode = useCallback(
    async (mode: 'DEMO' | 'SMART_HANDOFF') => {
      const res = await setRailModeApi(mode);
      applyArgonState(res.state);
    },
    [applyArgonState],
  );

  const handleOpenTransactions = useCallback(
    (focusSearch = false, cardFilter: 'all' | string = 'all') => {
      setOpenHistoryWithSearch(focusSearch);
      setHistoryCardFilter(cardFilter);
      navigateTo('transactions');
    },
    [navigateTo],
  );

  const handleOpenAnalytics = useCallback(
    (cardFilter: 'all' | string = 'all') => {
      setAnalyticsCardFilter(cardFilter);
      navigateTo('analytics');
    },
    [navigateTo],
  );

  const handleOpenTransfer = useCallback(
    (prefill?: { amountDigits: string; note: string }) => {
      if (prefill) {
        setTransferPrefill({ ...prefill, nonce: Date.now() });
      }
      navigateTo('transfer');
    },
    [navigateTo],
  );

  const handleOpenChatWithPrompt = useCallback(
    (promptKey: ChatQuickTrigger) => {
      setChatTrigger(promptKey);
      navigateTo('chat');
    },
    [navigateTo],
  );

  const handleConsumeChatTrigger = useCallback(() => {
    setChatTrigger(null);
  }, []);

  const handleConsumeVoiceCommand = useCallback(() => {
    setVoiceCommandDraft(null);
  }, []);

  const handleCoinPointerDown = (e: React.PointerEvent<HTMLButtonElement>) => {
    if (voiceHoldTimerRef.current !== null) {
      window.clearTimeout(voiceHoldTimerRef.current);
    }
    voiceTriggeredRef.current = false;
    try {
      e.currentTarget.setPointerCapture(e.pointerId);
    } catch {
    }

    voiceHoldTimerRef.current = window.setTimeout(() => {
      voiceHoldTimerRef.current = null;
      voiceTriggeredRef.current = true;
      setVoiceOverlayOpen(true);
    }, 320);
  };

  const completeVoiceDropToChat = useCallback(
    (spokenText?: string) => {
      setVoiceOverlayOpen(false);
      const trimmed = spokenText?.trim();
      if (trimmed) {
        setVoiceCommandDraft(trimmed);
      }
      navigateTo('chat');
    },
    [navigateTo],
  );

  const handleCoinPointerUp = (e: React.PointerEvent<HTMLButtonElement>) => {
    try {
      e.currentTarget.releasePointerCapture(e.pointerId);
    } catch {
    }
    if (voiceHoldTimerRef.current !== null) {
      window.clearTimeout(voiceHoldTimerRef.current);
      voiceHoldTimerRef.current = null;
    }

    if (voiceTriggeredRef.current) {
      voiceTriggeredRef.current = false;
      void (async () => {
        const spoken = await voiceOverlayRef.current?.finishAndGetTranscript();
        completeVoiceDropToChat(spoken);
      })();
      return;
    }

    setCoinFlipKey((k) => k + 1);
    if (coinTapTimerRef.current !== null) {
      window.clearTimeout(coinTapTimerRef.current);
    }
    coinTapTimerRef.current = window.setTimeout(() => {
      coinTapTimerRef.current = null;
      navigateTo('chat');
    }, 170);
  };

  const handleCoinPointerCancel = () => {
    if (voiceHoldTimerRef.current !== null) {
      window.clearTimeout(voiceHoldTimerRef.current);
      voiceHoldTimerRef.current = null;
    }
    if (voiceTriggeredRef.current) {
      voiceTriggeredRef.current = false;
      setVoiceOverlayOpen(false);
    }
  };

  const handleCoinKeyDown = (e: React.KeyboardEvent<HTMLButtonElement>) => {
    if (e.key === 'Enter' || e.key === ' ') {
      e.preventDefault();
      setCoinFlipKey((k) => k + 1);
      navigateTo('chat');
    }
  };

  return (
    <div
      aria-hidden={!active}
      data-testid="tiyin-main-app"
      data-active-screen={screen}
      className={`absolute inset-0 z-[45] overflow-hidden bg-[#FAFAFC] transition-opacity duration-[320ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
        active ? 'opacity-100 pointer-events-auto' : 'opacity-0 pointer-events-none'
      }`}
    >
      {active && (nativeLocked || (walletLoading && cards.length === 0)) ? (
        <div className="flex h-full w-full flex-col items-center justify-center gap-3 px-6 text-center">
          <span className="sr-only" role="status">{t('main.loading.core')}</span>
        </div>
      ) : active && walletError && cards.length === 0 ? (
        <div className="flex h-full w-full flex-col items-center justify-center gap-4 px-6 text-center">
          <RealTiyinCoinImg size={52} />
          <div>
            <p className="text-[16px] font-semibold text-[#111114]">{t('main.error.title')}</p>
            <p className="mt-1 text-[13px] text-[#71717A]">{walletError}</p>
          </div>
          <button
            type="button"
            onClick={() => void loadWalletData()}
            className="inline-flex h-[42px] items-center gap-2 rounded-full bg-[#111114] px-5 text-[13.5px] font-medium text-white cursor-pointer"
          >
            <RefreshCw className="h-4 w-4" />
            <span>{t('common.retry')}</span>
          </button>
        </div>
      ) : active && cards.length === 0 ? (
        <div className="flex h-full w-full flex-col items-center justify-center gap-4 px-6 text-center">
          <RealTiyinCoinImg size={56} />
          <div>
            <p className="text-[17px] font-semibold text-[#111114]">{t('main.empty.title')}</p>
            <p className="mt-1 text-[13px] text-[#71717A]">
              {t('main.empty.subtitle')}
            </p>
          </div>
          <button
            type="button"
            onClick={onOpenAddCard}
            className="h-[44px] rounded-full bg-[#111114] px-6 text-[14px] font-medium text-white cursor-pointer"
          >
            {t('main.empty.addCard')}
          </button>
        </div>
      ) : active ? (
        <>
          <div
            style={{
              filter: voiceOverlayOpen ? 'blur(8px)' : 'blur(0px)',
              transform: voiceOverlayOpen ? 'scale(0.985)' : 'scale(1)',
              transition:
                'filter 280ms cubic-bezier(0.22,1,0.36,1), transform 280ms cubic-bezier(0.22,1,0.36,1)',
              willChange: 'transform, filter',
            }}
            className="relative h-full w-full"
          >
            <div
              aria-hidden={screen !== 'wallet'}
              className={`absolute inset-0 transition-all duration-[300ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
                screen === 'wallet'
                  ? 'translate-x-0 scale-100 opacity-100 pointer-events-auto z-[10]'
                  : '-translate-x-[6%] scale-[0.97] opacity-0 pointer-events-none z-[5]'
              }`}
            >
              <MainWalletHome
                platform={platform}
                isNativeAndroid={isNativeAndroid}
                cards={cards}
                activeCardIndex={activeCardIndex}
                totalBalanceUzs={totalBalanceUzs}
                privacyContextShared={privacyContextShared}
                railMode={railMode}
                transactions={transactions}
                recurringBills={recurringBills}
                isActiveScreen={screen === 'wallet'}
                onSelectCardIndex={handleSelectCardIndex}
                onOpenTransactions={handleOpenTransactions}
                onOpenAnalytics={handleOpenAnalytics}
                onOpenTransfer={handleOpenTransfer}
                onOpenChatWithPrompt={handleOpenChatWithPrompt}
                onOpenChatWithCommand={(cmd) => {
                  setVoiceCommandDraft(cmd);
                  navigateTo('chat');
                }}
                onWalletStateSync={handleWalletStateSync}
                onTopUpCard={handleTopUpCard}
                onChangeRailMode={handleChangeRailMode}
                onOpenAddCard={onOpenAddCard}
                onReplayOnboarding={onReplayOnboarding}
                onInlineSubViewChange={setWalletSubViewOpen}
                closeSubViewNonce={closeSubViewNonce}
              />
            </div>

            <div
              aria-hidden={screen !== 'transactions'}
              className={`absolute inset-0 transition-all duration-[300ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
                screen === 'transactions'
                  ? 'translate-x-0 scale-100 opacity-100 pointer-events-auto z-[15]'
                  : 'translate-x-[14%] scale-[0.985] opacity-0 pointer-events-none z-[6]'
              }`}
            >
              <MainTransactionsScreen
                platform={platform}
                isNativeAndroid={isNativeAndroid}
                cards={cards}
                activeCardIndex={activeCardIndex}
                transactions={transactions}
                initialSearchOpen={openHistoryWithSearch}
                initialCardFilter={historyCardFilter}
                visitKey={screenVisitKeys.transactions}
                onBack={() => navigateTo('wallet')}
              />
            </div>

            <div
              aria-hidden={screen !== 'transfer'}
              className={`absolute inset-0 transition-all duration-[300ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
                screen === 'transfer'
                  ? 'translate-x-0 scale-100 opacity-100 pointer-events-auto z-[15]'
                  : 'translate-x-[14%] scale-[0.985] opacity-0 pointer-events-none z-[6]'
              }`}
            >
              <MainTransferScreen
                platform={platform}
                isNativeAndroid={isNativeAndroid}
                railMode={railMode}
                cards={cards}
                activeCardIndex={activeCardIndex}
                contacts={contacts}
                onSelectCardIndex={handleSelectCardIndex}
                onExecuteTransfer={handleExecuteTransfer}
                onAddContact={handleAddContact}
                prefill={transferPrefill}
                visitKey={screenVisitKeys.transfer}
                onBack={() => navigateTo('wallet')}
              />
            </div>

            <div
              aria-hidden={screen !== 'analytics'}
              className={`absolute inset-0 transition-all duration-[300ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
                screen === 'analytics'
                  ? 'translate-x-0 scale-100 opacity-100 pointer-events-auto z-[15]'
                  : 'translate-x-[14%] scale-[0.985] opacity-0 pointer-events-none z-[6]'
              }`}
            >
              {screen === 'analytics' && (
                <Suspense
                  fallback={
                    <div className="flex h-full w-full items-center justify-center bg-[#FAFAFC]">
                      <RealTiyinCoinImg size={36} spinning />
                    </div>
                  }
                >
                  <MainAnalyticsScreen
                    platform={platform}
                    isNativeAndroid={isNativeAndroid}
                    cards={cards}
                    activeCardIndex={activeCardIndex}
                    transactions={transactions}
                    analytics={analytics}
                    initialCardFilter={analyticsCardFilter}
                    visitKey={screenVisitKeys.analytics}
                    onBack={() => navigateTo('wallet')}
                    onOpenTransactions={() => handleOpenTransactions(false, analyticsCardFilter)}
                    onAskTiyinSpending={() => handleOpenChatWithPrompt('spending')}
                  />
                </Suspense>
              )}
            </div>

            <div
              aria-hidden={screen !== 'chat'}
              className={`absolute inset-0 transition-all duration-[310ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
                screen === 'chat'
                  ? 'translate-y-0 scale-100 opacity-100 pointer-events-auto z-[20]'
                  : 'translate-y-[8%] scale-[0.975] opacity-0 pointer-events-none z-[6]'
              }`}
            >
              <MainTiyinChatScreen
                platform={platform}
                isNativeAndroid={isNativeAndroid}
                railMode={railMode}
                cards={cards}
                activeCardIndex={activeCardIndex}
                initialTrigger={chatTrigger}
                initialVoiceCommand={voiceCommandDraft}
                onConsumeTrigger={handleConsumeChatTrigger}
                onConsumeVoiceCommand={handleConsumeVoiceCommand}
                onWalletStateSync={handleWalletStateSync}
                onBack={() => navigateTo('wallet')}
              />
            </div>
          </div>

          <div
            aria-hidden={!showFloatingTabBar}
            className={`pointer-events-none absolute inset-x-0 bottom-0 z-[46] transition-all duration-[260ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
              showFloatingTabBar ? 'translate-y-0 opacity-100' : 'translate-y-6 opacity-0'
            }`}
          >
            <div
              aria-hidden="true"
              className="pointer-events-none h-24 bg-gradient-to-t from-[#FAFAFC] via-[#FAFAFC]/95 to-transparent"
            />
            <nav
              aria-label={t('main.nav.aria')}
              data-testid="main-bottom-nav"
              className="pointer-events-none absolute inset-x-0 bottom-5 z-[47] flex justify-center px-5"
            >
              <div
                ref={navTrackRef}
                className={`relative flex h-[54px] items-center gap-1 rounded-full border border-[#EAEAEF] bg-white px-1.5 shadow-[0_10px_30px_rgba(0,0,0,0.08)] ${
                  showFloatingTabBar ? 'pointer-events-auto' : 'pointer-events-none'
                }`}
              >
                <div
                  aria-hidden="true"
                  data-testid="nav-gliding-capsule"
                  style={{
                    transform: `translate3d(${capsuleRect.left}px, 0, 0)`,
                    width: `${capsuleRect.width}px`,
                    transition:
                      'transform 340ms cubic-bezier(0.22, 1.12, 0.36, 1), width 340ms cubic-bezier(0.22, 1.12, 0.36, 1)',
                    willChange: 'transform, width',
                  }}
                  className="pointer-events-none absolute left-0 top-[5px] h-[42px] rounded-full bg-[#111114] shadow-[0_4px_12px_rgba(17,17,20,0.18)]"
                />

                <button
                  ref={(el) => {
                    navBtnRefs.current.wallet = el;
                  }}
                  type="button"
                  data-testid="nav-tab-wallet"
                  aria-current={highlightedNavTab === 'wallet' ? 'page' : undefined}
                  onClick={() => navigateTo('wallet')}
                  className={`relative z-10 flex h-[42px] items-center gap-2 rounded-full px-4 text-[12.5px] font-semibold tracking-[-0.01em] transition-colors duration-200 cursor-pointer ${
                    highlightedNavTab === 'wallet'
                      ? 'text-white'
                      : 'text-[#6B6B76] hover:text-[#111114]'
                  }`}
                >
                  <Wallet className="h-[15px] w-[15px]" strokeWidth={2} />
                  <span>{t('main.nav.wallet')}</span>
                </button>

                <button
                  ref={(el) => {
                    navBtnRefs.current.chat = el;
                  }}
                  type="button"
                  data-testid="nav-tab-tiyin"
                  title={t('main.nav.tiyinTitle')}
                  onPointerDown={handleCoinPointerDown}
                  onPointerUp={handleCoinPointerUp}
                  onPointerCancel={handleCoinPointerCancel}
                  onKeyDown={handleCoinKeyDown}
                  className="relative z-10 flex h-[42px] items-center gap-2 rounded-full px-3.5 text-[12.5px] font-medium tracking-[-0.01em] text-[#52525B] transition-transform hover:text-[#111114] active:scale-[0.95] select-none touch-none cursor-pointer"
                >
                  <span
                    key={coinFlipKey}
                    className={`inline-flex items-center justify-center ${
                      coinFlipKey > 0 ? 'coin-y-flip-once' : ''
                    }`}
                  >
                    <RealTiyinCoinImg size={22} />
                  </span>
                  <span>Tiyin</span>
                </button>

                <button
                  ref={(el) => {
                    navBtnRefs.current.analytics = el;
                  }}
                  type="button"
                  data-testid="nav-tab-analytics"
                  aria-current={highlightedNavTab === 'analytics' ? 'page' : undefined}
                  onClick={() => navigateTo('analytics')}
                  className={`relative z-10 flex h-[42px] items-center gap-1.5 rounded-full px-3.5 text-[12.5px] font-medium tracking-[-0.01em] transition-colors duration-200 cursor-pointer ${
                    highlightedNavTab === 'analytics'
                      ? 'text-white font-semibold'
                      : 'text-[#52525B] hover:text-[#111114]'
                  }`}
                >
                  <PieChart className="h-[14.5px] w-[14.5px]" strokeWidth={2} />
                  <span>{t('analytics.title')}</span>
                </button>
              </div>
            </nav>
          </div>

          <VoiceCoinOverlay
            ref={voiceOverlayRef}
            open={voiceOverlayOpen}
            onReleaseComplete={completeVoiceDropToChat}
            onCancel={() => setVoiceOverlayOpen(false)}
          />
        </>
      ) : null}

      {!isNativeAndroid && platform === 'ios' && (
        <div
          aria-hidden="true"
          className="hidden sm:block pointer-events-none absolute bottom-[6px] left-1/2 z-[52] h-[4.5px] w-[124px] -translate-x-1/2 rounded-full bg-[#111114]/18"
        />
      )}
    </div>
  );
}
