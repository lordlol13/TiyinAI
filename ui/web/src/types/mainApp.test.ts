import test from 'node:test';
import assert from 'node:assert/strict';
import {
  formatUzs,
  formatUzsNumberOnly,
  MAIN_BANK_THEMES,
} from './mainApp.ts';

test('formatUzs formats positive, negative, zero, and showPlus amounts', () => {
  assert.equal(formatUzs(1_500_000), '1 500 000 UZS');
  assert.equal(formatUzs(1_500_000, true), '+1 500 000 UZS');
  assert.equal(formatUzs(-284_500), '−284 500 UZS');
  assert.equal(formatUzs(0, true), '0 UZS');
  assert.equal(formatUzs(99_999.4), '99 999 UZS');
  assert.equal(formatUzsNumberOnly(14_850_000), '14 850 000');
  assert.equal(formatUzsNumberOnly(-500), '500');
});

test('MAIN_BANK_THEMES covers all supported banks and generic networks with no false tier labels', () => {
  const bankIds = [
    'uzum', 'monix', 'avo', 'tez', 'tbc', 'humo', 'uzcard',
    'visa', 'mastercard', 'unionpay',
    'kapitalbank', 'hamkorbank', 'nbu', 'ipakyuli', 'agrobank',
    'asakabank', 'aloqabank', 'ipoteka', 'infinbank', 'ofb', 'anorbank',
  ] as const;
  for (const id of bankIds) {
    assert.equal(MAIN_BANK_THEMES[id].bankId, id);
    assert.equal(MAIN_BANK_THEMES[id].auroraPalette.ribbons.length, 4);
    assert.ok(!/platinum|gold|classic/i.test(MAIN_BANK_THEMES[id].fullName), `False tier in ${id}`);
  }
});
