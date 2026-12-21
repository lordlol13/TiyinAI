import { describe, expect, it } from 'vitest';
import { detectCardProgressiveState } from './blankCardTextures';

describe('detectCardProgressiveState', () => {
  it('never invents an issuing bank for unlisted Visa BINs in RU or UZ', () => {
    const ruState = detectCardProgressiveState('499999', 'ru');
    expect(ruState.network).toBe('visa');
    expect(ruState.bankId).toBeNull();
    expect(ruState.statusText).toMatch(/VISA/);
    expect(ruState.statusText).toMatch(/не определён/);

    const uzState = detectCardProgressiveState('499999', 'uz');
    expect(uzState.network).toBe('visa');
    expect(uzState.bankId).toBeNull();
    expect(uzState.statusText).toMatch(/aniqlanmadi/);
  });

  it('resolves 6262 to Uzcard and 6221 to UnionPay with localized status', () => {
    const uzcard = detectCardProgressiveState('626200', 'ru');
    expect(uzcard.network).toBe('uzcard');

    const unionpay = detectCardProgressiveState('622126', 'uz');
    expect(unionpay.network).toBe('unionpay');
    expect(unionpay.statusText).toMatch(/UnionPay/);
  });
});
