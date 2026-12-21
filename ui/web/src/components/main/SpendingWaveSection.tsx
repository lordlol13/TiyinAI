import { memo, useEffect, useMemo, useRef, useState } from 'react';
import { getLocale, t } from '../../i18n/index.ts';
import { formatUzs, type WalletTransaction } from '../../types/mainApp';
import type { ProgressiveBankId } from '../../utils/blankCardTextures';
import {
  buildCatmullRomSegments,
  buildDailyPointsFromTransactions,
  type CubicSegment,
  easeOutCubic,
  evaluateSplineYAtRatio,
  FLAT_BASELINE_Y,
  normalizePointsToY,
  segmentsToPaths,
  VB_H,
  VB_W,
} from '../../utils/spendingWaveMath';

export interface SpendingWaveSectionProps {
  bankId: ProgressiveBankId;
  cardId: string;
  transactions: WalletTransaction[];
  isVisible: boolean;
}

const BANK_ACCENTS: Record<ProgressiveBankId, { accentHex: string; accentRgb: readonly [number, number, number] }> = {
  uzum: { accentHex: '#7C3AED', accentRgb: [124, 58, 237] },
  monix: { accentHex: '#10B981', accentRgb: [16, 185, 129] },
  avo: { accentHex: '#D4AF37', accentRgb: [212, 175, 55] },
  tez: { accentHex: '#18181B', accentRgb: [24, 24, 27] },
  tbc: { accentHex: '#57534E', accentRgb: [87, 83, 78] },
  humo: { accentHex: '#B48A22', accentRgb: [180, 138, 34] },
  uzcard: { accentHex: '#1D4ED8', accentRgb: [29, 78, 216] },
  visa: { accentHex: '#2563EB', accentRgb: [37, 99, 235] },
  mastercard: { accentHex: '#EA580C', accentRgb: [234, 88, 12] },
  unionpay: { accentHex: '#007B84', accentRgb: [0, 123, 132] },
  kapitalbank: { accentHex: '#E11D48', accentRgb: [225, 29, 72] },
  hamkorbank: { accentHex: '#059669', accentRgb: [5, 150, 105] },
  nbu: { accentHex: '#003A70', accentRgb: [0, 58, 112] },
  ipakyuli: { accentHex: '#0D9488', accentRgb: [13, 148, 136] },
  agrobank: { accentHex: '#16A34A', accentRgb: [22, 163, 74] },
  asakabank: { accentHex: '#B91C1C', accentRgb: [185, 28, 28] },
  aloqabank: { accentHex: '#0284C7', accentRgb: [2, 132, 199] },
  ipoteka: { accentHex: '#1E40AF', accentRgb: [30, 64, 175] },
  infinbank: { accentHex: '#0F766E', accentRgb: [15, 118, 110] },
  ofb: { accentHex: '#1D4ED8', accentRgb: [29, 78, 216] },
  anorbank: { accentHex: '#DC2626', accentRgb: [220, 38, 38] },
};

export const SpendingWaveSection = memo(function SpendingWaveSection({
  bankId,
  cardId,
  transactions,
  isVisible,
}: SpendingWaveSectionProps) {
  const accent = BANK_ACCENTS[bankId] ?? BANK_ACCENTS.uzum;
  const { points, monthlyTotalUzs, txCount } = useMemo(
    () => buildDailyPointsFromTransactions(cardId, transactions, new Date(), getLocale()),
    [cardId, transactions],
  );
  const profile = useMemo(
    () => ({
      ...accent,
      points,
      monthlyTotalUzs,
      normBadgeText: txCount > 0 ? t('wave.opsCount', { count: txCount }) : t('wave.noSpend'),
    }),
    [accent, monthlyTotalUzs, points, txCount],
  );
  const targetYs = useMemo(() => normalizePointsToY(profile.points), [profile.points]);

  const [scrubbedIndex, setScrubbedIndex] = useState<number | null>(null);
  const isScrubbing = scrubbedIndex !== null;
  const activeDay = scrubbedIndex !== null ? profile.points[scrubbedIndex] ?? null : null;

  const waveSurfaceRef = useRef<HTMLDivElement | null>(null);
  const strokePathRef = useRef<SVGPathElement | null>(null);
  const fillPathRef = useRef<SVGPathElement | null>(null);
  const gradStopTopRef = useRef<SVGStopElement | null>(null);
  const gradStopMidRef = useRef<SVGStopElement | null>(null);
  const gradStopBotRef = useRef<SVGStopElement | null>(null);
  const hairlineRef = useRef<HTMLDivElement | null>(null);
  const nodeDotRef = useRef<HTMLDivElement | null>(null);
  const nodeRingRef = useRef<HTMLSpanElement | null>(null);
  const nodeHaloRef = useRef<HTMLSpanElement | null>(null);
  const miniPillRef = useRef<HTMLDivElement | null>(null);

  const currentYsRef = useRef<number[]>(targetYs.map(() => FLAT_BASELINE_Y));
  const currentSegmentsRef = useRef<CubicSegment[]>(
    buildCatmullRomSegments(currentYsRef.current),
  );
  const currentRgbRef = useRef<[number, number, number]>([...profile.accentRgb]);
  const morphRafRef = useRef<number | null>(null);
  const scrubRatioRef = useRef<number | null>(null);
  const pointerDownRef = useRef<boolean>(false);

  const applyColorToDom = (rgb: readonly [number, number, number]) => {
    const r = Math.round(rgb[0]);
    const g = Math.round(rgb[1]);
    const b = Math.round(rgb[2]);
    const solid = `rgb(${r}, ${g}, ${b})`;
    if (strokePathRef.current) strokePathRef.current.setAttribute('stroke', solid);
    if (gradStopTopRef.current) gradStopTopRef.current.setAttribute('stop-color', solid);
    if (gradStopMidRef.current) gradStopMidRef.current.setAttribute('stop-color', solid);
    if (gradStopBotRef.current) gradStopBotRef.current.setAttribute('stop-color', solid);
    if (nodeRingRef.current) nodeRingRef.current.style.borderColor = solid;
    if (nodeHaloRef.current) {
      nodeHaloRef.current.style.backgroundColor = `rgba(${r}, ${g}, ${b}, 0.24)`;
    }
  };

  const positionScrubIndicator = (xRatio: number | null) => {
    const surface = waveSurfaceRef.current;
    const hairline = hairlineRef.current;
    const dot = nodeDotRef.current;
    const pill = miniPillRef.current;
    if (!surface || !hairline || !dot || !pill) return;

    if (xRatio === null) {
      hairline.style.opacity = '0';
      dot.style.opacity = '0';
      dot.style.transform = 'translate3d(-999px, -999px, 0) scale(0.7)';
      pill.style.opacity = '0';
      return;
    }

    const rect = surface.getBoundingClientRect();
    if (rect.width <= 0 || rect.height <= 0) return;

    const clampedRatio = Math.max(0.015, Math.min(0.985, xRatio));
    const yVb = evaluateSplineYAtRatio(currentSegmentsRef.current, clampedRatio);
    const xPx = clampedRatio * rect.width;
    const yPx = (yVb / VB_H) * rect.height;

    hairline.style.opacity = '1';
    hairline.style.transform = `translate3d(${xPx.toFixed(1)}px, 0, 0)`;

    dot.style.opacity = '1';
    dot.style.transform = `translate3d(${xPx.toFixed(1)}px, ${yPx.toFixed(1)}px, 0) scale(1)`;

    const pillHalfW = 34;
    const clampedPillX = Math.max(pillHalfW + 10, Math.min(rect.width - pillHalfW - 10, xPx));
    const clampedPillY = Math.max(16, yPx - 28);
    pill.style.opacity = '1';
    pill.style.transform = `translate3d(${clampedPillX.toFixed(1)}px, ${clampedPillY.toFixed(1)}px, 0)`;
  };

  useEffect(() => {
    if (!isVisible) return;
    if (morphRafRef.current !== null) {
      window.cancelAnimationFrame(morphRafRef.current);
      morphRafRef.current = null;
    }

    const fromYs = [...currentYsRef.current];
    const toYs = targetYs;
    const fromRgb: [number, number, number] = [...currentRgbRef.current];
    const toRgb = profile.accentRgb;
    const startMs = performance.now();
    const durationMs = 460;

    const tick = (now: number) => {
      const rawT = Math.min(1, (now - startMs) / durationMs);
      const t = easeOutCubic(rawT);

      const nextYs = toYs.map((targetY, idx) => {
        const startY = fromYs[idx] ?? FLAT_BASELINE_Y;
        return startY + (targetY - startY) * t;
      });
      currentYsRef.current = nextYs;
      const segs = buildCatmullRomSegments(nextYs);
      currentSegmentsRef.current = segs;
      const { strokeD, fillD } = segmentsToPaths(segs);

      if (strokePathRef.current) strokePathRef.current.setAttribute('d', strokeD);
      if (fillPathRef.current) fillPathRef.current.setAttribute('d', fillD);

      const nextRgb: [number, number, number] = [
        fromRgb[0] + (toRgb[0] - fromRgb[0]) * t,
        fromRgb[1] + (toRgb[1] - fromRgb[1]) * t,
        fromRgb[2] + (toRgb[2] - fromRgb[2]) * t,
      ];
      currentRgbRef.current = nextRgb;
      applyColorToDom(nextRgb);

      if (scrubRatioRef.current !== null) {
        positionScrubIndicator(scrubRatioRef.current);
      }

      if (rawT < 1) {
        morphRafRef.current = window.requestAnimationFrame(tick);
      } else {
        morphRafRef.current = null;
      }
    };

    morphRafRef.current = window.requestAnimationFrame(tick);
    return () => {
      if (morphRafRef.current !== null) {
        window.cancelAnimationFrame(morphRafRef.current);
        morphRafRef.current = null;
      }
    };
  }, [bankId, isVisible, profile.accentRgb, targetYs]);

  const updateScrubFromClientX = (clientX: number) => {
    const surface = waveSurfaceRef.current;
    if (!surface) return;
    const rect = surface.getBoundingClientRect();
    if (rect.width <= 0) return;

    const ratio = Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
    scrubRatioRef.current = ratio;
    positionScrubIndicator(ratio);

    const maxIdx = profile.points.length - 1;
    const nextIdx = Math.max(0, Math.min(maxIdx, Math.round(ratio * maxIdx)));
    setScrubbedIndex((prev) => (prev === nextIdx ? prev : nextIdx));
  };

  const clearScrub = () => {
    pointerDownRef.current = false;
    scrubRatioRef.current = null;
    positionScrubIndicator(null);
    setScrubbedIndex(null);
  };

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    pointerDownRef.current = true;
    try {
      e.currentTarget.setPointerCapture(e.pointerId);
    } catch {
    }
    updateScrubFromClientX(e.clientX);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!pointerDownRef.current && e.pointerType === 'touch') return;
    updateScrubFromClientX(e.clientX);
  };

  const handlePointerUp = (e: React.PointerEvent<HTMLDivElement>) => {
    if (pointerDownRef.current) {
      try {
        e.currentTarget.releasePointerCapture(e.pointerId);
      } catch {
      }
    }
    clearScrub();
  };

  const mountSeedRef = useRef<{
    fillD: string;
    strokeD: string;
    accentHex: string;
    haloBg: string;
  } | null>(null);
  if (mountSeedRef.current === null) {
    const basePaths = segmentsToPaths(currentSegmentsRef.current);
    mountSeedRef.current = {
      fillD: basePaths.fillD,
      strokeD: basePaths.strokeD,
      accentHex: profile.accentHex,
      haloBg: `rgba(${profile.accentRgb[0]}, ${profile.accentRgb[1]}, ${profile.accentRgb[2]}, 0.24)`,
    };
  }
  const mountSeed = mountSeedRef.current;

  return (
    <section
      data-testid="wallet-spending-wave-section"
      data-wave-bank={bankId}
      data-wave-scrubbing={isScrubbing ? '1' : '0'}
      aria-label={t('wave.ariaLabel')}
      className="relative flex flex-1 min-h-0 flex-col justify-between pt-3.5"
    >
      <div className="flex shrink-0 items-start justify-between gap-3 px-5">
        <div className="min-w-0">
          <p
            data-testid="spending-wave-label"
            className="text-[12.5px] leading-[16px] font-medium tracking-[-0.01em] text-[#71717A] transition-colors duration-150"
          >
            {activeDay ? activeDay.dayLabel : t('wave.cardSpend')}
          </p>
          <p
            data-testid="spending-wave-amount"
            className="mt-0.5 text-[22px] leading-[27px] font-semibold tracking-[-0.025em] text-[#111114] tabular-nums"
          >
            {formatUzs(activeDay ? activeDay.amountUzs : profile.monthlyTotalUzs)}
          </p>
        </div>

        <span
          data-testid="spending-wave-badge"
          className="mt-0.5 shrink-0 rounded-full bg-[#ECFDF5] px-2.5 py-1 text-[11.5px] leading-none font-medium text-[#059669] whitespace-nowrap"
        >
          {profile.normBadgeText}
        </span>
      </div>

      <div
        ref={waveSurfaceRef}
        data-testid="spending-wave-surface"
        onPointerDown={handlePointerDown}
        onPointerMove={handlePointerMove}
        onPointerUp={handlePointerUp}
        onPointerCancel={handlePointerUp}
        onPointerLeave={clearScrub}
        className="relative mt-1 w-full flex-1 min-h-[120px] touch-none select-none cursor-ew-resize overflow-hidden"
      >
        <svg
          viewBox={`0 0 ${VB_W} ${VB_H}`}
          preserveAspectRatio="none"
          aria-hidden="true"
          className="pointer-events-none block h-full w-full"
        >
          <defs>
            <linearGradient id="tiyin-wave-fill-grad" x1="0" y1="0" x2="0" y2="1">
              <stop
                ref={gradStopTopRef}
                offset="0%"
                stopColor={mountSeed.accentHex}
                stopOpacity="0.22"
              />
              <stop
                ref={gradStopMidRef}
                offset="58%"
                stopColor={mountSeed.accentHex}
                stopOpacity="0.08"
              />
              <stop
                ref={gradStopBotRef}
                offset="100%"
                stopColor={mountSeed.accentHex}
                stopOpacity="0"
              />
            </linearGradient>
          </defs>

          <path
            ref={fillPathRef}
            d={mountSeed.fillD}
            fill="url(#tiyin-wave-fill-grad)"
          />
          <path
            ref={strokePathRef}
            d={mountSeed.strokeD}
            fill="none"
            stroke={mountSeed.accentHex}
            strokeWidth="2.5"
            strokeLinecap="round"
            strokeLinejoin="round"
            vectorEffect="non-scaling-stroke"
          />
        </svg>

        <div
          ref={hairlineRef}
          aria-hidden="true"
          data-testid="spending-wave-hairline"
          style={{
            opacity: 0,
            transform: 'translate3d(0px, 0, 0)',
            borderLeft: '1px dashed rgba(17, 17, 20, 0.22)',
            transition: 'opacity 140ms ease-out',
            willChange: 'transform, opacity',
          }}
          className="pointer-events-none absolute bottom-0 top-2 left-0 w-px"
        />

        <div
          ref={miniPillRef}
          aria-hidden="true"
          data-testid="spending-wave-pill"
          style={{
            opacity: 0,
            transform: 'translate3d(-999px, -999px, 0)',
            marginLeft: '-34px',
            marginTop: '-11px',
            transition: 'opacity 140ms ease-out',
            willChange: 'transform, opacity',
          }}
          className="pointer-events-none absolute left-0 top-0 flex h-[22px] w-[68px] items-center justify-center rounded-full bg-[#111114] px-2 text-[10.5px] font-medium tracking-[-0.01em] text-white shadow-[0_4px_12px_rgba(17,17,20,0.18)] tabular-nums whitespace-nowrap"
        >
          {activeDay ? activeDay.shortLabel : ''}
        </div>

        <div
          ref={nodeDotRef}
          aria-hidden="true"
          data-testid="spending-wave-dot"
          style={{
            opacity: 0,
            transform: 'translate3d(-999px, -999px, 0) scale(0.7)',
            marginLeft: '-12px',
            marginTop: '-12px',
            transition: 'opacity 140ms ease-out',
            willChange: 'transform, opacity',
          }}
          className="pointer-events-none absolute left-0 top-0 flex h-6 w-6 items-center justify-center"
        >
          <span
            ref={nodeHaloRef}
            style={{ backgroundColor: mountSeed.haloBg }}
            className="absolute inset-0 rounded-full"
          />
          <span
            ref={nodeRingRef}
            style={{ borderColor: mountSeed.accentHex }}
            className="relative h-[11px] w-[11px] rounded-full border-[2.5px] bg-white shadow-[0_2px_6px_rgba(17,17,20,0.18)]"
          />
        </div>
      </div>
    </section>
  );
});
