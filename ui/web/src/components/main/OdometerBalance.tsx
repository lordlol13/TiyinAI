import { memo, useEffect, useRef, useState } from 'react';
import { formatUzsNumberOnly } from '../../types/mainApp';
import {
  buildColumnPlans,
  CYCLIC_DIGITS,
  easeMechanicalOdometer,
  getDigitAtPlace,
  SLOT_HEIGHT_EM,
  wheelToStripTranslate,
} from '../../utils/odometerMath';

export interface OdometerBalanceProps {
  amountUzs: number;
  /** Active card identifier so we distinguish same-card balance updates from card switches */
  accountKey?: string;
  /** Defers the vertical scroll animation until the wallet header is visible (e.g. after returning from Пополнить / Переводы / Tiyin) */
  isVisible?: boolean;
  /** Fires right when the visible balance counter starts scrolling (deltaUzs + whether same card updated) */
  onCounterStart?: (deltaUzs: number, isSameAccount: boolean) => void;
  className?: string;
  'data-testid'?: string;
}

/**
 * Precision vertical-scrolling mechanical odometer for wallet balances.
 * Drives seamless cyclic 12-glyph vertical digit ribbons directly via rAF at 60 FPS
 * (zero per-frame React re-renders, zero 9 <-> 0 snap-back), with deferred playback
 * when returning to Кошелёк after a top-up, transfer, or Tiyin Chat payment.
 */
export const OdometerBalance = memo(function OdometerBalance({
  amountUzs,
  accountKey,
  isVisible = true,
  onCounterStart,
  className = '',
  'data-testid': testId,
}: OdometerBalanceProps) {
  const safeTarget = Math.max(0, Math.round(amountUzs));

  const [settledAmount, setSettledAmount] = useState(safeTarget);
  const [renderedPlaces, setRenderedPlaces] = useState(() => String(safeTarget).length);
  const [isScrolling, setIsScrolling] = useState(false);
  const [direction, setDirection] = useState<'up' | 'down' | 'idle'>('idle');
  const [pulseClass, setPulseClass] = useState('');

  // Stable refs for 60 FPS direct-DOM drum transforms (never remounts digit columns!)
  const stripElRefs = useRef<Record<number, HTMLSpanElement | null>>({});
  const colWrapElRefs = useRef<Record<number, HTMLSpanElement | null>>({});
  const spacerElRefs = useRef<Record<number, HTMLSpanElement | null>>({});
  const committedValRef = useRef(safeTarget);
  const currentWheelRef = useRef<Record<number, number>>({});
  const lastAccountKeyRef = useRef(accountKey);
  const onCounterStartRef = useRef(onCounterStart);
  const rafRef = useRef<number | null>(null);
  const deferTimerRef = useRef<number | null>(null);
  const pulseTimerRef = useRef<number | null>(null);
  const pendingFromHiddenRef = useRef(false);

  onCounterStartRef.current = onCounterStart;

  // Initialize wheel positions on first render
  if (Object.keys(currentWheelRef.current).length === 0) {
    const len = String(safeTarget).length;
    for (let p = 0; p < len; p += 1) {
      currentWheelRef.current[p] = getDigitAtPlace(safeTarget, p);
    }
  }

  // Sync static DOM wheel transforms whenever settledAmount or renderedPlaces settles
  useEffect(() => {
    if (isScrolling) return;
    const len = String(settledAmount).length;
    for (let p = 0; p < Math.max(len, renderedPlaces); p += 1) {
      const digit = getDigitAtPlace(settledAmount, p);
      currentWheelRef.current[p] = digit;
      const stripEl = stripElRefs.current[p];
      if (stripEl) {
        stripEl.style.transform = wheelToStripTranslate(digit);
      }
      const wrapEl = colWrapElRefs.current[p];
      if (wrapEl) {
        wrapEl.style.width = '0.62em';
        wrapEl.style.opacity = '1';
      }
      const spacerEl = spacerElRefs.current[p];
      if (spacerEl) {
        spacerEl.style.width = '0.25em';
      }
    }
  }, [settledAmount, renderedPlaces, isScrolling]);

  useEffect(() => {
    // Hold previous balance while wallet header is hidden behind Пополнить / Переводы / Tiyin Chat
    // so the user watches the full vertical digit scroll live upon returning to Кошелёк.
    if (!isVisible) {
      if (committedValRef.current !== safeTarget) {
        pendingFromHiddenRef.current = true;
      }
      return;
    }

    const fromVal = committedValRef.current;
    const toVal = safeTarget;
    const prevAccount = lastAccountKeyRef.current;
    const isSameAccount =
      prevAccount === undefined || accountKey === undefined || prevAccount === accountKey;
    lastAccountKeyRef.current = accountKey;

    if (fromVal === toVal) {
      pendingFromHiddenRef.current = false;
      return;
    }

    if (rafRef.current !== null) {
      window.cancelAnimationFrame(rafRef.current);
      rafRef.current = null;
    }
    if (deferTimerRef.current !== null) {
      window.clearTimeout(deferTimerRef.current);
      deferTimerRef.current = null;
    }

    const prefersReducedMotion =
      typeof window !== 'undefined' &&
      window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;

    if (prefersReducedMotion) {
      pendingFromHiddenRef.current = false;
      committedValRef.current = toVal;
      setSettledAmount(toVal);
      setRenderedPlaces(String(toVal).length);
      setIsScrolling(false);
      setDirection('idle');
      return;
    }

    const diff = toVal - fromVal;
    const nextDir: 'up' | 'down' = diff > 0 ? 'up' : 'down';
    const wasDeferred = pendingFromHiddenRef.current;
    pendingFromHiddenRef.current = false;

    const { maxPlaces, plans } = buildColumnPlans(fromVal, toVal, isSameAccount);
    setRenderedPlaces(maxPlaces);

    const launchScroll = () => {
      setDirection(nextDir);
      setIsScrolling(true);
      onCounterStartRef.current?.(diff, isSameAccount);

      // Trigger subtle directional glow/scale pulse on same-account balance updates without remounting drums
      if (isSameAccount) {
        if (pulseTimerRef.current !== null) {
          window.clearTimeout(pulseTimerRef.current);
        }
        setPulseClass('');
        window.requestAnimationFrame(() => {
          setPulseClass(
            nextDir === 'up' ? 'balance-counter-pulse-up' : 'balance-counter-pulse-down'
          );
        });
        pulseTimerRef.current = window.setTimeout(() => {
          setPulseClass('');
          pulseTimerRef.current = null;
        }, 820);
      }

      // Snap initial drum poses right before frame 1 so entering/changing columns start at exact origin
      for (const plan of plans) {
        const stripEl = stripElRefs.current[plan.place];
        if (stripEl) {
          stripEl.style.transform = wheelToStripTranslate(plan.fromWheel);
        }
        const wrapEl = colWrapElRefs.current[plan.place];
        if (wrapEl) {
          if (plan.entering) {
            wrapEl.style.width = '0em';
            wrapEl.style.opacity = '0';
          } else {
            wrapEl.style.width = '0.62em';
            wrapEl.style.opacity = '1';
          }
        }
        const spacerEl = spacerElRefs.current[plan.place];
        if (spacerEl) {
          spacerEl.style.width = plan.entering ? '0em' : '0.25em';
        }
      }

      let startTime: number | null = null;
      const totalEndMs = plans.reduce(
        (acc, p) => Math.max(acc, p.delayMs + p.durationMs),
        700
      );

      const tick = (now: number) => {
        if (startTime === null) {
          startTime = now;
        }
        const elapsed = Math.max(0, now - startTime);

        for (const plan of plans) {
          const localElapsed = Math.max(0, elapsed - plan.delayMs);
          const rawT = Math.max(0, Math.min(1, localElapsed / plan.durationMs));
          const eased = easeMechanicalOdometer(rawT);

          const wheelVal = plan.fromWheel + (plan.toWheel - plan.fromWheel) * eased;
          currentWheelRef.current[plan.place] = wheelVal;

          const stripEl = stripElRefs.current[plan.place];
          if (stripEl) {
            stripEl.style.transform = wheelToStripTranslate(wheelVal);
          }

          const wrapEl = colWrapElRefs.current[plan.place];
          const spacerEl = spacerElRefs.current[plan.place];
          if (plan.entering) {
            const enterT = Math.min(1, rawT * 2.2);
            const smoothEnter = 1 - Math.pow(1 - enterT, 3);
            if (wrapEl) {
              wrapEl.style.width = `${(0.62 * smoothEnter).toFixed(4)}em`;
              wrapEl.style.opacity = smoothEnter.toFixed(3);
            }
            if (spacerEl) {
              spacerEl.style.width = `${(0.25 * smoothEnter).toFixed(4)}em`;
            }
          } else if (plan.exiting) {
            const exitT = Math.min(1, rawT * 1.85);
            const smoothExit = 1 - Math.pow(1 - exitT, 3);
            if (wrapEl) {
              wrapEl.style.width = `${(0.62 * (1 - smoothExit)).toFixed(4)}em`;
              wrapEl.style.opacity = (1 - smoothExit).toFixed(3);
            }
            if (spacerEl) {
              spacerEl.style.width = `${(0.25 * (1 - smoothExit)).toFixed(4)}em`;
            }
          }
        }

        if (elapsed >= totalEndMs) {
          committedValRef.current = toVal;
          const finalLen = String(toVal).length;
          for (let p = 0; p < finalLen; p += 1) {
            const finalDigit = getDigitAtPlace(toVal, p);
            currentWheelRef.current[p] = finalDigit;
            const stripEl = stripElRefs.current[p];
            if (stripEl) {
              stripEl.style.transform = wheelToStripTranslate(finalDigit);
            }
            const wrapEl = colWrapElRefs.current[p];
            if (wrapEl) {
              wrapEl.style.width = '0.62em';
              wrapEl.style.opacity = '1';
            }
            const spacerEl = spacerElRefs.current[p];
            if (spacerEl) {
              spacerEl.style.width = '0.25em';
            }
          }
          setSettledAmount(toVal);
          setRenderedPlaces(finalLen);
          setIsScrolling(false);
          rafRef.current = null;
          return;
        }

        rafRef.current = window.requestAnimationFrame(tick);
      };

      rafRef.current = window.requestAnimationFrame(tick);
    };

    if (wasDeferred) {
      deferTimerRef.current = window.setTimeout(() => {
        deferTimerRef.current = null;
        launchScroll();
      }, 160);
    } else {
      // Wait 1 paint frame if renderedPlaces expanded so new column refs are mounted
      rafRef.current = window.requestAnimationFrame(() => {
        launchScroll();
      });
    }

    return () => {
      if (rafRef.current !== null) {
        window.cancelAnimationFrame(rafRef.current);
        rafRef.current = null;
      }
      if (deferTimerRef.current !== null) {
        window.clearTimeout(deferTimerRef.current);
        deferTimerRef.current = null;
      }
    };
  }, [safeTarget, accountKey, isVisible]);

  useEffect(() => {
    return () => {
      if (rafRef.current !== null) window.cancelAnimationFrame(rafRef.current);
      if (deferTimerRef.current !== null) window.clearTimeout(deferTimerRef.current);
      if (pulseTimerRef.current !== null) window.clearTimeout(pulseTimerRef.current);
    };
  }, []);

  const targetFormatted = formatUzsNumberOnly(safeTarget);
  const placesDesc: number[] = [];
  for (let p = renderedPlaces - 1; p >= 0; p -= 1) {
    placesDesc.push(p);
  }

  const digitTintClass = isScrolling
    ? direction === 'up'
      ? 'text-[#D1FAE5]'
      : 'text-[#FEF3C7]'
    : '';

  return (
    <p
      data-testid={testId}
      data-animating={isScrolling ? 'true' : 'false'}
      data-target-balance={safeTarget}
      data-balance-direction={direction}
      aria-label={`${targetFormatted} UZS`}
      className={`inline-flex items-baseline justify-center tabular-nums ${className}`}
    >
      <span className="sr-only">{targetFormatted} UZS</span>
      <span
        aria-hidden="true"
        className={`inline-flex items-baseline transition-colors duration-300 ${pulseClass} ${digitTintClass}`}
      >
        {placesDesc.map((place) => {
          const showTrailingSpacer = place > 0 && place % 3 === 0;

          return (
            <span key={`slot-${place}`} className="inline-flex items-baseline">
              <span
                ref={(el) => {
                  colWrapElRefs.current[place] = el;
                  if (el && !el.dataset.odometerWrapInit) {
                    el.dataset.odometerWrapInit = '1';
                    el.style.width = '0.62em';
                    el.style.opacity = '1';
                  }
                }}
                data-testid={`odometer-col-${place}`}
                style={{
                  height: `${SLOT_HEIGHT_EM}em`,
                  lineHeight: `${SLOT_HEIGHT_EM}em`,
                  maskImage:
                    'linear-gradient(180deg, transparent 0%, #000 18%, #000 82%, transparent 100%)',
                  WebkitMaskImage:
                    'linear-gradient(180deg, transparent 0%, #000 18%, #000 82%, transparent 100%)',
                  willChange: 'width, opacity',
                }}
                className="relative inline-block overflow-hidden align-top"
              >
                <span
                  ref={(el) => {
                    stripElRefs.current[place] = el;
                    if (el && !el.dataset.odometerStripInit) {
                      el.dataset.odometerStripInit = '1';
                      const initWheel =
                        currentWheelRef.current[place] ??
                        getDigitAtPlace(settledAmount, place);
                      el.style.transform = wheelToStripTranslate(initWheel);
                    }
                  }}
                  style={{
                    willChange: 'transform',
                  }}
                  className="flex flex-col items-center"
                >
                  {CYCLIC_DIGITS.map((glyph, glyphIdx) => (
                    <span
                      key={glyphIdx}
                      style={{
                        height: `${SLOT_HEIGHT_EM}em`,
                        lineHeight: `${SLOT_HEIGHT_EM}em`,
                      }}
                      className="flex shrink-0 items-center justify-center"
                    >
                      {glyph}
                    </span>
                  ))}
                </span>
              </span>
              {showTrailingSpacer && (
                <span
                  ref={(el) => {
                    spacerElRefs.current[place] = el;
                    if (el && !el.dataset.odometerSpacerInit) {
                      el.dataset.odometerSpacerInit = '1';
                      el.style.width = '0.25em';
                    }
                  }}
                  className="inline-block overflow-hidden"
                >
                  &nbsp;
                </span>
              )}
            </span>
          );
        })}
        <span className="ml-[0.24em]">UZS</span>
      </span>
    </p>
  );
});
