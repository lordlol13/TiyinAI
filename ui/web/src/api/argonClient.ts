import type { PaymentNetworkId, ProgressiveBankId } from '../utils/blankCardTextures.ts';
import type { MerchantBrandId } from '../components/main/BrandIcons.tsx';
import { t, type TranslationKey } from '../i18n/index.ts';
import {
  MAIN_BANK_THEMES,
  type TransferRecipient,
  type WalletCardAccount,
  type WalletTransaction,
} from '../types/mainApp.ts';

export type ArgonCardNetwork = 'Uzcard' | 'Humo' | 'Visa' | 'Mastercard' | 'UnionPay' | 'Unknown';

export interface ArgonCard {
  id: string;
  pan_masked: string;
  card_last4: string;
  network: ArgonCardNetwork;
  issuer_name: string | null;
  balance_tiyin: number;
  is_default: boolean;
  custom_label?: string | null;
  expiry_ym?: string | null;
  balance_source?: 'LOCAL_MANUAL' | 'NOTIFICATION_DERIVED' | 'QA_SIMULATED' | 'UNAVAILABLE' | string | null;
}

export interface ArgonContact {
  id: string;
  display_name: string;
  card_pan_masked: string;
  card_token: string;
  network: ArgonCardNetwork;
  aliases_ru: string[];
}

export interface ArgonTransaction {
  id: string;
  card_last4: string;
  direction: string;
  amount_tiyin: number;
  currency: string;
  category: string;
  merchant_or_recipient: string;
  status: string;
  occurred_at: number;
}

export interface ArgonRecurringBill {
  id: string;
  title: string;
  category: string;
  recipient_display: string;
  recipient_token: string;
  expected_amount_tiyin: number;
  due_day_of_month: number;
  next_due_at: number;
  last_paid_at: number | null;
}

export interface ArgonWalletState {
  demo_mode: boolean;
  rail_mode?: 'DEMO' | 'SMART_HANDOFF';
  privacy_context_shared: boolean;
  total_balance_tiyin: number;
  cards: ArgonCard[];
  contacts: ArgonContact[];
  transactions: ArgonTransaction[];
  recurring_bills: ArgonRecurringBill[];
}

export interface ArgonAiModelInfo {
  id: string;
  kind?: string;
  filename: string;
  size_bytes: number;
  downloaded: boolean;
  loaded?: boolean;
}

export interface ArgonAiStatus {
  is_native_android: boolean;
  llm_status: 'not_loaded' | 'loading' | 'ready' | 'failed';
  loaded_model_id: string | null;
  llm_error: string | null;
  recommended_model_id: string | null;
  available_models: ArgonAiModelInfo[];
  all_models?: ArgonAiModelInfo[];
  recommended_bundle_ids?: string[];
  vad_installed?: boolean;
  vad_model_id?: string | null;
  stt_installed?: boolean;
  stt_ready?: boolean;
  stt_model_id?: string | null;
  speaker_onnx_installed?: boolean;
  speaker_onnx_ready?: boolean;
  speaker_model_id?: string | null;
  ocr_installed?: boolean;
  ocr_ready?: boolean;
  download_state: 'idle' | 'downloading' | 'verifying' | 'extracting' | 'ready' | 'error';
  download_model_id: string | null;
  downloaded_bytes: number;
  total_bytes: number;
  download_error: string | null;
  queue_index?: number;
  queue_total?: number;
  download_speed_bps?: number;
  network_state: 'UNMETERED' | 'METERED' | 'OFFLINE' | 'UNKNOWN';
  storage_available_bytes: number;
  storage_required_bytes: number;
  storage_sufficient: boolean;
  cloud_configured: boolean;
  cloud_consent_enabled?: boolean;
  cloud_base_url: string;
  cloud_model: string;
  cloud_key_masked: string;
}

export interface ArgonModelSelfTestItem {
  kind: string;
  ok: boolean;
  model_id: string | null;
  latency_ms: number;
  details: string;
}

export interface ArgonNativeScanResult {
  ok: boolean;
  cancelled: boolean;
  mode?: string;
  qr_type?: string;
  raw_qr?: string | null;
  merchant?: string | null;
  amount_tiyin?: number | null;
  currency?: string | null;
  receipt_date?: string | null;
  card_pan?: string | null;
  provider_hint?: string | null;
  raw_text?: string | null;
  ocr_lines?: string[];
  is_neural_ocr?: boolean;
  summary_ru?: string;
  error?: string;
}

export interface ArgonCapturedNotification {
  id: string;
  source_package: string;
  title: string;
  masked_text: string;
  outcome: string;
  amount_tiyin: number | null;
  timestamp_sec: number;
}

export interface ArgonSystemPermissions {
  is_native_android: boolean;
  notification_access_granted: boolean;
  battery_optimization_ignored: boolean;
  microphone_granted: boolean;
  camera_granted: boolean;
  oem_vendor: string;
  capture_all_apps: boolean;
  pin_set?: boolean;
  demo_skipped?: boolean;
  recent_notifications: ArgonCapturedNotification[];
}

export interface ArgonSpeakerStatus {
  enrolled: boolean;
  profile: {
    model_id: string;
    dim: number;
    samples: number;
    threshold: number;
    created_at: number;
  } | null;
  onnx_installed: boolean;
  onnx_ready: boolean;
  neural_installed?: boolean;
  neural_ready?: boolean;
  samples_required?: number;
  active_model_id: string;
}

export interface ArgonChatFeedItem {
  id: string;
  role: string;
  trigger_kind: string | null;
  body_text: string;
  status: string;
  created_at: number;
}

export interface ArgonPendingTx {
  id: string;
  source_origin: string;
  source_card_id: string;
  recipient_contact_id: string | null;
  recipient_display: string;
  recipient_token: string;
  amount_tiyin: number;
  currency: string;
  requires_biometric: boolean;
  payload_hash: string;
  status: string;
  created_at: number;
  expires_at: number;
}

export interface ArgonContactCandidate {
  contact_id: string;
  display_name: string;
  card_pan_masked: string;
  network: ArgonCardNetwork;
}

export interface ArgonCommandResponse {
  kind:
    | 'PENDING_PAYMENT'
    | 'SPEND_REPORT'
    | 'DISAMBIGUATION'
    | 'BILL_SCHEDULE'
    | 'AI_REPLY'
    | 'NEEDS_CLARIFICATION';
  reason?: string;
  summary_ru: string;
  pending_tx?: ArgonPendingTx;
  category?: string;
  total_amount_tiyin?: number;
  alias?: string;
  candidates?: ArgonContactCandidate[];
  amount_tiyin?: number;
  title?: string;
  recipient_display?: string;
  recipient_token?: string;
  due_day_of_month?: number;
  request_id?: string | null;
  model?: string | null;
  a2ui_messages?: unknown[];
}

export type ArgonTransferState =
  | 'DEMO_EXECUTED'
  | 'BANK_OPENED'
  | 'PENDING_CONFIRMATION'
  | 'PROCESSING'
  | 'NEEDS_BANK_PICKER'
  | 'LAUNCH_FAILED';

export interface ArgonA2UiActionResponse {
  ok?: boolean;
  kind?: string;
  summary_ru?: string;
  transfer_state?: ArgonTransferState;
  demo_mode?: boolean;
  execution_mode?: 'DEMO' | 'SMART_HANDOFF' | string;
  handoff_status?: string;
  handoff_bank?: string;
  handoff_message?: string;
  bank_launched?: boolean;
  settlement_verified?: boolean;
  pending_status?: string;
  installed_banks?: string[];
  copied_to_clipboard?: boolean;
  pending_tx_id?: string;
  already_executed?: boolean;
  already_in_progress?: boolean;
  already_submitted?: boolean;
  pending_tx?: ArgonPendingTx;
  bill?: ArgonRecurringBill;
  receipt?: {
    transaction_id: string;
    pending_tx_id: string;
    amount_tiyin: number;
    new_balance_tiyin: number;
    executed_at: number;
  } | null;
  state?: ArgonWalletState;
  a2ui_messages?: unknown[];
}

export interface ArgonAnalyticsResponse {
  categories: Array<{
    category: string;
    total_amount_tiyin: number;
    tx_count: number;
  }>;
  total_income_tiyin: number;
  total_spend_tiyin: number;
  weekly_spend: Array<{
    id: string;
    label: string;
    amount_tiyin: number;
  }>;
}

export function tiyinToUzs(tiyin: number): number {
  return Math.round(tiyin / 100);
}

export function uzsToTiyin(uzs: number): number {
  return Math.round(uzs * 100);
}

export function mapArgonNetwork(network: ArgonCardNetwork): PaymentNetworkId {
  switch (network) {
    case 'Visa':
      return 'visa';
    case 'Mastercard':
      return 'mastercard';
    case 'UnionPay':
      return 'unionpay';
    case 'Humo':
      return 'humo';
    case 'Uzcard':
      return 'uzcard';
    default:
      return 'visa';
  }
}

export function mapArgonBankId(
  issuerName: string | null | undefined,
  network: ArgonCardNetwork,
): ProgressiveBankId {
  const lower = (issuerName ?? '').toLowerCase();
  if (lower.includes('uzum')) return 'uzum';
  if (lower.includes('monix')) return 'monix';
  if (lower.includes('avo')) return 'avo';
  if (lower.includes('kapital')) return 'kapitalbank';
  if (lower.includes('hamkor')) return 'hamkorbank';
  if (lower.includes('nbu') || lower.includes('milliy')) return 'nbu';
  if (lower.includes('ipak')) return 'ipakyuli';
  if (lower.includes('agro')) return 'agrobank';
  if (lower.includes('asaka')) return 'asakabank';
  if (lower.includes('aloqa')) return 'aloqabank';
  if (lower.includes('ipoteka')) return 'ipoteka';
  if (lower.includes('infin')) return 'infinbank';
  if (lower.includes('orient') || lower.includes('ofb')) return 'ofb';
  if (lower.includes('anor')) return 'anorbank';
  if (lower.includes('tez')) return 'tez';
  if (lower.includes('tbc')) return 'tbc';
  if (lower.includes('humo')) return 'humo';
  if (lower.includes('uzcard')) return 'uzcard';

  if (network === 'Humo') return 'humo';
  if (network === 'Uzcard') return 'uzcard';
  if (network === 'Mastercard') return 'mastercard';
  if (network === 'UnionPay') return 'unionpay';
  return 'visa';
}

export function cleanIssuerLabel(
  issuerName: string | null | undefined,
  bankId: ProgressiveBankId,
): string {
  const cleaned = (issuerName ?? '').replace(/\(TEST_DATA\)/gi, '').trim();
  if (cleaned.length > 0) return cleaned;
  return MAIN_BANK_THEMES[bankId].shortName;
}

export function getInitials(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return 'T';
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return `${parts[0][0] ?? ''}${parts[1][0] ?? ''}`.toUpperCase();
}

export function mapArgonCardToWalletCard(card: ArgonCard): WalletCardAccount {
  const bankId = mapArgonBankId(card.issuer_name, card.network);
  const network = mapArgonNetwork(card.network);
  const baseLabel = cleanIssuerLabel(card.issuer_name, bankId);
  const customLabel = typeof card.custom_label === 'string' && card.custom_label.trim().length > 0
    ? card.custom_label.trim()
    : undefined;
  const label = customLabel ?? baseLabel;
  const rawSrc = (card.balance_source ?? '').toUpperCase();
  const balanceSource =
    rawSrc === 'LOCAL_MANUAL' ||
    rawSrc === 'NOTIFICATION_DERIVED' ||
    rawSrc === 'QA_SIMULATED' ||
    rawSrc === 'UNAVAILABLE'
      ? rawSrc
      : card.balance_tiyin > 0
        ? 'LOCAL_MANUAL'
        : 'UNAVAILABLE';
  return {
    id: card.id,
    bankId,
    network,
    label,
    customLabel,
    expiryYm: card.expiry_ym ?? undefined,
    balanceSource,
    last4: card.card_last4,
    cardNumber: card.pan_masked,
    balanceUzs: tiyinToUzs(card.balance_tiyin),
    monthlyDeltaText: `${baseLabel} · •••• ${card.card_last4}`,
    isDefault: card.is_default,
  };
}

export function mapArgonContactToRecipient(contact: ArgonContact): TransferRecipient {
  return {
    id: contact.id,
    name: contact.display_name,
    initials: getInitials(contact.display_name),
    cardMask: contact.card_pan_masked,
    network: mapArgonNetwork(contact.network),
  };
}

function inferMerchantBrand(merchant: string, category: string, direction: string): MerchantBrandId {
  const lower = merchant.toLowerCase();
  const catLower = category.toLowerCase();
  if (lower.includes('korzinka')) return 'korzinka';
  if (lower.includes('яндекс') || lower.includes('yandex')) return 'yandex_go';
  if (lower.includes('uztelecom') || lower.includes('uzonline')) return 'uztelecom';
  if (lower.includes('evos')) return 'evos';
  if (lower.includes('детск') || lower.includes('сад') || catLower.includes('education')) {
    return 'daycare';
  }
  if (direction === 'INFLOW' && (lower.includes('пополн') || lower.includes('зарплат'))) {
    return 'salary_tiyin';
  }
  return 'contact';
}

function getLocalDayStartEpoch(epochSec: number): number {
  const d = new Date(epochSec * 1000);
  d.setHours(0, 0, 0, 0);
  return Math.floor(d.getTime() / 1000);
}

export function mapArgonTxToWalletTx(
  tx: ArgonTransaction,
  cards: WalletCardAccount[],
  nowEpochSec = Math.floor(Date.now() / 1000),
): WalletTransaction {
  const matchedCard = cards.find((c) => c.last4 === tx.card_last4) ?? cards[0];
  const isInflow = tx.direction.toUpperCase() === 'INFLOW';
  const amountUzs = tiyinToUzs(tx.amount_tiyin) * (isInflow ? 1 : -1);

  const txDayStart = getLocalDayStartEpoch(tx.occurred_at);
  const todayStart = getLocalDayStartEpoch(nowEpochSec);
  const diffDays = Math.round((todayStart - txDayStart) / 86_400);
  const group: WalletTransaction['group'] =
    diffDays <= 0 ? 'Сегодня' : diffDays === 1 ? 'Вчера' : 'Ранее';

  const dt = new Date(tx.occurred_at * 1000);
  const time = `${String(dt.getHours()).padStart(2, '0')}:${String(dt.getMinutes()).padStart(
    2,
    '0',
  )}`;

  const brand = inferMerchantBrand(tx.merchant_or_recipient, tx.category, tx.direction);
  return {
    id: tx.id,
    cardId: matchedCard?.id ?? tx.card_last4,
    group,
    merchant: tx.merchant_or_recipient,
    status: isInflow ? 'Получено' : 'Оплачено',
    time,
    amountUzs,
    brand,
    initials: brand === 'contact' ? getInitials(tx.merchant_or_recipient) : undefined,
    category: tx.category,
    occurredAt: tx.occurred_at,
  };
}

interface NativeAndroidBridge {
  request(reqId: string, method: string, path: string, bodyJson: string): void;
  isLocked?: () => boolean;
  getLockEpoch?: () => number;
  onUiReady?: () => void;
  reportUiError?: (message: string) => void;
}

interface PendingNativeCall {
  resolve: (val: unknown) => void;
  reject: (err: Error) => void;
  timer: number;
}

declare global {
  interface Window {
    __TIYIN_NATIVE__?: NativeAndroidBridge;
    __tiyinNativeResolve?: (reqId: string, status: number, bodyJson: string) => void;
    __tiyinNativeVoiceEvent?: (eventType: 'partial' | 'final' | 'error', text: string) => void;
    __tiyinNativeAiEvent?: (statusJson: string) => void;
    __tiyinVaultUpdated?: (payloadJson: string) => void;
    __tiyinLockStateChanged?: (locked: boolean, epoch?: number) => void;
    __tiyinSharedText?: (payloadJson: string) => void;
    __tiyinHandleBack?: () => 'handled' | 'exit';
    __TIYIN_NATIVE_EVENT__?: (event: { type?: string; req_id?: string }) => void;
  }
}

export class ArgonApiError extends Error {
  readonly status: number;
  readonly code?: string;

  constructor(message: string, status: number, code?: string) {
    super(message);
    this.name = 'ArgonApiError';
    this.status = status;
    this.code = code;
  }
}

const BRIDGE_ERROR_CODE_KEYS: Record<string, TranslationKey> = {
  APP_LOCKED: 'err.appLocked',
  BIOMETRIC_REQUIRED: 'err.biometricRequired',
  MIC_PERMISSION_REQUIRED: 'err.micPermissionRequired',
  INVALID_CLOUD_URL: 'err.invalidCloudUrl',
  INVALID_RAIL_MODE: 'err.invalidRailMode',
  REQUIRED_FIELD_MISSING: 'err.requiredFieldMissing',
  INVALID_AMOUNT: 'err.invalidAmount',
  TRANSFER_ALREADY_EXECUTED: 'err.transferAlreadyExecuted',
  TRANSFER_CLOSED: 'err.transferClosed',
  MODEL_LOAD_FAILED: 'err.modelLoadFailed',
  UNKNOWN_MODEL_KIND: 'err.unknownModelKind',
  METHOD_NOT_ALLOWED: 'err.methodNotAllowed',
  UNKNOWN_ENDPOINT: 'err.unknownEndpoint',
  QA_BANK_HANDOFF_DISABLED: 'err.qaBankHandoffDisabled',
  QA_TRANSFER_LIMIT_EXCEEDED: 'err.qaTransferLimitExceeded',
};

export function localizeBridgeError(
  code: string | undefined,
  fallbackMessage: string | undefined,
  status: number,
  isNative = true,
): string {
  if (code && BRIDGE_ERROR_CODE_KEYS[code]) {
    return t(BRIDGE_ERROR_CODE_KEYS[code]);
  }
  if (status === 423) {
    return t('err.appLocked');
  }
  if (fallbackMessage && fallbackMessage.trim().length > 0) {
    return fallbackMessage;
  }
  return t(isNative ? 'err.coreStatus' : 'err.serverStatus', { status });
}

export function isAppLockedError(err: unknown): boolean {
  if (err instanceof ArgonApiError) {
    return err.code === 'APP_LOCKED' || err.status === 423;
  }
  return false;
}

export function isNativeAppLocked(): boolean {
  if (typeof window === 'undefined') return false;
  try {
    return Boolean(window.__TIYIN_NATIVE__?.isLocked?.());
  } catch {
    return false;
  }
}

export function getNativeLockEpoch(): number | undefined {
  if (typeof window === 'undefined') return undefined;
  try {
    const val = window.__TIYIN_NATIVE__?.getLockEpoch?.();
    return typeof val === 'number' && Number.isFinite(val) ? val : undefined;
  } catch {
    return undefined;
  }
}

export interface NativeBridgeEvent {
  type?: string;
  req_id?: string;
}

const nativeEventListeners = new Set<(event: NativeBridgeEvent) => void>();

export function subscribeNativeEvents(listener: (event: NativeBridgeEvent) => void): () => void {
  nativeEventListeners.add(listener);
  return () => {
    nativeEventListeners.delete(listener);
  };
}

const pendingNativeCalls = new Map<string, PendingNativeCall>();
let nativeReqSeq = 0;

if (typeof window !== 'undefined') {
  window.__TIYIN_NATIVE_EVENT__ = (event: NativeBridgeEvent) => {
    nativeEventListeners.forEach((listener) => {
      try {
        listener(event);
      } catch {
      }
    });
  };

  window.__tiyinNativeResolve = (reqId: string, status: number, bodyJson: string) => {
    const entry = pendingNativeCalls.get(reqId);
    if (!entry) return;
    pendingNativeCalls.delete(reqId);
    window.clearTimeout(entry.timer);

    let parsed: Record<string, unknown> | null = null;
    try {
      parsed = bodyJson ? (JSON.parse(bodyJson) as Record<string, unknown>) : null;
    } catch {
      parsed = null;
    }

    if (status < 200 || status >= 300) {
      const errCode =
        parsed && typeof parsed.error_code === 'string' && parsed.error_code.trim().length > 0
          ? parsed.error_code.trim()
          : undefined;
      const rawErr =
        parsed && typeof parsed.error === 'string' && parsed.error.trim().length > 0
          ? parsed.error
          : undefined;
      entry.reject(
        new ArgonApiError(localizeBridgeError(errCode, rawErr, status, true), status, errCode),
      );
      return;
    }
    if (!parsed || typeof parsed !== 'object') {
      entry.reject(
        new ArgonApiError(
          localizeBridgeError(undefined, undefined, status, true),
          status,
          'INVALID_RESPONSE',
        ),
      );
      return;
    }
    entry.resolve(parsed);
  };
}

export function isNativeAndroidBridge(): boolean {
  return (
    typeof window !== 'undefined' &&
    typeof window.__TIYIN_NATIVE__?.request === 'function'
  );
}

export class NativeTimeoutError extends Error {
  constructor() {
    super(t('err.coreTimeout'));
    this.name = 'NativeTimeoutError';
  }
}

const LONG_NATIVE_TIMEOUT_PATHS = new Set([
  '/api/transfer',
  '/api/a2ui/action',
  '/api/ai/load',
  '/api/models/load',
  '/api/models/test',
  '/api/qr/scan',
  '/api/ocr/scan',
  '/api/voice/speaker-enroll-sample',
  '/api/voice/speaker-verify',
]);

export function resolveNativeRequestTimeoutMs(path: string): number {
  const clean = path.split('?')[0];
  return LONG_NATIVE_TIMEOUT_PATHS.has(clean) ? 120_000 : 35_000;
}

async function apiRequest<T>(path: string, init?: RequestInit): Promise<T> {
  if (isNativeAndroidBridge()) {
    const bridge = window.__TIYIN_NATIVE__!;
    const method = (init?.method ?? 'GET').toUpperCase();
    const bodyJson = typeof init?.body === 'string' ? init.body : '';
    const reqId = `nat-${++nativeReqSeq}-${Date.now()}`;
    const timeoutMs = resolveNativeRequestTimeoutMs(path);
    return new Promise<T>((resolve, reject) => {
      const timer = window.setTimeout(() => {
        pendingNativeCalls.delete(reqId);
        reject(new NativeTimeoutError());
      }, timeoutMs);
      pendingNativeCalls.set(reqId, {
        resolve: resolve as (val: unknown) => void,
        reject,
        timer,
      });
      try {
        bridge.request(reqId, method, path, bodyJson);
      } catch (err) {
        pendingNativeCalls.delete(reqId);
        window.clearTimeout(timer);
        reject(err instanceof Error ? err : new Error(String(err)));
      }
    });
  }

  const resp = await fetch(path, {
    ...init,
    headers: {
      'Content-Type': 'application/json',
      ...(init?.headers ?? {}),
    },
  });
  let body: Record<string, unknown> | null = null;
  try {
    body = (await resp.json()) as Record<string, unknown>;
  } catch {
    body = null;
  }
  if (!resp.ok) {
    const errCode =
      body && typeof body.error_code === 'string' && body.error_code.trim().length > 0
        ? body.error_code.trim()
        : undefined;
    const rawErr =
      body && typeof body.error === 'string' && body.error.trim().length > 0
        ? body.error
        : undefined;
    throw new ArgonApiError(
      localizeBridgeError(errCode, rawErr, resp.status, false),
      resp.status,
      errCode,
    );
  }
  if (!body || typeof body !== 'object') {
    throw new ArgonApiError(
      localizeBridgeError(undefined, undefined, resp.status, false),
      resp.status,
      'INVALID_RESPONSE',
    );
  }
  return body as T;
}

export function fetchWalletState(): Promise<ArgonWalletState> {
  return apiRequest<ArgonWalletState>('/api/state', { method: 'GET' });
}

export function selectActiveCard(cardId: string): Promise<{
  active_card: ArgonCard;
  state: ArgonWalletState;
}> {
  return apiRequest('/api/select-card', {
    method: 'POST',
    body: JSON.stringify({ card_id: cardId }),
  });
}

export function addUserCardApi(payload: {
  raw_pan: string;
  initial_balance_tiyin?: number;
  is_default?: boolean;
  expiry_ym?: string;
  custom_label?: string;
}): Promise<{ card: ArgonCard; state: ArgonWalletState }> {
  return apiRequest('/api/cards', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function renameUserCardApi(
  cardId: string,
  customLabel: string,
): Promise<{ ok: boolean; card: ArgonCard; state: ArgonWalletState }> {
  return apiRequest('/api/cards/rename', {
    method: 'POST',
    body: JSON.stringify({ card_id: cardId, custom_label: customLabel }),
  });
}

export function refreshUserCardApi(
  cardId: string,
): Promise<{
  ok: boolean;
  card: ArgonCard;
  balance_source: string;
  live_bank_sync_available: boolean;
  state: ArgonWalletState;
}> {
  return apiRequest('/api/cards/refresh', {
    method: 'POST',
    body: JSON.stringify({ card_id: cardId }),
  });
}

export function deleteUserCardApi(cardId: string): Promise<{ ok: boolean; state: ArgonWalletState }> {
  return apiRequest('/api/cards/delete', {
    method: 'POST',
    body: JSON.stringify({ card_id: cardId }),
  });
}

export function topUpCardApi(payload: {
  card_id: string;
  amount_tiyin: number;
  sender_display?: string;
}): Promise<{
  receipt: {
    transaction_id: string;
    amount_tiyin: number;
    new_balance_tiyin: number;
    executed_at: number;
  };
  state: ArgonWalletState;
}> {
  return apiRequest('/api/topup', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function executeTransferApi(payload: {
  source_card_id: string;
  contact_id: string;
  amount_tiyin: number;
  note?: string;
  client_request_id?: string;
}): Promise<{
  kind?: string;
  transfer_state?: ArgonTransferState;
  demo_mode?: boolean;
  execution_mode?: 'DEMO' | 'SMART_HANDOFF' | string;
  handoff_status?: string;
  handoff_bank?: string;
  handoff_message?: string;
  bank_launched?: boolean;
  settlement_verified?: boolean;
  pending_status?: string;
  installed_banks?: string[];
  copied_to_clipboard?: boolean;
  pending_tx_id?: string;
  already_executed?: boolean;
  already_in_progress?: boolean;
  already_submitted?: boolean;
  summary_ru?: string;
  receipt?: {
    transaction_id: string;
    pending_tx_id: string;
    amount_tiyin: number;
    new_balance_tiyin: number;
    executed_at: number;
  } | null;
  state: ArgonWalletState;
}> {
  return apiRequest('/api/transfer', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function addContactApi(payload: {
  display_name: string;
  raw_card_pan: string;
  aliases_ru?: string[];
}): Promise<{ contact: ArgonContact; state: ArgonWalletState }> {
  return apiRequest('/api/contacts', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function createBillApi(payload: {
  title: string;
  category?: string;
  recipient_display?: string;
  amount_tiyin: number;
  due_day_of_month: number;
}): Promise<{ bill: ArgonRecurringBill; state: ArgonWalletState }> {
  return apiRequest('/api/bills', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function fetchAnalyticsApi(): Promise<ArgonAnalyticsResponse> {
  return apiRequest<ArgonAnalyticsResponse>('/api/analytics', { method: 'GET' });
}

export function sendCommandApi(payload: {
  source_card_id: string;
  command_ru: string;
  locale?: 'ru' | 'uz';
  history?: Array<{ role: 'user' | 'assistant'; content: string }>;
}): Promise<ArgonCommandResponse> {
  return apiRequest<ArgonCommandResponse>('/api/command', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function sendA2UiActionApi(payload: {
  name: string;
  surfaceId?: string;
  sourceComponentId?: string;
  context: Record<string, unknown>;
}): Promise<ArgonA2UiActionResponse> {
  return apiRequest<ArgonA2UiActionResponse>('/api/a2ui/action', {
    method: 'POST',
    body: JSON.stringify({
      userAction: {
        name: payload.name,
        surfaceId: payload.surfaceId ?? 'assistant_proposal',
        sourceComponentId: payload.sourceComponentId ?? payload.name,
        timestamp: new Date().toISOString(),
        context: payload.context,
      },
    }),
  });
}

export function startNativeVoiceApi(locale?: 'ru' | 'uz'): Promise<{ ok: boolean; mode: string; error?: string }> {
  return apiRequest<{ ok: boolean; mode: string; error?: string }>('/api/voice/start', {
    method: 'POST',
    body: JSON.stringify({ locale: locale ?? 'ru' }),
  });
}

export function stopNativeVoiceApi(): Promise<{ ok: boolean; transcript?: string }> {
  return apiRequest<{ ok: boolean; transcript?: string }>('/api/voice/stop', {
    method: 'POST',
    body: JSON.stringify({}),
  });
}

export function setRailModeApi(mode: 'DEMO' | 'SMART_HANDOFF'): Promise<{
  ok: boolean;
  rail_mode: 'DEMO' | 'SMART_HANDOFF';
  demo_mode: boolean;
  state: ArgonWalletState;
}> {
  return apiRequest('/api/rail-mode', {
    method: 'POST',
    body: JSON.stringify({ mode }),
  });
}

export function fetchAiStatusApi(): Promise<ArgonAiStatus> {
  return apiRequest<ArgonAiStatus>('/api/ai/status', { method: 'GET' });
}

export function startAiModelDownloadApi(payload: {
  model_id?: string;
  allow_metered?: boolean;
}): Promise<ArgonAiStatus> {
  return apiRequest<ArgonAiStatus>('/api/ai/download', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function cancelAiModelDownloadApi(): Promise<ArgonAiStatus> {
  return apiRequest<ArgonAiStatus>('/api/ai/download/cancel', {
    method: 'POST',
    body: JSON.stringify({}),
  });
}

export function loadAiModelApi(payload?: {
  model_id?: string;
  kind?: string;
}): Promise<ArgonAiStatus> {
  return apiRequest<ArgonAiStatus>('/api/ai/load', {
    method: 'POST',
    body: JSON.stringify(payload ?? {}),
  });
}

export function startModelBundleDownloadApi(allowMetered: boolean): Promise<ArgonAiStatus> {
  return apiRequest<ArgonAiStatus>('/api/models/download', {
    method: 'POST',
    body: JSON.stringify({ bundle: 'recommended', allow_metered: allowMetered }),
  });
}

export function deleteModelApi(modelId: string): Promise<ArgonAiStatus> {
  return apiRequest<ArgonAiStatus>('/api/models/delete', {
    method: 'POST',
    body: JSON.stringify({ model_id: modelId }),
  });
}

export function testModelsApi(kind = 'ALL'): Promise<{
  results: ArgonModelSelfTestItem[];
  ai_status: ArgonAiStatus;
}> {
  return apiRequest('/api/models/test', {
    method: 'POST',
    body: JSON.stringify({ kind }),
  });
}

export function startNativeQrScanApi(sourceCardId?: string): Promise<ArgonNativeScanResult> {
  return apiRequest<ArgonNativeScanResult>('/api/qr/scan', {
    method: 'POST',
    body: JSON.stringify({ source_card_id: sourceCardId ?? '' }),
  });
}

export function startNativeOcrScanApi(sourceCardId?: string): Promise<ArgonNativeScanResult> {
  return apiRequest<ArgonNativeScanResult>('/api/ocr/scan', {
    method: 'POST',
    body: JSON.stringify({ source_card_id: sourceCardId ?? '' }),
  });
}

export function recordScannedReceiptApi(payload: {
  source_card_id?: string;
  merchant: string;
  amount_tiyin: number;
  raw_text?: string;
}): Promise<{ ok: boolean; summary_ru: string; state: ArgonWalletState }> {
  return apiRequest('/api/qr/record-receipt', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function fetchSystemPermissionsApi(): Promise<ArgonSystemPermissions> {
  return apiRequest<ArgonSystemPermissions>('/api/system/permissions', { method: 'GET' });
}

export function openNotificationAccessApi(): Promise<{ ok: boolean; permissions: ArgonSystemPermissions }> {
  return apiRequest('/api/system/open-notification-access', { method: 'POST', body: JSON.stringify({}) });
}

export function openBatterySettingsApi(): Promise<{ ok: boolean; permissions: ArgonSystemPermissions }> {
  return apiRequest('/api/system/open-battery-settings', { method: 'POST', body: JSON.stringify({}) });
}

export function openAutostartSettingsApi(): Promise<{ ok: boolean; permissions: ArgonSystemPermissions }> {
  return apiRequest('/api/system/open-autostart', { method: 'POST', body: JSON.stringify({}) });
}

export function setCaptureAllAppsApi(enabled: boolean): Promise<{ ok: boolean; permissions: ArgonSystemPermissions }> {
  return apiRequest('/api/system/capture-all-apps', {
    method: 'POST',
    body: JSON.stringify({ enabled }),
  });
}

export function requestPinSetupApi(): Promise<{ ok: boolean }> {
  return apiRequest<{ ok: boolean }>('/api/security/pin-setup', {
    method: 'POST',
    body: '{}',
  });
}

export function testNotificationIngestApi(payload?: {
  package_name?: string;
  title?: string;
  text?: string;
}): Promise<{
  ok: boolean;
  dry_run?: boolean;
  persisted?: boolean;
  direction?: 'OUTFLOW' | 'INFLOW' | null;
  outcome_code?: string;
  title?: string;
  source_package?: string;
  parsed_amount_tiyin?: number | null;
  masked_text?: string;
  summary_ru: string;
  permissions: ArgonSystemPermissions;
  state: ArgonWalletState;
}> {
  return apiRequest('/api/notifications/test-ingest', {
    method: 'POST',
    body: JSON.stringify(payload ?? {}),
  });
}

export function fetchSpeakerStatusApi(): Promise<ArgonSpeakerStatus> {
  return apiRequest<ArgonSpeakerStatus>('/api/voice/speaker-status', { method: 'GET' });
}

export function enrollSpeakerSampleApi(): Promise<{
  ok: boolean;
  samples_collected: number;
  samples_required: number;
  model_id: string;
  is_neural_onnx: boolean;
  speaker: ArgonSpeakerStatus;
}> {
  return apiRequest('/api/voice/speaker-enroll-sample', { method: 'POST', body: JSON.stringify({}) });
}

export function finishSpeakerEnrollApi(): Promise<{ ok: boolean; speaker: ArgonSpeakerStatus }> {
  return apiRequest('/api/voice/speaker-enroll-finish', { method: 'POST', body: JSON.stringify({}) });
}

export function verifySpeakerVoiceApi(): Promise<{
  ok: boolean;
  decision: string;
  score: number;
  model_id: string;
  is_neural_onnx: boolean;
}> {
  return apiRequest('/api/voice/speaker-verify', { method: 'POST', body: JSON.stringify({}) });
}

export function deleteSpeakerProfileApi(): Promise<{ ok: boolean; speaker: ArgonSpeakerStatus }> {
  return apiRequest('/api/voice/speaker-delete', { method: 'POST', body: JSON.stringify({}) });
}

export function fetchChatFeedApi(): Promise<{ items: ArgonChatFeedItem[] }> {
  return apiRequest<{ items: ArgonChatFeedItem[] }>('/api/chat-feed', { method: 'GET' });
}

export function unloadAiModelApi(): Promise<ArgonAiStatus> {
  return apiRequest<ArgonAiStatus>('/api/ai/unload', {
    method: 'POST',
    body: JSON.stringify({}),
  });
}

export function saveCloudAiConfigApi(payload: {
  api_key?: string;
  base_url?: string;
  model?: string;
  consent_enabled?: boolean;
}): Promise<ArgonAiStatus> {
  return apiRequest<ArgonAiStatus>('/api/ai/cloud-config', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}
