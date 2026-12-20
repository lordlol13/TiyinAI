import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildColumnPlans,
  CYCLIC_DIGITS,
  easeMechanicalOdometer,
  findLowestChangedPlace,
  getDigitAtPlace,
  wheelToStripTranslate,
} from './odometerMath.ts';

test('getDigitAtPlace and findLowestChangedPlace extract decimal places accurately', () => {
  assert.equal(CYCLIC_DIGITS.length, 12);
  assert.equal(getDigitAtPlace(14_850_321, 0), 1);
  assert.equal(getDigitAtPlace(14_850_321, 2), 3);
  assert.equal(getDigitAtPlace(14_850_321, 7), 1);
  assert.equal(getDigitAtPlace(14_850_321, 9), 0);

  assert.equal(findLowestChangedPlace(0), -1);
  assert.equal(findLowestChangedPlace(50_000), 4);
  assert.equal(findLowestChangedPlace(1), 0);
});

test('easeMechanicalOdometer and wheelToStripTranslate handle boundaries and wraparound', () => {
  assert.equal(easeMechanicalOdometer(0), 0);
  assert.equal(easeMechanicalOdometer(-0.5), 0);
  assert.equal(easeMechanicalOdometer(1), 1);
  assert.equal(easeMechanicalOdometer(1.5), 1);
  const mid = easeMechanicalOdometer(0.5);
  assert.ok(mid > 0.5 && mid < 1);

  assert.equal(wheelToStripTranslate(0), wheelToStripTranslate(10));
  assert.equal(wheelToStripTranslate(9), wheelToStripTranslate(-1));
  assert.equal(wheelToStripTranslate(0), 'translate3d(0, -8.33333%, 0)');
});

test('buildColumnPlans handles entering/exiting digits and same-account vs switch durations', () => {
  const up = buildColumnPlans(99_999, 100_000, true);
  assert.equal(up.maxPlaces, 6);
  const leadingEnter = up.plans.find((p) => p.place === 5)!;
  assert.equal(leadingEnter.entering, true);
  assert.equal(leadingEnter.exiting, false);
  assert.equal(leadingEnter.toWheel, 1);

  const down = buildColumnPlans(100_000, 99_999, false);
  assert.equal(down.maxPlaces, 6);
  const leadingExit = down.plans.find((p) => p.place === 5)!;
  assert.equal(leadingExit.exiting, true);
  assert.equal(leadingExit.entering, false);
  assert.equal(leadingExit.fromWheel, 1);

  const steady = buildColumnPlans(500_000, 550_000, true);
  const trailingZero = steady.plans.find((p) => p.place === 0)!;
  assert.equal(trailingZero.fromWheel, 0);
  assert.equal(trailingZero.toWheel, 0);
});
