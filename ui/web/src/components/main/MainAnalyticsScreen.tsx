import { useEffect, useMemo, useState } from 'react';
import {
  ArrowDownLeft,
  ArrowUpRight,
  ChevronDown,
  ChevronLeft,
  Clock,
} from 'lucide-react';
import { Bar, BarChart, Cell, ResponsiveContainer, XAxis } from 'recharts';
import type { DevicePlatform } from '../DockedCardScene3D';
import { type ArgonAnalyticsResponse, tiyinToUzs } from '../../api/argonClient';
import { t } from '../../i18n/index.ts';
import {
  formatUzs,
  MAIN_BANK_THEMES,
  type WalletCardAccount,
  type WalletTransaction,
} from '../../types/mainApp';
import { RealBankCardThumb } from './BankCardArtwork';
import { PaymentNetworkSvg } from './BrandIcons';
import { SpendingCategoriesChart } from './SpendingCategoriesChart';

export interface MainAnalyticsScreenProps {
  platform: DevicePlatform;
  isNativeAndroid?: boolean;
  cards: WalletCardAccount[];
  activeCardIndex: number;
  transactions: WalletTransaction[];
  analytics: ArgonAnalyticsResponse | null;
  initialCardFilter?: 'all' | string;
  visitKey?: number;
  onBack: () => void;
  onOpenTransactions: () => void;
  onAskTiyinSpending: () => void;
}

export function MainAnalyticsScreen({
  platform,
  isNativeAndroid = false,
  cards,
  activeCardIndex,
  transactions,
  analytics,
  initialCardFilter = 'all',
  visitKey = 0,
  onBack,
  onOpenTransactions,
  onAskTiyinSpending,
}: MainAnalyticsScreenProps) {
  const isIos = platform === 'ios';
  const topInsetClass = isNativeAndroid
    ? 'pt-4'
    : isIos
      ? 'pt-4 sm:pt-[54px]'
      : 'pt-4 sm:pt-[42px]';
  const activeCard = cards[activeCardIndex] ?? cards[0];
  const theme = MAIN_BANK_THEMES[activeCard.bankId];

  const [selectedCardFilter, setSelectedCardFilter] = useState<'all' | string>(initialCardFilter);
  const [period, setPeriod] = useState<'day' | 'week' | 'month' | 'quarter'>('month');
  const [activeWeekIdx, setActiveWeekIdx] = useState<number>(3);

  useEffect(() => {
    setSelectedCardFilter(initialCardFilter);
  }, [initialCardFilter, visitKey]);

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

  const filteredTransactions = useMemo(() => {
    const nowSec = Math.floor(Date.now() / 1000);
    const maxAgeSecs =
      period === 'day'
        ? 86_400
        : period === 'week'
          ? 7 * 86_400
          : period === 'month'
            ? 30 * 86_400
            : 90 * 86_400;
    return transactions.filter((tx) => {
      if (selectedCardFilter !== 'all' && tx.cardId !== selectedCardFilter) return false;
      const cat = (tx.category ?? '').toUpperCase();
      if (cat === 'SELF_TRANSFER' || cat === 'INTERNAL_TRANSFER') return false;
      if (tx.occurredAt && nowSec - tx.occurredAt > maxAgeSecs) return false;
      return true;
    });
  }, [period, selectedCardFilter, transactions]);

  const topMerchants = useMemo(() => {
    const map = new Map<string, { merchant: string; totalUzs: number; count: number }>();
    for (const tx of filteredTransactions) {
      if (tx.amountUzs >= 0) continue;
      const abs = Math.abs(tx.amountUzs);
      const key = tx.merchant.trim() || '—';
      const prev = map.get(key) ?? { merchant: key, totalUzs: 0, count: 0 };
      prev.totalUzs += abs;
      prev.count += 1;
      map.set(key, prev);
    }
    return [...map.values()].sort((a, b) => b.totalUzs - a.totalUzs).slice(0, 5);
  }, [filteredTransactions]);

  const { totalIncomeUzs, totalSpendUzs, incomeCount, spendCount, weeklySeries } = useMemo(() => {
    let income = 0;
    let spend = 0;
    let inCount = 0;
    let outCount = 0;
    const buckets = [0, 0, 0, 0];
    const nowSec = Math.floor(Date.now() / 1000);
    const weekSecs = 7 * 86_400;

    for (const tx of filteredTransactions) {
      if (tx.amountUzs > 0) {
        income += tx.amountUzs;
        inCount += 1;
      } else if (tx.amountUzs < 0) {
        const abs = Math.abs(tx.amountUzs);
        spend += abs;
        outCount += 1;
        const age = Math.max(0, nowSec - (tx.occurredAt ?? nowSec));
        const bucketFromNow = Math.floor(age / weekSecs);
        if (bucketFromNow < 4) {
          buckets[3 - bucketFromNow] += abs;
        }
      }
    }

    if (selectedCardFilter === 'all' && analytics && transactions.length === 0) {
      return {
        totalIncomeUzs: tiyinToUzs(analytics.total_income_tiyin),
        totalSpendUzs: tiyinToUzs(analytics.total_spend_tiyin),
        incomeCount: 0,
        spendCount: 0,
        weeklySeries: analytics.weekly_spend.map((w) => ({
          id: w.id,
          label: w.label,
          amountUzs: tiyinToUzs(w.amount_tiyin),
        })),
      };
    }

    return {
      totalIncomeUzs: income,
      totalSpendUzs: spend,
      incomeCount: inCount,
      spendCount: outCount,
      weeklySeries: [
        { id: 'w1', label: t('analytics.weekShort', { n: 1 }), amountUzs: buckets[0] },
        { id: 'w2', label: t('analytics.weekShort', { n: 2 }), amountUzs: buckets[1] },
        { id: 'w3', label: t('analytics.weekShort', { n: 3 }), amountUzs: buckets[2] },
        { id: 'w4', label: t('analytics.weekShort', { n: 4 }), amountUzs: buckets[3] },
      ],
    };
  }, [analytics, filteredTransactions, selectedCardFilter]);

  const focusedWeek =
    weeklySeries[activeWeekIdx] ??
    weeklySeries[weeklySeries.length - 1] ?? {
      id: 'w4',
      label: '',
      amountUzs: 0,
    };

  return (
    <div
      data-testid="main-analytics-screen"
      style={{ backgroundImage: theme.historyTopTint }}
      className="flex h-full w-full flex-col bg-[#FAFAFC]"
    >
      <div className={`flex shrink-0 items-center justify-between px-4 ${topInsetClass}`}>
        <button
          type="button"
          data-testid="analytics-back-btn"
          aria-label={t('analytics.backAria')}
          onClick={onBack}
          className="flex h-9 w-9 items-center justify-center rounded-full text-[#111114] transition-colors hover:bg-black/5 active:scale-95 cursor-pointer"
        >
          <ChevronLeft className="h-[21px] w-[21px]" strokeWidth={2} />
        </button>

        <h1 className="text-[15.5px] font-semibold tracking-[-0.02em] text-[#111114]">
          {t('analytics.title')}
        </h1>

        <button
          type="button"
          data-testid="analytics-open-history-btn"
          aria-label={t('analytics.historyAria')}
          onClick={onOpenTransactions}
          className="flex h-9 w-9 items-center justify-center rounded-full text-[#111114] transition-colors hover:bg-black/5 active:scale-95 cursor-pointer"
        >
          <Clock className="h-[17px] w-[17px]" strokeWidth={2} />
        </button>
      </div>

      <div className="mt-2.5 flex shrink-0 justify-center px-5">
        <button
          type="button"
          data-testid="analytics-card-selector"
          onClick={handleCycleCardFilter}
          className="inline-flex h-[34px] items-center gap-2 rounded-full bg-[#111114] pl-1.5 pr-3 text-white shadow-[0_6px_16px_rgba(17,17,20,0.14)] transition-transform active:scale-[0.97] cursor-pointer"
        >
          <RealBankCardThumb bankId={selectedCardObj.bankId} size="pill" />
          <PaymentNetworkSvg network={selectedCardObj.network} />
          <span className="text-[12px] font-medium tracking-[-0.01em] tabular-nums">
            {selectedCardFilter === 'all' ? t('analytics.allCards') : `•••• ${selectedCardObj.last4}`}
          </span>
          <ChevronDown className="h-3.5 w-3.5 text-white/70" strokeWidth={2.2} />
        </button>
      </div>

      <div className="mt-2.5 flex shrink-0 justify-center gap-1.5 px-5" data-testid="analytics-period-switcher">
        {(['day', 'week', 'month', 'quarter'] as const).map((p) => (
          <button
            key={p}
            type="button"
            data-testid={`analytics-period-${p}`}
            onClick={() => setPeriod(p)}
            className={`h-[28px] rounded-full px-3 text-[11.5px] font-medium transition-colors cursor-pointer ${
              period === p
                ? 'bg-[#111114] text-white'
                : 'bg-white text-[#52525B] ring-1 ring-[#EAEAEF]'
            }`}
          >
            {t(`analytics.period.${p}`)}
          </button>
        ))}
      </div>

      <div
        key={`analytics-visit-${visitKey}`}
        data-testid="analytics-scroll-container"
        className="mt-3.5 flex-1 overflow-y-auto px-5 pb-[106px] no-scrollbar"
      >
        <div className="grid grid-cols-2 gap-2.5">
          <div
            data-testid="analytics-income-tile"
            style={{ animationDelay: '20ms' }}
            className="stagger-item-in rounded-[20px] bg-white p-3.5 ring-1 ring-[#EAEAEF]"
          >
            <div className="flex items-center justify-between">
              <span className="text-[12px] font-medium text-[#71717A]">{t('analytics.income')}</span>
              <span className="flex h-6 w-6 items-center justify-center rounded-full bg-[#ECFDF5] text-[#059669]">
                <ArrowDownLeft className="h-3.5 w-3.5" strokeWidth={2.2} />
              </span>
            </div>
            <p className="mt-2 text-[15px] leading-[19px] font-semibold tracking-[-0.02em] text-[#059669] tabular-nums">
              +{formatUzs(totalIncomeUzs)}
            </p>
            <p className="mt-1 text-[11px] leading-none text-[#71717A]">
              {t('analytics.incomeCount', { count: incomeCount })}
            </p>
          </div>

          <div
            data-testid="analytics-spend-tile"
            style={{ animationDelay: '65ms' }}
            className="stagger-item-in rounded-[20px] bg-white p-3.5 ring-1 ring-[#EAEAEF]"
          >
            <div className="flex items-center justify-between">
              <span className="text-[12px] font-medium text-[#71717A]">{t('analytics.spend')}</span>
              <span className="flex h-6 w-6 items-center justify-center rounded-full bg-[#F4F4F6] text-[#111114]">
                <ArrowUpRight className="h-3.5 w-3.5" strokeWidth={2.2} />
              </span>
            </div>
            <p className="mt-2 text-[15px] leading-[19px] font-semibold tracking-[-0.02em] text-[#111114] tabular-nums">
              {formatUzs(totalSpendUzs)}
            </p>
            <p className="mt-1 text-[11px] leading-none font-medium text-[#71717A]">
              {t('wave.opsCount', { count: spendCount })}
            </p>
          </div>
        </div>

        <SpendingCategoriesChart
          transactions={filteredTransactions}
          onAskTiyinSpending={onAskTiyinSpending}
        />

        <section
          data-testid="analytics-weekly-card"
          aria-label={t('analytics.weeklyAria')}
          style={{ animationDelay: '220ms' }}
          className="stagger-item-in mt-3 rounded-[22px] bg-white p-3.5 ring-1 ring-[#EAEAEF]"
        >
          <div className="flex items-baseline justify-between gap-2">
            <div>
              <h3 className="text-[14.5px] leading-[18px] font-semibold tracking-[-0.02em] text-[#111114]">
                {t('analytics.weeklyTitle')}
              </h3>
              <p className="mt-0.5 text-[11.5px] leading-[14px] text-[#71717A]">
                {focusedWeek.label} · {t('analytics.days28')}
              </p>
            </div>
            <span
              data-testid="analytics-weekly-value"
              className="text-[13.5px] font-semibold tracking-[-0.02em] text-[#111114] tabular-nums"
            >
              {formatUzs(focusedWeek.amountUzs)}
            </span>
          </div>

          <div className="mt-3 h-[92px] w-full">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart
                data={weeklySeries}
                margin={{ top: 4, right: 2, left: 2, bottom: 0 }}
                barCategoryGap="24%"
              >
                <XAxis
                  dataKey="label"
                  axisLine={false}
                  tickLine={false}
                  tick={{ fill: '#71717A', fontSize: 11, fontWeight: 500 }}
                  dy={4}
                />
                <Bar
                  dataKey="amountUzs"
                  radius={[8, 8, 8, 8]}
                  isAnimationActive
                  animationDuration={480}
                >
                  {weeklySeries.map((entry, idx) => (
                    <Cell
                      key={entry.id}
                      fill={idx === activeWeekIdx ? '#111114' : '#E4E4EA'}
                      className="cursor-pointer transition-colors duration-200"
                      onClick={() => setActiveWeekIdx(idx)}
                      onMouseEnter={() => setActiveWeekIdx(idx)}
                    />
                  ))}
                </Bar>
              </BarChart>
            </ResponsiveContainer>
          </div>
        </section>

        <section
          data-testid="analytics-merchants-card"
          style={{ animationDelay: '260ms' }}
          className="stagger-item-in mt-3 rounded-[22px] bg-white p-3.5 ring-1 ring-[#EAEAEF]"
        >
          <h3 className="text-[14.5px] leading-[18px] font-semibold tracking-[-0.02em] text-[#111114]">
            {t('analytics.topMerchants')}
          </h3>
          {topMerchants.length === 0 ? (
            <p className="mt-2 text-[12px] text-[#71717A]">{t('analytics.noMerchants')}</p>
          ) : (
            <div className="mt-2.5 divide-y divide-[#F1F1F4]">
              {topMerchants.map((m) => (
                <div key={m.merchant} className="flex items-center justify-between py-2 text-[13px]">
                  <div className="min-w-0 pr-3">
                    <p className="truncate font-medium text-[#111114]">{m.merchant}</p>
                    <p className="text-[11px] text-[#71717A]">{t('wave.opsCount', { count: m.count })}</p>
                  </div>
                  <span className="shrink-0 font-semibold text-[#111114] tabular-nums">
                    {formatUzs(m.totalUzs)}
                  </span>
                </div>
              ))}
            </div>
          )}
          <p className="mt-2 text-[10.5px] text-[#A1A1AA]">{t('analytics.selfTransferNote')}</p>
        </section>
      </div>
    </div>
  );
}
