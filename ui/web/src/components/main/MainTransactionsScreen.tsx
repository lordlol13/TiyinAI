import { useEffect, useMemo, useRef, useState } from 'react';
import { ChevronDown, ChevronLeft, Search, X } from 'lucide-react';
import { t } from '../../i18n/index.ts';
import type { DevicePlatform } from '../DockedCardScene3D';
import {
  formatUzs,
  MAIN_BANK_THEMES,
  WalletCardAccount,
  WalletTransaction,
} from '../../types/mainApp';
import { RealBankCardThumb } from './BankCardArtwork';
import { MerchantBrandIcon, PaymentNetworkSvg } from './BrandIcons';

export interface MainTransactionsScreenProps {
  platform: DevicePlatform;
  isNativeAndroid?: boolean;
  cards: WalletCardAccount[];
  activeCardIndex: number;
  transactions: WalletTransaction[];
  initialSearchOpen?: boolean;
  initialCardFilter?: 'all' | string;
  visitKey?: number;
  onBack: () => void;
}

export function MainTransactionsScreen({
  platform,
  isNativeAndroid = false,
  cards,
  activeCardIndex,
  transactions,
  initialSearchOpen = false,
  initialCardFilter = 'all',
  visitKey = 0,
  onBack,
}: MainTransactionsScreenProps) {
  const isIos = platform === 'ios';
  const topInsetClass = isNativeAndroid
    ? 'pt-4'
    : isIos
      ? 'pt-4 sm:pt-[54px]'
      : 'pt-4 sm:pt-[42px]';
  const activeCard = cards[activeCardIndex] ?? cards[0];
  const theme = MAIN_BANK_THEMES[activeCard.bankId];

  const [selectedCardFilter, setSelectedCardFilter] = useState<'all' | string>(initialCardFilter);
  const [selectedTx, setSelectedTx] = useState<WalletTransaction | null>(null);
  const [searchOpen, setSearchOpen] = useState(initialSearchOpen);
  const [query, setQuery] = useState('');
  const searchInputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    setSelectedCardFilter(initialCardFilter);
  }, [initialCardFilter, visitKey]);

  useEffect(() => {
    setSearchOpen(initialSearchOpen);
    if (!initialSearchOpen) {
      setQuery('');
    }
  }, [initialSearchOpen]);

  useEffect(() => {
    if (searchOpen) {
      window.setTimeout(() => searchInputRef.current?.focus(), 60);
    }
  }, [searchOpen]);

  const selectedCardObj =
    selectedCardFilter === 'all'
      ? activeCard
      : cards.find((c) => c.id === selectedCardFilter) ?? activeCard;

  const handleCycleCardFilter = () => {
    if (selectedCardFilter === 'all') {
      setSelectedCardFilter(cards[0]?.id ?? 'all');
      return;
    }
    const idx = cards.findIndex((c) => c.id === selectedCardFilter);
    if (idx === -1 || idx === cards.length - 1) {
      setSelectedCardFilter('all');
    } else {
      setSelectedCardFilter(cards[idx + 1].id);
    }
  };

  const groupedTransactions = useMemo(() => {
    const q = query.trim().toLowerCase();
    const filtered = transactions.filter((tx) => {
      if (selectedCardFilter !== 'all' && tx.cardId !== selectedCardFilter) return false;
      if (q) {
        const localizedStatus =
          tx.status === 'Получено'
            ? t('tx.status.received')
            : tx.status === 'Оплачено'
              ? t('tx.status.paid')
              : tx.status;
        if (
          !tx.merchant.toLowerCase().includes(q) &&
          !tx.status.toLowerCase().includes(q) &&
          !localizedStatus.toLowerCase().includes(q)
        ) {
          return false;
        }
      }
      return true;
    });

    const groups: Array<{ label: string; items: WalletTransaction[] }> = [];
    const order: Array<WalletTransaction['group']> = ['Сегодня', 'Вчера', 'Ранее'];
    const groupLabelKey = (g: WalletTransaction['group']) =>
      g === 'Сегодня'
        ? t('history.group.today')
        : g === 'Вчера'
          ? t('history.group.yesterday')
          : t('history.group.earlier');
    for (const rawGroup of order) {
      const items = filtered.filter((tx) => tx.group === rawGroup);
      if (items.length > 0) {
        groups.push({ label: groupLabelKey(rawGroup), items });
      }
    }
    return groups;
  }, [query, selectedCardFilter, transactions]);

  let rowSeq = 0;

  return (
    <div
      data-testid="main-transactions-screen"
      className="relative flex h-full w-full flex-col bg-[#FAFAFC] overflow-hidden"
    >
      <div
        aria-hidden="true"
        style={{ background: theme.historyTopTint }}
        className="pointer-events-none absolute inset-x-0 top-0 h-[240px]"
      />

      <div
        className={`relative z-10 flex shrink-0 items-center justify-between px-4 ${topInsetClass}`}
      >
        <button
          type="button"
          data-testid="history-back-btn"
          aria-label={t('common.back')}
          onClick={onBack}
          className="flex h-9 w-9 items-center justify-center rounded-full text-[#111114] transition-colors hover:bg-black/5 active:scale-95 cursor-pointer"
        >
          <ChevronLeft className="h-[21px] w-[21px]" strokeWidth={2} />
        </button>

        <h1 className="text-[15.5px] font-semibold tracking-[-0.02em] text-[#111114]">
          {t('history.title')}
        </h1>

        <button
          type="button"
          data-testid="history-search-toggle"
          aria-label={searchOpen ? t('history.closeSearchAria') : t('history.openSearchAria')}
          onClick={() => {
            setSearchOpen((prev) => {
              if (prev) setQuery('');
              return !prev;
            });
          }}
          className="flex h-9 w-9 items-center justify-center rounded-full text-[#111114] transition-colors hover:bg-black/5 active:scale-95 cursor-pointer"
        >
          {searchOpen ? (
            <X className="h-[18px] w-[18px]" strokeWidth={2} />
          ) : (
            <Search className="h-[18px] w-[18px]" strokeWidth={2} />
          )}
        </button>
      </div>

      {searchOpen && (
        <div className="relative z-10 mt-2 shrink-0 px-5">
          <div className="flex h-[38px] items-center gap-2 rounded-full bg-white px-3.5 ring-1 ring-[#EAEAEF]">
            <Search className="h-4 w-4 shrink-0 text-[#71717A]" />
            <input
              ref={searchInputRef}
              type="text"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder={t('history.searchPlaceholder')}
              aria-label={t('history.searchAria')}
              className="w-full bg-transparent text-[13px] text-[#111114] placeholder:text-[#9CA3AF] outline-none"
            />
          </div>
        </div>
      )}

      <div className="relative z-10 mt-3 flex shrink-0 justify-center px-5">
        <button
          type="button"
          data-testid="history-card-filter-pill"
          onClick={handleCycleCardFilter}
          className="inline-flex h-[34px] items-center gap-2 rounded-full bg-[#111114] px-3 text-[12.5px] font-medium text-white shadow-[0_6px_18px_rgba(17,17,20,0.14)] transition-transform active:scale-[0.96] cursor-pointer"
        >
          <RealBankCardThumb bankId={selectedCardObj.bankId} size="pill" />
          <span className="tabular-nums">
            {selectedCardFilter === 'all'
              ? t('analytics.allCards')
              : `${selectedCardObj.label} · ${selectedCardObj.last4}`}
          </span>
          <PaymentNetworkSvg network={selectedCardObj.network} className="opacity-80" />
          <ChevronDown className="h-3.5 w-3.5 text-white/70" strokeWidth={2.2} />
        </button>
      </div>

      <div
        key={`hist-visit-${visitKey}`}
        className="relative z-10 mt-4 flex-1 overflow-y-auto px-5 pb-[96px]"
      >
        {groupedTransactions.length === 0 ? (
          <div className="mt-12 text-center">
            <p className="text-[14px] font-medium text-[#111114]">{t('history.emptyTitle')}</p>
            <p className="mt-1 text-[12.5px] text-[#71717A]">
              {t('history.emptySubtitle')}
            </p>
          </div>
        ) : (
          <div className="flex flex-col gap-5">
            {groupedTransactions.map((group) => (
              <div key={group.label}>
                <p className="mb-2 text-[12px] font-medium tracking-[-0.01em] text-[#71717A]">
                  {group.label}
                </p>
                <div className="divide-y divide-[#F1F1F4] rounded-[20px] bg-white px-4 ring-1 ring-[#EFEFF3]">
                  {group.items.map((tx) => {
                    const isPositive = tx.amountUzs > 0;
                    const delayMs = Math.min(280, rowSeq++ * 35);
                    return (
                      <button
                        type="button"
                        key={tx.id}
                        data-testid={`tx-row-${tx.id}`}
                        onClick={() => setSelectedTx(tx)}
                        style={{ animationDelay: `${delayMs}ms` }}
                        className="stagger-item-in flex h-[60px] w-full items-center justify-between gap-3 text-left transition-colors active:bg-black/[0.03] cursor-pointer"
                      >
                        <div className="flex min-w-0 items-center gap-3">
                          <MerchantBrandIcon
                            brand={tx.brand}
                            initials={tx.initials}
                            size={36}
                          />
                          <div className="min-w-0">
                            <p className="truncate text-[14px] leading-[18px] font-medium tracking-[-0.015em] text-[#111114]">
                              {tx.merchant}
                            </p>
                            <p className="mt-0.5 text-[12px] leading-[15px] text-[#71717A] tabular-nums">
                              {tx.status === 'Получено'
                                ? t('tx.status.received')
                                : tx.status === 'Оплачено'
                                  ? t('tx.status.paid')
                                  : tx.status}{' '}
                              · {tx.time}
                            </p>
                          </div>
                        </div>

                        <span
                          className={`shrink-0 text-[13.5px] font-semibold tracking-[-0.015em] tabular-nums ${
                            isPositive ? 'text-[#059669]' : 'text-[#111114]'
                          }`}
                        >
                          {formatUzs(tx.amountUzs, true)}
                        </span>
                      </button>
                    );
                  })}
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      {selectedTx && (() => {
        const txCard = cards.find((c) => c.id === selectedTx.cardId);
        const isPos = selectedTx.amountUzs > 0;
        const catUpper = (selectedTx.category ?? '').toUpperCase();
        const isSelf = catUpper === 'SELF_TRANSFER' || catUpper === 'INTERNAL_TRANSFER';
        const dtStr = selectedTx.occurredAt
          ? new Date(selectedTx.occurredAt * 1000).toLocaleString('ru-RU', {
              timeZone: 'Asia/Tashkent',
              day: '2-digit',
              month: '2-digit',
              year: 'numeric',
              hour: '2-digit',
              minute: '2-digit',
            })
          : selectedTx.time;
        return (
          <div
            data-testid="tx-details-modal"
            className="absolute inset-0 z-50 flex items-end justify-center bg-black/45 p-3"
            onClick={() => setSelectedTx(null)}
          >
            <div
              className="w-full max-w-[390px] rounded-[24px] bg-white p-5 shadow-2xl"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-center justify-between">
                <h2 className="text-[16px] font-semibold text-[#111114]">
                  {t('tx.details.title')}
                </h2>
                <button
                  type="button"
                  onClick={() => setSelectedTx(null)}
                  className="flex h-8 w-8 items-center justify-center rounded-full bg-[#F4F4F6] text-[#111114] cursor-pointer"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>
              <div className="mt-4 flex items-center gap-3">
                <MerchantBrandIcon brand={selectedTx.brand} initials={selectedTx.initials} size={42} />
                <div className="min-w-0">
                  <p className="truncate text-[15px] font-semibold text-[#111114]">
                    {selectedTx.merchant}
                  </p>
                  <p
                    className={`mt-0.5 text-[18px] font-bold tabular-nums ${
                      isPos ? 'text-[#059669]' : 'text-[#111114]'
                    }`}
                  >
                    {formatUzs(selectedTx.amountUzs, true)}
                  </p>
                </div>
              </div>
              <div className="mt-4 divide-y divide-[#F1F1F4] rounded-[16px] bg-[#FAFAFC] px-3.5 text-[13px]">
                <div className="flex justify-between py-2.5">
                  <span className="text-[#71717A]">{t('tx.details.direction')}</span>
                  <span className="font-medium text-[#111114]">
                    {isSelf
                      ? t('tx.details.directionTransfer')
                      : isPos
                        ? t('tx.details.directionIn')
                        : t('tx.details.directionOut')}
                  </span>
                </div>
                <div className="flex justify-between py-2.5">
                  <span className="text-[#71717A]">{t('tx.details.card')}</span>
                  <span className="font-medium text-[#111114] tabular-nums">
                    {txCard ? `${txCard.label} · •••• ${txCard.last4}` : '—'}
                  </span>
                </div>
                <div className="flex justify-between py-2.5">
                  <span className="text-[#71717A]">{t('tx.details.category')}</span>
                  <span className="font-medium text-[#111114]">
                    {selectedTx.category || t('chat.spend.cat.other')}
                  </span>
                </div>
                <div className="flex justify-between py-2.5">
                  <span className="text-[#71717A]">{t('tx.details.status')}</span>
                  <span className="font-medium text-[#111114]">
                    {selectedTx.status === 'Получено'
                      ? t('tx.status.received')
                      : selectedTx.status === 'Оплачено'
                        ? t('tx.status.paid')
                        : selectedTx.status}
                  </span>
                </div>
                <div className="flex justify-between py-2.5">
                  <span className="text-[#71717A]">{t('tx.details.time')}</span>
                  <span className="font-medium text-[#111114] tabular-nums">{dtStr}</span>
                </div>
                <div className="flex justify-between py-2.5">
                  <span className="text-[#71717A]">{t('tx.details.source')}</span>
                  <span className="font-medium text-[#111114]">{t('tx.details.sourceLocal')}</span>
                </div>
              </div>
            </div>
          </div>
        );
      })()}
    </div>
  );
}
