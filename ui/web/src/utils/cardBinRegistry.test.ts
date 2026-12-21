import test from 'node:test';
import assert from 'node:assert/strict';
import {
  formatCardDigits,
  identifyCardProgressively,
  validateLuhnDigits,
} from './cardBinRegistry.ts';
import { isDuplicateCardInList } from './cardValidation.ts';

test('identifyCardProgressively detects 6-digit and 8-digit verified Uzbek bank BINs', () => {
  const kapUzcard = identifyCardProgressively('8600 4900 0000 0000');
  assert.equal(kapUzcard.network, 'uzcard');
  assert.equal(kapUzcard.bankId, 'kapitalbank');
  assert.equal(kapUzcard.bankLabel, 'Kapitalbank');
  assert.equal(kapUzcard.isLuhnValid, true);

  const kapDuo = identifyCardProgressively('5614-6822-0000-0007');
  assert.equal(kapDuo.network, 'uzcard');
  assert.equal(kapDuo.bankId, 'kapitalbank');
  assert.equal(kapDuo.bankLabel, 'Kapitalbank');

  const uzumHumo = identifyCardProgressively('9860 3600 0000 0008');
  assert.equal(uzumHumo.network, 'humo');
  assert.equal(uzumHumo.bankId, 'uzum');
  assert.equal(uzumHumo.bankLabel, 'Uzum Bank');

  const tbcHumo = identifyCardProgressively('9860 3500 0000 0009');
  assert.equal(tbcHumo.network, 'humo');
  assert.equal(tbcHumo.bankId, 'tbc');

  const anor = identifyCardProgressively('9860 6000 0000 0001');
  assert.equal(anor.bankId, 'anorbank');

  const avo = identifyCardProgressively('5262 0900 0000 0006');
  assert.equal(avo.bankId, 'avo');
  assert.equal(avo.bankLabel, 'AVO Bank');

  const asakaMc = identifyCardProgressively('5440 8163 0948 2714');
  assert.equal(asakaMc.bankId, 'asakabank');
  assert.equal(asakaMc.bankLabel, 'Asakabank');
});

test('overlapping prefixes resolve to longest verified match (6262 Uzcard vs 62 UnionPay)', () => {
  const uzcard = identifyCardProgressively('6262 0000 0000 0000');
  assert.equal(uzcard.network, 'uzcard');
  const unionpay = identifyCardProgressively('6221 2600 0000 0000');
  assert.equal(unionpay.network, 'unionpay');
  const unionpay81 = identifyCardProgressively('8100 0000 0000 0000');
  assert.equal(unionpay81.network, 'unionpay');
  const mc2 = identifyCardProgressively('2221 0000 0000 0009');
  assert.equal(mc2.network, 'mastercard');
});

test('never invents an issuing bank when BIN is unlisted and supports Visa 13/16/19', () => {
  const unknownVisa = identifyCardProgressively('4999 9900 0000 0000');
  assert.equal(unknownVisa.network, 'visa');
  assert.equal(unknownVisa.bankId, null);
  assert.equal(unknownVisa.bankLabel, null);
  assert.equal(unknownVisa.visualStyleId, 'visa');
  assert.deepEqual(unknownVisa.validLengths, [13, 16, 19]);

  const unknownMc = identifyCardProgressively('5555 0000 0000 0000');
  assert.equal(unknownMc.network, 'mastercard');
  assert.equal(unknownMc.bankId, null);
  assert.equal(unknownMc.visualStyleId, 'mastercard');
});

test('formatting, Luhn, and duplicate detection work accurately', () => {
  assert.equal(formatCardDigits('8600490012345674'), '8600 4900 1234 5674');
  assert.equal(validateLuhnDigits('8600490000000000'), true);
  assert.equal(validateLuhnDigits('8600490000000001'), false);
  assert.equal(
    isDuplicateCardInList('8600 4900 1234 5674', [{ cardNumber: '8600 **** **** 5674' }]),
    true,
  );
  assert.equal(
    isDuplicateCardInList('8600 4900 1234 5674', [{ cardNumber: '9860 **** **** 5674' }]),
    false,
  );
});
