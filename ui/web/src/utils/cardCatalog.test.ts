import test from 'node:test';
import assert from 'node:assert/strict';
import { CARD_CATALOG, getCardSpec } from './cardCatalog.ts';

test('CARD_CATALOG defines 5 unique brands with valid material and layout specs', () => {
  assert.equal(CARD_CATALOG.length, 5);
  const ids = new Set(CARD_CATALOG.map((c) => c.id));
  assert.equal(ids.size, 5);
  assert.deepEqual([...ids], ['uzum', 'tez', 'monix', 'tbc', 'avo']);

  for (const spec of CARD_CATALOG) {
    assert.match(spec.swatchBg, /^#[0-9A-F]{6}$/i);
    assert.match(spec.swatchRing, /^#[0-9A-F]{6}$/i);
    assert.ok(spec.frontNumStartXNorm > 0 && spec.frontNumStartXNorm < 0.2);
    assert.ok(spec.frontNumYNorm > 0.5 && spec.frontNumYNorm < 0.8);
    assert.ok(spec.frontExpYNorm > spec.frontValidThruYNorm);
    assert.equal(typeof spec.getStaticMaps, 'function');
  }
});

test('getCardSpec resolves each known brand and falls back to uzum for unknown ids', () => {
  assert.equal(getCardSpec('monix').name, 'MONIX');
  assert.equal(getCardSpec('tbc').frontLegibilityStrip, 'light-frosted');
  assert.equal(getCardSpec('avo').frontNumStepScale, 0.78);
  // @ts-expect-error testing runtime fallback for unknown brand id
  assert.equal(getCardSpec('unknown').id, 'uzum');
});
