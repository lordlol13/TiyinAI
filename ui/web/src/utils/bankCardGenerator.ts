import {
  UZUM_TEX_HEIGHT,
  UZUM_TEX_WIDTH,
  type UzumStaticMaps,
} from './uzumCardTextures.ts';
import type { CardBrandSpec } from './cardCatalog.ts';
import {
  drawCanonicalHumoAnchored,
  drawCanonicalMastercardLogo,
  drawCanonicalUnionPayAnchored,
  drawCanonicalUzcardAnchored,
  drawCanonicalVisaLogo,
  type PaymentNetworkLogoId,
} from './networkLogoVectors.ts';

export type GeneratedCardStyleId =
  | 'visa'
  | 'mastercard'
  | 'unionpay'
  | 'kapitalbank'
  | 'hamkorbank'
  | 'nbu'
  | 'ipakyuli'
  | 'agrobank'
  | 'asakabank'
  | 'aloqabank'
  | 'ipoteka'
  | 'infinbank'
  | 'ofb'
  | 'anorbank';

interface GeneratedCardPalette {
  id: GeneratedCardStyleId;
  displayName: string;
  wordmark: string;
  subtitle?: string;
  gradStart: string;
  gradMid: string;
  gradEnd: string;
  accent: string;
  accentSoft: string;
  edgeColor: string;
  edgeEmissive: string;
  textColor: string;
  networkLogo: PaymentNetworkLogoId | null;
  visaColor?: string;
}

export const GENERATED_CARD_PALETTES: Record<GeneratedCardStyleId, GeneratedCardPalette> = {
  visa: {
    id: 'visa',
    displayName: 'VISA',
    wordmark: 'VISA',
    gradStart: '#12264E',
    gradMid: '#1E3A8A',
    gradEnd: '#0F172A',
    accent: '#60A5FA',
    accentSoft: 'rgba(96,165,250,0.18)',
    edgeColor: '#1E3A8A',
    edgeEmissive: '#0B1A3A',
    textColor: '#FFFFFF',
    networkLogo: 'visa',
    visaColor: '#FFFFFF',
  },
  mastercard: {
    id: 'mastercard',
    displayName: 'Mastercard',
    wordmark: 'Mastercard',
    gradStart: '#1C1917',
    gradMid: '#292524',
    gradEnd: '#0C0A09',
    accent: '#F59E0B',
    accentSoft: 'rgba(235,0,27,0.18)',
    edgeColor: '#292524',
    edgeEmissive: '#141110',
    textColor: '#FFFFFF',
    networkLogo: 'mastercard',
  },
  unionpay: {
    id: 'unionpay',
    displayName: 'UnionPay',
    wordmark: 'UnionPay',
    gradStart: '#002E5D',
    gradMid: '#004B87',
    gradEnd: '#006E7F',
    accent: '#E21836',
    accentSoft: 'rgba(226,24,54,0.20)',
    edgeColor: '#004B87',
    edgeEmissive: '#001F3F',
    textColor: '#FFFFFF',
    networkLogo: 'unionpay',
  },
  kapitalbank: {
    id: 'kapitalbank',
    displayName: 'Kapitalbank',
    wordmark: 'KAPITALBANK',
    gradStart: '#7F1D1D',
    gradMid: '#BE123C',
    gradEnd: '#4C0519',
    accent: '#FDA4AF',
    accentSoft: 'rgba(251,113,133,0.22)',
    edgeColor: '#9F1239',
    edgeEmissive: '#4C0519',
    textColor: '#FFFFFF',
    networkLogo: null,
  },
  hamkorbank: {
    id: 'hamkorbank',
    displayName: 'Hamkorbank',
    wordmark: 'HAMKORBANK',
    gradStart: '#064E3B',
    gradMid: '#007A3D',
    gradEnd: '#022C22',
    accent: '#6EE7B7',
    accentSoft: 'rgba(52,211,153,0.20)',
    edgeColor: '#047857',
    edgeEmissive: '#022C22',
    textColor: '#FFFFFF',
    networkLogo: null,
  },
  nbu: {
    id: 'nbu',
    displayName: 'NBU',
    wordmark: 'NBU',
    subtitle: "O'zmilliybank",
    gradStart: '#0C2340',
    gradMid: '#003A70',
    gradEnd: '#1E293B',
    accent: '#D4AF37',
    accentSoft: 'rgba(212,175,55,0.18)',
    edgeColor: '#003A70',
    edgeEmissive: '#0A192F',
    textColor: '#FFFFFF',
    networkLogo: null,
  },
  ipakyuli: {
    id: 'ipakyuli',
    displayName: "Ipak Yo'li Banki",
    wordmark: "IPAK YO'LI",
    subtitle: 'BANKI',
    gradStart: '#043E41',
    gradMid: '#006163',
    gradEnd: '#06282B',
    accent: '#5EEAD4',
    accentSoft: 'rgba(45,212,191,0.20)',
    edgeColor: '#0F766E',
    edgeEmissive: '#042F2E',
    textColor: '#FFFFFF',
    networkLogo: null,
  },
  agrobank: {
    id: 'agrobank',
    displayName: 'Agrobank',
    wordmark: 'AGROBANK',
    gradStart: '#14532D',
    gradMid: '#15803D',
    gradEnd: '#052E16',
    accent: '#86EFAC',
    accentSoft: 'rgba(74,222,128,0.20)',
    edgeColor: '#166534',
    edgeEmissive: '#052E16',
    textColor: '#FFFFFF',
    networkLogo: null,
  },
  asakabank: {
    id: 'asakabank',
    displayName: 'Asakabank',
    wordmark: 'ASAKABANK',
    gradStart: '#450A0A',
    gradMid: '#991B1B',
    gradEnd: '#18181B',
    accent: '#FCA5A5',
    accentSoft: 'rgba(248,113,113,0.20)',
    edgeColor: '#991B1B',
    edgeEmissive: '#450A0A',
    textColor: '#FFFFFF',
    networkLogo: null,
  },
  aloqabank: {
    id: 'aloqabank',
    displayName: 'Aloqabank',
    wordmark: 'ALOQABANK',
    gradStart: '#0C4A6E',
    gradMid: '#0284C7',
    gradEnd: '#082F49',
    accent: '#7DD3FC',
    accentSoft: 'rgba(56,189,248,0.20)',
    edgeColor: '#0369A1',
    edgeEmissive: '#082F49',
    textColor: '#FFFFFF',
    networkLogo: null,
  },
  ipoteka: {
    id: 'ipoteka',
    displayName: 'Ipoteka-bank',
    wordmark: 'IPOTEKA-BANK',
    gradStart: '#172554',
    gradMid: '#1E40AF',
    gradEnd: '#0F172A',
    accent: '#93C5FD',
    accentSoft: 'rgba(96,165,250,0.22)',
    edgeColor: '#1E40AF',
    edgeEmissive: '#172554',
    textColor: '#FFFFFF',
    networkLogo: null,
  },
  infinbank: {
    id: 'infinbank',
    displayName: 'InfinBANK',
    wordmark: 'INFINBANK',
    gradStart: '#134E4A',
    gradMid: '#0F766E',
    gradEnd: '#0F172A',
    accent: '#99F6E4',
    accentSoft: 'rgba(45,212,191,0.20)',
    edgeColor: '#0F766E',
    edgeEmissive: '#042F2E',
    textColor: '#FFFFFF',
    networkLogo: null,
  },
  ofb: {
    id: 'ofb',
    displayName: 'Orient Finans Bank',
    wordmark: 'OFB',
    subtitle: 'ORIENT FINANS BANK',
    gradStart: '#1E3A8A',
    gradMid: '#1D4ED8',
    gradEnd: '#0F172A',
    accent: '#FACC15',
    accentSoft: 'rgba(250,204,21,0.18)',
    edgeColor: '#1D4ED8',
    edgeEmissive: '#172554',
    textColor: '#FFFFFF',
    networkLogo: null,
  },
  anorbank: {
    id: 'anorbank',
    displayName: 'ANORBANK',
    wordmark: 'ANORBANK',
    gradStart: '#7F1D1D',
    gradMid: '#DC2626',
    gradEnd: '#450A0A',
    accent: '#FECACA',
    accentSoft: 'rgba(254,202,202,0.20)',
    edgeColor: '#B91C1C',
    edgeEmissive: '#450A0A',
    textColor: '#FFFFFF',
    networkLogo: null,
  },
};

function createOffscreen(w: number, h: number): HTMLCanvasElement {
  const c = document.createElement('canvas');
  c.width = w;
  c.height = h;
  return c;
}

function drawEmvChipAndContactless(ctx: CanvasRenderingContext2D, W: number, H: number) {
  // Subtle metallic EMV chip
  const chipX = W * 0.088;
  const chipY = H * 0.34;
  const chipW = W * 0.135;
  const chipH = H * 0.165;
  const r = 18;

  ctx.save();
  ctx.beginPath();
  ctx.roundRect(chipX, chipY, chipW, chipH, r);
  const chipGrad = ctx.createLinearGradient(chipX, chipY, chipX + chipW, chipY + chipH);
  chipGrad.addColorStop(0.0, '#F6E7B0');
  chipGrad.addColorStop(0.45, '#D4B45C');
  chipGrad.addColorStop(1.0, '#9E7D2B');
  ctx.fillStyle = chipGrad;
  ctx.fill();
  ctx.strokeStyle = 'rgba(255,255,255,0.45)';
  ctx.lineWidth = 3;
  ctx.stroke();

  ctx.strokeStyle = 'rgba(82,60,12,0.52)';
  ctx.lineWidth = 3.5;
  ctx.beginPath();
  ctx.moveTo(chipX + chipW * 0.33, chipY);
  ctx.lineTo(chipX + chipW * 0.33, chipY + chipH);
  ctx.moveTo(chipX + chipW * 0.67, chipY);
  ctx.lineTo(chipX + chipW * 0.67, chipY + chipH);
  ctx.moveTo(chipX, chipY + chipH * 0.5);
  ctx.lineTo(chipX + chipW, chipY + chipH * 0.5);
  ctx.stroke();

  // Contactless wave glyph next to chip
  const wx = chipX + chipW + W * 0.036;
  const wy = chipY + chipH * 0.5;
  ctx.strokeStyle = 'rgba(255,255,255,0.72)';
  ctx.lineWidth = 6;
  ctx.lineCap = 'round';
  for (let i = 1; i <= 3; i += 1) {
    ctx.beginPath();
    ctx.arc(wx, wy, 14 * i, -Math.PI * 0.28, Math.PI * 0.28);
    ctx.stroke();
  }
  ctx.restore();
}

const staticMapCache = new Map<GeneratedCardStyleId, UzumStaticMaps>();

export function getOrBuildGeneratedCardStaticMaps(id: GeneratedCardStyleId): UzumStaticMaps {
  const cached = staticMapCache.get(id);
  if (cached) return cached;

  const palette = GENERATED_CARD_PALETTES[id];
  const W = UZUM_TEX_WIDTH;
  const H = UZUM_TEX_HEIGHT;

  const frontColor = createOffscreen(W, H);
  const frontMetalness = createOffscreen(W, H);
  const frontRoughness = createOffscreen(W, H);
  const frontBump = createOffscreen(W, H);
  const backColor = createOffscreen(W, H);
  const backRoughness = createOffscreen(W, H);
  const backBump = createOffscreen(W, H);

  const fc = frontColor.getContext('2d')!;
  const grad = fc.createLinearGradient(0, 0, W, H);
  grad.addColorStop(0.0, palette.gradStart);
  grad.addColorStop(0.54, palette.gradMid);
  grad.addColorStop(1.0, palette.gradEnd);
  fc.fillStyle = grad;
  fc.fillRect(0, 0, W, H);

  // Architectural diagonal sheen
  const orb = fc.createRadialGradient(W * 0.82, H * 0.18, W * 0.02, W * 0.82, H * 0.18, W * 0.62);
  orb.addColorStop(0.0, palette.accentSoft);
  orb.addColorStop(1.0, 'rgba(0,0,0,0)');
  fc.fillStyle = orb;
  fc.fillRect(0, 0, W, H);

  fc.save();
  fc.strokeStyle = 'rgba(255,255,255,0.08)';
  fc.lineWidth = 3;
  fc.beginPath();
  fc.arc(W * 0.92, H * 0.86, W * 0.34, 0, Math.PI * 2);
  fc.stroke();
  fc.beginPath();
  fc.arc(W * 0.92, H * 0.86, W * 0.46, 0, Math.PI * 2);
  fc.stroke();
  fc.restore();

  drawEmvChipAndContactless(fc, W, H);

  // Bank or generic network wordmark (top-left)
  fc.save();
  fc.fillStyle = palette.textColor;
  fc.textAlign = 'left';
  fc.textBaseline = 'top';
  if (id === 'visa' || id === 'mastercard' || id === 'unionpay') {
    fc.font = '600 44px "Space Grotesk", "Plus Jakarta Sans", sans-serif';
    fc.fillStyle = 'rgba(255,255,255,0.72)';
    fc.fillText(palette.displayName.toUpperCase(), W * 0.088, H * 0.11);
  } else {
    fc.font = '800 66px "Space Grotesk", "Plus Jakarta Sans", sans-serif';
    fc.fillText(palette.wordmark, W * 0.088, H * 0.105);
    if (palette.subtitle) {
      fc.font = '600 28px "Space Grotesk", "Plus Jakarta Sans", sans-serif';
      fc.fillStyle = 'rgba(255,255,255,0.72)';
      fc.fillText(palette.subtitle, W * 0.09, H * 0.175);
    }
  }
  fc.restore();

  // Bottom-right accent strip or network vector logo
  if (palette.networkLogo === 'visa') {
    drawCanonicalVisaLogo(fc, palette.visaColor ?? '#FFFFFF', W, H);
  } else if (palette.networkLogo === 'mastercard') {
    drawCanonicalMastercardLogo(fc, W, H);
  } else if (palette.networkLogo === 'unionpay') {
    drawCanonicalUnionPayAnchored(fc, W, H);
  } else if (palette.networkLogo === 'uzcard') {
    drawCanonicalUzcardAnchored(fc, '#FFFFFF', '#EE7C11', W, H);
  } else if (palette.networkLogo === 'humo') {
    drawCanonicalHumoAnchored(fc, W, H);
  }

  const fm = frontMetalness.getContext('2d')!;
  fm.fillStyle = 'rgb(28,28,28)';
  fm.fillRect(0, 0, W, H);

  const fr = frontRoughness.getContext('2d')!;
  fr.fillStyle = 'rgb(104,104,104)';
  fr.fillRect(0, 0, W, H);

  const fb = frontBump.getContext('2d')!;
  fb.fillStyle = 'rgb(128,128,128)';
  fb.fillRect(0, 0, W, H);

  // Back side
  const bc = backColor.getContext('2d')!;
  const backGrad = bc.createLinearGradient(0, 0, W, H);
  backGrad.addColorStop(0.0, palette.gradEnd);
  backGrad.addColorStop(1.0, palette.gradStart);
  bc.fillStyle = backGrad;
  bc.fillRect(0, 0, W, H);
  bc.fillStyle = '#111318';
  bc.fillRect(0, 148, W, 212);
  bc.fillStyle = '#ECEFF4';
  bc.fillRect(140, 474, 1020, 148);
  bc.fillStyle = '#FFFFFF';
  bc.fillRect(1160, 474, 260, 148);
  bc.fillStyle = 'rgba(255,255,255,0.68)';
  bc.font = '600 24px "Space Grotesk", "Plus Jakarta Sans", sans-serif';
  bc.textAlign = 'center';
  bc.textBaseline = 'bottom';
  bc.fillText('CVV', 1290, 462);

  const br = backRoughness.getContext('2d')!;
  br.fillStyle = 'rgb(124,124,124)';
  br.fillRect(0, 0, W, H);
  br.fillStyle = 'rgb(208,208,208)';
  br.fillRect(0, 148, W, 212);

  const bb = backBump.getContext('2d')!;
  bb.fillStyle = 'rgb(128,128,128)';
  bb.fillRect(0, 0, W, H);

  const maps: UzumStaticMaps = {
    frontColor,
    frontMetalness,
    frontRoughness,
    frontBump,
    backColor,
    backRoughness,
    backBump,
  };
  staticMapCache.set(id, maps);
  return maps;
}

export function buildGeneratedCardSpec(id: GeneratedCardStyleId): Omit<CardBrandSpec, 'id'> {
  const palette = GENERATED_CARD_PALETTES[id];
  return {
    name: palette.displayName,
    swatchBg: palette.gradMid,
    swatchRing: palette.accent,
    edgeColor: palette.edgeColor,
    edgeEmissive: palette.edgeEmissive,
    edgeEmissiveIntensity: 0.14,
    edgeRoughness: 0.36,
    edgeMetalness: 0.12,
    edgeClearcoat: 0.38,
    edgeClearcoatRoughness: 0.28,
    edgeEnvMapIntensity: 0.62,
    frontClearcoat: 0.14,
    frontClearcoatRoughness: 0.34,
    frontEnvMapIntensity: 0.68,
    frontBumpScale: 0.016,
    frontSpecularIntensity: 0.56,
    backClearcoat: 0.12,
    backClearcoatRoughness: 0.38,
    backEnvMapIntensity: 0.52,
    backSpecularIntensity: 0.44,
    digitTheme: 'light-neutral',
    underlineColor: 0xffffff,
    frontNumStartXNorm: 0.088,
    frontNumStepScale: 1.0,
    frontNumYNorm: 0.665,
    frontValidThruYNorm: 0.79,
    frontExpYNorm: 0.858,
    frontLegibilityStrip: 'none',
    getStaticMaps: () => getOrBuildGeneratedCardStaticMaps(id),
  };
}
