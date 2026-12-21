import test from 'node:test';
import assert from 'node:assert/strict';
import {
  isValidExpiryMonthPrefix,
  maskPanLast4,
  validateCardExpiry,
} from './cardValidation.ts';

test('validateCardExpiry rejects invalid months such as 00, 13, and 24', () => {
  const now = new Date(2026, 11, 21);
  assert.deepEqual(validateCardExpiry('0028', now), { valid: false, reason: 'invalid_month' });
  assert.deepEqual(validateCardExpiry('1328', now), { valid: false, reason: 'invalid_month' });
  assert.deepEqual(validateCardExpiry('2424', now), { valid: false, reason: 'invalid_month' });
  assert.equal(isValidExpiryMonthPrefix('24'), false);
  assert.equal(isValidExpiryMonthPrefix('00'), false);
  assert.equal(isValidExpiryMonthPrefix('13'), false);
  assert.equal(isValidExpiryMonthPrefix('12'), true);
});

test('validateCardExpiry rejects expired dates and accepts current or future month', () => {
  const now = new Date(2026, 11, 21);
  assert.deepEqual(validateCardExpiry('1126', now), { valid: false, reason: 'expired' });
  assert.deepEqual(validateCardExpiry('0124', now), { valid: false, reason: 'expired' });
  assert.deepEqual(validateCardExpiry('1225', now), { valid: false, reason: 'expired' });
  assert.deepEqual(validateCardExpiry('1226', now), { valid: true, month: 12, year: 2026 });
  assert.deepEqual(validateCardExpiry('0127', now), { valid: true, month: 1, year: 2027 });
  assert.deepEqual(validateCardExpiry('0830', now), { valid: true, month: 8, year: 2030 });
  assert.deepEqual(validateCardExpiry('12', now), { valid: false, reason: 'incomplete' });
});

test('maskPanLast4 retains only the last four digits', () => {
  const masked = maskPanLast4('4242 4242 4242 4242');
  assert.equal(masked, '••••••••••••4242');
  assert.equal(masked.length, 16);
  assert.ok(!masked.includes('424242'));
});
