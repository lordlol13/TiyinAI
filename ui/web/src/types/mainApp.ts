import type { FrozenCardPayload } from '../utils/cardMeshFactory';
import type { PaymentNetworkId, ProgressiveBankId } from '../utils/blankCardTextures';
import type { MerchantBrandId } from '../components/main/BrandIcons';

export type MainAppScreen = 'wallet' | 'transactions' | 'transfer' | 'analytics' | 'chat';

export interface AuroraPalette {
  baseTop: string;
  baseMid: string;
  baseBottom: string;
  ambientGlow: string;
  ribbons: readonly [
    readonly [string, string],
    readonly [string, string],
    readonly [string, string],
    readonly [string, string],
  ];
}

export interface MainBankTheme {
  bankId: ProgressiveBankId;
  shortName: string;
  fullName: string;
  headerGradient: string;
  auroraPalette: AuroraPalette;
  historyTopTint: string;
  headerTone: 'light' | 'dark';
}

export const MAIN_BANK_THEMES: Record<ProgressiveBankId, MainBankTheme> = {
  uzum: {
    bankId: 'uzum',
    shortName: 'Uzum',
    fullName: 'Uzum Bank',
    headerGradient: 'linear-gradient(180deg, #3B0764 0%, #5B21B6 48%, #7C3AED 100%)',
    auroraPalette: {
      baseTop: '#29054A',
      baseMid: '#581C87',
      baseBottom: '#7C3AED',
      ambientGlow: 'rgba(196, 181, 253, 0.36)',
      ribbons: [
        ['rgba(216, 180, 254, 0.78)', 'rgba(99, 102, 241, 0.76)'],
        ['rgba(244, 114, 182, 0.66)', 'rgba(168, 85, 247, 0.72)'],
        ['rgba(56, 189, 248, 0.56)', 'rgba(192, 132, 252, 0.68)'],
        ['rgba(134, 239, 172, 0.44)', 'rgba(232, 121, 249, 0.58)'],
      ],
    },
    historyTopTint:
      'linear-gradient(180deg, rgba(124, 58, 237, 0.08) 0%, rgba(250, 250, 252, 0) 240px)',
    headerTone: 'light',
  },
  monix: {
    bankId: 'monix',
    shortName: 'MONIX',
    fullName: 'MONIX',
    headerGradient: 'linear-gradient(180deg, #064E3B 0%, #047857 50%, #10B981 100%)',
    auroraPalette: {
      baseTop: '#033528',
      baseMid: '#047857',
      baseBottom: '#10B981',
      ambientGlow: 'rgba(167, 243, 208, 0.34)',
      ribbons: [
        ['rgba(110, 231, 183, 0.74)', 'rgba(34, 211, 238, 0.68)'],
        ['rgba(52, 211, 153, 0.64)', 'rgba(56, 189, 248, 0.62)'],
        ['rgba(190, 242, 100, 0.46)', 'rgba(45, 212, 191, 0.68)'],
        ['rgba(20, 184, 166, 0.62)', 'rgba(167, 243, 208, 0.54)'],
      ],
    },
    historyTopTint:
      'linear-gradient(180deg, rgba(16, 185, 129, 0.08) 0%, rgba(250, 250, 252, 0) 240px)',
    headerTone: 'light',
  },
  avo: {
    bankId: 'avo',
    shortName: 'AVO',
    fullName: 'AVO Bank',
    headerGradient: 'linear-gradient(180deg, #18181B 0%, #23224A 52%, #312E81 100%)',
    auroraPalette: {
      baseTop: '#121216',
      baseMid: '#23224A',
      baseBottom: '#312E81',
      ambientGlow: 'rgba(165, 180, 252, 0.30)',
      ribbons: [
        ['rgba(129, 140, 248, 0.68)', 'rgba(192, 132, 252, 0.62)'],
        ['rgba(250, 204, 21, 0.48)', 'rgba(56, 189, 248, 0.48)'],
        ['rgba(99, 102, 241, 0.62)', 'rgba(243, 220, 139, 0.42)'],
        ['rgba(165, 180, 252, 0.52)', 'rgba(234, 179, 8, 0.44)'],
      ],
    },
    historyTopTint:
      'linear-gradient(180deg, rgba(49, 46, 129, 0.07) 0%, rgba(250, 250, 252, 0) 240px)',
    headerTone: 'light',
  },
  tez: {
    bankId: 'tez',
    shortName: 'Tez',
    fullName: 'Tez',
    headerGradient: 'linear-gradient(180deg, #09090B 0%, #18181B 52%, #27272A 100%)',
    auroraPalette: {
      baseTop: '#08080A',
      baseMid: '#17171B',
      baseBottom: '#27272A',
      ambientGlow: 'rgba(45, 212, 191, 0.26)',
      ribbons: [
        ['rgba(45, 212, 191, 0.50)', 'rgba(56, 189, 248, 0.46)'],
        ['rgba(161, 161, 170, 0.42)', 'rgba(212, 175, 55, 0.36)'],
        ['rgba(20, 184, 166, 0.44)', 'rgba(129, 140, 248, 0.38)'],
        ['rgba(212, 175, 55, 0.36)', 'rgba(52, 211, 153, 0.40)'],
      ],
    },
    historyTopTint:
      'linear-gradient(180deg, rgba(17, 17, 20, 0.05) 0%, rgba(250, 250, 252, 0) 240px)',
    headerTone: 'light',
  },
  tbc: {
    bankId: 'tbc',
    shortName: 'TBC',
    fullName: 'TBC Bank',
    headerGradient: 'linear-gradient(180deg, #1C1917 0%, #37332F 52%, #57534E 100%)',
    auroraPalette: {
      baseTop: '#1A1715',
      baseMid: '#37332F',
      baseBottom: '#57534E',
      ambientGlow: 'rgba(231, 229, 228, 0.26)',
      ribbons: [
        ['rgba(231, 229, 228, 0.46)', 'rgba(253, 230, 138, 0.42)'],
        ['rgba(251, 191, 36, 0.38)', 'rgba(125, 211, 252, 0.36)'],
        ['rgba(168, 162, 158, 0.44)', 'rgba(251, 146, 60, 0.36)'],
        ['rgba(56, 189, 248, 0.36)', 'rgba(214, 211, 209, 0.42)'],
      ],
    },
    historyTopTint:
      'linear-gradient(180deg, rgba(87, 83, 78, 0.07) 0%, rgba(250, 250, 252, 0) 240px)',
    headerTone: 'light',
  },
  humo: {
    bankId: 'humo',
    shortName: 'HUMO',
    fullName: 'HUMO',
    headerGradient: 'linear-gradient(180deg, #1E293B 0%, #334155 52%, #475569 100%)',
    auroraPalette: {
      baseTop: '#172033',
      baseMid: '#304057',
      baseBottom: '#475569',
      ambientGlow: 'rgba(243, 220, 139, 0.30)',
      ribbons: [
        ['rgba(243, 220, 139, 0.56)', 'rgba(56, 189, 248, 0.44)'],
        ['rgba(148, 163, 184, 0.50)', 'rgba(217, 119, 6, 0.42)'],
        ['rgba(96, 165, 250, 0.46)', 'rgba(243, 220, 139, 0.44)'],
        ['rgba(251, 191, 36, 0.40)', 'rgba(125, 211, 252, 0.44)'],
      ],
    },
    historyTopTint:
      'linear-gradient(180deg, rgba(71, 85, 105, 0.07) 0%, rgba(250, 250, 252, 0) 240px)',
    headerTone: 'light',
  },
  uzcard: {
    bankId: 'uzcard',
    shortName: 'UZCARD',
    fullName: 'UZCARD',
    headerGradient: 'linear-gradient(180deg, #0F234A 0%, #163783 52%, #1D4ED8 100%)',
    auroraPalette: {
      baseTop: '#0C1D3F',
      baseMid: '#163783',
      baseBottom: '#1D4ED8',
      ambientGlow: 'rgba(147, 197, 253, 0.34)',
      ribbons: [
        ['rgba(96, 165, 250, 0.72)', 'rgba(34, 211, 238, 0.64)'],
        ['rgba(251, 146, 60, 0.54)', 'rgba(251, 191, 36, 0.48)'],
        ['rgba(147, 197, 253, 0.56)', 'rgba(129, 140, 248, 0.58)'],
        ['rgba(56, 189, 248, 0.54)', 'rgba(249, 115, 22, 0.46)'],
      ],
    },
    historyTopTint:
      'linear-gradient(180deg, rgba(29, 78, 216, 0.07) 0%, rgba(250, 250, 252, 0) 240px)',
    headerTone: 'light',
  },
  visa: {
    bankId: 'visa',
    shortName: 'VISA',
    fullName: 'VISA',
    headerGradient: 'linear-gradient(180deg, #0F172A 0%, #1E3A8A 52%, #2563EB 100%)',
    auroraPalette: {
      baseTop: '#0B1224', baseMid: '#1E3A8A', baseBottom: '#2563EB',
      ambientGlow: 'rgba(96,165,250,0.34)',
      ribbons: [
        ['rgba(96,165,250,0.72)', 'rgba(129,140,248,0.64)'],
        ['rgba(56,189,248,0.56)', 'rgba(191,219,254,0.48)'],
        ['rgba(147,197,253,0.54)', 'rgba(59,130,246,0.58)'],
        ['rgba(34,211,238,0.42)', 'rgba(99,102,241,0.50)'],
      ],
    },
    historyTopTint: 'linear-gradient(180deg, rgba(37,99,235,0.07) 0%, rgba(250,250,252,0) 240px)',
    headerTone: 'light',
  },
  mastercard: {
    bankId: 'mastercard',
    shortName: 'Mastercard',
    fullName: 'Mastercard',
    headerGradient: 'linear-gradient(180deg, #18181B 0%, #292524 52%, #44403C 100%)',
    auroraPalette: {
      baseTop: '#121214', baseMid: '#292524', baseBottom: '#44403C',
      ambientGlow: 'rgba(251,146,60,0.28)',
      ribbons: [
        ['rgba(239,68,68,0.54)', 'rgba(249,115,22,0.52)'],
        ['rgba(251,191,36,0.46)', 'rgba(235,0,27,0.38)'],
        ['rgba(245,158,11,0.44)', 'rgba(161,161,170,0.38)'],
        ['rgba(249,115,22,0.42)', 'rgba(252,211,77,0.38)'],
      ],
    },
    historyTopTint: 'linear-gradient(180deg, rgba(249,115,22,0.06) 0%, rgba(250,250,252,0) 240px)',
    headerTone: 'light',
  },
  unionpay: {
    bankId: 'unionpay',
    shortName: 'UnionPay',
    fullName: 'UnionPay',
    headerGradient: 'linear-gradient(180deg, #002E5D 0%, #004B87 52%, #007B84 100%)',
    auroraPalette: {
      baseTop: '#002145', baseMid: '#004B87', baseBottom: '#007B84',
      ambientGlow: 'rgba(34,211,238,0.30)',
      ribbons: [
        ['rgba(226,24,54,0.44)', 'rgba(0,123,132,0.58)'],
        ['rgba(56,189,248,0.56)', 'rgba(0,75,135,0.64)'],
        ['rgba(45,212,191,0.48)', 'rgba(125,211,252,0.48)'],
        ['rgba(244,114,182,0.34)', 'rgba(34,211,238,0.50)'],
      ],
    },
    historyTopTint: 'linear-gradient(180deg, rgba(0,123,132,0.07) 0%, rgba(250,250,252,0) 240px)',
    headerTone: 'light',
  },
  kapitalbank: {
    bankId: 'kapitalbank',
    shortName: 'Kapital',
    fullName: 'Kapitalbank',
    headerGradient: 'linear-gradient(180deg, #4C0519 0%, #9F1239 52%, #E11D48 100%)',
    auroraPalette: {
      baseTop: '#3B0414', baseMid: '#881337', baseBottom: '#BE123C',
      ambientGlow: 'rgba(253,164,175,0.30)',
      ribbons: [
        ['rgba(251,113,133,0.64)', 'rgba(244,63,94,0.60)'],
        ['rgba(253,164,175,0.48)', 'rgba(251,146,60,0.42)'],
        ['rgba(225,29,72,0.54)', 'rgba(192,132,252,0.42)'],
        ['rgba(254,205,211,0.40)', 'rgba(244,114,182,0.48)'],
      ],
    },
    historyTopTint: 'linear-gradient(180deg, rgba(225,29,72,0.07) 0%, rgba(250,250,252,0) 240px)',
    headerTone: 'light',
  },
  hamkorbank: {
    bankId: 'hamkorbank',
    shortName: 'Hamkor',
    fullName: 'Hamkorbank',
    headerGradient: 'linear-gradient(180deg, #022C22 0%, #006837 52%, #059669 100%)',
    auroraPalette: {
      baseTop: '#02221B', baseMid: '#006837', baseBottom: '#059669',
      ambientGlow: 'rgba(110,231,183,0.30)',
      ribbons: [
        ['rgba(52,211,153,0.66)', 'rgba(16,185,129,0.62)'],
        ['rgba(167,243,208,0.46)', 'rgba(45,212,191,0.54)'],
        ['rgba(134,239,172,0.48)', 'rgba(5,150,105,0.56)'],
        ['rgba(56,189,248,0.36)', 'rgba(110,231,183,0.52)'],
      ],
    },
    historyTopTint: 'linear-gradient(180deg, rgba(5,150,105,0.07) 0%, rgba(250,250,252,0) 240px)',
    headerTone: 'light',
  },
  nbu: {
    bankId: 'nbu',
    shortName: 'NBU',
    fullName: 'NBU',
    headerGradient: 'linear-gradient(180deg, #0C2340 0%, #003A70 52%, #1E40AF 100%)',
    auroraPalette: {
      baseTop: '#081A30', baseMid: '#003A70', baseBottom: '#1D4ED8',
      ambientGlow: 'rgba(212,175,55,0.28)',
      ribbons: [
        ['rgba(212,175,55,0.48)', 'rgba(96,165,250,0.56)'],
        ['rgba(147,197,253,0.52)', 'rgba(59,130,246,0.54)'],
        ['rgba(253,224,71,0.38)', 'rgba(56,189,248,0.46)'],
        ['rgba(99,102,241,0.44)', 'rgba(212,175,55,0.42)'],
      ],
    },
    historyTopTint: 'linear-gradient(180deg, rgba(0,58,112,0.07) 0%, rgba(250,250,252,0) 240px)',
    headerTone: 'light',
  },
  ipakyuli: {
    bankId: 'ipakyuli',
    shortName: "Ipak Yo'li",
    fullName: "Ipak Yo'li Banki",
    headerGradient: 'linear-gradient(180deg, #042F2E 0%, #005A5B 52%, #0D9488 100%)',
    auroraPalette: {
      baseTop: '#032424', baseMid: '#005A5B', baseBottom: '#0D9488',
      ambientGlow: 'rgba(94,234,212,0.30)',
      ribbons: [
        ['rgba(94,234,212,0.62)', 'rgba(20,184,166,0.60)'],
        ['rgba(56,189,248,0.48)', 'rgba(45,212,191,0.52)'],
        ['rgba(153,246,228,0.44)', 'rgba(13,148,136,0.54)'],
        ['rgba(253,224,71,0.28)', 'rgba(94,234,212,0.46)'],
      ],
    },
    historyTopTint: 'linear-gradient(180deg, rgba(13,148,136,0.07) 0%, rgba(250,250,252,0) 240px)',
    headerTone: 'light',
  },
  agrobank: {
    bankId: 'agrobank',
    shortName: 'Agrobank',
    fullName: 'Agrobank',
    headerGradient: 'linear-gradient(180deg, #052E16 0%, #15803D 52%, #22C55E 100%)',
    auroraPalette: {
      baseTop: '#042211', baseMid: '#15803D', baseBottom: '#16A34A',
      ambientGlow: 'rgba(134,239,172,0.30)',
      ribbons: [
        ['rgba(74,222,128,0.64)', 'rgba(22,163,74,0.58)'],
        ['rgba(187,247,208,0.44)', 'rgba(52,211,153,0.52)'],
        ['rgba(163,230,53,0.42)', 'rgba(21,128,61,0.56)'],
        ['rgba(134,239,172,0.48)', 'rgba(16,185,129,0.46)'],
      ],
    },
    historyTopTint: 'linear-gradient(180deg, rgba(22,163,74,0.07) 0%, rgba(250,250,252,0) 240px)',
    headerTone: 'light',
  },
  asakabank: {
    bankId: 'asakabank',
    shortName: 'Asaka',
    fullName: 'Asakabank',
    headerGradient: 'linear-gradient(180deg, #450A0A 0%, #991B1B 52%, #B91C1C 100%)',
    auroraPalette: {
      baseTop: '#310707', baseMid: '#7F1D1D', baseBottom: '#B91C1C',
      ambientGlow: 'rgba(252,165,165,0.28)',
      ribbons: [
        ['rgba(248,113,113,0.56)', 'rgba(185,28,28,0.58)'],
        ['rgba(252,165,165,0.44)', 'rgba(113,113,122,0.42)'],
        ['rgba(239,68,68,0.50)', 'rgba(251,146,60,0.40)'],
        ['rgba(254,202,202,0.36)', 'rgba(220,38,38,0.48)'],
      ],
    },
    historyTopTint: 'linear-gradient(180deg, rgba(185,28,28,0.07) 0%, rgba(250,250,252,0) 240px)',
    headerTone: 'light',
  },
  aloqabank: {
    bankId: 'aloqabank',
    shortName: 'Aloqa',
    fullName: 'Aloqabank',
    headerGradient: 'linear-gradient(180deg, #082F49 0%, #0284C7 52%, #38BDF8 100%)',
    auroraPalette: {
      baseTop: '#062438', baseMid: '#0369A1', baseBottom: '#0284C7',
      ambientGlow: 'rgba(125,211,252,0.32)',
      ribbons: [
        ['rgba(56,189,248,0.68)', 'rgba(14,165,233,0.62)'],
        ['rgba(186,230,253,0.48)', 'rgba(99,102,241,0.48)'],
        ['rgba(125,211,252,0.54)', 'rgba(34,211,238,0.54)'],
        ['rgba(96,165,250,0.48)', 'rgba(56,189,248,0.46)'],
      ],
    },
    historyTopTint: 'linear-gradient(180deg, rgba(2,132,199,0.07) 0%, rgba(250,250,252,0) 240px)',
    headerTone: 'light',
  },
  ipoteka: {
    bankId: 'ipoteka',
    shortName: 'Ipoteka',
    fullName: 'Ipoteka-bank',
    headerGradient: 'linear-gradient(180deg, #172554 0%, #1E40AF 52%, #2563EB 100%)',
    auroraPalette: {
      baseTop: '#101B3F', baseMid: '#1E3A8A', baseBottom: '#1D4ED8',
      ambientGlow: 'rgba(147,197,253,0.30)',
      ribbons: [
        ['rgba(96,165,250,0.66)', 'rgba(37,99,235,0.60)'],
        ['rgba(147,197,253,0.52)', 'rgba(56,189,248,0.48)'],
        ['rgba(129,140,248,0.50)', 'rgba(29,78,216,0.56)'],
        ['rgba(191,219,254,0.40)', 'rgba(96,165,250,0.46)'],
      ],
    },
    historyTopTint: 'linear-gradient(180deg, rgba(30,64,175,0.07) 0%, rgba(250,250,252,0) 240px)',
    headerTone: 'light',
  },
  infinbank: {
    bankId: 'infinbank',
    shortName: 'Infin',
    fullName: 'InfinBANK',
    headerGradient: 'linear-gradient(180deg, #134E4A 0%, #0F766E 52%, #14B8A6 100%)',
    auroraPalette: {
      baseTop: '#0E3B38', baseMid: '#0F766E', baseBottom: '#0D9488',
      ambientGlow: 'rgba(153,246,228,0.30)',
      ribbons: [
        ['rgba(45,212,191,0.64)', 'rgba(15,118,110,0.58)'],
        ['rgba(153,246,228,0.48)', 'rgba(56,189,248,0.46)'],
        ['rgba(20,184,166,0.54)', 'rgba(99,102,241,0.40)'],
        ['rgba(94,234,212,0.46)', 'rgba(45,212,191,0.48)'],
      ],
    },
    historyTopTint: 'linear-gradient(180deg, rgba(15,118,110,0.07) 0%, rgba(250,250,252,0) 240px)',
    headerTone: 'light',
  },
  ofb: {
    bankId: 'ofb',
    shortName: 'OFB',
    fullName: 'Orient Finans Bank',
    headerGradient: 'linear-gradient(180deg, #1E3A8A 0%, #1D4ED8 52%, #3B82F6 100%)',
    auroraPalette: {
      baseTop: '#162C6B', baseMid: '#1E40AF', baseBottom: '#2563EB',
      ambientGlow: 'rgba(250,204,21,0.28)',
      ribbons: [
        ['rgba(250,204,21,0.48)', 'rgba(59,130,246,0.58)'],
        ['rgba(96,165,250,0.56)', 'rgba(29,78,216,0.56)'],
        ['rgba(253,224,71,0.38)', 'rgba(96,165,250,0.48)'],
        ['rgba(147,197,253,0.46)', 'rgba(234,179,8,0.40)'],
      ],
    },
    historyTopTint: 'linear-gradient(180deg, rgba(29,78,216,0.07) 0%, rgba(250,250,252,0) 240px)',
    headerTone: 'light',
  },
  anorbank: {
    bankId: 'anorbank',
    shortName: 'ANOR',
    fullName: 'ANORBANK',
    headerGradient: 'linear-gradient(180deg, #450A0A 0%, #DC2626 52%, #EF4444 100%)',
    auroraPalette: {
      baseTop: '#330707', baseMid: '#B91C1C', baseBottom: '#DC2626',
      ambientGlow: 'rgba(254,202,202,0.30)',
      ribbons: [
        ['rgba(248,113,113,0.66)', 'rgba(220,38,38,0.60)'],
        ['rgba(254,202,202,0.46)', 'rgba(251,113,133,0.52)'],
        ['rgba(239,68,68,0.54)', 'rgba(249,115,22,0.42)'],
        ['rgba(252,165,165,0.44)', 'rgba(185,28,28,0.50)'],
      ],
    },
    historyTopTint: 'linear-gradient(180deg, rgba(220,38,38,0.07) 0%, rgba(250,250,252,0) 240px)',
    headerTone: 'light',
  },
};

export type CardBalanceSource =
  | 'LOCAL_MANUAL'
  | 'NOTIFICATION_DERIVED'
  | 'QA_SIMULATED'
  | 'UNAVAILABLE';

export interface WalletCardAccount {
  id: string;
  bankId: ProgressiveBankId;
  network: PaymentNetworkId;
  label: string;
  customLabel?: string;
  expiryYm?: string;
  balanceSource?: CardBalanceSource;
  last4: string;
  cardNumber: string;
  balanceUzs: number;
  monthlyDeltaText: string;
  isDefault?: boolean;
}

export interface TransferRecipient {
  id: string;
  name: string;
  initials: string;
  cardMask: string;
  network?: PaymentNetworkId;
}

export interface WalletTransaction {
  id: string;
  cardId: string;
  group: 'Сегодня' | 'Вчера' | 'Ранее';
  merchant: string;
  status: 'Получено' | 'Оплачено';
  time: string;
  amountUzs: number;
  brand: MerchantBrandId;
  initials?: string;
  category?: string;
  occurredAt?: number;
}

export interface SavingsGoalItem {
  id: string;
  title: string;
  subtitle: string;
  savedUzs: number;
  targetUzs: number;
  iconType: 'travel' | 'reserve' | 'laptop' | 'edu';
}

export function formatUzs(amount: number, showPlus = false): string {
  const abs = Math.abs(Math.round(amount));
  const formatted = abs.toString().replace(/\B(?=(\d{3})+(?!\d))/g, ' ');
  if (amount < 0) return `−${formatted} UZS`;
  if (showPlus && amount > 0) return `+${formatted} UZS`;
  return `${formatted} UZS`;
}

export function formatUzsNumberOnly(amount: number): string {
  const abs = Math.abs(Math.round(amount));
  return abs.toString().replace(/\B(?=(\d{3})+(?!\d))/g, ' ');
}
