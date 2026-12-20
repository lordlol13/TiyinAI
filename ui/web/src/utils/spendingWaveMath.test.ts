import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildCatmullRomSegments,
  buildDailyPointsFromTransactions,
  easeOutCubic,
  evaluateSplineYAtRatio,
  FLAT_BASELINE_Y,
  normalizePointsToY,
  segmentsToPaths,
  VB_H,
  VB_W,
  Y_PEAK,
  Y_VALLEY,
} from './spendingWaveMath.ts';
import type { WalletTransaction } from '../types/mainApp.ts';

test('buildDailyPointsFromTransactions buckets outflows for target card over 10 days', () => {
  const refDate = new Date(2026, 11, 20, 12, 0, 0);
  const todaySec = Math.floor(new Date(2026, 11, 20, 10, 0, 0).getTime() / 1000);
  const yestSec = Math.floor(new Date(2026, 11, 19, 15, 0, 0).getTime() / 1000);

  const txs: WalletTransaction[] = [
    {
      id: '1',
      cardId: 'card-a',
      group: 'Сегодня',
      merchant: 'Korzinka',
      status: 'Оплачено',
      time: '10:00',
      amountUzs: -120_000,
      brand: 'korzinka',
      occurredAt: todaySec,
    },
    {
      id: '2',
      cardId: 'card-a',
      group: 'Сегодня',
      merchant: 'Salary',
      status: 'Получено',
      time: '11:00',
      amountUzs: 5_000_000,
      brand: 'salary_tiyin',
      occurredAt: todaySec,
    },
    {
      id: '3',
      cardId: 'card-b',
      group: 'Сегодня',
      merchant: 'Evos',
      status: 'Оплачено',
      time: '12:00',
      amountUzs: -50_000,
      brand: 'evos',
      occurredAt: todaySec,
    },
    {
      id: '4',
      cardId: 'card-a',
      group: 'Вчера',
      merchant: 'Yandex',
      status: 'Оплачено',
      time: '15:00',
      amountUzs: -40_000,
      brand: 'yandex_go',
      occurredAt: yestSec,
    },
  ];

  const res = buildDailyPointsFromTransactions('card-a', txs, refDate);
  assert.equal(res.points.length, 10);
  assert.equal(res.monthlyTotalUzs, 160_000);
  assert.equal(res.txCount, 2);
  assert.equal(res.points[9].amountUzs, 120_000);
  assert.equal(res.points[8].amountUzs, 40_000);
  assert.equal(res.points[0].amountUzs, 0);
});

test('normalizePointsToY, Catmull-Rom segments, SVG paths, and spline evaluation work cleanly', () => {
  const zeroPts = [
    { dayLabel: '1 дек', shortLabel: '1 дек', amountUzs: 0 },
    { dayLabel: '2 дек', shortLabel: '2 дек', amountUzs: 0 },
  ];
  assert.deepEqual(normalizePointsToY(zeroPts), [FLAT_BASELINE_Y, FLAT_BASELINE_Y]);

  const pts = [
    { dayLabel: '1 дек', shortLabel: '1 дек', amountUzs: 0 },
    { dayLabel: '2 дек', shortLabel: '2 дек', amountUzs: 100_000 },
    { dayLabel: '3 дек', shortLabel: '3 дек', amountUzs: 50_000 },
  ];
  const ys = normalizePointsToY(pts);
  assert.equal(ys[0], Y_VALLEY);
  assert.equal(ys[1], Y_PEAK);
  assert.equal(ys[2], (Y_VALLEY + Y_PEAK) / 2);

  const segs = buildCatmullRomSegments(ys);
  assert.equal(segs.length, 2);
  assert.equal(segs[0].p0.x, 0);
  assert.equal(segs[1].p3.x, VB_W);

  const { strokeD, fillD } = segmentsToPaths(segs);
  assert.ok(strokeD.startsWith('M 0.00 '));
  assert.ok(strokeD.includes(' C '));
  assert.ok(fillD.endsWith(` L ${VB_W} ${VB_H} L 0 ${VB_H} Z`));

  assert.equal(evaluateSplineYAtRatio(segs, -1), ys[0]);
  assert.equal(evaluateSplineYAtRatio(segs, 2), ys[2]);
  assert.equal(evaluateSplineYAtRatio([], 0.5), FLAT_BASELINE_Y);

  assert.equal(easeOutCubic(0), 0);
  assert.equal(easeOutCubic(1), 1);
  assert.equal(easeOutCubic(0.5), 0.875);
});
