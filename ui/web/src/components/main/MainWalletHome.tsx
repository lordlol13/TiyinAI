import { useEffect, useRef, useState } from 'react';
import {
  ArrowDownLeft,
  ArrowUpRight,
  Bell,
  Camera,
  Check,
  ChevronLeft,
  ChevronRight,
  Cpu,
  CreditCard,
  Download,
  FlaskConical,
  HardDrive,
  KeyRound,
  Mic,
  Plus,
  QrCode,
  RefreshCw,
  RotateCcw,
  ScanText,
  Search,
  ShieldCheck,
  SlidersHorizontal,
  Trash2,
  Volume2,
  VolumeX,
  Wifi,
  X,
} from 'lucide-react';
import type { DevicePlatform } from '../DockedCardScene3D';
import {
  type ArgonAiStatus,
  type ArgonModelSelfTestItem,
  type ArgonNativeScanResult,
  type ArgonRecurringBill,
  type ArgonSpeakerStatus,
  type ArgonSystemPermissions,
  type ArgonWalletState,
  cancelAiModelDownloadApi,
  deleteModelApi,
  deleteSpeakerProfileApi,
  deleteUserCardApi,
  enrollSpeakerSampleApi,
  fetchAiStatusApi,
  fetchSpeakerStatusApi,
  fetchSystemPermissionsApi,
  finishSpeakerEnrollApi,
  loadAiModelApi,
  openAutostartSettingsApi,
  openBatterySettingsApi,
  openNotificationAccessApi,
  recordScannedReceiptApi,
  refreshUserCardApi,
  renameUserCardApi,
  requestPinSetupApi,
  saveCloudAiConfigApi,
  selectActiveCard,
  setCaptureAllAppsApi,
  startAiModelDownloadApi,
  startModelBundleDownloadApi,
  startNativeOcrScanApi,
  startNativeQrScanApi,
  testModelsApi,
  testNotificationIngestApi,
  tiyinToUzs,
  unloadAiModelApi,
  verifySpeakerVoiceApi,
} from '../../api/argonClient';
import { t, useLocale } from '../../i18n/index.ts';
import {
  formatUzs,
  MAIN_BANK_THEMES,
  type WalletCardAccount,
  type WalletTransaction,
} from '../../types/mainApp';
import { leatherFoley } from '../../utils/leatherFoleyAudio';
import { RealBankCard, RealBankCardThumb } from './BankCardArtwork';
import { OdometerBalance } from './OdometerBalance';
import { SpendingWaveSection } from './SpendingWaveSection';

export interface MainWalletHomeProps {
  platform: DevicePlatform;
  isNativeAndroid?: boolean;
  cards: WalletCardAccount[];
  activeCardIndex: number;
  totalBalanceUzs: number;
  privacyContextShared: boolean;
  railMode?: 'DEMO' | 'SMART_HANDOFF';
  transactions: WalletTransaction[];
  recurringBills: ArgonRecurringBill[];
  isActiveScreen?: boolean;
  onSelectCardIndex: (idx: number) => void;
  onOpenTransactions: (focusSearch?: boolean, cardFilter?: 'all' | string) => void;
  onOpenAnalytics?: (cardFilter?: 'all' | string) => void;
  onOpenTransfer: (prefill?: { amountDigits: string; note: string }) => void;
  onOpenChatWithPrompt: (promptKey: 'daycare' | 'goals' | 'spending') => void;
  onOpenChatWithCommand?: (command: string) => void;
  onWalletStateSync?: (state: ArgonWalletState) => void;
  onTopUpCard: (cardId: string, amountUzs: number) => Promise<void>;
  onChangeRailMode?: (mode: 'DEMO' | 'SMART_HANDOFF') => Promise<void>;
  onOpenAddCard: () => void;
  onReplayOnboarding: () => void;
  onInlineSubViewChange?: (subViewOpen: boolean) => void;
  closeSubViewNonce?: number;
}

type InlineSubView = null | 'qr' | 'topup' | 'settings';

export function MainWalletHome({
  platform,
  isNativeAndroid = false,
  cards,
  activeCardIndex,
  totalBalanceUzs,
  privacyContextShared,
  railMode = 'DEMO',
  transactions,
  recurringBills,
  isActiveScreen = true,
  onSelectCardIndex,
  onOpenTransactions,
  onOpenAnalytics,
  onOpenTransfer,
  onOpenChatWithPrompt,
  onOpenChatWithCommand,
  onWalletStateSync,
  onTopUpCard,
  onChangeRailMode,
  onOpenAddCard,
  onReplayOnboarding,
  onInlineSubViewChange,
  closeSubViewNonce = 0,
}: MainWalletHomeProps) {
  const isIos = platform === 'ios';
  const topInsetClass = isNativeAndroid
    ? 'pt-4'
    : isIos
      ? 'pt-4 sm:pt-[56px]'
      : 'pt-4 sm:pt-[44px]';
  const subViewTopInsetClass = isNativeAndroid
    ? 'pt-4'
    : isIos
      ? 'pt-4 sm:pt-[54px]'
      : 'pt-4 sm:pt-[42px]';
  const activeCard = cards[activeCardIndex] ?? cards[0];
  const theme = MAIN_BANK_THEMES[activeCard.bankId];

  const [subView, setSubView] = useState<InlineSubView>(null);
  const [topUpDoneAmount, setTopUpDoneAmount] = useState<number | null>(null);
  const [topUpCustomAmount, setTopUpCustomAmount] = useState('');
  const [topUpBusy, setTopUpBusy] = useState(false);
  const [topUpError, setTopUpError] = useState<string | null>(null);
  const [qrScannedDone, setQrScannedDone] = useState(false);
  const [qrScanBusy, setQrScanBusy] = useState(false);
  const [qrScanError, setQrScanError] = useState<string | null>(null);
  const [qrScanResult, setQrScanResult] = useState<ArgonNativeScanResult | null>(null);
  const [qrRecordNotice, setQrRecordNotice] = useState<string | null>(null);
  const [qrEditMerchant, setQrEditMerchant] = useState('');
  const [qrEditAmountUzs, setQrEditAmountUzs] = useState('');
  const [qrEditDate, setQrEditDate] = useState('');
  const [qrEditCurrency, setQrEditCurrency] = useState('UZS');

  // Card Details Sheet + Rename + Refresh + Undo Delete
  const [cardDetailsOpen, setCardDetailsOpen] = useState(false);
  const [cardDetailsFlipped, setCardDetailsFlipped] = useState(false);
  const [cardRenameInput, setCardRenameInput] = useState('');
  const [cardDetailsBusy, setCardDetailsBusy] = useState(false);
  const [cardDetailsNotice, setCardDetailsNotice] = useState<string | null>(null);
  const [cardDetailsError, setCardDetailsError] = useState<string | null>(null);
  const [pendingDeleteCardId, setPendingDeleteCardId] = useState<string | null>(null);
  const [undoDeleteCard, setUndoDeleteCard] = useState<{ id: string; last4: string } | null>(null);
  const undoDeleteTimerRef = useRef<number | null>(null);
  const pendingDeleteCardIdRef = useRef<string | null>(null);
  const topUpDoneTimerRef = useRef<number | null>(null);
  pendingDeleteCardIdRef.current = pendingDeleteCardId;

  useEffect(() => {
    return () => {
      if (undoDeleteTimerRef.current !== null) {
        window.clearTimeout(undoDeleteTimerRef.current);
      }
      if (topUpDoneTimerRef.current !== null) {
        window.clearTimeout(topUpDoneTimerRef.current);
      }
    };
  }, []);

  const openCardDetails = () => {
    setCardRenameInput(activeCard.customLabel ?? activeCard.label);
    setCardDetailsFlipped(false);
    setCardDetailsNotice(null);
    setCardDetailsError(null);
    setCardDetailsOpen(true);
  };

  const handleRenameCard = async () => {
    if (cardDetailsBusy) return;
    setCardDetailsBusy(true);
    setCardDetailsError(null);
    setCardDetailsNotice(null);
    try {
      const res = await renameUserCardApi(activeCard.id, cardRenameInput.trim());
      onWalletStateSync?.(res.state);
      setCardDetailsNotice(t('card.details.saveName') + ' ✓');
    } catch (err) {
      setCardDetailsError(err instanceof Error ? err.message : t('err.coreStatus', { status: 400 }));
    } finally {
      setCardDetailsBusy(false);
    }
  };

  const handleSetDefaultCard = async () => {
    if (cardDetailsBusy) return;
    setCardDetailsBusy(true);
    setCardDetailsError(null);
    try {
      const res = await selectActiveCard(activeCard.id);
      onWalletStateSync?.(res.state);
      setCardDetailsNotice(t('card.details.isDefault'));
    } catch (err) {
      setCardDetailsError(err instanceof Error ? err.message : t('err.coreStatus', { status: 400 }));
    } finally {
      setCardDetailsBusy(false);
    }
  };

  const handleRefreshCardInfo = async () => {
    if (cardDetailsBusy) return;
    setCardDetailsBusy(true);
    setCardDetailsError(null);
    try {
      const res = await refreshUserCardApi(activeCard.id);
      onWalletStateSync?.(res.state);
      setCardDetailsNotice(t('card.details.refreshLocalNote'));
    } catch (err) {
      setCardDetailsError(err instanceof Error ? err.message : t('err.coreStatus', { status: 400 }));
    } finally {
      setCardDetailsBusy(false);
    }
  };

  const handleDeleteCardWithUndo = () => {
    const targetId = activeCard.id;
    const targetLast4 = activeCard.last4;
    if (undoDeleteTimerRef.current !== null) {
      window.clearTimeout(undoDeleteTimerRef.current);
      undoDeleteTimerRef.current = null;
      const prevId = pendingDeleteCardIdRef.current;
      if (prevId && prevId !== targetId) {
        pendingDeleteCardIdRef.current = null;
        void deleteUserCardApi(prevId)
          .then((res) => onWalletStateSync?.(res.state))
          .catch(() => {});
      }
    }
    setCardDetailsOpen(false);
    setPendingDeleteCardId(targetId);
    pendingDeleteCardIdRef.current = targetId;
    setUndoDeleteCard({ id: targetId, last4: targetLast4 });
    undoDeleteTimerRef.current = window.setTimeout(() => {
      undoDeleteTimerRef.current = null;
      pendingDeleteCardIdRef.current = null;
      void deleteUserCardApi(targetId)
        .then((res) => {
          setPendingDeleteCardId(null);
          setUndoDeleteCard(null);
          onWalletStateSync?.(res.state);
        })
        .catch((err) => {
          setPendingDeleteCardId(null);
          setUndoDeleteCard(null);
          setCardDetailsError(err instanceof Error ? err.message : t('err.coreStatus', { status: 400 }));
        });
    }, 5000);
  };

  const handleUndoCardDelete = () => {
    if (undoDeleteTimerRef.current !== null) {
      window.clearTimeout(undoDeleteTimerRef.current);
      undoDeleteTimerRef.current = null;
    }
    pendingDeleteCardIdRef.current = null;
    setPendingDeleteCardId(null);
    setUndoDeleteCard(null);
  };

  const cardBalanceSourceLabel = (src?: WalletCardAccount['balanceSource']): string => {
    switch (src) {
      case 'NOTIFICATION_DERIVED':
        return t('card.source.notification');
      case 'QA_SIMULATED':
        return t('card.source.qaSimulated');
      case 'LOCAL_MANUAL':
        return t('card.source.localManual');
      default:
        return t('card.source.unavailable');
    }
  };

  useEffect(() => {
    if (closeSubViewNonce > 0) {
      setSubView(null);
    }
  }, [closeSubViewNonce]);
  const [audioMuted, setAudioMuted] = useState(() => leatherFoley.isMuted());

  const [railBusy, setRailBusy] = useState(false);
  const [aiStatus, setAiStatus] = useState<ArgonAiStatus | null>(null);
  const [selectedModelId, setSelectedModelId] = useState('qwen3.5-0.8b-q4_k_m');
  const [allowMeteredDownload, setAllowMeteredDownload] = useState(false);
  const [aiActionBusy, setAiActionBusy] = useState(false);
  const [aiActionError, setAiActionError] = useState<string | null>(null);
  const [cloudKeyInput, setCloudKeyInput] = useState('');
  const [cloudBaseUrlInput, setCloudBaseUrlInput] = useState('https://coarena.ai/api/v1');
  const [cloudModelInput, setCloudModelInput] = useState('gemini-3-8-flash');
  const [cloudConsentEnabled, setCloudConsentEnabled] = useState(false);
  const [cloudSavedNotice, setCloudSavedNotice] = useState<string | null>(null);
  const [modelTestResults, setModelTestResults] = useState<ArgonModelSelfTestItem[] | null>(null);
  const [modelTestBusy, setModelTestBusy] = useState(false);
  const [locale, setUiLocale] = useLocale();
  const [sysPerms, setSysPerms] = useState<ArgonSystemPermissions | null>(null);
  const [notifNotice, setNotifNotice] = useState<string | null>(null);
  const [notifBusy, setNotifBusy] = useState(false);
  const [speakerStatus, setSpeakerStatus] = useState<ArgonSpeakerStatus | null>(null);
  const [speakerNotice, setSpeakerNotice] = useState<string | null>(null);
  const [speakerSamplesCollected, setSpeakerSamplesCollected] = useState(0);
  const [speakerSamplesRequired, setSpeakerSamplesRequired] = useState(5);
  const [speakerBusy, setSpeakerBusy] = useState(false);

  useEffect(() => {
    if (subView !== 'settings') {
      setCloudKeyInput('');
      return;
    }
    let cancelled = false;
    fetchAiStatusApi()
      .then((next) => {
        if (cancelled) return;
        setAiStatus(next);
        if (next.download_state === 'error' && next.download_error) {
          setAiActionError(next.download_error);
        }
        setCloudBaseUrlInput(next.cloud_base_url || 'https://coarena.ai/api/v1');
        setCloudModelInput(next.cloud_model || 'gemini-3-8-flash');
        setCloudConsentEnabled(Boolean(next.cloud_consent_enabled));
        if (next.available_models.length > 0 && !next.available_models.some((m) => m.id === selectedModelId)) {
          setSelectedModelId(next.recommended_model_id ?? next.available_models[0].id);
        }
      })
      .catch(() => {});

    const refreshPerms = () => {
      fetchSystemPermissionsApi()
        .then((perms) => {
          if (!cancelled) setSysPerms(perms);
        })
        .catch(() => {});
    };
    refreshPerms();

    fetchSpeakerStatusApi()
      .then((sp) => {
        if (!cancelled) {
          setSpeakerStatus(sp);
          if (typeof sp.samples_required === 'number' && sp.samples_required > 0) {
            setSpeakerSamplesRequired(sp.samples_required);
          }
        }
      })
      .catch(() => {});

    const onWindowFocus = () => refreshPerms();
    const onVisibility = () => {
      if (document.visibilityState === 'visible') refreshPerms();
    };
    const prevVaultUpdated = typeof window !== 'undefined' ? window.__tiyinVaultUpdated : undefined;
    if (typeof window !== 'undefined') {
      window.addEventListener('focus', onWindowFocus);
      document.addEventListener('visibilitychange', onVisibility);
      window.__tiyinVaultUpdated = (eventJson: string) => {
        prevVaultUpdated?.(eventJson);
        refreshPerms();
      };
      window.__tiyinNativeAiEvent = (statusJson: string) => {
        if (cancelled) return;
        try {
          const parsed = JSON.parse(statusJson) as ArgonAiStatus;
          setAiStatus(parsed);
          if (parsed.download_state === 'error' && parsed.download_error) {
            setAiActionError(parsed.download_error);
          } else if (parsed.download_state === 'ready' || parsed.download_state === 'downloading') {
            setAiActionError(null);
          }
        } catch {
        }
      };
    }

    return () => {
      cancelled = true;
      if (typeof window !== 'undefined') {
        window.removeEventListener('focus', onWindowFocus);
        document.removeEventListener('visibilitychange', onVisibility);
        window.__tiyinVaultUpdated = prevVaultUpdated;
        window.__tiyinNativeAiEvent = undefined;
      }
    };
  }, [subView]);

  const [deltaFlashKey, setDeltaFlashKey] = useState(0);
  const [liveTxDelta, setLiveTxDelta] = useState<number | null>(null);
  const liveTxDeltaTimerRef = useRef<number | null>(null);
  const isWalletHeaderVisible = isActiveScreen && subView === null;

  const cardTiltElRefs = useRef<Record<string, HTMLDivElement | null>>({});
  const cardSheenElRefs = useRef<Record<string, HTMLDivElement | null>>({});
  const activeCardIdRef = useRef<string>(activeCard.id);
  activeCardIdRef.current = activeCard.id;
  const auroraParallaxElRef = useRef<HTMLDivElement | null>(null);
  const cardHaloElRef = useRef<HTMLDivElement | null>(null);
  const swipeRafRef = useRef<number | null>(null);
  const lastRafTimeRef = useRef<number>(0);

  const swipePhysicsRef = useRef<{
    active: boolean;
    hovering: boolean;
    pointerId: number | null;
    startX: number;
    startY: number;
    lastX: number;
    lastY: number;
    lastTime: number;
    vx: number;
    vy: number;
    grabRelY: number;
    targetTx: number;
    targetTy: number;
    targetRx: number;
    targetRy: number;
    targetRz: number;
    targetScale: number;
    targetProgress: number;
    tx: number;
    ty: number;
    rx: number;
    ry: number;
    rz: number;
    scale: number;
    progress: number;
  }>({
    active: false,
    hovering: false,
    pointerId: null,
    startX: 0,
    startY: 0,
    lastX: 0,
    lastY: 0,
    lastTime: 0,
    vx: 0,
    vy: 0,
    grabRelY: 0,
    targetTx: 0,
    targetTy: 0,
    targetRx: 0,
    targetRy: 0,
    targetRz: 0,
    targetScale: 1,
    targetProgress: 0,
    tx: 0,
    ty: 0,
    rx: 0,
    ry: 0,
    rz: 0,
    scale: 1,
    progress: 0,
  });

  useEffect(() => {
    onInlineSubViewChange?.(subView !== null);
  }, [onInlineSubViewChange, subView]);

  const handleBalanceCounterStart = (deltaUzs: number, isSameAccount: boolean) => {
    setDeltaFlashKey((k) => k + 1);
    if (liveTxDeltaTimerRef.current !== null) {
      window.clearTimeout(liveTxDeltaTimerRef.current);
      liveTxDeltaTimerRef.current = null;
    }
    if (isSameAccount && deltaUzs !== 0) {
      setLiveTxDelta(deltaUzs);
      liveTxDeltaTimerRef.current = window.setTimeout(() => {
        setLiveTxDelta(null);
        liveTxDeltaTimerRef.current = null;
      }, 1750);
    } else {
      setLiveTxDelta(null);
    }
  };

  useEffect(() => {
    return () => {
      if (liveTxDeltaTimerRef.current !== null) {
        window.clearTimeout(liveTxDeltaTimerRef.current);
      }
    };
  }, []);

  const REST_CARD_TRANSFORM =
    'perspective(900px) translate3d(0px, 0px, 0px) rotateX(0deg) rotateY(0deg) rotateZ(0deg) scale(1)';
  const CARD_GLIDE_EASE = 'cubic-bezier(0.22, 1, 0.36, 1)';

  const applySwipePoseToDom = () => {
    const p = swipePhysicsRef.current;
    const activeId = activeCardIdRef.current;
    const frontEl = cardTiltElRefs.current[activeId];
    if (frontEl) {
      frontEl.style.transition = 'none';
      frontEl.style.transform = `perspective(900px) translate3d(${p.tx.toFixed(2)}px, ${p.ty.toFixed(2)}px, ${(p.progress * 10).toFixed(2)}px) rotateX(${p.rx.toFixed(2)}deg) rotateY(${p.ry.toFixed(2)}deg) rotateZ(${p.rz.toFixed(2)}deg) scale(${p.scale.toFixed(4)})`;
    }

    const sheenEl = cardSheenElRefs.current[activeId];
    if (sheenEl) {
      const tiltIntensity = Math.min(1, (Math.abs(p.ry) + Math.abs(p.rx) * 0.9) / 9);
      const sheenShiftPct = (-p.ry * 2.8 + p.rx * 1.2).toFixed(1);
      sheenEl.style.transition = 'none';
      sheenEl.style.opacity = (tiltIntensity * 0.82).toFixed(3);
      sheenEl.style.transform = `translate3d(${sheenShiftPct}%, 0, 0)`;
    }

    const auroraEl = auroraParallaxElRef.current;
    if (auroraEl) {
      const ax = (-p.ry * 0.72).toFixed(2);
      const ay = (p.rx * 0.6).toFixed(2);
      auroraEl.style.transition = 'none';
      auroraEl.style.transform = `translate3d(${ax}px, ${ay}px, 0)`;
    }

    const haloEl = cardHaloElRef.current;
    if (haloEl) {
      const hx = (-p.ry * 1.15 + p.tx * 0.08).toFixed(2);
      const hy = (p.rx * 0.85 + p.ty * 0.06).toFixed(2);
      const hScale = (1 + p.progress * 0.055 + (Math.abs(p.ry) + Math.abs(p.rx)) * 0.0025).toFixed(3);
      const hOpacity = Math.min(0.96, 0.84 + p.progress * 0.09 + Math.abs(p.ry) * 0.008).toFixed(3);
      haloEl.style.transition = 'none';
      haloEl.style.transform = `translate3d(${hx}px, ${hy}px, 0) scale(${hScale})`;
      haloEl.style.opacity = hOpacity;
    }
  };

  const stopSwipeLoop = () => {
    if (swipeRafRef.current !== null) {
      window.cancelAnimationFrame(swipeRafRef.current);
      swipeRafRef.current = null;
    }
    lastRafTimeRef.current = 0;
  };

  const startSwipeLoop = () => {
    if (swipeRafRef.current !== null) return;
    lastRafTimeRef.current = performance.now();
    const step = (now: number) => {
      const p = swipePhysicsRef.current;
      const dtSec = Math.min(0.05, Math.max(0.001, (now - lastRafTimeRef.current) / 1000));
      lastRafTimeRef.current = now;

      const speed = p.active ? 18 : p.hovering ? 10.5 : 9.5;
      const alpha = 1 - Math.exp(-speed * dtSec);

      p.tx += (p.targetTx - p.tx) * alpha;
      p.ty += (p.targetTy - p.ty) * alpha;
      p.rx += (p.targetRx - p.rx) * alpha;
      p.ry += (p.targetRy - p.ry) * alpha;
      p.rz += (p.targetRz - p.rz) * alpha;
      p.scale += (p.targetScale - p.scale) * alpha;
      p.progress += (p.targetProgress - p.progress) * alpha;

      applySwipePoseToDom();

      const remaining =
        Math.abs(p.targetTx - p.tx) +
        Math.abs(p.targetTy - p.ty) +
        Math.abs(p.targetRx - p.rx) +
        Math.abs(p.targetRy - p.ry) +
        Math.abs(p.targetRz - p.rz) +
        Math.abs(p.targetScale - p.scale) * 80 +
        Math.abs(p.targetProgress - p.progress) * 20;

      if (!p.active && !p.hovering && remaining < 0.06) {
        p.tx = p.targetTx;
        p.ty = p.targetTy;
        p.rx = p.targetRx;
        p.ry = p.targetRy;
        p.rz = p.targetRz;
        p.scale = p.targetScale;
        p.progress = p.targetProgress;
        applySwipePoseToDom();
        const frontEl = cardTiltElRefs.current[activeCardIdRef.current];
        if (frontEl) {
          frontEl.dataset.swipeTilt = 'idle';
        }
        swipeRafRef.current = null;
        lastRafTimeRef.current = 0;
        return;
      }

      swipeRafRef.current = window.requestAnimationFrame(step);
    };
    swipeRafRef.current = window.requestAnimationFrame(step);
  };

  const commitCardSwitch = (nextIndex: number) => {
    if (nextIndex === activeCardIndex) return;
    stopSwipeLoop();

    const p = swipePhysicsRef.current;
    p.active = false;
    p.hovering = false;
    p.pointerId = null;
    p.tx = 0;
    p.ty = 0;
    p.rx = 0;
    p.ry = 0;
    p.rz = 0;
    p.scale = 1;
    p.progress = 0;
    p.targetTx = 0;
    p.targetTy = 0;
    p.targetRx = 0;
    p.targetRy = 0;
    p.targetRz = 0;
    p.targetScale = 1;
    p.targetProgress = 0;

    const outgoingId = activeCardIdRef.current;
    const outgoingTiltEl = cardTiltElRefs.current[outgoingId];
    if (outgoingTiltEl) {
      outgoingTiltEl.style.transition = `transform 440ms ${CARD_GLIDE_EASE}`;
      outgoingTiltEl.style.transform = REST_CARD_TRANSFORM;
      outgoingTiltEl.dataset.swipeTilt = 'idle';
    }
    const outgoingSheenEl = cardSheenElRefs.current[outgoingId];
    if (outgoingSheenEl) {
      outgoingSheenEl.style.transition = 'opacity 240ms ease-out';
      outgoingSheenEl.style.opacity = '0';
      outgoingSheenEl.style.transform = 'translate3d(0%, 0, 0)';
    }

    const incomingCard = cards[nextIndex];
    if (incomingCard) {
      const incomingTiltEl = cardTiltElRefs.current[incomingCard.id];
      if (incomingTiltEl) {
        incomingTiltEl.style.transition = `transform 440ms ${CARD_GLIDE_EASE}`;
        incomingTiltEl.style.transform = REST_CARD_TRANSFORM;
        incomingTiltEl.dataset.swipeTilt = 'idle';
      }
      const incomingSheenEl = cardSheenElRefs.current[incomingCard.id];
      if (incomingSheenEl) {
        incomingSheenEl.style.transition = 'opacity 240ms ease-out';
        incomingSheenEl.style.opacity = '0';
      }
    }

    if (auroraParallaxElRef.current) {
      auroraParallaxElRef.current.style.transition = `transform 480ms ${CARD_GLIDE_EASE}`;
      auroraParallaxElRef.current.style.transform = 'translate3d(0px, 0px, 0)';
    }
    if (cardHaloElRef.current) {
      cardHaloElRef.current.style.transition = `transform 480ms ${CARD_GLIDE_EASE}, opacity 380ms ease-out`;
      cardHaloElRef.current.style.transform = 'translate3d(0px, 0px, 0) scale(1)';
      cardHaloElRef.current.style.opacity = '0.86';
    }

    onSelectCardIndex(nextIndex);
  };

  useEffect(() => {
    return () => {
      stopSwipeLoop();
    };
  }, []);

  const handleFrontCardPointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (cards.length <= 1) return;
    const rect = e.currentTarget.getBoundingClientRect();
    const relY =
      rect.height > 0 ? Math.max(-1, Math.min(1, ((e.clientY - rect.top) / rect.height) * 2 - 1)) : 0;
    const now = performance.now();

    const p = swipePhysicsRef.current;
    p.active = true;
    p.hovering = false;
    p.pointerId = e.pointerId;
    p.startX = e.clientX;
    p.startY = e.clientY;
    p.lastX = e.clientX;
    p.lastY = e.clientY;
    p.lastTime = now;
    p.vx = 0;
    p.vy = 0;
    p.grabRelY = relY;

    try {
      e.currentTarget.setPointerCapture(e.pointerId);
    } catch {
    }
    const frontEl = cardTiltElRefs.current[activeCardIdRef.current];
    if (frontEl) {
      frontEl.dataset.swipeTilt = 'dragging';
    }
    startSwipeLoop();
  };

  const handleFrontCardPointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const p = swipePhysicsRef.current;

    if (!p.active) {
      const rect = e.currentTarget.getBoundingClientRect();
      if (rect.width <= 0 || rect.height <= 0) return;
      const nx = Math.max(-1, Math.min(1, ((e.clientX - rect.left) / rect.width) * 2 - 1));
      const ny = Math.max(-1, Math.min(1, ((e.clientY - rect.top) / rect.height) * 2 - 1));
      p.hovering = true;
      p.targetTx = nx * 2.5;
      p.targetTy = ny * 2;
      p.targetRx = -ny * 3.6;
      p.targetRy = nx * 4.8;
      p.targetRz = nx * 0.4;
      p.targetScale = 1.006;
      p.targetProgress = 0.1;
      const frontEl = cardTiltElRefs.current[activeCardIdRef.current];
      if (frontEl) {
        frontEl.dataset.swipeTilt = 'hovering';
      }
      startSwipeLoop();
      return;
    }

    if (p.pointerId !== null && e.pointerId !== p.pointerId) return;

    const now = performance.now();
    const dt = Math.max(1, now - p.lastTime);
    p.vx = (e.clientX - p.lastX) / dt;
    p.vy = (e.clientY - p.lastY) / dt;
    p.lastX = e.clientX;
    p.lastY = e.clientY;
    p.lastTime = now;

    const dx = e.clientX - p.startX;
    const dy = e.clientY - p.startY;
    const absDx = Math.abs(dx);
    const progress = Math.min(1, Math.hypot(dx, Math.max(0, dy)) / 120);

    const tx = Math.tanh(dx / 150) * 56;
    const ty = Math.tanh(dy / 140) * 14 - Math.min(4, absDx * 0.025);
    const ry = Math.tanh(dx / 160) * 10.5;
    const rawRx = -Math.tanh(dy / 135) * 5.2 - p.grabRelY * Math.min(1, absDx / 85) * 2.8;
    const rx = Math.max(-6, Math.min(6, rawRx));
    const rz = Math.tanh(dx / 210) * 2.4;
    const scale = 1 + progress * 0.012;

    p.targetTx = tx;
    p.targetTy = ty;
    p.targetRx = rx;
    p.targetRy = ry;
    p.targetRz = rz;
    p.targetScale = scale;
    p.targetProgress = progress;
    startSwipeLoop();
  };

  const handleFrontCardPointerLeave = () => {
    const p = swipePhysicsRef.current;
    if (p.active) return;
    p.hovering = false;
    p.targetTx = 0;
    p.targetTy = 0;
    p.targetRx = 0;
    p.targetRy = 0;
    p.targetRz = 0;
    p.targetScale = 1;
    p.targetProgress = 0;
    startSwipeLoop();
  };

  const finishFrontCardSwipe = (e: React.PointerEvent<HTMLDivElement>, cancelled: boolean) => {
    const p = swipePhysicsRef.current;
    if (!p.active) return;
    if (p.pointerId !== null) {
      try {
        e.currentTarget.releasePointerCapture(p.pointerId);
      } catch {
      }
    }

    const dx = e.clientX - p.startX;
    const dy = e.clientY - p.startY;
    const vx = p.vx;
    const vy = p.vy;
    p.active = false;
    p.pointerId = null;

    if (!cancelled && cards.length > 1) {
      const horizontalCommit =
        (Math.abs(dx) > 42 || Math.abs(vx) > 0.35) && Math.abs(dx) >= Math.abs(dy) * 0.85;
      const verticalCommit = (dy > 44 || vy > 0.4) && dy > Math.abs(dx);

      if (horizontalCommit || verticalCommit) {
        const goNext = horizontalCommit ? dx < 0 || (dx === 0 && vx < 0) : true;
        const nextIndex = goNext
          ? (activeCardIndex + 1) % cards.length
          : (activeCardIndex - 1 + cards.length) % cards.length;
        commitCardSwitch(nextIndex);
        return;
      }
    }

    p.targetTx = 0;
    p.targetTy = 0;
    p.targetRx = 0;
    p.targetRy = 0;
    p.targetRz = 0;
    p.targetScale = 1;
    p.targetProgress = 0;
    const frontEl = cardTiltElRefs.current[activeCardIdRef.current];
    if (frontEl) {
      frontEl.dataset.swipeTilt = 'settling';
    }
    startSwipeLoop();
  };

  const handleSelectPeekCard = (cardIdx: number) => {
    commitCardSwitch(cardIdx);
  };

  useEffect(() => {
    if (subView !== 'topup' && topUpDoneTimerRef.current !== null) {
      window.clearTimeout(topUpDoneTimerRef.current);
      topUpDoneTimerRef.current = null;
    }
  }, [subView]);

  const handleQuickTopUp = async (amount: number) => {
    if (topUpBusy || amount <= 0) return;
    setTopUpBusy(true);
    setTopUpError(null);
    try {
      await onTopUpCard(activeCard.id, amount);
      setTopUpDoneAmount(amount);
      setTopUpCustomAmount('');
      if (topUpDoneTimerRef.current !== null) {
        window.clearTimeout(topUpDoneTimerRef.current);
      }
      topUpDoneTimerRef.current = window.setTimeout(() => {
        topUpDoneTimerRef.current = null;
        setTopUpDoneAmount(null);
        setSubView(null);
      }, 950);
    } catch (err) {
      setTopUpError(err instanceof Error ? err.message : t('wallet.topup.error'));
    } finally {
      setTopUpBusy(false);
    }
  };

  const handleToggleAudio = () => {
    setAudioMuted((prev) => {
      const next = !prev;
      leatherFoley.setMuted(next);
      if (!next) leatherFoley.unlock();
      return next;
    });
  };

  const handleLaunchCameraScan = async (mode: 'qr' | 'ocr') => {
    if (qrScanBusy) return;
    setQrScanBusy(true);
    setQrScanError(null);
    setQrRecordNotice(null);
    setQrScanResult(null);
    try {
      const res =
        mode === 'ocr'
          ? await startNativeOcrScanApi(activeCard.id)
          : await startNativeQrScanApi(activeCard.id);
      if (res.cancelled) {
        return;
      }
      if (!res.ok) {
        setQrScanError(res.error ?? t('wallet.qr.errUnrecognized'));
        return;
      }
      setQrScannedDone(true);
      setQrScanResult(res);
      setQrEditMerchant(res.merchant || res.provider_hint || '');
      setQrEditAmountUzs(res.amount_tiyin && res.amount_tiyin > 0 ? String(tiyinToUzs(res.amount_tiyin)) : '');
      setQrEditDate(res.receipt_date || '');
      setQrEditCurrency(res.currency || 'UZS');
    } catch (err) {
      setQrScanError(err instanceof Error ? err.message : t('wallet.qr.errScan'));
    } finally {
      setQrScanBusy(false);
    }
  };

  const handleRecordScannedReceipt = async () => {
    if (!qrScanResult || qrScanBusy) return;
    const editedUzs = Number(qrEditAmountUzs.replace(/[^\d.]/g, '')) || 0;
    const editedTiyin = Math.round(editedUzs * 100);
    const editedMerchant = qrEditMerchant.trim() || qrScanResult.merchant || qrScanResult.provider_hint || t('wallet.qr.defaultMerchant');
    setQrScanBusy(true);
    setQrScanError(null);
    try {
      const res = await recordScannedReceiptApi({
        source_card_id: activeCard.id,
        merchant: editedMerchant,
        amount_tiyin: editedTiyin,
        raw_text: qrScanResult.raw_text || qrScanResult.raw_qr || '',
      });
      onWalletStateSync?.(res.state);
      const isDup = (res as { is_duplicate?: boolean }).is_duplicate === true;
      setQrRecordNotice(
        isDup
          ? t('qr.duplicateWarn')
          : t('wallet.qr.recordSaved', {
              amount: formatUzs(tiyinToUzs(editedTiyin)),
            }),
      );
    } catch (err) {
      setQrScanError(err instanceof Error ? err.message : t('wallet.qr.recordError'));
    } finally {
      setQrScanBusy(false);
    }
  };

  const handlePayScannedQr = () => {
    if (!qrScanResult) return;
    const editedDigits = qrEditAmountUzs.replace(/[^\d]/g, '');
    const amtUzs =
      editedDigits.length > 0 && Number(editedDigits) > 0
        ? editedDigits
        : qrScanResult.amount_tiyin && qrScanResult.amount_tiyin > 0
          ? String(tiyinToUzs(qrScanResult.amount_tiyin))
          : '';
    const note =
      qrEditMerchant.trim() ||
      qrScanResult.merchant ||
      qrScanResult.provider_hint ||
      qrScanResult.raw_qr ||
      t('wallet.qr.payNote');
    setSubView(null);
    setQrScannedDone(false);
    onOpenTransfer({ amountDigits: amtUzs, note });
  };

  return (
    <div
      data-testid="main-wallet-home"
      className="relative flex h-full w-full flex-col bg-[#FAFAFC] overflow-hidden"
    >
      <div
        data-testid="wallet-scroll-container"
        className="flex h-full w-full flex-col overflow-y-auto no-scrollbar"
      >
      <div
        data-testid="wallet-adaptive-header"
        data-active-bank={activeCard.bankId}
        style={{
          backgroundColor: theme.auroraPalette.baseTop,
          contain: 'layout style paint',
        }}
        className="relative shrink-0 overflow-hidden rounded-b-[32px] pb-0"
      >
        {cards.map((card, idx) => {
          const cardPalette = MAIN_BANK_THEMES[card.bankId].auroraPalette;
          const isCurrent = idx === activeCardIndex;
          return (
            <div
              key={card.id}
              aria-hidden="true"
              style={{
                opacity: isCurrent ? 1 : 0,
                transition: `opacity 520ms ${CARD_GLIDE_EASE}`,
                willChange: 'opacity',
                backgroundImage: [
                  `radial-gradient(ellipse 92% 60% at 50% 14%, ${cardPalette.ambientGlow} 0%, transparent 72%)`,
                  `radial-gradient(ellipse 84% 66% at 18% 82%, ${cardPalette.ribbons[0][0]} 0%, transparent 70%)`,
                  `radial-gradient(ellipse 82% 64% at 84% 76%, ${cardPalette.ribbons[1][0]} 0%, transparent 70%)`,
                  `radial-gradient(ellipse 90% 58% at 50% 94%, ${cardPalette.ribbons[3][0]} 0%, transparent 74%)`,
                  `linear-gradient(180deg, ${cardPalette.baseTop} 0%, ${cardPalette.baseMid} 50%, ${cardPalette.baseBottom} 100%)`,
                ].join(', '),
              }}
              className="pointer-events-none absolute inset-0"
            />
          );
        })}

        <div
          aria-hidden="true"
          style={{
            background:
              'radial-gradient(ellipse 90% 62% at 50% 16%, rgba(255,255,255,0.22) 0%, transparent 72%)',
            willChange: 'transform, opacity',
          }}
          className="aurora-ambient-breathe pointer-events-none absolute -inset-x-6 -top-4 h-[68%]"
        />

        <div
          ref={auroraParallaxElRef}
          aria-hidden="true"
          data-testid="wallet-aurora-ribbons"
          style={{ transform: 'translate3d(0px, 0px, 0)', willChange: 'transform' }}
          className="pointer-events-none absolute -inset-6"
        >
          <div
            style={{ mixBlendMode: 'screen', willChange: 'transform' }}
            className="aurora-ribbon-1 absolute -left-[18%] -top-[14%] h-[230px] w-[350px]"
          >
            <div
              style={{
                background:
                  'radial-gradient(ellipse 68% 48% at 46% 50%, rgba(255,255,255,0.28) 0%, rgba(255,255,255,0.08) 46%, transparent 74%)',
                willChange: 'opacity',
              }}
              className="aurora-chroma-1a absolute inset-0"
            />
            <div
              style={{
                background:
                  'radial-gradient(ellipse 64% 52% at 56% 48%, rgba(224,242,254,0.24) 0%, transparent 72%)',
                transform: 'rotate(16deg)',
                willChange: 'opacity',
              }}
              className="aurora-chroma-1b absolute inset-0"
            />
          </div>

          <div
            style={{ mixBlendMode: 'screen', willChange: 'transform' }}
            className="aurora-ribbon-2 absolute -right-[16%] top-[4%] h-[220px] w-[340px]"
          >
            <div
              style={{
                background:
                  'radial-gradient(ellipse 66% 46% at 52% 48%, rgba(255,255,255,0.24) 0%, rgba(255,255,255,0.06) 48%, transparent 74%)',
                willChange: 'opacity',
              }}
              className="aurora-chroma-2a absolute inset-0"
            />
            <div
              style={{
                background:
                  'radial-gradient(ellipse 62% 52% at 44% 54%, rgba(254,243,199,0.2) 0%, transparent 72%)',
                transform: 'rotate(-18deg)',
                willChange: 'opacity',
              }}
              className="aurora-chroma-2b absolute inset-0"
            />
          </div>

          <div
            style={{ mixBlendMode: 'screen', willChange: 'transform' }}
            className="aurora-ribbon-3 absolute left-[4%] bottom-[-14%] h-[210px] w-[370px]"
          >
            <div
              style={{
                background:
                  'radial-gradient(ellipse 72% 46% at 48% 52%, rgba(255,255,255,0.32) 0%, rgba(255,255,255,0.1) 46%, transparent 74%)',
                willChange: 'opacity',
              }}
              className="aurora-chroma-3a absolute inset-0"
            />
            <div
              style={{
                background:
                  'radial-gradient(ellipse 66% 50% at 56% 46%, rgba(196,181,253,0.26) 0%, transparent 72%)',
                transform: 'rotate(14deg)',
                willChange: 'opacity',
              }}
              className="aurora-chroma-3b absolute inset-0"
            />
          </div>

          <div
            style={{ mixBlendMode: 'screen', willChange: 'transform' }}
            className="aurora-ribbon-4 absolute right-[2%] bottom-[12%] h-[195px] w-[310px]"
          >
            <div
              style={{
                background:
                  'radial-gradient(ellipse 65% 44% at 50% 50%, rgba(255,255,255,0.24) 0%, transparent 70%)',
                willChange: 'opacity',
              }}
              className="aurora-chroma-4a absolute inset-0"
            />
            <div
              style={{
                background:
                  'radial-gradient(ellipse 60% 48% at 45% 54%, rgba(253,230,138,0.22) 0%, transparent 70%)',
                transform: 'rotate(-15deg)',
                willChange: 'opacity',
              }}
              className="aurora-chroma-4b absolute inset-0"
            />
          </div>

          <div
            data-testid="wallet-backstage-vortex"
            className="pointer-events-none absolute bottom-[-165px] left-1/2 h-[420px] w-[420px] -translate-x-1/2"
          >
            <div
              style={{
                background:
                  'conic-gradient(from 0deg at 50% 50%, rgba(255,255,255,0.28) 0deg, transparent 58deg, rgba(224,242,254,0.24) 118deg, rgba(255,255,255,0.34) 152deg, transparent 206deg, rgba(254,243,199,0.22) 262deg, transparent 316deg, rgba(255,255,255,0.28) 360deg)',
                mixBlendMode: 'screen',
                maskImage: 'radial-gradient(circle at 50% 50%, black 18%, transparent 70%)',
                WebkitMaskImage: 'radial-gradient(circle at 50% 50%, black 18%, transparent 70%)',
                willChange: 'transform',
              }}
              className="aurora-conic-primary absolute inset-0 rounded-full opacity-90"
            />
            <div
              style={{
                background:
                  'conic-gradient(from 180deg at 50% 50%, rgba(255,255,255,0.22) 0deg, transparent 74deg, rgba(233,213,255,0.22) 144deg, transparent 214deg, rgba(255,255,255,0.24) 288deg, transparent 344deg, rgba(255,255,255,0.22) 360deg)',
                mixBlendMode: 'screen',
                maskImage: 'radial-gradient(circle at 50% 50%, black 15%, transparent 68%)',
                WebkitMaskImage: 'radial-gradient(circle at 50% 50%, black 15%, transparent 68%)',
                willChange: 'transform',
              }}
              className="aurora-conic-secondary absolute inset-5 rounded-full opacity-80"
            />
          </div>

          <div
            data-testid="wallet-backstage-shimmer"
            style={{
              background:
                'linear-gradient(112deg, transparent 14%, rgba(255,255,255,0.14) 36%, rgba(255,255,255,0.38) 50%, rgba(255,255,255,0.14) 64%, transparent 86%)',
              maskImage: 'linear-gradient(180deg, transparent 0%, black 36%, black 78%, transparent 100%)',
              WebkitMaskImage:
                'linear-gradient(180deg, transparent 0%, black 36%, black 78%, transparent 100%)',
              mixBlendMode: 'screen',
              willChange: 'transform, opacity',
            }}
            className="aurora-shimmer-sweep pointer-events-none absolute -bottom-8 left-[-25%] h-[235px] w-[150%]"
          />
        </div>

        <div
          aria-hidden="true"
          style={{
            background:
              'linear-gradient(180deg, rgba(0,0,0,0.26) 0%, rgba(0,0,0,0.11) 42%, rgba(0,0,0,0) 66%)',
          }}
          className="pointer-events-none absolute inset-0"
        />

        <div className="relative flex flex-col">
          <div className="relative z-20">
            <div
              className={`flex items-center justify-between px-5 ${topInsetClass}`}
            >
              <button
                type="button"
                data-testid="wallet-settings-btn"
                aria-label={t('wallet.settingsAria')}
                onClick={() => setSubView('settings')}
                className="flex h-[34px] w-[34px] items-center justify-center rounded-full bg-white/15 text-white backdrop-blur-sm transition-transform duration-150 hover:bg-white/22 active:scale-95 cursor-pointer"
              >
                <SlidersHorizontal className="h-[15px] w-[15px]" strokeWidth={2} />
              </button>

              <span className="text-[12px] font-medium tracking-[-0.01em] text-white/80">
                {t('wallet.balanceLabel')}
              </span>

              <button
                type="button"
                data-testid="wallet-search-btn"
                aria-label={t('wallet.searchAria')}
                onClick={() => onOpenTransactions(true)}
                className="flex h-[34px] w-[34px] items-center justify-center rounded-full bg-white/15 text-white backdrop-blur-sm transition-transform duration-150 hover:bg-white/22 active:scale-95 cursor-pointer"
              >
                <Search className="h-[15px] w-[15px]" strokeWidth={2.1} />
              </button>
            </div>

            <div className="mt-2 flex flex-col items-center px-5 text-center">
              <OdometerBalance
                data-testid="wallet-balance-amount"
                amountUzs={activeCard.balanceUzs}
                accountKey={activeCard.id}
                isVisible={isWalletHeaderVisible}
                onCounterStart={handleBalanceCounterStart}
                className="text-[30px] leading-none font-semibold tracking-[-0.03em] text-white"
              />
              <div
                key={deltaFlashKey}
                data-testid="wallet-delta-pill"
                className={`mt-2 inline-flex items-center rounded-full px-3 py-1 text-[11.5px] leading-none font-medium tracking-[-0.01em] backdrop-blur-sm tabular-nums transition-colors duration-300 ${
                  liveTxDelta !== null
                    ? liveTxDelta > 0
                      ? 'bg-[#10B981]/30 text-[#D1FAE5] ring-1 ring-[#A7F3D0]/35'
                      : 'bg-[#F59E0B]/28 text-[#FEF3C7] ring-1 ring-[#FDE68A]/35'
                    : `bg-white/15 text-white/95 ${deltaFlashKey > 0 ? 'delta-gold-flash' : ''}`
                }`}
              >
                {liveTxDelta !== null
                  ? formatUzs(liveTxDelta, true)
                  : t('wallet.totalBalance', { amount: formatUzs(totalBalanceUzs) })}
              </div>
              {railMode === 'DEMO' && (
                <div className="mt-1 flex justify-center">
                  <span
                    data-testid="wallet-demo-badge"
                    className="rounded-full bg-[#FEF3C7] px-2 py-0.5 text-[10px] font-semibold tracking-[0.02em] text-[#92400E]"
                  >
                    {t('transfer.demoBadge')}
                  </span>
                </div>
              )}
            </div>

            <div className="mt-3.5 flex items-center justify-center gap-5">
              <button
                type="button"
                data-testid="wallet-action-transfer"
                aria-label={t('wallet.action.transfer')}
                onClick={() => onOpenTransfer()}
                className="flex h-[42px] w-[42px] items-center justify-center rounded-full bg-white text-[#111114] shadow-sm transition-transform duration-150 hover:scale-[1.05] active:scale-95 cursor-pointer"
              >
                <ArrowUpRight className="h-[19px] w-[19px]" strokeWidth={2.1} />
              </button>
              {isNativeAndroid && (
                <button
                  type="button"
                  data-testid="wallet-action-qr"
                  aria-label={t('wallet.action.qr')}
                  onClick={() => {
                    setQrScannedDone(false);
                    setQrScanResult(null);
                    setQrScanError(null);
                    setQrRecordNotice(null);
                    setSubView('qr');
                  }}
                  className="flex h-[42px] w-[42px] items-center justify-center rounded-full bg-white text-[#111114] shadow-sm transition-transform duration-150 hover:scale-[1.05] active:scale-95 cursor-pointer"
                >
                  <QrCode className="h-[17px] w-[17px]" strokeWidth={2} />
                </button>
              )}
              <button
                type="button"
                data-testid="wallet-action-topup"
                aria-label={t('wallet.action.topup')}
                onClick={() => {
                  setTopUpDoneAmount(null);
                  setSubView('topup');
                }}
                className="flex h-[42px] w-[42px] items-center justify-center rounded-full bg-white text-[#111114] shadow-sm transition-transform duration-150 hover:scale-[1.05] active:scale-95 cursor-pointer"
              >
                <ArrowDownLeft className="h-[19px] w-[19px]" strokeWidth={2.1} />
              </button>
              <button
                type="button"
                data-testid="wallet-action-card-details"
                aria-label={t('card.details.openAria')}
                onClick={openCardDetails}
                className="flex h-[42px] w-[42px] items-center justify-center rounded-full bg-white/18 text-white backdrop-blur-sm transition-transform duration-150 hover:scale-[1.05] active:scale-95 cursor-pointer"
              >
                <CreditCard className="h-[18px] w-[18px]" strokeWidth={2} />
              </button>
            </div>
          </div>

          <div
            data-testid="wallet-card-stack"
            className="relative mx-auto mt-5 -mb-[78px] w-[88%] pt-[28px]"
          >
            <div className="relative w-full" style={{ aspectRatio: '1.586 / 1' }}>
              <div
                ref={cardHaloElRef}
                aria-hidden="true"
                data-testid="wallet-card-backstage-halo"
                style={{
                  transform: 'translate3d(0px, 0px, 0) scale(1)',
                  opacity: 0.86,
                  mixBlendMode: 'screen',
                  willChange: 'transform, opacity',
                }}
                className="pointer-events-none absolute -inset-x-6 -bottom-4 -top-4"
              >
                <div
                  style={{
                    background:
                      'radial-gradient(ellipse 84% 72% at 50% 56%, rgba(255,255,255,0.44) 0%, rgba(255,255,255,0.16) 44%, transparent 76%)',
                    willChange: 'transform, opacity',
                  }}
                  className="card-halo-pulse absolute inset-0 rounded-[36px]"
                />
                <div
                  style={{
                    background:
                      'conic-gradient(from 45deg at 50% 50%, rgba(255,255,255,0.34) 0deg, rgba(255,255,255,0.12) 68deg, transparent 132deg, rgba(255,255,255,0.28) 210deg, transparent 300deg, rgba(255,255,255,0.34) 360deg)',
                    maskImage: 'radial-gradient(ellipse 76% 68% at 50% 54%, black 22%, transparent 72%)',
                    WebkitMaskImage:
                      'radial-gradient(ellipse 76% 68% at 50% 54%, black 22%, transparent 72%)',
                    willChange: 'transform',
                  }}
                  className="aurora-conic-primary absolute -inset-2 rounded-[38px] opacity-80"
                />
              </div>

              {cards.map((card, cardIdx) => {
                const depthFromFront = (cardIdx - activeCardIndex + cards.length) % cards.length;
                const isFront = depthFromFront === 0;
                const translateY =
                  depthFromFront === 0
                    ? 0
                    : depthFromFront === 1
                      ? -14
                      : depthFromFront === 2
                        ? -28
                        : -36;
                const scale =
                  depthFromFront === 0
                    ? 1
                    : depthFromFront === 1
                      ? 0.94
                      : depthFromFront === 2
                        ? 0.88
                        : 0.84;
                const slotOpacity =
                  depthFromFront === 0
                    ? 1
                    : depthFromFront === 1
                      ? 0.96
                      : depthFromFront === 2
                        ? 0.9
                        : 0;
                const zIndex = Math.max(1, 30 - depthFromFront * 5);

                return (
                  <div
                    key={card.id}
                    data-card-slot={card.bankId}
                    data-card-depth={depthFromFront}
                    style={{
                      transform: `translate3d(0, ${translateY}px, 0) scale(${scale})`,
                      opacity: slotOpacity,
                      zIndex,
                      transition: `transform 440ms ${CARD_GLIDE_EASE}, opacity 320ms ease-out`,
                      willChange: 'transform, opacity',
                    }}
                    className="pointer-events-none absolute inset-0 origin-top rounded-[20px]"
                  >
                    <div
                      ref={(el) => {
                        cardTiltElRefs.current[card.id] = el;
                      }}
                      data-testid={isFront ? `wallet-card-front-${card.bankId}` : undefined}
                      data-swipe-tilt={isFront ? 'idle' : undefined}
                      onPointerDown={isFront ? handleFrontCardPointerDown : undefined}
                      onPointerMove={isFront ? handleFrontCardPointerMove : undefined}
                      onPointerLeave={isFront ? handleFrontCardPointerLeave : undefined}
                      onPointerUp={isFront ? (e) => finishFrontCardSwipe(e, false) : undefined}
                      onPointerCancel={isFront ? (e) => finishFrontCardSwipe(e, true) : undefined}
                      style={{
                        transform: REST_CARD_TRANSFORM,
                        willChange: 'transform',
                      }}
                      className={`relative h-full w-full origin-center rounded-[20px] touch-none select-none ${
                        isFront
                          ? 'pointer-events-auto cursor-grab active:cursor-grabbing shadow-[0_12px_28px_rgba(0,0,0,0.24)]'
                          : 'pointer-events-none shadow-[0_6px_16px_rgba(0,0,0,0.16)]'
                      }`}
                    >
                      <div className="relative h-full w-full overflow-hidden rounded-[20px]">
                        <RealBankCard
                          bankId={card.bankId}
                          last4={card.last4}
                          showLast4={isFront}
                          className="h-full w-full"
                        />
                        <div
                          ref={(el) => {
                            cardSheenElRefs.current[card.id] = el;
                          }}
                          aria-hidden="true"
                          style={{
                            opacity: 0,
                            transform: 'translate3d(0%, 0, 0)',
                            background:
                              'linear-gradient(115deg, transparent 35%, rgba(255,255,255,0.26) 50%, transparent 65%)',
                            willChange: 'transform, opacity',
                          }}
                          className="pointer-events-none absolute -inset-y-4 -inset-x-[45%]"
                        />
                      </div>

                      {!isFront && depthFromFront <= 2 && (
                        <button
                          type="button"
                          data-testid={`wallet-card-peek-${card.bankId}`}
                          aria-label={t('wallet.selectCardAria', { label: card.label, last4: card.last4 })}
                          onClick={() => handleSelectPeekCard(cardIdx)}
                          className="pointer-events-auto absolute inset-x-0 top-0 h-[18px] rounded-t-[20px] bg-transparent cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-white/80"
                        />
                      )}
                    </div>
                  </div>
                );
              })}
            </div>
          </div>
        </div>

        <div
          aria-hidden="true"
          style={{
            background:
              'linear-gradient(180deg, rgba(0,0,0,0) 0%, rgba(0,0,0,0.18) 100%)',
          }}
          className="pointer-events-none absolute inset-x-0 bottom-0 z-40 h-[14px]"
        />
      </div>

      <div
        data-testid="wallet-lower-focus-zone"
        className="flex flex-1 min-h-0 flex-col justify-between"
      >
        <div className="shrink-0">
          <div className="flex items-center justify-between px-5 pt-4">
            <h2 className="text-[15.5px] leading-[20px] font-semibold tracking-[-0.02em] text-[#111114]">
              {t('wallet.focusTitle')}
            </h2>
            <button
              type="button"
              data-testid="wallet-open-history-btn"
              onClick={() => onOpenTransactions(false)}
              className="inline-flex items-center gap-0.5 text-[13px] font-medium text-[#71717A] transition-colors hover:text-[#111114] cursor-pointer"
            >
              <span>{t('history.title')}</span>
              <ChevronRight className="h-3.5 w-3.5" strokeWidth={2.1} />
            </button>
          </div>

          <div className="px-5 mt-2.5">
            {recurringBills.length > 0 ? (
              <div
                data-testid="focus-action-strip"
                className="flex items-center justify-between gap-3 border-b border-[#F1F1F4] pb-3"
              >
                <div className="flex min-w-0 items-center gap-2.5">
                  <span
                    aria-hidden="true"
                    className="h-2.5 w-2.5 shrink-0 rounded-full bg-[#D97706] ring-[4px] ring-[#FEF3C7]"
                  />
                  <div className="min-w-0">
                    <p className="truncate text-[13.5px] leading-[17px] font-medium tracking-[-0.01em] text-[#111114]">
                      {recurringBills[0].title}
                    </p>
                    <p className="mt-0.5 truncate text-[12px] leading-[15px] text-[#71717A] tabular-nums">
                      {t('wallet.billDue', {
                        day: recurringBills[0].due_day_of_month,
                        amount: formatUzs(tiyinToUzs(recurringBills[0].expected_amount_tiyin)),
                      })}
                    </p>
                  </div>
                </div>

                <button
                  type="button"
                  data-testid="focus-daycare-pay-btn"
                  onClick={() => {
                    const bill = recurringBills[0];
                    if (bill && onOpenChatWithCommand) {
                      const uzs = tiyinToUzs(bill.expected_amount_tiyin);
                      const cmd =
                        locale === 'uz'
                          ? `${bill.title} ${uzs} so'm to'la`
                          : `Оплати ${bill.title} ${uzs} сум`;
                      onOpenChatWithCommand(cmd);
                    } else {
                      onOpenChatWithPrompt('goals');
                    }
                  }}
                  className="h-[30px] shrink-0 rounded-full bg-[#111114] px-3.5 text-[12px] font-medium text-white transition-transform hover:bg-zinc-800 active:scale-95 cursor-pointer"
                >
                  {t('wallet.pay')}
                </button>
              </div>
            ) : (
              <div
                data-testid="focus-action-strip"
                className="flex items-center justify-between gap-3 border-b border-[#F1F1F4] pb-3"
              >
                <div className="flex min-w-0 items-center gap-2.5">
                  <span
                    aria-hidden="true"
                    className="h-2.5 w-2.5 shrink-0 rounded-full bg-[#10B981] ring-[4px] ring-[#ECFDF5]"
                  />
                  <div className="min-w-0">
                    <p className="truncate text-[13.5px] leading-[17px] font-medium tracking-[-0.01em] text-[#111114]">
                      {t('wallet.noBillsTitle')}
                    </p>
                    <p className="mt-0.5 truncate text-[12px] leading-[15px] text-[#71717A]">
                      {t('wallet.noBillsSubtitle')}
                    </p>
                  </div>
                </div>

                <button
                  type="button"
                  data-testid="focus-daycare-pay-btn"
                  onClick={() => onOpenChatWithPrompt('goals')}
                  className="h-[30px] shrink-0 rounded-full bg-[#111114] px-3.5 text-[12px] font-medium text-white transition-transform hover:bg-zinc-800 active:scale-95 cursor-pointer"
                >
                  {t('wallet.configure')}
                </button>
              </div>
            )}
          </div>
        </div>

        <SpendingWaveSection
          bankId={activeCard.bankId}
          cardId={activeCard.id}
          transactions={transactions}
          isVisible={isWalletHeaderVisible}
        />
      </div>
      </div>

      <div
        aria-hidden={subView !== 'qr'}
        data-testid="wallet-inline-qr-view"
        className={`absolute inset-0 z-[48] flex flex-col bg-[#FAFAFC] transition-all duration-[300ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
          subView === 'qr'
            ? 'translate-x-0 opacity-100 pointer-events-auto'
            : 'translate-x-full opacity-0 pointer-events-none'
        }`}
      >
        <div
          className={`flex items-center justify-between px-4 ${subViewTopInsetClass}`}
        >
          <button
            type="button"
            aria-label={t('common.back')}
            onClick={() => setSubView(null)}
            className="flex h-9 w-9 items-center justify-center rounded-full text-[#111114] hover:bg-black/5 active:scale-95 cursor-pointer"
          >
            <ChevronLeft className="h-[21px] w-[21px]" strokeWidth={2} />
          </button>
          <h2 className="text-[15.5px] font-semibold tracking-[-0.02em] text-[#111114]">
            {t('wallet.action.qr')}
          </h2>
          <div className="w-9" />
        </div>

        <div className="flex flex-1 flex-col items-center justify-center px-6 pb-16">
          <div className="relative flex h-[232px] w-[232px] items-center justify-center overflow-hidden rounded-[28px] bg-[#111114] shadow-[0_18px_40px_rgba(17,17,20,0.16)]">
            <div
              aria-hidden="true"
              className={`pointer-events-none absolute inset-4 ${
                qrScannedDone ? '' : 'qr-brackets-breathe'
              }`}
            >
              <div
                className={`absolute left-0 top-0 h-7 w-7 rounded-tl-xl border-l-[3px] border-t-[3px] transition-colors duration-200 ${
                  qrScannedDone ? 'border-[#10B981]' : 'border-white'
                }`}
              />
              <div
                className={`absolute right-0 top-0 h-7 w-7 rounded-tr-xl border-r-[3px] border-t-[3px] transition-colors duration-200 ${
                  qrScannedDone ? 'border-[#10B981]' : 'border-white'
                }`}
              />
              <div
                className={`absolute bottom-0 left-0 h-7 w-7 rounded-bl-xl border-b-[3px] border-l-[3px] transition-colors duration-200 ${
                  qrScannedDone ? 'border-[#10B981]' : 'border-white'
                }`}
              />
              <div
                className={`absolute bottom-0 right-0 h-7 w-7 rounded-br-xl border-b-[3px] border-r-[3px] transition-colors duration-200 ${
                  qrScannedDone ? 'border-[#10B981]' : 'border-white'
                }`}
              />
            </div>

            {!qrScannedDone && (
              <div
                aria-hidden="true"
                data-testid="qr-gold-laser"
                style={{
                  background:
                    'linear-gradient(90deg, transparent 0%, #D4AF37 22%, #FFF3C4 50%, #D4AF37 78%, transparent 100%)',
                  boxShadow: '0 0 14px 2px rgba(212, 175, 55, 0.72)',
                  willChange: 'transform',
                }}
                className="qr-laser-sweep pointer-events-none absolute inset-x-7 h-[2.5px] rounded-full"
              />
            )}

            {qrScannedDone ? (
              <div className="spring-check-pop flex flex-col items-center gap-2 px-4 text-center text-[#10B981]">
                <Check className="h-11 w-11" strokeWidth={2.5} />
                <span className="text-[13px] font-medium text-white">
                  {qrScanResult?.summary_ru ?? t('wallet.qr.scanResult')}
                </span>
              </div>
            ) : (
              <QrCode className="h-24 w-24 text-white/85" strokeWidth={1.35} />
            )}
          </div>

          <p className="mt-6 text-[15px] font-semibold tracking-[-0.015em] text-[#111114]">
            {qrScanResult ? t('wallet.qr.scanResult') : t('wallet.qr.scanPrompt')}
          </p>
          <p className="mt-1 text-center text-[13px] text-[#71717A]">
            {t('wallet.qr.supported')}
          </p>

          {qrScanResult && (
            <div className="mt-4 w-full max-w-[320px] rounded-[18px] bg-white p-3.5 ring-1 ring-[#EAEAEF] text-left">
              <div className="flex items-center justify-between gap-2">
                <span className="rounded-full bg-[#ECFDF5] px-2.5 py-0.5 text-[11px] font-semibold text-[#059669]">
                  {qrScanResult.qr_type ?? 'QR'}
                </span>
                <span className="text-[11px] font-medium text-[#71717A]">
                  {qrEditCurrency}
                </span>
              </div>
              <div className="mt-2.5 flex flex-col gap-2">
                <input
                  type="text"
                  data-testid="qr-edit-merchant"
                  value={qrEditMerchant}
                  onChange={(e) => setQrEditMerchant(e.target.value)}
                  placeholder={t('qr.edit.merchant')}
                  aria-label={t('qr.edit.merchant')}
                  className="h-[34px] w-full rounded-[10px] bg-[#FAFAFC] px-2.5 text-[12.5px] text-[#111114] ring-1 ring-[#E4E4E7] outline-none"
                />
                <div className="grid grid-cols-2 gap-2">
                  <input
                    type="text"
                    inputMode="numeric"
                    data-testid="qr-edit-amount"
                    value={qrEditAmountUzs}
                    onChange={(e) => setQrEditAmountUzs(e.target.value.replace(/[^\d.]/g, ''))}
                    placeholder={t('qr.edit.amount')}
                    aria-label={t('qr.edit.amount')}
                    className="h-[34px] rounded-[10px] bg-[#FAFAFC] px-2.5 text-[12.5px] text-[#111114] ring-1 ring-[#E4E4E7] outline-none tabular-nums"
                  />
                  <input
                    type="text"
                    data-testid="qr-edit-date"
                    value={qrEditDate}
                    onChange={(e) => setQrEditDate(e.target.value)}
                    placeholder={t('qr.edit.date')}
                    aria-label={t('qr.edit.date')}
                    className="h-[34px] rounded-[10px] bg-[#FAFAFC] px-2.5 text-[12.5px] text-[#111114] ring-1 ring-[#E4E4E7] outline-none tabular-nums"
                  />
                </div>
                <select
                  aria-label={t('qr.edit.currency')}
                  value={qrEditCurrency}
                  onChange={(e) => setQrEditCurrency(e.target.value)}
                  className="h-[34px] w-full rounded-[10px] bg-[#FAFAFC] px-2.5 text-[12.5px] text-[#111114] ring-1 ring-[#E4E4E7] outline-none"
                >
                  <option value="UZS">UZS</option>
                  <option value="USD">USD</option>
                  <option value="EUR">EUR</option>
                  <option value="RUB">RUB</option>
                </select>
              </div>
              <div className="mt-3 flex flex-wrap gap-2">
                {Number(qrEditAmountUzs) > 0 ? (
                  <button
                    type="button"
                    disabled={qrScanBusy}
                    onClick={() => void handleRecordScannedReceipt()}
                    className="h-[34px] rounded-full bg-[#111114] px-3.5 text-[12px] font-medium text-white cursor-pointer disabled:opacity-50"
                  >
                    {t('wallet.qr.recordExpense')}
                  </button>
                ) : null}
                <button
                  type="button"
                  onClick={handlePayScannedQr}
                  className="h-[34px] rounded-full bg-[#F4F4F6] px-3.5 text-[12px] font-medium text-[#111114] cursor-pointer"
                >
                  {t('wallet.action.transfer')}
                </button>
                {onOpenChatWithCommand && (qrScanResult.raw_text || qrScanResult.raw_qr) ? (
                  <button
                    type="button"
                    onClick={() => {
                      const txt = qrScanResult.raw_text || qrScanResult.raw_qr || '';
                      setSubView(null);
                      onOpenChatWithCommand(txt);
                    }}
                    className="h-[34px] rounded-full bg-[#F4F4F6] px-3.5 text-[12px] font-medium text-[#111114] cursor-pointer"
                  >
                    {t('wallet.qr.toAiChat')}
                  </button>
                ) : null}
              </div>
            </div>
          )}

          {qrRecordNotice && (
            <p className="mt-3 text-[12.5px] font-medium text-[#059669]">{qrRecordNotice}</p>
          )}
          {qrScanError && (
            <p className="mt-3 text-center text-[12.5px] font-medium text-[#DC2626]">{qrScanError}</p>
          )}

          {isNativeAndroid ? (
            <div className="mt-6 flex w-full max-w-[300px] flex-col gap-2.5">
              <button
                type="button"
                disabled={qrScanBusy}
                data-testid="qr-camera-scan-btn"
                onClick={() => void handleLaunchCameraScan('qr')}
                className="inline-flex h-[48px] w-full items-center justify-center gap-2 rounded-full bg-[#111114] text-[14px] font-medium text-white transition-transform hover:bg-zinc-800 active:scale-[0.98] disabled:opacity-50 cursor-pointer"
              >
                <Camera className="h-4 w-4" />
                <span>{qrScanBusy ? t('wallet.qr.scanning') : t('wallet.qr.scanCameraBtn')}</span>
              </button>
              <button
                type="button"
                disabled={qrScanBusy}
                data-testid="qr-ocr-scan-btn"
                onClick={() => void handleLaunchCameraScan('ocr')}
                className="inline-flex h-[44px] w-full items-center justify-center gap-2 rounded-full bg-white text-[13.5px] font-medium text-[#111114] ring-1 ring-[#EAEAEF] transition-transform active:scale-[0.98] disabled:opacity-50 cursor-pointer"
              >
                <ScanText className="h-4 w-4" />
                <span>{t('wallet.qr.scanOcrBtn')}</span>
              </button>
            </div>
          ) : null}
        </div>
      </div>

      <div
        aria-hidden={subView !== 'topup'}
        data-testid="wallet-inline-topup-view"
        className={`absolute inset-0 z-[48] flex flex-col bg-[#FAFAFC] transition-all duration-[300ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
          subView === 'topup'
            ? 'translate-x-0 opacity-100 pointer-events-auto'
            : 'translate-x-full opacity-0 pointer-events-none'
        }`}
      >
        <div
          className={`flex items-center justify-between px-4 ${subViewTopInsetClass}`}
        >
          <button
            type="button"
            aria-label={t('common.back')}
            onClick={() => {
              setTopUpError(null);
              setSubView(null);
            }}
            className="flex h-9 w-9 items-center justify-center rounded-full text-[#111114] hover:bg-black/5 active:scale-95 cursor-pointer"
          >
            <ChevronLeft className="h-[21px] w-[21px]" strokeWidth={2} />
          </button>
          <h2 className="text-[15.5px] font-semibold tracking-[-0.02em] text-[#111114]">
            {t('wallet.topup.btn')}
          </h2>
          <div className="w-9" />
        </div>

        <div className="flex flex-1 flex-col px-5 pt-6 pb-10">
          <div className="flex items-center gap-3 rounded-[18px] bg-white px-4 py-3.5 ring-1 ring-[#EAEAEF]">
            <RealBankCardThumb bankId={activeCard.bankId} size="row" />
            <div className="min-w-0 flex-1">
              <p className="text-[14px] font-semibold text-[#111114]">
                {activeCard.label} · {activeCard.last4}
              </p>
              <p className="text-[12px] text-[#71717A] tabular-nums">
                {t('wallet.topup.currentBalance', { amount: formatUzs(activeCard.balanceUzs) })}
              </p>
            </div>
          </div>

          {topUpDoneAmount !== null ? (
            <div className="spring-check-pop mt-14 flex flex-col items-center text-center">
              <span className="flex h-12 w-12 items-center justify-center rounded-full bg-[#111114] text-white">
                <Check className="h-6 w-6" strokeWidth={2.4} />
              </span>
              <p className="mt-3 text-[18px] font-semibold text-[#111114] tabular-nums">
                +{formatUzs(topUpDoneAmount)}
              </p>
              <p className="mt-1 text-[13px] text-[#71717A]">
                {t('wallet.topup.creditedTo', { label: activeCard.label, last4: activeCard.last4 })}
              </p>
            </div>
          ) : (
            <div className="mt-7">
              <p className="mb-3 rounded-[12px] bg-[#F4F4F6] px-3 py-2 text-[11.5px] leading-[15px] text-[#52525B]">
                {t('wallet.topupLocalHint')}
              </p>
              <p className="text-[12.5px] font-medium text-[#71717A]">
                {t('wallet.topup.quickTitle')}
              </p>
              <div className="mt-3 flex flex-col gap-2.5">
                {[500_000, 1_000_000, 2_500_000].map((amt) => (
                  <button
                    key={amt}
                    type="button"
                    disabled={topUpBusy}
                    data-testid={`topup-quick-${amt}`}
                    onClick={() => void handleQuickTopUp(amt)}
                    className="flex h-[52px] w-full items-center justify-between rounded-[16px] bg-white px-4 text-[14.5px] font-semibold text-[#111114] ring-1 ring-[#EAEAEF] tabular-nums transition-all hover:bg-[#F4F4F5] active:scale-[0.98] disabled:opacity-50 cursor-pointer"
                  >
                    <span>+{formatUzs(amt)}</span>
                    <ArrowDownLeft className="h-4 w-4 text-[#059669]" strokeWidth={2.1} />
                  </button>
                ))}
              </div>

              <div className="mt-5 flex w-full items-center gap-2">
                <input
                  type="text"
                  inputMode="numeric"
                  data-testid="topup-custom-input"
                  value={topUpCustomAmount}
                  onChange={(e) => setTopUpCustomAmount(e.target.value.replace(/\D/g, '').slice(0, 9))}
                  placeholder={t('wallet.topup.customPlaceholder')}
                  aria-label={t('wallet.topup.customAria')}
                  className="h-[46px] min-w-0 flex-1 rounded-[14px] bg-white px-3.5 text-[14px] text-[#111114] ring-1 ring-[#EAEAEF] placeholder:text-[#9CA3AF] outline-none tabular-nums"
                />
                <button
                  type="button"
                  data-testid="topup-custom-submit"
                  disabled={topUpBusy || Number(topUpCustomAmount || '0') <= 0}
                  onClick={() => void handleQuickTopUp(Number(topUpCustomAmount || '0'))}
                  className="h-[46px] shrink-0 rounded-[14px] bg-[#111114] px-4 text-[13.5px] font-medium text-white whitespace-nowrap disabled:opacity-40 cursor-pointer"
                >
                  {t('wallet.topup.btn')}
                </button>
              </div>

              {topUpError && (
                <p className="mt-3 text-[12.5px] font-medium text-[#DC2626]">{topUpError}</p>
              )}
            </div>
          )}
        </div>
      </div>

      <div
        aria-hidden={subView !== 'settings'}
        data-testid="wallet-inline-settings-view"
        className={`absolute inset-0 z-[48] flex flex-col bg-[#FAFAFC] transition-all duration-[300ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
          subView === 'settings'
            ? 'translate-x-0 opacity-100 pointer-events-auto'
            : '-translate-x-full opacity-0 pointer-events-none'
        }`}
      >
        <div
          className={`flex items-center justify-between px-4 ${subViewTopInsetClass}`}
        >
          <button
            type="button"
            aria-label={t('common.back')}
            onClick={() => setSubView(null)}
            className="flex h-9 w-9 items-center justify-center rounded-full text-[#111114] hover:bg-black/5 active:scale-95 cursor-pointer"
          >
            <ChevronLeft className="h-[21px] w-[21px]" strokeWidth={2} />
          </button>
          <h2
            data-testid="settings-screen-title"
            className="text-[15.5px] font-semibold tracking-[-0.02em] text-[#111114]"
          >
            {t('settings.title')}
          </h2>
          <div className="w-9" />
        </div>

        <div className="flex flex-1 flex-col justify-between overflow-y-auto px-5 pt-4 pb-10">
          <div className="space-y-4">
            <div
              data-testid="settings-rail-mode-toggle"
              className="rounded-[18px] bg-white p-3.5 ring-1 ring-[#EAEAEF]"
            >
              <div className="flex items-center justify-between gap-2">
                <div>
                  <p className="text-[14px] font-semibold text-[#111114]">{t('settings.rail.title')}</p>
                  <p className="mt-0.5 text-[11.5px] text-[#71717A]">
                    {railMode === 'DEMO'
                      ? t('settings.rail.demoSubtitle')
                      : t('settings.rail.handoffSubtitle')}
                  </p>
                </div>
                {sysPerms?.is_native_android && (
                  <span
                    data-testid="settings-pin-status-badge"
                    className={`shrink-0 rounded-full px-2 py-0.5 text-[10.5px] font-semibold ${
                      sysPerms.pin_set
                        ? 'bg-[#ECFDF5] text-[#059669]'
                        : 'bg-[#FEF3C7] text-[#B45309]'
                    }`}
                  >
                    {sysPerms.pin_set ? t('settings.pin.activeBadge') : t('settings.pin.demoBadge')}
                  </span>
                )}
              </div>
              <div className="mt-2.5 grid grid-cols-2 gap-1.5 rounded-[12px] bg-[#F4F4F6] p-1">
                <button
                  type="button"
                  disabled={railBusy}
                  data-testid="rail-mode-demo-btn"
                  onClick={() => {
                    if (!onChangeRailMode || railMode === 'DEMO') return;
                    setRailBusy(true);
                    setAiActionError(null);
                    void onChangeRailMode('DEMO')
                      .catch((err) => {
                        setAiActionError(
                          err instanceof Error ? err.message : t('err.coreStatus', { status: 400 }),
                        );
                      })
                      .finally(() => setRailBusy(false));
                  }}
                  className={`h-[34px] rounded-[9px] text-[12px] font-semibold transition-all cursor-pointer ${
                    railMode === 'DEMO'
                      ? 'bg-[#111114] text-white shadow-sm'
                      : 'text-[#71717A] hover:text-[#111114]'
                  }`}
                >
                  {t('settings.rail.demoBtn')}
                </button>
                <button
                  type="button"
                  disabled={railBusy}
                  data-testid="rail-mode-handoff-btn"
                  onClick={() => {
                    if (!onChangeRailMode || railMode === 'SMART_HANDOFF') return;
                    setRailBusy(true);
                    setAiActionError(null);
                    void onChangeRailMode('SMART_HANDOFF')
                      .catch((err) => {
                        setAiActionError(
                          err instanceof Error ? err.message : t('err.coreStatus', { status: 400 }),
                        );
                      })
                      .finally(() => setRailBusy(false));
                  }}
                  className={`h-[34px] rounded-[9px] text-[12px] font-semibold transition-all cursor-pointer ${
                    railMode === 'SMART_HANDOFF'
                      ? 'bg-[#111114] text-white shadow-sm'
                      : 'text-[#71717A] hover:text-[#111114]'
                  }`}
                >
                  {t('settings.rail.handoffBtn')}
                </button>
              </div>
            </div>

            {(() => {
              const visibleAiError =
                aiActionError ||
                (aiStatus?.download_state === 'error' ? aiStatus.download_error : null) ||
                (aiStatus?.llm_status === 'failed' ? aiStatus.llm_error : null);
              const isBusyDownloading =
                aiStatus?.download_state === 'downloading' ||
                aiStatus?.download_state === 'verifying' ||
                aiStatus?.download_state === 'extracting';
              const allCatalog = aiStatus?.all_models ?? [];
              const otherModels = allCatalog.filter((m) => m.kind && m.kind !== 'LLM');
              const installedCount = allCatalog.filter((m) => m.downloaded).length;
              const downloadPct =
                aiStatus && aiStatus.total_bytes > 0
                  ? Math.min(100, Math.round((aiStatus.downloaded_bytes / aiStatus.total_bytes) * 100))
                  : 0;
              const speedMbPerSec =
                aiStatus?.download_speed_bps && aiStatus.download_speed_bps > 0
                  ? t('settings.ai.mbSpeed', {
                      speed: (aiStatus.download_speed_bps / 1_048_576).toFixed(1),
                    })
                  : '';

              return (
                <div
                  data-testid="settings-ondevice-ai"
                  className="rounded-[18px] bg-white p-3.5 ring-1 ring-[#EAEAEF]"
                >
                  <div className="flex items-start justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <Cpu className="h-4 w-4 text-[#111114] shrink-0" />
                      <div>
                        <p className="text-[14px] font-semibold text-[#111114]">
                          {t('settings.ai.title')}
                        </p>
                        <p className="text-[11.5px] text-[#71717A]">
                          {aiStatus?.llm_status === 'ready'
                            ? t('settings.ai.activeModel', {
                                model: aiStatus.loaded_model_id ?? 'Qwen3.5',
                              })
                            : aiStatus?.llm_status === 'loading'
                              ? t('settings.ai.loading')
                              : t('settings.ai.installedCount', {
                                  installed: installedCount,
                                  total: allCatalog.length ? ` / ${allCatalog.length}` : '',
                                })}
                        </p>
                      </div>
                    </div>
                    <span
                      className={`shrink-0 rounded-full px-2 py-0.5 text-[10.5px] font-semibold ${
                        aiStatus?.llm_status === 'ready'
                          ? 'bg-[#ECFDF5] text-[#059669]'
                          : 'bg-[#F4F4F6] text-[#52525B]'
                      }`}
                    >
                      {aiStatus?.llm_status === 'ready'
                        ? t('settings.ai.badgeReady')
                        : t('settings.ai.badgeOffline')}
                    </span>
                  </div>

                  {aiStatus && (
                    <div className="mt-2.5 flex flex-wrap items-center gap-1.5 text-[11px] text-[#52525B]">
                      <span className="inline-flex items-center gap-1 rounded-full bg-[#F4F4F6] px-2.5 py-1">
                        <Wifi className="h-3 w-3" />
                        {aiStatus.network_state === 'UNMETERED'
                          ? t('settings.ai.networkWifi')
                          : aiStatus.network_state === 'METERED'
                            ? t('settings.ai.networkMetered')
                            : aiStatus.network_state === 'OFFLINE'
                              ? t('settings.ai.networkOffline')
                              : t('settings.ai.networkGeneric')}
                      </span>
                      {aiStatus.is_native_android && (
                        <span className="inline-flex items-center gap-1 rounded-full bg-[#F4F4F6] px-2.5 py-1 tabular-nums">
                          <HardDrive className="h-3 w-3" />
                          {t('settings.ai.storageFree', {
                            gb: (aiStatus.storage_available_bytes / 1_073_741_824).toFixed(1),
                          })}
                        </span>
                      )}
                      {aiStatus.is_native_android && (
                        <>
                          <span
                            className={`rounded-full px-2 py-0.5 font-medium ${
                              aiStatus.stt_ready ? 'bg-[#ECFDF5] text-[#059669]' : 'bg-[#F4F4F6]'
                            }`}
                          >
                            STT {aiStatus.stt_ready ? '✓' : aiStatus.stt_installed ? '•' : '—'}
                          </span>
                          <span
                            className={`rounded-full px-2 py-0.5 font-medium ${
                              aiStatus.vad_installed ? 'bg-[#ECFDF5] text-[#059669]' : 'bg-[#F4F4F6]'
                            }`}
                          >
                            VAD {aiStatus.vad_installed ? '✓' : '—'}
                          </span>
                          <span
                            className={`rounded-full px-2 py-0.5 font-medium ${
                              aiStatus.speaker_onnx_ready
                                ? 'bg-[#ECFDF5] text-[#059669]'
                                : 'bg-[#F4F4F6]'
                            }`}
                          >
                            {t('settings.ai.voiceChip')}{' '}
                            {aiStatus.speaker_onnx_ready ? '✓' : aiStatus.speaker_onnx_installed ? '•' : '—'}
                          </span>
                          <span
                            className={`rounded-full px-2 py-0.5 font-medium ${
                              aiStatus.ocr_ready ? 'bg-[#ECFDF5] text-[#059669]' : 'bg-[#F4F4F6]'
                            }`}
                          >
                            OCR {aiStatus.ocr_ready ? '✓' : aiStatus.ocr_installed ? '•' : '—'}
                          </span>
                        </>
                      )}
                    </div>
                  )}

                  {aiStatus?.is_native_android ? (
                    <div className="mt-3 space-y-3">
                      {aiStatus.network_state === 'METERED' && (
                        <label className="flex items-center gap-2 text-[11.5px] text-[#52525B] cursor-pointer">
                          <input
                            type="checkbox"
                            checked={allowMeteredDownload}
                            onChange={(e) => setAllowMeteredDownload(e.target.checked)}
                            className="rounded border-[#D4D4D8]"
                          />
                          <span>{t('settings.ai.allowMetered')}</span>
                        </label>
                      )}

                      {isBusyDownloading && (
                        <div className="space-y-1 rounded-[12px] bg-[#F8F8FA] p-2.5 ring-1 ring-[#EAEAEF]">
                          <div className="flex items-center justify-between text-[11px] font-medium text-[#111114]">
                            <span>
                              {aiStatus.queue_total && aiStatus.queue_total > 1
                                ? t('settings.ai.modelProgress', {
                                    index: aiStatus.queue_index ?? 1,
                                    total: aiStatus.queue_total,
                                  })
                                : ''}
                              {aiStatus.download_model_id ?? ''}
                            </span>
                            <span className="tabular-nums">
                              {aiStatus.download_state === 'verifying'
                                ? t('settings.ai.verifying')
                                : aiStatus.download_state === 'extracting'
                                  ? t('settings.ai.extracting')
                                  : `${downloadPct}%`}
                            </span>
                          </div>
                          <div className="h-2 w-full overflow-hidden rounded-full bg-[#EAEAEF]">
                            <div
                              className="h-full rounded-full bg-[#111114] transition-all duration-200"
                              style={{
                                width: `${
                                  aiStatus.download_state === 'verifying' ||
                                  aiStatus.download_state === 'extracting'
                                    ? 100
                                    : downloadPct
                                }%`,
                              }}
                            />
                          </div>
                          <div className="flex items-center justify-between text-[11px] text-[#71717A] tabular-nums">
                            <span>
                              {aiStatus.download_state === 'verifying'
                                ? t('settings.ai.verifyingHint')
                                : aiStatus.download_state === 'extracting'
                                  ? t('settings.ai.extractingHint')
                                  : t('settings.ai.mbPair', {
                                      done: Math.round(aiStatus.downloaded_bytes / 1_048_576),
                                      total: Math.round(aiStatus.total_bytes / 1_048_576),
                                    })}
                            </span>
                            {speedMbPerSec ? <span>{speedMbPerSec}</span> : null}
                          </div>
                        </div>
                      )}

                      <div className="flex flex-wrap gap-2">
                        {isBusyDownloading ? (
                          <button
                            type="button"
                            onClick={() => void cancelAiModelDownloadApi().then(setAiStatus).catch(() => {})}
                            className="h-[36px] rounded-full bg-[#FEF2F2] px-3.5 text-[12px] font-medium text-[#DC2626] cursor-pointer"
                          >
                            {t('settings.ai.cancelInstall')}
                          </button>
                        ) : (
                          <button
                            type="button"
                            disabled={aiActionBusy}
                            data-testid="ai-install-all-btn"
                            onClick={() => {
                              setAiActionError(null);
                              setAiActionBusy(true);
                              void startModelBundleDownloadApi(allowMeteredDownload)
                                .then(setAiStatus)
                                .catch((e) =>
                                  setAiActionError(
                                    e instanceof Error ? e.message : t('settings.ai.errInstallBundle'),
                                  ),
                                )
                                .finally(() => setAiActionBusy(false));
                            }}
                            className="inline-flex h-[36px] items-center gap-1.5 rounded-full bg-[#111114] px-3.5 text-[12px] font-medium text-white disabled:opacity-50 cursor-pointer"
                          >
                            <Download className="h-3.5 w-3.5" />
                            <span>{t('settings.ai.installAll')}</span>
                          </button>
                        )}

                        <button
                          type="button"
                          disabled={modelTestBusy}
                          data-testid="ai-test-all-btn"
                          onClick={() => {
                            setModelTestBusy(true);
                            setAiActionError(null);
                            void testModelsApi('ALL')
                              .then((res) => {
                                setModelTestResults(res.results);
                                setAiStatus(res.ai_status);
                              })
                              .catch((e) =>
                                setAiActionError(
                                  e instanceof Error ? e.message : t('settings.ai.errTestModels'),
                                ),
                              )
                              .finally(() => setModelTestBusy(false));
                          }}
                          className="inline-flex h-[36px] items-center gap-1.5 rounded-full bg-[#F4F4F6] px-3.5 text-[12px] font-medium text-[#111114] disabled:opacity-50 cursor-pointer"
                        >
                          <FlaskConical className="h-3.5 w-3.5" />
                          <span>{modelTestBusy ? t('settings.ai.testing') : t('settings.ai.testAll')}</span>
                        </button>
                      </div>

                      <div className="rounded-[12px] bg-[#F8F8FA] p-2.5 ring-1 ring-[#EAEAEF] space-y-2">
                        <p className="text-[11.5px] font-semibold text-[#111114]">
                          {t('settings.ai.llmTitle')}
                        </p>
                        {aiStatus.available_models.length > 0 && (
                          <div className="flex flex-wrap gap-1.5">
                            {aiStatus.available_models.map((m) => {
                              const isSel = m.id === selectedModelId;
                              const sizeMb = Math.round(m.size_bytes / 1_048_576);
                              const shortTitle = m.id.includes('0.8b')
                                ? 'Qwen3.5 0.8B'
                                : m.id.includes('2b')
                                  ? 'Qwen3.5 2B'
                                  : m.id.includes('1.7b')
                                    ? 'Qwen3 1.7B'
                                    : m.id;
                              return (
                                <button
                                  key={m.id}
                                  type="button"
                                  onClick={() => setSelectedModelId(m.id)}
                                  className={`rounded-full px-2.5 py-1 text-[11px] font-medium transition-colors cursor-pointer ${
                                    isSel
                                      ? 'bg-[#111114] text-white'
                                      : 'bg-white text-[#52525B] ring-1 ring-[#EAEAEF] hover:text-[#111114]'
                                  }`}
                                >
                                  {shortTitle} · {t('settings.ai.mbUnit', { mb: sizeMb })}
                                  {m.downloaded ? ' ✓' : ''}
                                </button>
                              );
                            })}
                          </div>
                        )}
                        <div className="flex flex-wrap gap-1.5">
                          <button
                            type="button"
                            disabled={aiActionBusy || isBusyDownloading}
                            data-testid="ai-download-btn"
                            onClick={() => {
                              setAiActionError(null);
                              setAiActionBusy(true);
                              void startAiModelDownloadApi({
                                model_id: selectedModelId,
                                allow_metered: allowMeteredDownload,
                              })
                                .then(setAiStatus)
                                .catch((e) =>
                                  setAiActionError(
                                    e instanceof Error ? e.message : t('settings.ai.errDownload'),
                                  ),
                                )
                                .finally(() => setAiActionBusy(false));
                            }}
                            className="h-[32px] rounded-full bg-[#111114] px-3 text-[11.5px] font-medium text-white disabled:opacity-50 cursor-pointer"
                          >
                            {aiStatus.available_models.some((m) => m.id === selectedModelId && m.downloaded)
                              ? t('settings.ai.checkFile')
                              : t('settings.ai.downloadLlm')}
                          </button>

                          {aiStatus.llm_status === 'ready' ? (
                            <button
                              type="button"
                              disabled={aiActionBusy}
                              onClick={() => {
                                setAiActionBusy(true);
                                void unloadAiModelApi()
                                  .then(setAiStatus)
                                  .catch(() => {})
                                  .finally(() => setAiActionBusy(false));
                              }}
                              className="h-[32px] rounded-full bg-white px-3 text-[11.5px] font-medium text-[#111114] ring-1 ring-[#EAEAEF] cursor-pointer"
                            >
                              {t('settings.ai.unloadRam')}
                            </button>
                          ) : aiStatus.available_models.some((m) => m.id === selectedModelId && m.downloaded) ? (
                            <button
                              type="button"
                              disabled={aiActionBusy}
                              onClick={() => {
                                setAiActionError(null);
                                setAiActionBusy(true);
                                void loadAiModelApi({ model_id: selectedModelId, kind: 'LLM' })
                                  .then(setAiStatus)
                                  .catch((e) =>
                                    setAiActionError(
                                      e instanceof Error ? e.message : t('settings.ai.errLoadLlm'),
                                    ),
                                  )
                                  .finally(() => setAiActionBusy(false));
                              }}
                              className="h-[32px] rounded-full bg-white px-3 text-[11.5px] font-medium text-[#111114] ring-1 ring-[#EAEAEF] cursor-pointer"
                            >
                              {t('settings.ai.loadRam')}
                            </button>
                          ) : null}

                          {aiStatus.available_models.some((m) => m.id === selectedModelId && m.downloaded) && (
                            <button
                              type="button"
                              disabled={aiActionBusy}
                              aria-label={t('settings.ai.deleteLlmAria')}
                              onClick={() => {
                                setAiActionBusy(true);
                                void deleteModelApi(selectedModelId)
                                  .then(setAiStatus)
                                  .catch(() => {})
                                  .finally(() => setAiActionBusy(false));
                              }}
                              className="inline-flex h-[32px] items-center justify-center rounded-full bg-white px-2.5 text-[#DC2626] ring-1 ring-[#EAEAEF] cursor-pointer"
                            >
                              <Trash2 className="h-3.5 w-3.5" />
                            </button>
                          )}
                        </div>
                      </div>

                      {otherModels.length > 0 && (
                        <div className="space-y-1.5">
                          <p className="text-[11.5px] font-semibold text-[#111114]">
                            {t('settings.ai.onnxTitle')}
                          </p>
                          <div className="divide-y divide-[#F1F1F4] rounded-[12px] bg-[#F8F8FA] px-2.5 ring-1 ring-[#EAEAEF]">
                            {otherModels.map((m) => {
                              const sizeLabel =
                                m.size_bytes >= 1_048_576
                                  ? t('settings.ai.mbUnit', {
                                      mb: (m.size_bytes / 1_048_576).toFixed(1),
                                    })
                                  : t('settings.ai.kbUnit', {
                                      kb: Math.round(m.size_bytes / 1024),
                                    });
                              const kindLabel =
                                m.kind === 'STT'
                                  ? t('settings.ai.kindStt')
                                  : m.kind === 'VAD'
                                    ? t('settings.ai.kindVad')
                                    : m.kind === 'SPEAKER_EMBEDDING'
                                      ? t('settings.ai.kindSpeaker')
                                      : m.kind === 'OCR_DET'
                                        ? t('settings.ai.kindOcrDet')
                                        : m.kind === 'OCR_REC'
                                          ? t('settings.ai.kindOcrRec')
                                          : m.kind;
                              return (
                                <div key={m.id} className="flex items-center justify-between gap-2 py-2">
                                  <div className="min-w-0 flex-1">
                                    <p className="truncate text-[11.5px] font-medium text-[#111114]">
                                      {kindLabel} · {sizeLabel}
                                    </p>
                                    <p className="truncate text-[10.5px] text-[#71717A]">
                                      {m.id}{' '}
                                      {m.loaded
                                        ? t('settings.ai.statusLoaded')
                                        : m.downloaded
                                          ? t('settings.ai.statusDownloaded')
                                          : t('settings.ai.statusMissing')}
                                    </p>
                                  </div>
                                  <div className="flex shrink-0 items-center gap-1">
                                    {!m.downloaded ? (
                                      <button
                                        type="button"
                                        disabled={aiActionBusy || isBusyDownloading}
                                        onClick={() => {
                                          setAiActionError(null);
                                          setAiActionBusy(true);
                                          void startAiModelDownloadApi({
                                            model_id: m.id,
                                            allow_metered: allowMeteredDownload,
                                          })
                                            .then(setAiStatus)
                                            .catch((e) =>
                                              setAiActionError(
                                                e instanceof Error ? e.message : t('settings.ai.errDownload'),
                                              ),
                                            )
                                            .finally(() => setAiActionBusy(false));
                                        }}
                                        className="h-[28px] rounded-full bg-[#111114] px-2.5 text-[10.5px] font-medium text-white disabled:opacity-50 cursor-pointer"
                                      >
                                        {t('settings.ai.downloadBtn')}
                                      </button>
                                    ) : (
                                      <>
                                        {!m.loaded && (
                                          <button
                                            type="button"
                                            disabled={aiActionBusy}
                                            onClick={() => {
                                              setAiActionError(null);
                                              setAiActionBusy(true);
                                              void loadAiModelApi({ model_id: m.id, kind: m.kind })
                                                .then(setAiStatus)
                                                .catch((e) =>
                                                  setAiActionError(
                                                    e instanceof Error
                                                      ? e.message
                                                      : t('settings.ai.errActivate'),
                                                  ),
                                                )
                                                .finally(() => setAiActionBusy(false));
                                            }}
                                            className="h-[28px] rounded-full bg-white px-2.5 text-[10.5px] font-medium text-[#111114] ring-1 ring-[#EAEAEF] cursor-pointer"
                                          >
                                            {t('settings.ai.enableBtn')}
                                          </button>
                                        )}
                                        <button
                                          type="button"
                                          disabled={aiActionBusy}
                                          aria-label={t('settings.ai.deleteModelAria', { id: m.id })}
                                          onClick={() => {
                                            setAiActionBusy(true);
                                            void deleteModelApi(m.id)
                                              .then(setAiStatus)
                                              .catch(() => {})
                                              .finally(() => setAiActionBusy(false));
                                          }}
                                          className="inline-flex h-[28px] w-[28px] items-center justify-center rounded-full bg-white text-[#DC2626] ring-1 ring-[#EAEAEF] cursor-pointer"
                                        >
                                          <Trash2 className="h-3 w-3" />
                                        </button>
                                      </>
                                    )}
                                  </div>
                                </div>
                              );
                            })}
                          </div>
                        </div>
                      )}

                      {modelTestResults && modelTestResults.length > 0 && (
                        <div className="rounded-[12px] bg-[#F8F8FA] p-2.5 ring-1 ring-[#EAEAEF] space-y-1">
                          <p className="text-[11px] font-semibold text-[#111114]">
                            {t('settings.ai.diagnosticsTitle')}
                          </p>
                          {modelTestResults.map((r) => (
                            <div key={r.kind} className="flex items-start justify-between gap-2 text-[11px]">
                              <span className={r.ok ? 'text-[#059669] font-medium' : 'text-[#DC2626] font-medium'}>
                                {r.ok ? '✓' : '✕'} {r.kind}: {r.details}
                              </span>
                            </div>
                          ))}
                        </div>
                      )}
                    </div>
                  ) : (
                    <p className="mt-2 text-[11.5px] text-[#71717A]">
                      {t('settings.ai.desktopHint')}
                    </p>
                  )}

                  {visibleAiError && (
                    <div className="mt-2.5 rounded-[12px] bg-[#FEF2F2] p-2.5 ring-1 ring-[#FECACA]">
                      <p className="text-[11.5px] font-medium text-[#DC2626]">{visibleAiError}</p>
                      {aiStatus?.is_native_android && aiStatus.network_state === 'METERED' && !allowMeteredDownload && (
                        <button
                          type="button"
                          onClick={() => {
                            setAllowMeteredDownload(true);
                            setAiActionError(null);
                            setAiActionBusy(true);
                            void startModelBundleDownloadApi(true)
                              .then(setAiStatus)
                              .catch((e) =>
                                setAiActionError(
                                  e instanceof Error ? e.message : t('settings.ai.errDownload'),
                                ),
                              )
                              .finally(() => setAiActionBusy(false));
                          }}
                          className="mt-1.5 h-[28px] rounded-full bg-[#DC2626] px-3 text-[11px] font-medium text-white cursor-pointer"
                        >
                          {t('settings.ai.allowMeteredRetry')}
                        </button>
                      )}
                    </div>
                  )}
                </div>
              );
            })()}

            <div
              data-testid="settings-language"
              className="rounded-[18px] bg-white p-3.5 ring-1 ring-[#EAEAEF] flex items-center justify-between gap-2"
            >
              <p className="text-[14px] font-semibold text-[#111114]">
                {t('settings.language.title')}
              </p>
              <div className="flex gap-1.5">
                {(['ru', 'uz'] as const).map((lang) => (
                  <button
                    key={lang}
                    type="button"
                    data-testid={`settings-lang-${lang}`}
                    onClick={() => setUiLocale(lang)}
                    className={`h-[30px] rounded-full px-3 text-[11.5px] font-medium cursor-pointer ${
                      locale === lang
                        ? 'bg-[#111114] text-white'
                        : 'bg-[#F4F4F6] text-[#52525B]'
                    }`}
                  >
                    {t(lang === 'ru' ? 'settings.language.ru' : 'settings.language.uz')}
                  </button>
                ))}
              </div>
            </div>

            <div
              data-testid="settings-notifications-capture"
              className="rounded-[18px] bg-white p-3.5 ring-1 ring-[#EAEAEF] space-y-2.5"
            >
              <div className="flex items-start justify-between gap-2">
                <div className="flex items-center gap-2">
                  <Bell className="h-4 w-4 text-[#111114] shrink-0" />
                  <div>
                    <p className="text-[14px] font-semibold text-[#111114]">
                      {t('wallet.notif.title')}
                    </p>
                    <p className="text-[11.5px] text-[#71717A]">
                      {t('wallet.notif.subtitle')}
                    </p>
                  </div>
                </div>
                <span
                  className={`shrink-0 rounded-full px-2 py-0.5 text-[10.5px] font-semibold ${
                    sysPerms?.notification_access_granted
                      ? 'bg-[#ECFDF5] text-[#059669]'
                      : 'bg-[#FEF3C7] text-[#B45309]'
                  }`}
                >
                  {sysPerms?.notification_access_granted ? t('wallet.notif.granted') : t('wallet.notif.needed')}
                </span>
              </div>

              {sysPerms && (
                <>
                  <div className="flex flex-wrap gap-1.5 text-[11px]">
                    <span
                      className={`rounded-full px-2.5 py-1 ${
                        sysPerms.battery_optimization_ignored
                          ? 'bg-[#ECFDF5] text-[#059669]'
                          : 'bg-[#F4F4F6] text-[#52525B]'
                      }`}
                    >
                      {sysPerms.battery_optimization_ignored
                        ? t('wallet.notif.bgUnlimited')
                        : t('wallet.notif.bgLimited')}
                    </span>
                    <span className="rounded-full bg-[#F4F4F6] px-2.5 py-1 text-[#52525B]">
                      {t('wallet.notif.deviceVendor', { vendor: sysPerms.oem_vendor })}
                    </span>
                  </div>

                  {sysPerms.is_native_android && (
                    <>
                      <label className="flex items-center justify-between gap-2 rounded-[12px] bg-[#F8F8FA] px-3 py-2 text-[12px] text-[#111114] ring-1 ring-[#EAEAEF] cursor-pointer">
                        <span>{t('wallet.notif.captureAll')}</span>
                        <input
                          type="checkbox"
                          checked={sysPerms.capture_all_apps}
                          onChange={(e) => {
                            const nextVal = e.target.checked;
                            void setCaptureAllAppsApi(nextVal)
                              .then((res) => setSysPerms(res.permissions))
                              .catch(() => {});
                          }}
                          className="rounded border-[#D4D4D8]"
                        />
                      </label>

                      <div className="flex flex-wrap gap-1.5">
                        <button
                          type="button"
                          onClick={() =>
                            void openNotificationAccessApi()
                              .then((res) => setSysPerms(res.permissions))
                              .catch(() => {})
                          }
                          className="h-[32px] rounded-full bg-[#111114] px-3 text-[11.5px] font-medium text-white cursor-pointer"
                        >
                          {t('wallet.notif.openAccess')}
                        </button>
                        {sysPerms.pin_set === false && (
                          <button
                            type="button"
                            data-testid="settings-set-pin-btn"
                            onClick={() => void requestPinSetupApi().catch(() => {})}
                            className="h-[32px] rounded-full bg-[#7000FF] px-3 text-[11.5px] font-medium text-white cursor-pointer"
                          >
                            {t('settings.pin.set')}
                          </button>
                        )}
                        <button
                          type="button"
                          onClick={() =>
                            void openBatterySettingsApi()
                              .then((res) => setSysPerms(res.permissions))
                              .catch(() => {})
                          }
                          className="h-[32px] rounded-full bg-[#F4F4F6] px-3 text-[11.5px] font-medium text-[#111114] cursor-pointer"
                        >
                          {t('wallet.notif.batteryBtn')}
                        </button>
                        <button
                          type="button"
                          onClick={() =>
                            void openAutostartSettingsApi()
                              .then((res) => setSysPerms(res.permissions))
                              .catch(() => {})
                          }
                          className="h-[32px] rounded-full bg-[#F4F4F6] px-3 text-[11.5px] font-medium text-[#111114] cursor-pointer"
                        >
                          {t('wallet.notif.autostartBtn')}
                        </button>
                      </div>
                    </>
                  )}

                  <div className="flex flex-col gap-1">
                    <div className="flex items-center gap-2">
                      <button
                        type="button"
                        disabled={notifBusy}
                        data-testid="notif-test-ingest-btn"
                        onClick={() => {
                          setNotifBusy(true);
                          setNotifNotice(null);
                          void testNotificationIngestApi()
                            .then((res) => {
                              setSysPerms(res.permissions);
                              if (!res.dry_run && res.persisted !== false) {
                                onWalletStateSync?.(res.state);
                              }
                              if (res.ok && typeof res.parsed_amount_tiyin === 'number') {
                                const tiyin = res.parsed_amount_tiyin;
                                const whole = Math.floor(tiyin / 100);
                                const frac = Math.abs(tiyin % 100);
                                const formattedAmount =
                                  frac > 0
                                    ? `${formatUzs(whole).replace(/\s*(сум|so‘m)$/i, '')},${String(frac).padStart(2, '0')} ${t('common.sum')}`
                                    : formatUzs(whole);
                                const senderTitle = res.title || 'SMS';
                                if (res.direction === 'INFLOW' || res.outcome_code === 'PARSER_TEST_INFLOW') {
                                  setNotifNotice(
                                    t('wallet.notif.testDryRunInflow', {
                                      amount: formattedAmount,
                                      title: senderTitle,
                                    }),
                                  );
                                } else {
                                  setNotifNotice(
                                    t('wallet.notif.testDryRunOutflow', {
                                      amount: formattedAmount,
                                      title: senderTitle,
                                    }),
                                  );
                                }
                              } else {
                                setNotifNotice(t('wallet.notif.testDryRunFiltered'));
                              }
                            })
                            .catch((e) =>
                              setNotifNotice(
                                e instanceof Error ? e.message : t('wallet.notif.testSmsErr'),
                              ),
                            )
                            .finally(() => setNotifBusy(false));
                        }}
                        className="h-[32px] rounded-full bg-[#F4F4F6] px-3 text-[11.5px] font-medium text-[#111114] cursor-pointer"
                      >
                        {notifBusy ? t('wallet.notif.testSmsBusy') : t('wallet.notif.testSmsBtn')}
                      </button>
                    </div>
                    <p className="text-[10.5px] text-[#71717A]">{t('wallet.notif.testSmsHint')}</p>
                  </div>

                  {notifNotice && (
                    <p
                      data-testid="notif-test-notice"
                      className="text-[11.5px] font-medium text-[#059669]"
                    >
                      {notifNotice}
                    </p>
                  )}

                  {sysPerms.recent_notifications.length > 0 && (
                    <div className="space-y-1 rounded-[12px] bg-[#F8F8FA] p-2.5 ring-1 ring-[#EAEAEF]">
                      <p className="text-[11px] font-semibold text-[#111114]">
                        {t('wallet.notif.recentTitle')}
                      </p>
                      {sysPerms.recent_notifications.slice(0, 4).map((ev) => {
                        const outcomeKey = `wallet.notif.outcome.${ev.outcome}` as Parameters<typeof t>[0];
                        const localizedOutcome = (
                          [
                            'PARSER_TEST_DRY_RUN',
                            'PARSER_TEST_FILTERED',
                            'PARSER_TEST_OUTFLOW',
                            'PARSER_TEST_INFLOW',
                            'EXPENSE',
                            'INFLOW',
                            'RECONCILED',
                            'INCOMING_BILL',
                            'REVIEW_QUEUED',
                          ].includes(ev.outcome)
                            ? t(outcomeKey)
                            : ev.outcome
                        );
                        const localizedMasked = ev.masked_text.replaceAll(
                          '[СКРЫТО]',
                          t('wallet.notif.hiddenBalance'),
                        );
                        return (
                          <div key={ev.id} className="text-[10.5px] text-[#52525B]">
                            <span className="font-semibold text-[#111114]">{ev.title}</span> ({localizedOutcome}):{' '}
                            {localizedMasked}
                          </div>
                        );
                      })}
                    </div>
                  )}
                </>
              )}
            </div>

            <div
              data-testid="settings-speaker-biometrics"
              className="rounded-[18px] bg-white p-3.5 ring-1 ring-[#EAEAEF] space-y-2.5"
            >
              <div className="flex items-start justify-between gap-2">
                <div className="flex items-center gap-2">
                  <Mic className="h-4 w-4 text-[#111114] shrink-0" />
                  <div>
                    <p
                      data-testid="settings-voice-title"
                      className="text-[14px] font-semibold text-[#111114]"
                    >
                      {t('settings.voice.title')}
                    </p>
                    <p className="text-[11.5px] text-[#71717A]">
                      {speakerStatus?.enrolled
                        ? t('settings.voice.enrolled', {
                            model: speakerStatus.profile?.model_id ?? 'CAM++',
                          })
                        : t('settings.voice.notEnrolled')}
                    </p>
                  </div>
                </div>
                <span
                  className={`shrink-0 rounded-full px-2 py-0.5 text-[10.5px] font-semibold ${
                    speakerStatus?.onnx_ready
                      ? 'bg-[#ECFDF5] text-[#059669]'
                      : 'bg-[#F4F4F6] text-[#52525B]'
                  }`}
                >
                  {speakerStatus?.onnx_ready
                    ? t('settings.voice.badgeOnnx')
                    : t('settings.voice.badgeBasic')}
                </span>
              </div>

              {isNativeAndroid && (
                <div className="flex flex-wrap gap-1.5">
                  <button
                    type="button"
                    disabled={speakerBusy}
                    onClick={() => {
                      setSpeakerBusy(true);
                      setSpeakerNotice(t('settings.voice.promptSpeak'));
                      void enrollSpeakerSampleApi()
                        .then((res) => {
                          setSpeakerStatus(res.speaker);
                          setSpeakerSamplesCollected(res.samples_collected);
                          if (typeof res.samples_required === 'number' && res.samples_required > 0) {
                            setSpeakerSamplesRequired(res.samples_required);
                          }
                          setSpeakerNotice(
                            t('settings.voice.sampleSaved', {
                              collected: res.samples_collected,
                              required: res.samples_required,
                              mode: res.is_neural_onnx ? 'ONNX' : t('settings.voice.modeHeuristic'),
                            }),
                          );
                        })
                        .catch((e) =>
                          setSpeakerNotice(
                            e instanceof Error ? e.message : t('settings.voice.errRecord'),
                          ),
                        )
                        .finally(() => setSpeakerBusy(false));
                    }}
                    className="h-[32px] rounded-full bg-[#111114] px-3 text-[11.5px] font-medium text-white disabled:opacity-50 cursor-pointer"
                  >
                    {t('settings.voice.recordBtn', {
                      collected: speakerSamplesCollected,
                      required: speakerSamplesRequired,
                    })}
                  </button>

                  {speakerSamplesCollected >= speakerSamplesRequired && (
                    <button
                      type="button"
                      disabled={speakerBusy}
                      onClick={() => {
                        setSpeakerBusy(true);
                        void finishSpeakerEnrollApi()
                          .then((res) => {
                            setSpeakerStatus(res.speaker);
                            setSpeakerNotice(t('settings.voice.profileSaved'));
                          })
                          .catch((e) =>
                            setSpeakerNotice(
                              e instanceof Error ? e.message : t('settings.voice.errNeedMore'),
                            ),
                          )
                          .finally(() => setSpeakerBusy(false));
                      }}
                      className="h-[32px] rounded-full bg-[#ECFDF5] px-3 text-[11.5px] font-medium text-[#059669] cursor-pointer"
                    >
                      {t('settings.voice.saveProfileBtn')}
                    </button>
                  )}

                  {speakerStatus?.enrolled && (
                    <>
                      <button
                        type="button"
                        disabled={speakerBusy}
                        onClick={() => {
                          setSpeakerBusy(true);
                          setSpeakerNotice(t('settings.voice.promptVerify'));
                          void verifySpeakerVoiceApi()
                            .then((res) => {
                              const decisionMap: Record<string, Parameters<typeof t>[0]> = {
                                OWNER: 'settings.voice.decision.OWNER',
                                NOT_OWNER: 'settings.voice.decision.NOT_OWNER',
                                NO_PROFILE: 'settings.voice.decision.NO_PROFILE',
                                MODEL_MISMATCH: 'settings.voice.decision.MODEL_MISMATCH',
                              };
                              const decKey = decisionMap[res.decision];
                              setSpeakerNotice(
                                t('settings.voice.verifyResult', {
                                  decision: decKey ? t(decKey) : res.decision,
                                  score: (res.score * 100).toFixed(0),
                                }),
                              );
                            })
                            .catch((e) =>
                              setSpeakerNotice(
                                e instanceof Error ? e.message : t('settings.voice.errVerify'),
                              ),
                            )
                            .finally(() => setSpeakerBusy(false));
                        }}
                        className="h-[32px] rounded-full bg-[#F4F4F6] px-3 text-[11.5px] font-medium text-[#111114] cursor-pointer"
                      >
                        {t('settings.voice.verifyBtn')}
                      </button>
                      <button
                        type="button"
                        disabled={speakerBusy}
                        onClick={() => {
                          setSpeakerBusy(true);
                          void deleteSpeakerProfileApi()
                            .then((res) => {
                              setSpeakerStatus(res.speaker);
                              setSpeakerSamplesCollected(0);
                              setSpeakerNotice(t('settings.voice.profileDeleted'));
                            })
                            .catch(() => {})
                            .finally(() => setSpeakerBusy(false));
                        }}
                        className="h-[32px] rounded-full bg-[#FEF2F2] px-3 text-[11.5px] font-medium text-[#DC2626] cursor-pointer"
                      >
                        {t('settings.voice.resetBtn')}
                      </button>
                    </>
                  )}
                </div>
              )}

              {speakerNotice && (
                <p className="text-[11.5px] font-medium text-[#52525B]">{speakerNotice}</p>
              )}
            </div>

            <div
              data-testid="settings-cloud-ai"
              className="rounded-[18px] bg-white p-3.5 ring-1 ring-[#EAEAEF]"
            >
              <div className="flex items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <KeyRound className="h-4 w-4 text-[#111114] shrink-0" />
                  <div>
                    <p className="text-[14px] font-semibold text-[#111114]">
                      {t('settings.cloud.title')}
                    </p>
                    <p className="text-[11.5px] text-[#71717A]">
                      {aiStatus?.cloud_configured
                        ? t('settings.cloud.configured', { masked: aiStatus.cloud_key_masked })
                        : t('settings.cloud.notConfigured')}
                    </p>
                  </div>
                </div>
              </div>

              <div className="mt-2.5 space-y-2">
                <input
                  type="password"
                  data-testid="cloud-ai-key-input"
                  value={cloudKeyInput}
                  onChange={(e) => setCloudKeyInput(e.target.value)}
                  placeholder={t('settings.cloud.keyPlaceholder')}
                  aria-label={t('settings.cloud.keyAria')}
                  className="h-[40px] w-full rounded-[12px] bg-[#F8F8FA] px-3 text-[12.5px] text-[#111114] ring-1 ring-[#EAEAEF] placeholder:text-[#9CA3AF] outline-none"
                />
                <div className="grid grid-cols-2 gap-2">
                  <input
                    type="text"
                    value={cloudBaseUrlInput}
                    onChange={(e) => setCloudBaseUrlInput(e.target.value)}
                    placeholder="https://coarena.ai/api/v1"
                    aria-label="Cloud Base URL"
                    className="h-[36px] min-w-0 rounded-[10px] bg-[#F8F8FA] px-2.5 text-[11.5px] text-[#111114] ring-1 ring-[#EAEAEF] outline-none"
                  />
                  <input
                    type="text"
                    value={cloudModelInput}
                    onChange={(e) => setCloudModelInput(e.target.value)}
                    placeholder="gemini-3-8-flash"
                    aria-label="Cloud Model"
                    className="h-[36px] min-w-0 rounded-[10px] bg-[#F8F8FA] px-2.5 text-[11.5px] text-[#111114] ring-1 ring-[#EAEAEF] outline-none"
                  />
                </div>
                <label className="flex items-start gap-2.5 rounded-[12px] bg-[#F8F8FA] p-2.5 ring-1 ring-[#EAEAEF] cursor-pointer">
                  <input
                    type="checkbox"
                    data-testid="cloud-ai-consent-checkbox"
                    checked={cloudConsentEnabled}
                    onChange={(e) => setCloudConsentEnabled(e.target.checked)}
                    className="mt-0.5 h-4 w-4 accent-[#111114]"
                  />
                  <span className="min-w-0">
                    <span className="block text-[12px] font-medium text-[#111114]">
                      {t('settings.cloud.consentLabel')}
                    </span>
                    <span className="block text-[11px] text-[#71717A]">
                      {t('settings.cloud.consentHint')}
                    </span>
                  </span>
                </label>
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    disabled={aiActionBusy}
                    data-testid="cloud-ai-save-btn"
                    onClick={() => {
                      setAiActionError(null);
                      setCloudSavedNotice(null);
                      setAiActionBusy(true);
                      void saveCloudAiConfigApi({
                        ...(cloudKeyInput.trim() ? { api_key: cloudKeyInput.trim() } : {}),
                        base_url: cloudBaseUrlInput.trim(),
                        model: cloudModelInput.trim(),
                        consent_enabled: cloudConsentEnabled,
                      })
                        .then((next) => {
                          setAiStatus(next);
                          setCloudKeyInput('');
                          setCloudSavedNotice(t('settings.cloud.savedNotice'));
                        })
                        .catch((e) =>
                          setAiActionError(
                            e instanceof Error ? e.message : t('settings.cloud.errSave'),
                          ),
                        )
                        .finally(() => setAiActionBusy(false));
                    }}
                    className="h-[36px] rounded-full bg-[#111114] px-4 text-[12px] font-medium text-white cursor-pointer"
                  >
                    {t('common.save')}
                  </button>
                  {aiStatus?.cloud_configured && (
                    <button
                      type="button"
                      disabled={aiActionBusy}
                      onClick={() => {
                        setCloudSavedNotice(null);
                        setAiActionBusy(true);
                        void saveCloudAiConfigApi({ api_key: '' })
                          .then((next) => {
                            setAiStatus(next);
                            setCloudKeyInput('');
                            setCloudSavedNotice(t('settings.cloud.keyDeleted'));
                          })
                          .catch(() => {})
                          .finally(() => setAiActionBusy(false));
                      }}
                      className="h-[36px] rounded-full bg-[#F4F4F6] px-3.5 text-[12px] font-medium text-[#52525B] cursor-pointer"
                    >
                      {t('settings.cloud.clearBtn')}
                    </button>
                  )}
                </div>
                {cloudSavedNotice && (
                  <p className="text-[11.5px] font-medium text-[#059669]">{cloudSavedNotice}</p>
                )}
              </div>
            </div>

            <div className="divide-y divide-[#EAEAEF] rounded-[18px] bg-white px-3.5 ring-1 ring-[#EAEAEF]">
              <div className="flex items-center justify-between py-3">
                <div className="flex items-center gap-2.5">
                  <ShieldCheck className="h-4 w-4 text-[#059669]" />
                  <div>
                    <p className="text-[13.5px] font-medium text-[#111114]">ArgonCore SQLCipher</p>
                    <p className="text-[11.5px] text-[#71717A]">
                      {isNativeAndroid
                        ? t('settings.sec.keystoreAndroid')
                        : t('settings.sec.keystoreDesktop')}
                    </p>
                  </div>
                </div>
                <span className="text-[12px] font-medium text-[#059669]">{t('settings.sec.active')}</span>
              </div>

              <div className="flex items-center justify-between py-3">
                <div>
                  <p className="text-[13.5px] font-medium text-[#111114]">{t('settings.sec.contextTitle')}</p>
                  <p className="text-[11.5px] text-[#71717A]">{t('settings.sec.contextSubtitle')}</p>
                </div>
                <span
                  className={`text-[12px] font-medium ${
                    privacyContextShared ? 'text-[#D97706]' : 'text-[#059669]'
                  }`}
                >
                  {privacyContextShared ? t('settings.sec.on') : t('settings.sec.hidden')}
                </span>
              </div>

              <div className="flex items-center justify-between py-3">
                <div>
                  <p className="text-[13.5px] font-medium text-[#111114]">{t('settings.sec.cardsTitle')}</p>
                  <p className="text-[11.5px] text-[#71717A]">
                    {cards.map((c) => `${c.label} ••${c.last4}`).join(', ')}
                  </p>
                </div>
                <span className="text-[13px] font-semibold text-[#111114] tabular-nums">
                  {cards.length}
                </span>
              </div>

              <button
                type="button"
                onClick={handleToggleAudio}
                className="flex w-full items-center justify-between py-3 text-left cursor-pointer"
              >
                <div className="flex items-center gap-2.5">
                  {audioMuted ? (
                    <VolumeX className="h-4 w-4 text-[#71717A]" />
                  ) : (
                    <Volume2 className="h-4 w-4 text-[#111114]" />
                  )}
                  <div>
                    <p className="text-[13.5px] font-medium text-[#111114]">{t('settings.sec.soundTitle')}</p>
                    <p className="text-[11.5px] text-[#71717A]">{t('settings.sec.soundSubtitle')}</p>
                  </div>
                </div>
                <span className="text-[12px] font-semibold text-[#111114]">
                  {audioMuted ? t('settings.sec.off') : t('settings.sec.on')}
                </span>
              </button>
            </div>
          </div>

          <div className="mt-6 flex flex-col gap-2.5">
            <button
              type="button"
              onClick={() => {
                setSubView(null);
                onOpenAddCard();
              }}
              className="flex h-[46px] w-full items-center justify-center gap-2 rounded-full bg-white text-[14px] font-medium text-[#111114] ring-1 ring-[#EAEAEF] transition-transform active:scale-[0.98] cursor-pointer"
            >
              <Plus className="h-4 w-4" strokeWidth={2} />
              <span>{t('settings.action.addCard')}</span>
            </button>

            <button
              type="button"
              onClick={() => {
                setSubView(null);
                onReplayOnboarding();
              }}
              className="flex h-[48px] w-full items-center justify-center gap-2 rounded-full bg-[#111114] text-[14px] font-medium text-white transition-transform active:scale-[0.98] cursor-pointer"
            >
              <RotateCcw className="h-4 w-4" strokeWidth={2} />
              <span>{t('settings.action.replayOnboarding')}</span>
            </button>
          </div>
        </div>
      </div>

      {undoDeleteCard && (
        <div
          data-testid="wallet-undo-delete-toast"
          className="absolute inset-x-4 bottom-[96px] z-[60] flex items-center justify-between gap-3 rounded-full bg-[#111114] px-4 py-2.5 text-[12.5px] text-white shadow-xl"
        >
          <span>{t('card.details.deleted', { last4: undoDeleteCard.last4 })}</span>
          <button
            type="button"
            onClick={handleUndoCardDelete}
            className="font-semibold text-[#F3DC8B] cursor-pointer"
          >
            {t('card.details.undoDelete')}
          </button>
        </div>
      )}

      {cardDetailsOpen && pendingDeleteCardId !== activeCard.id && (
        <div
          data-testid="card-details-modal"
          className="absolute inset-0 z-[55] flex items-end justify-center bg-black/50 p-3"
          onClick={() => setCardDetailsOpen(false)}
        >
          <div
            className="max-h-[86%] w-full max-w-[390px] overflow-y-auto rounded-[26px] bg-white p-5 shadow-2xl"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-center justify-between">
              <h2 className="text-[16px] font-semibold text-[#111114]">
                {t('card.details.title')}
              </h2>
              <button
                type="button"
                aria-label={t('common.close')}
                onClick={() => setCardDetailsOpen(false)}
                className="flex h-8 w-8 items-center justify-center rounded-full bg-[#F4F4F6] text-[#111114] cursor-pointer"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <button
              type="button"
              data-testid="card-details-flip-btn"
              onClick={() => setCardDetailsFlipped((f) => !f)}
              className="mt-3.5 block w-full text-left cursor-pointer"
            >
              {cardDetailsFlipped ? (
                <div className="flex aspect-[1.586/1] w-full flex-col justify-between rounded-[20px] bg-[#18181B] p-4 text-white">
                  <div className="h-7 w-full rounded bg-black/60" />
                  <div className="flex flex-col gap-1 text-[12px]">
                    <div className="flex justify-between">
                      <span className="text-white/60">{t('card.details.network')}</span>
                      <span className="font-semibold uppercase">{activeCard.network}</span>
                    </div>
                    <div className="flex justify-between">
                      <span className="text-white/60">{t('card.details.issuer')}</span>
                      <span className="font-semibold">{activeCard.label || t('card.details.issuerUnknown')}</span>
                    </div>
                    {activeCard.expiryYm && (
                      <div className="flex justify-between">
                        <span className="text-white/60">{t('card.details.expiry')}</span>
                        <span className="font-semibold tabular-nums">{activeCard.expiryYm}</span>
                      </div>
                    )}
                  </div>
                  <p className="text-center text-[10.5px] text-white/60">{t('card.details.flip')}</p>
                </div>
              ) : (
                <RealBankCard bankId={activeCard.bankId} last4={activeCard.last4} showLast4 className="w-full" />
              )}
            </button>

            <div className="mt-3 rounded-[14px] bg-[#FAFAFC] px-3 py-2.5 text-[12px]">
              <div className="flex justify-between">
                <span className="text-[#71717A]">{t('card.details.balanceSource')}</span>
                <span className="font-medium text-[#111114]">{cardBalanceSourceLabel(activeCard.balanceSource)}</span>
              </div>
              <div className="mt-1 flex justify-between">
                <span className="text-[#71717A]">{t('card.details.network')}</span>
                <span className="font-medium uppercase text-[#111114]">{activeCard.network}</span>
              </div>
            </div>

            <div className="mt-3 flex items-center gap-2">
              <input
                type="text"
                data-testid="card-rename-input"
                value={cardRenameInput}
                maxLength={48}
                onChange={(e) => setCardRenameInput(e.target.value)}
                placeholder={t('card.details.renamePlaceholder')}
                aria-label={t('card.details.rename')}
                className="h-[38px] min-w-0 flex-1 rounded-[12px] bg-[#FAFAFC] px-3 text-[13px] text-[#111114] ring-1 ring-[#E4E4E7] outline-none"
              />
              <button
                type="button"
                disabled={cardDetailsBusy}
                data-testid="card-rename-save-btn"
                onClick={() => void handleRenameCard()}
                className="h-[38px] rounded-[12px] bg-[#111114] px-3.5 text-[12.5px] font-medium text-white cursor-pointer disabled:opacity-50"
              >
                {t('card.details.saveName')}
              </button>
            </div>

            {cardDetailsNotice && (
              <p className="mt-2 rounded-[10px] bg-[#ECFDF5] px-3 py-1.5 text-[11.5px] text-[#047857]">
                {cardDetailsNotice}
              </p>
            )}
            {cardDetailsError && (
              <p className="mt-2 rounded-[10px] bg-[#FEF2F2] px-3 py-1.5 text-[11.5px] text-[#B91C1C]">
                {cardDetailsError}
              </p>
            )}

            <div className="mt-3 grid grid-cols-2 gap-2">
              <button
                type="button"
                disabled={cardDetailsBusy || activeCard.isDefault}
                data-testid="card-set-default-btn"
                onClick={() => void handleSetDefaultCard()}
                className="h-[38px] rounded-[12px] bg-[#F4F4F6] text-[12px] font-medium text-[#111114] cursor-pointer disabled:opacity-50"
              >
                {activeCard.isDefault ? t('card.details.isDefault') : t('card.details.setDefault')}
              </button>
              <button
                type="button"
                disabled={cardDetailsBusy}
                data-testid="card-refresh-btn"
                onClick={() => void handleRefreshCardInfo()}
                className="inline-flex h-[38px] items-center justify-center gap-1.5 rounded-[12px] bg-[#F4F4F6] text-[12px] font-medium text-[#111114] cursor-pointer disabled:opacity-50"
              >
                <RefreshCw className="h-3.5 w-3.5" />
                <span>{t('card.details.refresh')}</span>
              </button>
              <button
                type="button"
                onClick={() => {
                  setCardDetailsOpen(false);
                  onOpenTransactions(false, activeCard.id);
                }}
                className="h-[38px] rounded-[12px] bg-[#F4F4F6] text-[12px] font-medium text-[#111114] cursor-pointer"
              >
                {t('card.details.viewTx')}
              </button>
              <button
                type="button"
                onClick={() => {
                  setCardDetailsOpen(false);
                  onOpenAnalytics?.(activeCard.id);
                }}
                className="h-[38px] rounded-[12px] bg-[#F4F4F6] text-[12px] font-medium text-[#111114] cursor-pointer"
              >
                {t('card.details.viewAnalytics')}
              </button>
            </div>

            <button
              type="button"
              data-testid="card-delete-btn"
              onClick={handleDeleteCardWithUndo}
              className="mt-3 flex h-[40px] w-full items-center justify-center gap-1.5 rounded-[12px] bg-[#FEF2F2] text-[12.5px] font-semibold text-[#DC2626] cursor-pointer"
            >
              <Trash2 className="h-3.5 w-3.5" />
              <span>{t('card.details.delete')}</span>
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
