import type { WalletTransaction } from '../types/mainApp.ts';

export interface DailySpendPoint {
  dayLabel: string;
  shortLabel: string;
  amountUzs: number;
}

export interface Point2D {
  x: number;
  y: number;
}

export interface CubicSegment {
  p0: Point2D;
  c1: Point2D;
  c2: Point2D;
  p3: Point2D;
}

export const VB_W = 400;
export const VB_H = 180;
export const Y_PEAK = 36;
export const Y_VALLEY = 112;
export const FLAT_BASELINE_Y = 104;

const RU_MONTHS_GEN = [
  'января', 'февраля', 'марта', 'апреля', 'мая', 'июня',
  'июля', 'августа', 'сентября', 'октября', 'ноября', 'декабря',
];
const RU_MONTHS_SHORT = [
  'янв', 'фев', 'мар', 'апр', 'май', 'июн',
  'июл', 'авг', 'сен', 'окт', 'ноя', 'дек',
];
const UZ_MONTHS_GEN = [
  'yanvar', 'fevral', 'mart', 'aprel', 'may', 'iyun',
  'iyul', 'avgust', 'sentabr', 'oktabr', 'noyabr', 'dekabr',
];
const UZ_MONTHS_SHORT = [
  'yan', 'fev', 'mar', 'apr', 'may', 'iyn',
  'iyl', 'avg', 'sen', 'okt', 'noy', 'dek',
];

export function buildDailyPointsFromTransactions(
  cardId: string,
  transactions: readonly WalletTransaction[],
  nowDate: Date = new Date(),
  locale: 'ru' | 'uz' = 'ru',
): { points: DailySpendPoint[]; monthlyTotalUzs: number; txCount: number } {
  const DAYS = 10;
  const now = new Date(nowDate.getTime());
  now.setHours(0, 0, 0, 0);
  const monthsGen = locale === 'uz' ? UZ_MONTHS_GEN : RU_MONTHS_GEN;
  const monthsShort = locale === 'uz' ? UZ_MONTHS_SHORT : RU_MONTHS_SHORT;

  const buckets = new Map<string, number>();
  let monthlyTotalUzs = 0;
  let txCount = 0;

  for (const tx of transactions) {
    if (tx.cardId !== cardId || tx.amountUzs >= 0) continue;
    const cat = (tx.category ?? '').toUpperCase();
    if (cat === 'SELF_TRANSFER' || cat === 'INTERNAL_TRANSFER') continue;
    const spend = Math.abs(tx.amountUzs);
    monthlyTotalUzs += spend;
    txCount += 1;

    const d = tx.occurredAt ? new Date(tx.occurredAt * 1000) : new Date(nowDate.getTime());
    const key = `${d.getFullYear()}-${d.getMonth()}-${d.getDate()}`;
    buckets.set(key, (buckets.get(key) ?? 0) + spend);
  }

  const points: DailySpendPoint[] = [];
  for (let offset = DAYS - 1; offset >= 0; offset--) {
    const d = new Date(now);
    d.setDate(now.getDate() - offset);
    const key = `${d.getFullYear()}-${d.getMonth()}-${d.getDate()}`;
    const day = d.getDate();
    const monthIdx = d.getMonth();
    points.push({
      dayLabel: `${day} ${monthsGen[monthIdx] ?? ''}`,
      shortLabel: `${day} ${monthsShort[monthIdx] ?? ''}`,
      amountUzs: buckets.get(key) ?? 0,
    });
  }

  return { points, monthlyTotalUzs, txCount };
}

export function normalizePointsToY(points: readonly DailySpendPoint[]): number[] {
  let min = Infinity;
  let max = -Infinity;
  for (const pt of points) {
    if (pt.amountUzs < min) min = pt.amountUzs;
    if (pt.amountUzs > max) max = pt.amountUzs;
  }
  if (max <= 0) {
    return points.map(() => FLAT_BASELINE_Y);
  }
  const span = Math.max(1, max - min);
  return points.map((pt) => {
    const t = (pt.amountUzs - min) / span;
    return Y_VALLEY - t * (Y_VALLEY - Y_PEAK);
  });
}

export function buildCatmullRomSegments(yValues: readonly number[]): CubicSegment[] {
  const n = yValues.length;
  const pts: Point2D[] = yValues.map((y, i) => ({
    x: n > 1 ? (i / (n - 1)) * VB_W : 0,
    y,
  }));

  const segments: CubicSegment[] = [];
  const tension = 0.2;
  for (let i = 0; i < n - 1; i++) {
    const pPrev = pts[Math.max(0, i - 1)];
    const p0 = pts[i];
    const p1 = pts[i + 1];
    const pNext = pts[Math.min(n - 1, i + 2)];

    const c1: Point2D = {
      x: p0.x + (p1.x - pPrev.x) * tension,
      y: Math.max(Y_PEAK - 6, Math.min(Y_VALLEY + 6, p0.y + (p1.y - pPrev.y) * tension)),
    };
    const c2: Point2D = {
      x: p1.x - (pNext.x - p0.x) * tension,
      y: Math.max(Y_PEAK - 6, Math.min(Y_VALLEY + 6, p1.y - (pNext.y - p0.y) * tension)),
    };
    segments.push({ p0, c1, c2, p3: p1 });
  }
  return segments;
}

export function segmentsToPaths(segments: readonly CubicSegment[]): { strokeD: string; fillD: string } {
  if (segments.length === 0) return { strokeD: '', fillD: '' };
  const first = segments[0].p0;
  let d = `M ${first.x.toFixed(2)} ${first.y.toFixed(2)}`;
  for (const s of segments) {
    d += ` C ${s.c1.x.toFixed(2)} ${s.c1.y.toFixed(2)}, ${s.c2.x.toFixed(2)} ${s.c2.y.toFixed(2)}, ${s.p3.x.toFixed(2)} ${s.p3.y.toFixed(2)}`;
  }
  const fillD = `${d} L ${VB_W} ${VB_H} L 0 ${VB_H} Z`;
  return { strokeD: d, fillD };
}

export function evaluateSplineYAtRatio(segments: readonly CubicSegment[], xRatio: number): number {
  const n = segments.length;
  if (n === 0) return FLAT_BASELINE_Y;
  const clamped = Math.max(0, Math.min(1, xRatio));
  const scaled = clamped * n;
  const segIdx = Math.min(n - 1, Math.floor(scaled));
  const t = Math.max(0, Math.min(1, scaled - segIdx));
  const s = segments[segIdx];
  const omt = 1 - t;
  return (
    omt * omt * omt * s.p0.y +
    3 * omt * omt * t * s.c1.y +
    3 * omt * t * t * s.c2.y +
    t * t * t * s.p3.y
  );
}

export function easeOutCubic(t: number): number {
  return 1 - Math.pow(1 - t, 3);
}
