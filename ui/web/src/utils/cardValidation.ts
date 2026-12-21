export type CardExpiryValidationResult =
  | { valid: true; month: number; year: number }
  | { valid: false; reason: 'incomplete' | 'invalid_month' | 'expired' };

export function extractDigitsOnly(val: string, maxLen: number): string {
  return val.replace(/\D/g, '').slice(0, maxLen);
}

export function isValidExpiryMonthPrefix(rawDigits: string): boolean {
  const digits = extractDigitsOnly(rawDigits, 4);
  if (digits.length === 0) return true;
  if (digits.length === 1) return digits[0] === '0' || digits[0] === '1';
  const month = Number(digits.slice(0, 2));
  return month >= 1 && month <= 12;
}

export function validateCardExpiry(rawDigits: string, now: Date = new Date()): CardExpiryValidationResult {
  const digits = extractDigitsOnly(rawDigits, 4);
  if (digits.length < 4) {
    return { valid: false, reason: 'incomplete' };
  }
  const month = Number(digits.slice(0, 2));
  const yy = Number(digits.slice(2, 4));
  if (!Number.isInteger(month) || month < 1 || month > 12) {
    return { valid: false, reason: 'invalid_month' };
  }
  const year = 2000 + yy;
  const currentYear = now.getFullYear();
  const currentMonth = now.getMonth() + 1;
  if (year < currentYear || (year === currentYear && month < currentMonth)) {
    return { valid: false, reason: 'expired' };
  }
  return { valid: true, month, year };
}

export function maskPanLast4(rawPan: string): string {
  const digits = extractDigitsOnly(rawPan, 19);
  const last4 = digits.length >= 4 ? digits.slice(-4) : digits.padStart(4, '•');
  return `${'•'.repeat(12)}${last4}`;
}

export function isDuplicateCardInList(
  rawPan: string,
  existingCards: ReadonlyArray<{ cardNumber?: string; last4?: string }>,
): boolean {
  const digits = extractDigitsOnly(rawPan, 19);
  if (digits.length < 13) return false;
  const first4 = digits.slice(0, 4);
  const last4 = digits.slice(-4);
  return existingCards.some((c) => {
    const existingDigits = extractDigitsOnly(c.cardNumber ?? '', 19);
    if (existingDigits.length === digits.length && existingDigits === digits) {
      return true;
    }
    const existingMasked = (c.cardNumber ?? '').trim();
    if (existingMasked.includes('*') && existingMasked.startsWith(first4) && existingMasked.endsWith(last4)) {
      return true;
    }
    return false;
  });
}
