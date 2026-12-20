/**
 * Pure mechanical odometer digit-column planning and easing helpers.
 * Extracted from OdometerBalance.tsx for zero-dependency unit testing.
 */

export const CYCLIC_DIGITS = ['9', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', '0'] as const;
export const SLOT_HEIGHT_EM = 1.2;

export interface ColumnScrollPlan {
  place: number;
  fromWheel: number;
  toWheel: number;
  delayMs: number;
  durationMs: number;
  entering: boolean;
  exiting: boolean;
}

export function getDigitAtPlace(value: number, place: number): number {
  const pow = Math.pow(10, place);
  return Math.floor(Math.max(0, Math.round(value)) / pow) % 10;
}

export function findLowestChangedPlace(absDiff: number): number {
  if (absDiff <= 0) return -1;
  let remaining = Math.round(absDiff);
  let place = 0;
  while (remaining > 0 && remaining % 10 === 0) {
    remaining = Math.floor(remaining / 10);
    place += 1;
  }
  return place;
}

/**
 * Balanced mechanical drum curve: brief smooth acceleration into visible vertical travel,
 * followed by a crisp cubic deceleration and whisper-soft weighted settle at landing.
 */
export function easeMechanicalOdometer(t: number): number {
  if (t <= 0) return 0;
  if (t >= 1) return 1;
  const ramped = Math.pow(t, 1.18);
  const inv = 1 - ramped;
  const cubicOut = 1 - inv * inv * inv;
  const settle = t > 0.68 ? Math.sin((t - 0.68) * Math.PI * 3.125) * (1 - t) * 0.016 : 0;
  return cubicOut + settle;
}

export function wheelToStripTranslate(wheelVal: number): string {
  const wrapped = ((wheelVal % 10) + 10) % 10;
  const stripIndex = wrapped + 1; // Always in [1, 11)
  const pct = (stripIndex / CYCLIC_DIGITS.length) * 100;
  return `translate3d(0, -${pct.toFixed(5)}%, 0)`;
}

export function buildColumnPlans(
  fromVal: number,
  toVal: number,
  isSameAccount: boolean,
): { maxPlaces: number; plans: ColumnScrollPlan[] } {
  const safeFrom = Math.max(0, Math.round(fromVal));
  const safeTo = Math.max(0, Math.round(toVal));
  const fromDigitsLen = String(safeFrom).length;
  const toDigitsLen = String(safeTo).length;
  const maxPlaces = Math.max(fromDigitsLen, toDigitsLen);

  const diff = safeTo - safeFrom;
  const dir = diff >= 0 ? 1 : -1;
  const lowestChanged = findLowestChangedPlace(Math.abs(diff));
  const baseDuration = isSameAccount ? 920 : 780;

  const plans: ColumnScrollPlan[] = [];

  for (let place = maxPlaces - 1; place >= 0; place -= 1) {
    const pow = Math.pow(10, place);
    const fromDigit = getDigitAtPlace(safeFrom, place);
    const toDigit = getDigitAtPlace(safeTo, place);
    const entering = place >= fromDigitsLen && place < toDigitsLen;
    const exiting = place < fromDigitsLen && place >= toDigitsLen;

    let fromWheel = fromDigit;
    let toWheel = toDigit;

    if (entering) {
      fromWheel = toDigit - dir * 1.6;
      toWheel = toDigit;
    } else if (exiting) {
      fromWheel = fromDigit;
      toWheel = fromDigit + dir * 1.6;
    } else {
      const placeDiff = Math.floor(safeTo / pow) - Math.floor(safeFrom / pow);

      if (placeDiff === 0) {
        fromWheel = fromDigit;
        toWheel = fromDigit;
      } else if (lowestChanged >= 0 && place < lowestChanged - 1) {
        fromWheel = fromDigit;
        toWheel = fromDigit;
      } else if (lowestChanged >= 0 && place === lowestChanged - 1) {
        fromWheel = fromDigit;
        toWheel = fromDigit + dir * 10;
      } else {
        const directSteps =
          dir > 0
            ? (toDigit - fromDigit + 10) % 10
            : -((fromDigit - toDigit + 10) % 10);
        const absPlaceDiff = Math.abs(placeDiff);
        const extraTurns = absPlaceDiff >= 10 ? 1 : 0;
        let totalSteps = directSteps + dir * extraTurns * 10;
        if (totalSteps === 0) {
          totalSteps = dir * 10;
        }
        fromWheel = fromDigit;
        toWheel = fromDigit + totalSteps;
      }
    }

    const staggerIdx = Math.max(0, place - Math.max(0, lowestChanged - 1));
    const delayMs = Math.min(200, staggerIdx * 34);
    const stepCount = Math.abs(toWheel - fromWheel);
    const durationMs =
      stepCount > 0 ? baseDuration + Math.min(180, Math.round(stepCount * 10)) : baseDuration;

    plans.push({
      place,
      fromWheel,
      toWheel,
      delayMs,
      durationMs,
      entering,
      exiting,
    });
  }

  return { maxPlaces, plans };
}
