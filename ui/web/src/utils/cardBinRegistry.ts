import type { PaymentNetworkId, ProgressiveBankId } from './blankCardTextures';

export interface VerifiedIssuerBinRule {
  binPrefix: string;
  bankId: ProgressiveBankId;
  issuerName: string;
  network: PaymentNetworkId;
  accentColor: string;
}

export const VERIFIED_ISSUER_BINS: readonly VerifiedIssuerBinRule[] = [
  // Kapitalbank
  { binPrefix: '56146822', bankId: 'kapitalbank', issuerName: 'Kapitalbank', network: 'uzcard', accentColor: '#E11D48' },
  { binPrefix: '860049', bankId: 'kapitalbank', issuerName: 'Kapitalbank', network: 'uzcard', accentColor: '#E11D48' },
  { binPrefix: '986010', bankId: 'kapitalbank', issuerName: 'Kapitalbank', network: 'humo', accentColor: '#E11D48' },
  // Hamkorbank
  { binPrefix: '56146818', bankId: 'hamkorbank', issuerName: 'Hamkorbank', network: 'uzcard', accentColor: '#008C45' },
  { binPrefix: '860012', bankId: 'hamkorbank', issuerName: 'Hamkorbank', network: 'uzcard', accentColor: '#008C45' },
  { binPrefix: '986016', bankId: 'hamkorbank', issuerName: 'Hamkorbank', network: 'humo', accentColor: '#008C45' },
  // NBU
  { binPrefix: '56146814', bankId: 'nbu', issuerName: 'NBU', network: 'uzcard', accentColor: '#003A70' },
  { binPrefix: '860002', bankId: 'nbu', issuerName: 'NBU', network: 'uzcard', accentColor: '#003A70' },
  { binPrefix: '986012', bankId: 'nbu', issuerName: 'NBU', network: 'humo', accentColor: '#003A70' },
  // Ipak Yo'li Banki
  { binPrefix: '56146821', bankId: 'ipakyuli', issuerName: "Ipak Yo'li Banki", network: 'uzcard', accentColor: '#005A5B' },
  { binPrefix: '860014', bankId: 'ipakyuli', issuerName: "Ipak Yo'li Banki", network: 'uzcard', accentColor: '#005A5B' },
  { binPrefix: '986017', bankId: 'ipakyuli', issuerName: "Ipak Yo'li Banki", network: 'humo', accentColor: '#005A5B' },
  // Agrobank
  { binPrefix: '56146801', bankId: 'agrobank', issuerName: 'Agrobank', network: 'uzcard', accentColor: '#15803D' },
  { binPrefix: '860004', bankId: 'agrobank', issuerName: 'Agrobank', network: 'uzcard', accentColor: '#15803D' },
  { binPrefix: '986003', bankId: 'agrobank', issuerName: 'Agrobank', network: 'humo', accentColor: '#15803D' },
  // Asakabank
  { binPrefix: '56146830', bankId: 'asakabank', issuerName: 'Asakabank', network: 'uzcard', accentColor: '#B91C1C' },
  { binPrefix: '860013', bankId: 'asakabank', issuerName: 'Asakabank', network: 'uzcard', accentColor: '#B91C1C' },
  { binPrefix: '986004', bankId: 'asakabank', issuerName: 'Asakabank', network: 'humo', accentColor: '#B91C1C' },
  { binPrefix: '544081', bankId: 'asakabank', issuerName: 'Asakabank', network: 'mastercard', accentColor: '#B91C1C' },
  // Aloqabank
  { binPrefix: '56146887', bankId: 'aloqabank', issuerName: 'Aloqabank', network: 'uzcard', accentColor: '#0284C7' },
  { binPrefix: '860031', bankId: 'aloqabank', issuerName: 'Aloqabank', network: 'uzcard', accentColor: '#0284C7' },
  { binPrefix: '986019', bankId: 'aloqabank', issuerName: 'Aloqabank', network: 'humo', accentColor: '#0284C7' },
  // Ipoteka-bank
  { binPrefix: '56146812', bankId: 'ipoteka', issuerName: 'Ipoteka-bank', network: 'uzcard', accentColor: '#1E40AF' },
  { binPrefix: '860033', bankId: 'ipoteka', issuerName: 'Ipoteka-bank', network: 'uzcard', accentColor: '#1E40AF' },
  { binPrefix: '986001', bankId: 'ipoteka', issuerName: 'Ipoteka-bank', network: 'humo', accentColor: '#1E40AF' },
  // InfinBANK
  { binPrefix: '56146831', bankId: 'infinbank', issuerName: 'InfinBANK', network: 'uzcard', accentColor: '#0F766E' },
  { binPrefix: '860053', bankId: 'infinbank', issuerName: 'InfinBANK', network: 'uzcard', accentColor: '#0F766E' },
  { binPrefix: '986026', bankId: 'infinbank', issuerName: 'InfinBANK', network: 'humo', accentColor: '#0F766E' },
  // Orient Finans Bank
  { binPrefix: '56146829', bankId: 'ofb', issuerName: 'Orient Finans Bank', network: 'uzcard', accentColor: '#1D4ED8' },
  { binPrefix: '860057', bankId: 'ofb', issuerName: 'Orient Finans Bank', network: 'uzcard', accentColor: '#1D4ED8' },
  { binPrefix: '986027', bankId: 'ofb', issuerName: 'Orient Finans Bank', network: 'humo', accentColor: '#1D4ED8' },
  // TBC Bank Uzbekistan
  { binPrefix: '56146834', bankId: 'tbc', issuerName: 'TBC Bank Uzbekistan', network: 'uzcard', accentColor: '#14B7BC' },
  { binPrefix: '860062', bankId: 'tbc', issuerName: 'TBC Bank Uzbekistan', network: 'uzcard', accentColor: '#14B7BC' },
  { binPrefix: '986035', bankId: 'tbc', issuerName: 'TBC Bank Uzbekistan', network: 'humo', accentColor: '#14B7BC' },
  // ANORBANK
  { binPrefix: '56146835', bankId: 'anorbank', issuerName: 'ANORBANK', network: 'uzcard', accentColor: '#DC2626' },
  { binPrefix: '860063', bankId: 'anorbank', issuerName: 'ANORBANK', network: 'uzcard', accentColor: '#DC2626' },
  { binPrefix: '986060', bankId: 'anorbank', issuerName: 'ANORBANK', network: 'humo', accentColor: '#DC2626' },
  // Uzum Bank
  { binPrefix: '56146836', bankId: 'uzum', issuerName: 'Uzum Bank', network: 'uzcard', accentColor: '#681DF3' },
  { binPrefix: '986036', bankId: 'uzum', issuerName: 'Uzum Bank', network: 'humo', accentColor: '#681DF3' },
  // AVO Bank
  { binPrefix: '526209', bankId: 'avo', issuerName: 'AVO Bank', network: 'mastercard', accentColor: '#3F4452' },
];

export const NETWORK_LABELS: Record<PaymentNetworkId, string> = {
  visa: 'VISA',
  mastercard: 'Mastercard',
  unionpay: 'UnionPay',
  uzcard: 'UZCARD',
  humo: 'HUMO',
};

export const NETWORK_ACCENTS: Record<PaymentNetworkId, string> = {
  visa: '#1E3A8A',
  mastercard: '#EB001B',
  unionpay: '#004B87',
  uzcard: '#193B78',
  humo: '#C99D2B',
};

export const NETWORK_VALID_LENGTHS: Record<PaymentNetworkId, readonly number[]> = {
  visa: [13, 16, 19],
  mastercard: [16],
  unionpay: [16, 17, 18, 19],
  uzcard: [16],
  humo: [16],
};

export function getMaxPanLength(network: PaymentNetworkId | null): number {
  if (network === 'visa' || network === 'unionpay') return 19;
  if (network === 'mastercard' || network === 'uzcard' || network === 'humo') return 16;
  return 19;
}

export function formatCardDigits(digits: string): string {
  const clean = digits.replace(/\D/g, '').slice(0, 19);
  if (clean.length <= 16) {
    return clean.replace(/(.{4})/g, '$1 ').trim();
  }
  const head = clean.slice(0, 16).replace(/(.{4})/g, '$1 ').trim();
  return `${head} ${clean.slice(16)}`.trim();
}

export function validateLuhnDigits(digitsOnly: string): boolean {
  if (!/^\d{13,19}$/.test(digitsOnly)) return false;
  let sum = 0;
  let shouldDouble = false;
  for (let i = digitsOnly.length - 1; i >= 0; i -= 1) {
    let d = digitsOnly.charCodeAt(i) - 48;
    if (shouldDouble) {
      d *= 2;
      if (d > 9) d -= 9;
    }
    sum += d;
    shouldDouble = !shouldDouble;
  }
  return sum % 10 === 0;
}

export function detectNetworkFromDigits(digits: string): PaymentNetworkId | null {
  if (!digits) return null;

  // Longest verified prefix wins (so 6262 -> Uzcard overrides 62 -> UnionPay)
  const rules: Array<{ prefix: string; network: PaymentNetworkId }> = [
    { prefix: '8600', network: 'uzcard' },
    { prefix: '5614', network: 'uzcard' },
    { prefix: '6262', network: 'uzcard' },
    { prefix: '9860', network: 'humo' },
    { prefix: '62', network: 'unionpay' },
    { prefix: '81', network: 'unionpay' },
    { prefix: '51', network: 'mastercard' },
    { prefix: '52', network: 'mastercard' },
    { prefix: '53', network: 'mastercard' },
    { prefix: '54', network: 'mastercard' },
    { prefix: '55', network: 'mastercard' },
    { prefix: '4', network: 'visa' },
  ];

  let bestNet: PaymentNetworkId | null = null;
  let bestLen = 0;

  for (const rule of rules) {
    if (digits.startsWith(rule.prefix) && rule.prefix.length > bestLen) {
      bestNet = rule.network;
      bestLen = rule.prefix.length;
    }
  }

  if (bestLen < 4 && digits.length >= 4) {
    const first4 = Number(digits.slice(0, 4));
    if (first4 >= 2221 && first4 <= 2720) {
      return 'mastercard';
    }
  }

  return bestNet;
}

export function findVerifiedIssuerBin(digits: string): VerifiedIssuerBinRule | null {
  if (digits.length < 6) return null;
  let best: VerifiedIssuerBinRule | null = null;
  let bestLen = 0;
  for (const entry of VERIFIED_ISSUER_BINS) {
    if (digits.startsWith(entry.binPrefix) && entry.binPrefix.length > bestLen) {
      best = entry;
      bestLen = entry.binPrefix.length;
    }
  }
  return best;
}

export interface CardIdentificationResult {
  digits: string;
  formattedNumber: string;
  stage: 0 | 1 | 2;
  network: PaymentNetworkId | null;
  networkLabel: string | null;
  bankId: ProgressiveBankId | null;
  bankLabel: string | null;
  visualStyleId: ProgressiveBankId | null;
  matchConfidence: 'none' | 'network' | 'bank';
  validLengths: readonly number[];
  maxLength: number;
  isLengthValid: boolean;
  isLuhnValid: boolean;
  accentColor: string;
}

export function identifyCardProgressively(rawInput: string): CardIdentificationResult {
  const rawDigits = rawInput.replace(/\D/g, '');
  const network = detectNetworkFromDigits(rawDigits);
  const maxLength = getMaxPanLength(network);
  const digits = rawDigits.slice(0, maxLength);
  const matchedIssuer = findVerifiedIssuerBin(digits);
  const effectiveNetwork = matchedIssuer?.network ?? network;
  const validLengths = effectiveNetwork ? NETWORK_VALID_LENGTHS[effectiveNetwork] : [13, 16, 17, 18, 19];
  const isLengthValid = validLengths.includes(digits.length);
  const isLuhnValid = isLengthValid && validateLuhnDigits(digits);

  if (matchedIssuer) {
    return {
      digits,
      formattedNumber: formatCardDigits(digits),
      stage: 2,
      network: matchedIssuer.network,
      networkLabel: NETWORK_LABELS[matchedIssuer.network],
      bankId: matchedIssuer.bankId,
      bankLabel: matchedIssuer.issuerName,
      visualStyleId: matchedIssuer.bankId,
      matchConfidence: 'bank',
      validLengths,
      maxLength,
      isLengthValid,
      isLuhnValid,
      accentColor: matchedIssuer.accentColor,
    };
  }

  if (effectiveNetwork) {
    return {
      digits,
      formattedNumber: formatCardDigits(digits),
      stage: 1,
      network: effectiveNetwork,
      networkLabel: NETWORK_LABELS[effectiveNetwork],
      bankId: null,
      bankLabel: null,
      visualStyleId: effectiveNetwork,
      matchConfidence: 'network',
      validLengths,
      maxLength,
      isLengthValid,
      isLuhnValid,
      accentColor: NETWORK_ACCENTS[effectiveNetwork],
    };
  }

  return {
    digits,
    formattedNumber: formatCardDigits(digits),
    stage: 0,
    network: null,
    networkLabel: null,
    bankId: null,
    bankLabel: null,
    visualStyleId: null,
    matchConfidence: 'none',
    validLengths,
    maxLength: 19,
    isLengthValid: false,
    isLuhnValid: false,
    accentColor: '#94A3B8',
  };
}
