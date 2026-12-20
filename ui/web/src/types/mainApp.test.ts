import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildSeedTransactions,
  buildWalletAccountsFromOnboarding,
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

test('buildWalletAccountsFromOnboarding falls back to 3 starter cards when empty', () => {
  const accounts = buildWalletAccountsFromOnboarding([]);
  assert.equal(accounts.length, 3);
  assert.deepEqual(
    accounts.map((a) => a.bankId),
    ['uzum', 'monix', 'avo'],
  );
});

test('buildWalletAccountsFromOnboarding maps added card and pads to 3-card stack', () => {
  const accounts = buildWalletAccountsFromOnboarding([
    {
      id: 'custom-tbc',
      bankId: 'tbc',
      network: 'visa',
      cardNumber: '4790 1200 0000 8821',
      expiry: '12/28',
      cvv: '123',
      label: 'TBC',
    },
  ]);
  assert.equal(accounts.length, 3);
  assert.equal(accounts[0].id, 'custom-tbc');
  assert.equal(accounts[0].bankId, 'tbc');
  assert.equal(accounts[0].last4, '8821');
  assert.equal(accounts[0].balanceUzs, 14_850_000);
  assert.deepEqual(
    accounts.map((a) => a.bankId),
    ['tbc', 'uzum', 'monix'],
  );
});

test('buildSeedTransactions links to provided cards and MAIN_BANK_THEMES covers all 7 banks', () => {
  const accounts = buildWalletAccountsFromOnboarding([]);
  const txs = buildSeedTransactions(accounts);
  assert.equal(txs.length, 6);
  assert.equal(txs[0].cardId, accounts[0].id);
  assert.equal(txs[2].cardId, accounts[1].id);
  assert.equal(txs[4].cardId, accounts[2].id);

  const bankIds = ['uzum', 'monix', 'avo', 'tez', 'tbc', 'humo', 'uzcard'] as const;
  for (const id of bankIds) {
    assert.equal(MAIN_BANK_THEMES[id].bankId, id);
    assert.equal(MAIN_BANK_THEMES[id].auroraPalette.ribbons.length, 4);
  }
});
