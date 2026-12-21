import { memo, useMemo } from 'react';
import { getOrBuildLiteBankStaticMaps } from '../../utils/dockedCardTextures';
import { getProgressiveCardSpec, ProgressiveBankId } from '../../utils/blankCardTextures';
import { TIYIN_OBVERSE_URL } from '../../constants/coinAssets';

const cardFrontDataUrlCache = new Map<ProgressiveBankId, string>();

export function getCachedRealCardFrontDataUrl(bankId: ProgressiveBankId): string {
  const existing = cardFrontDataUrlCache.get(bankId);
  if (existing) return existing;
  if (typeof document === 'undefined') return '';
  try {
    const maps = getOrBuildLiteBankStaticMaps(bankId);
    const dataUrl = maps.frontColor.toDataURL('image/png');
    cardFrontDataUrlCache.set(bankId, dataUrl);
    return dataUrl;
  } catch {
    return '';
  }
}

interface CardOverlaySafeZone {
  leftPct: string;
  bottomPct: string;
  textColor: string;
  textShadow: string;
  frostedPill?: boolean;
  edgeHighlight?: string;
}

const CARD_SAFE_ZONES: Record<ProgressiveBankId, CardOverlaySafeZone> = {
  uzum: {
    leftPct: '8.2%',
    bottomPct: '11.5%',
    textColor: 'rgba(255, 255, 255, 0.96)',
    textShadow: '0 1px 2px rgba(34, 8, 92, 0.45)',
    edgeHighlight: '0 0 0 1px rgba(88, 217, 0, 0.32)',
  },
  monix: {
    leftPct: '8.2%',
    bottomPct: '11.5%',
    textColor: '#113748',
    textShadow: '0 1px 0 rgba(255, 255, 255, 0.32)',
  },
  avo: {
    leftPct: '6.8%',
    bottomPct: '11.5%',
    textColor: 'rgba(255, 255, 255, 0.96)',
    textShadow: '0 1px 3px rgba(0, 0, 0, 0.58)',
  },
  tez: {
    leftPct: '8.2%',
    bottomPct: '11.5%',
    textColor: 'rgba(255, 255, 255, 0.92)',
    textShadow: '0 1px 2px rgba(0, 0, 0, 0.6)',
  },
  tbc: {
    leftPct: '7.6%',
    bottomPct: '9.5%',
    textColor: '#18181B',
    textShadow: 'none',
    frostedPill: true,
  },
  humo: {
    leftPct: '7.6%',
    bottomPct: '11.5%',
    textColor: 'rgba(255, 255, 255, 0.95)',
    textShadow: '0 1px 3px rgba(0, 0, 0, 0.5)',
  },
  uzcard: {
    leftPct: '8.2%',
    bottomPct: '11.5%',
    textColor: 'rgba(255, 255, 255, 0.96)',
    textShadow: '0 1px 3px rgba(10, 24, 58, 0.5)',
  },
  visa: { leftPct: '8.2%', bottomPct: '11.5%', textColor: 'rgba(255,255,255,0.96)', textShadow: '0 1px 3px rgba(15,23,42,0.55)' },
  mastercard: { leftPct: '8.2%', bottomPct: '11.5%', textColor: 'rgba(255,255,255,0.96)', textShadow: '0 1px 3px rgba(0,0,0,0.6)' },
  unionpay: { leftPct: '8.2%', bottomPct: '11.5%', textColor: 'rgba(255,255,255,0.96)', textShadow: '0 1px 3px rgba(0,30,60,0.55)' },
  kapitalbank: { leftPct: '8.2%', bottomPct: '11.5%', textColor: 'rgba(255,255,255,0.96)', textShadow: '0 1px 3px rgba(76,5,25,0.55)' },
  hamkorbank: { leftPct: '8.2%', bottomPct: '11.5%', textColor: 'rgba(255,255,255,0.96)', textShadow: '0 1px 3px rgba(2,44,34,0.55)' },
  nbu: { leftPct: '8.2%', bottomPct: '11.5%', textColor: 'rgba(255,255,255,0.96)', textShadow: '0 1px 3px rgba(12,35,64,0.55)' },
  ipakyuli: { leftPct: '8.2%', bottomPct: '11.5%', textColor: 'rgba(255,255,255,0.96)', textShadow: '0 1px 3px rgba(4,62,65,0.55)' },
  agrobank: { leftPct: '8.2%', bottomPct: '11.5%', textColor: 'rgba(255,255,255,0.96)', textShadow: '0 1px 3px rgba(5,46,22,0.55)' },
  asakabank: { leftPct: '8.2%', bottomPct: '11.5%', textColor: 'rgba(255,255,255,0.96)', textShadow: '0 1px 3px rgba(69,10,10,0.55)' },
  aloqabank: { leftPct: '8.2%', bottomPct: '11.5%', textColor: 'rgba(255,255,255,0.96)', textShadow: '0 1px 3px rgba(8,47,73,0.55)' },
  ipoteka: { leftPct: '8.2%', bottomPct: '11.5%', textColor: 'rgba(255,255,255,0.96)', textShadow: '0 1px 3px rgba(15,23,42,0.55)' },
  infinbank: { leftPct: '8.2%', bottomPct: '11.5%', textColor: 'rgba(255,255,255,0.96)', textShadow: '0 1px 3px rgba(19,78,74,0.55)' },
  ofb: { leftPct: '8.2%', bottomPct: '11.5%', textColor: 'rgba(255,255,255,0.96)', textShadow: '0 1px 3px rgba(30,58,138,0.55)' },
  anorbank: { leftPct: '8.2%', bottomPct: '11.5%', textColor: 'rgba(255,255,255,0.96)', textShadow: '0 1px 3px rgba(69,10,10,0.55)' },
};

export interface RealBankCardProps {
  bankId: ProgressiveBankId;
  last4: string;
  showLast4?: boolean;
  className?: string;
}

export const RealBankCard = memo(function RealBankCard({
  bankId,
  last4,
  showLast4 = true,
  className = '',
}: RealBankCardProps) {
  const src = useMemo(() => getCachedRealCardFrontDataUrl(bankId), [bankId]);
  const spec = getProgressiveCardSpec(bankId);
  const safe = CARD_SAFE_ZONES[bankId];

  return (
    <div
      data-real-bank-card={bankId}
      style={{
        aspectRatio: '1.586 / 1',
        backgroundColor: spec.swatchBg,
      }}
      className={`relative overflow-hidden rounded-[20px] select-none ${className}`}
    >
      {src && (
        <img
          src={src}
          alt=""
          aria-hidden="true"
          draggable={false}
          className="pointer-events-none h-full w-full object-cover"
        />
      )}

      <div
        aria-hidden="true"
        className="pointer-events-none absolute inset-0 rounded-[20px]"
        style={{
          boxShadow: safe.edgeHighlight
            ? `inset 0 1px 0 rgba(255,255,255,0.28), inset 0 -1px 0 rgba(0,0,0,0.18), ${safe.edgeHighlight}`
            : 'inset 0 1px 0 rgba(255,255,255,0.28), inset 0 -1px 0 rgba(0,0,0,0.18)',
        }}
      />

      <span
        aria-hidden={!showLast4}
        style={{
          left: safe.leftPct,
          bottom: safe.bottomPct,
          color: safe.textColor,
          textShadow: safe.textShadow,
          opacity: showLast4 ? 1 : 0,
        }}
        className={`pointer-events-none absolute font-mono text-[13px] font-semibold tracking-[0.06em] tabular-nums leading-none transition-opacity duration-300 ease-out ${
          safe.frostedPill
            ? 'rounded-full bg-white/72 px-2.5 py-1 backdrop-blur-[4px]'
            : ''
        }`}
      >
        •••• {last4}
      </span>
    </div>
  );
});

export interface RealBankCardThumbProps {
  bankId: ProgressiveBankId;
  size?: 'pill' | 'row';
  className?: string;
}

export const RealBankCardThumb = memo(function RealBankCardThumb({
  bankId,
  size = 'row',
  className = '',
}: RealBankCardThumbProps) {
  const src = useMemo(() => getCachedRealCardFrontDataUrl(bankId), [bankId]);
  const spec = getProgressiveCardSpec(bankId);
  const dims =
    size === 'pill'
      ? 'h-[15px] w-[24px] rounded-[3.5px]'
      : 'h-[23px] w-[36px] rounded-[5px]';

  return (
    <span
      data-real-card-thumb={bankId}
      style={{ backgroundColor: spec.swatchBg }}
      className={`relative inline-block shrink-0 overflow-hidden ring-1 ring-white/20 shadow-[0_1px_4px_rgba(0,0,0,0.22)] ${dims} ${className}`}
    >
      {src && (
        <img
          src={src}
          alt=""
          aria-hidden="true"
          draggable={false}
          className="h-full w-full object-cover"
        />
      )}
      <span
        aria-hidden="true"
        className="pointer-events-none absolute inset-0"
        style={{ boxShadow: 'inset 0 0.5px 0 rgba(255,255,255,0.3)' }}
      />
    </span>
  );
});

export interface RealTiyinCoinImgProps {
  size: number;
  spinning?: boolean;
  className?: string;
}

export const RealTiyinCoinImg = memo(function RealTiyinCoinImg({
  size,
  spinning = false,
  className = '',
}: RealTiyinCoinImgProps) {
  return (
    <img
      src={TIYIN_OBVERSE_URL}
      alt=""
      aria-hidden="true"
      width={size}
      height={size}
      draggable={false}
      style={{
        width: size,
        height: size,
        filter: 'drop-shadow(0 2px 4px rgba(102, 72, 12, 0.24))',
      }}
      className={`inline-block shrink-0 rounded-full object-contain select-none ${
        spinning ? 'coin-y-spin-3d' : ''
      } ${className}`}
    />
  );
});
