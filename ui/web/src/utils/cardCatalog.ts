import {
  ATLAS_HEIGHT,
  ATLAS_ROWS,
  ATLAS_WIDTH,
  FRONT_ATLAS_CELLS,
  FRONT_ATLAS_COLS,
  getOrBuildUzumStaticMaps,
  VALID_THRU_HEIGHT,
  VALID_THRU_WIDTH,
} from './uzumCardTextures.ts';
import type { UzumStaticMaps } from './uzumCardTextures.ts';
import { getOrBuildTezStaticMaps } from './tezCardTextures.ts';
import { getOrBuildMonixStaticMaps } from './monixCardTextures.ts';
import { getOrBuildTbcStripesStaticMaps } from './tbcStripesCardTextures.ts';
import { getOrBuildAvoStaticMaps } from './avoCardTextures.ts';

export type CardBrandId = 'uzum' | 'tez' | 'monix' | 'tbc' | 'avo';
export type FrontDigitTheme = 'light-purple' | 'light-neutral' | 'dark-petrol' | 'dark-charcoal';
export type FrontLegibilityStripMode = 'none' | 'light-frosted' | 'dark-glass';

export interface CardBrandSpec {
  id: CardBrandId;
  name: string;
  swatchBg: string;
  swatchRing: string;
  edgeColor: string;
  edgeEmissive: string;
  edgeEmissiveIntensity: number;
  edgeRoughness: number;
  edgeMetalness: number;
  edgeClearcoat: number;
  edgeClearcoatRoughness: number;
  edgeEnvMapIntensity: number;
  frontClearcoat: number;
  frontClearcoatRoughness: number;
  frontEnvMapIntensity: number;
  frontBumpScale: number;
  frontSpecularIntensity: number;
  backClearcoat: number;
  backClearcoatRoughness: number;
  backEnvMapIntensity: number;
  backSpecularIntensity: number;
  digitTheme: FrontDigitTheme;
  underlineColor: number;
  frontNumStartXNorm: number;
  frontNumStepScale: number;
  frontNumYNorm: number;
  frontValidThruYNorm: number;
  frontExpYNorm: number;
  frontLegibilityStrip: FrontLegibilityStripMode;
  getStaticMaps: () => UzumStaticMaps;
}

export const CARD_CATALOG: readonly CardBrandSpec[] = [
  {
    id: 'uzum',
    name: 'Uzum',
    swatchBg: '#681DF3',
    swatchRing: '#58D900',
    edgeColor: '#58D900',
    edgeEmissive: '#2D7A00',
    edgeEmissiveIntensity: 0.18,
    edgeRoughness: 0.3,
    edgeMetalness: 0.04,
    edgeClearcoat: 0.65,
    edgeClearcoatRoughness: 0.18,
    edgeEnvMapIntensity: 0.7,
    frontClearcoat: 0.24,
    frontClearcoatRoughness: 0.26,
    frontEnvMapIntensity: 0.65,
    frontBumpScale: 0.018,
    frontSpecularIntensity: 1.0,
    backClearcoat: 0.14,
    backClearcoatRoughness: 0.34,
    backEnvMapIntensity: 0.55,
    backSpecularIntensity: 1.0,
    digitTheme: 'light-purple',
    underlineColor: 0xffffff,
    frontNumStartXNorm: 0.088,
    frontNumStepScale: 1.0,
    frontNumYNorm: 0.66,
    frontValidThruYNorm: 0.79,
    frontExpYNorm: 0.858,
    frontLegibilityStrip: 'none',
    getStaticMaps: getOrBuildUzumStaticMaps,
  },
  {
    id: 'tez',
    name: 'Tez',
    swatchBg: '#030506',
    swatchRing: '#0B4A4F',
    edgeColor: '#06262A',
    edgeEmissive: '#083D42',
    edgeEmissiveIntensity: 0.32,
    edgeRoughness: 0.32,
    edgeMetalness: 0.1,
    edgeClearcoat: 0.45,
    edgeClearcoatRoughness: 0.24,
    edgeEnvMapIntensity: 0.58,
    frontClearcoat: 0.0,
    frontClearcoatRoughness: 0.85,
    frontEnvMapIntensity: 0.72,
    frontBumpScale: 0.018,
    frontSpecularIntensity: 0.12,
    backClearcoat: 0.0,
    backClearcoatRoughness: 0.85,
    backEnvMapIntensity: 0.48,
    backSpecularIntensity: 0.16,
    digitTheme: 'light-neutral',
    underlineColor: 0xffffff,
    frontNumStartXNorm: 0.088,
    frontNumStepScale: 1.0,
    frontNumYNorm: 0.66,
    frontValidThruYNorm: 0.79,
    frontExpYNorm: 0.858,
    frontLegibilityStrip: 'none',
    getStaticMaps: getOrBuildTezStaticMaps,
  },
  {
    id: 'monix',
    name: 'MONIX',
    swatchBg: '#71DCBE',
    swatchRing: '#113748',
    edgeColor: '#53BC9E',
    edgeEmissive: '#175A48',
    edgeEmissiveIntensity: 0.08,
    edgeRoughness: 0.42,
    edgeMetalness: 0.02,
    edgeClearcoat: 0.24,
    edgeClearcoatRoughness: 0.34,
    edgeEnvMapIntensity: 0.5,
    frontClearcoat: 0.04,
    frontClearcoatRoughness: 0.52,
    frontEnvMapIntensity: 0.56,
    frontBumpScale: 0.018,
    frontSpecularIntensity: 0.26,
    backClearcoat: 0.04,
    backClearcoatRoughness: 0.52,
    backEnvMapIntensity: 0.48,
    backSpecularIntensity: 0.28,
    digitTheme: 'dark-petrol',
    underlineColor: 0x111114,
    frontNumStartXNorm: 0.088,
    frontNumStepScale: 1.0,
    frontNumYNorm: 0.66,
    frontValidThruYNorm: 0.79,
    frontExpYNorm: 0.858,
    frontLegibilityStrip: 'none',
    getStaticMaps: getOrBuildMonixStaticMaps,
  },
  {
    id: 'tbc',
    name: 'TBC',
    swatchBg: '#EBE7DE',
    swatchRing: '#14B7BC',
    edgeColor: '#D5CFC3',
    edgeEmissive: '#47433B',
    edgeEmissiveIntensity: 0.04,
    edgeRoughness: 0.38,
    edgeMetalness: 0.02,
    edgeClearcoat: 0.26,
    edgeClearcoatRoughness: 0.32,
    edgeEnvMapIntensity: 0.48,
    frontClearcoat: 0.06,
    frontClearcoatRoughness: 0.44,
    frontEnvMapIntensity: 0.54,
    frontBumpScale: 0.018,
    frontSpecularIntensity: 0.28,
    backClearcoat: 0.06,
    backClearcoatRoughness: 0.44,
    backEnvMapIntensity: 0.46,
    backSpecularIntensity: 0.28,
    digitTheme: 'dark-charcoal',
    underlineColor: 0x111114,
    frontNumStartXNorm: 0.088,
    frontNumStepScale: 1.0,
    frontNumYNorm: 0.728,
    frontValidThruYNorm: 0.834,
    frontExpYNorm: 0.892,
    frontLegibilityStrip: 'light-frosted',
    getStaticMaps: getOrBuildTbcStripesStaticMaps,
  },
  {
    id: 'avo',
    name: 'AVO',
    swatchBg: '#FCF600',
    swatchRing: '#3F4452',
    edgeColor: '#3F4452',
    edgeEmissive: '#171A24',
    edgeEmissiveIntensity: 0.1,
    edgeRoughness: 0.34,
    edgeMetalness: 0.42,
    edgeClearcoat: 0.35,
    edgeClearcoatRoughness: 0.28,
    edgeEnvMapIntensity: 0.72,
    frontClearcoat: 0.12,
    frontClearcoatRoughness: 0.34,
    frontEnvMapIntensity: 0.76,
    frontBumpScale: 0.016,
    frontSpecularIntensity: 0.48,
    backClearcoat: 0.14,
    backClearcoatRoughness: 0.36,
    backEnvMapIntensity: 0.54,
    backSpecularIntensity: 0.55,
    digitTheme: 'light-neutral',
    underlineColor: 0xffffff,
    frontNumStartXNorm: 0.072,
    frontNumStepScale: 0.78,
    frontNumYNorm: 0.67,
    frontValidThruYNorm: 0.788,
    frontExpYNorm: 0.858,
    frontLegibilityStrip: 'none',
    getStaticMaps: getOrBuildAvoStaticMaps,
  },
] as const;

export function getCardSpec(id: CardBrandId): CardBrandSpec {
  return CARD_CATALOG.find((c) => c.id === id) ?? CARD_CATALOG[0];
}

export function bakeNeutralSilverFrontAtlas(canvas: HTMLCanvasElement): void {
  const ctx = canvas.getContext('2d')!;
  ctx.clearRect(0, 0, ATLAS_WIDTH, ATLAS_HEIGHT);

  const cellW = ATLAS_WIDTH / FRONT_ATLAS_COLS;
  const cellH = ATLAS_HEIGHT / ATLAS_ROWS;
  const font = '700 184px "JetBrains Mono", "SF Mono", "Roboto Mono", monospace';

  for (let i = 0; i < FRONT_ATLAS_CELLS.length; i++) {
    const ch = FRONT_ATLAS_CELLS[i];
    const col = i % FRONT_ATLAS_COLS;
    const row = Math.floor(i / FRONT_ATLAS_COLS);
    const x0 = col * cellW;
    const y0 = row * cellH;
    const cx = x0 + cellW * 0.5;
    const cy = y0 + cellH * 0.51;

    ctx.save();
    ctx.beginPath();
    ctx.rect(x0 + 8, y0 + 6, cellW - 16, cellH - 12);
    ctx.clip();

    if (ch === '•') {
      ctx.fillStyle = '#FFFFFF';
      ctx.beginPath();
      ctx.arc(cx, cy, 16, 0, Math.PI * 2);
      ctx.fill();
    } else if (ch === 'M' || ch === 'Y') {
      ctx.font = font;
      ctx.textAlign = 'center';
      ctx.textBaseline = 'middle';
      ctx.fillStyle = '#FFFFFF';
      ctx.fillText(ch, cx, cy);
    } else {
      ctx.font = font;
      ctx.textAlign = 'center';
      ctx.textBaseline = 'middle';
      ctx.shadowColor = 'rgba(0, 0, 0, 0.72)';
      ctx.shadowBlur = 1.5;
      ctx.shadowOffsetX = 0;
      ctx.shadowOffsetY = 3;
      ctx.fillStyle = '#FFFFFF';
      ctx.fillText(ch, cx, cy);
    }

    ctx.restore();
  }
}

export function bakeDarkPetrolFrontAtlas(canvas: HTMLCanvasElement): void {
  const ctx = canvas.getContext('2d')!;
  ctx.clearRect(0, 0, ATLAS_WIDTH, ATLAS_HEIGHT);

  const cellW = ATLAS_WIDTH / FRONT_ATLAS_COLS;
  const cellH = ATLAS_HEIGHT / ATLAS_ROWS;
  const font = '700 184px "JetBrains Mono", "SF Mono", "Roboto Mono", monospace';

  for (let i = 0; i < FRONT_ATLAS_CELLS.length; i++) {
    const ch = FRONT_ATLAS_CELLS[i];
    const col = i % FRONT_ATLAS_COLS;
    const row = Math.floor(i / FRONT_ATLAS_COLS);
    const x0 = col * cellW;
    const y0 = row * cellH;
    const cx = x0 + cellW * 0.5;
    const cy = y0 + cellH * 0.51;

    ctx.save();
    ctx.beginPath();
    ctx.rect(x0 + 8, y0 + 6, cellW - 16, cellH - 12);
    ctx.clip();

    if (ch === '•') {
      ctx.fillStyle = '#0F1115';
      ctx.beginPath();
      ctx.arc(cx, cy, 16, 0, Math.PI * 2);
      ctx.fill();
    } else {
      ctx.font = font;
      ctx.textAlign = 'center';
      ctx.textBaseline = 'middle';
      ctx.fillStyle = '#0F1115';
      ctx.fillText(ch, cx, cy);
    }

    ctx.restore();
  }
}

export function bakeDarkValidThruLabel(canvas: HTMLCanvasElement): void {
  const ctx = canvas.getContext('2d')!;
  ctx.clearRect(0, 0, VALID_THRU_WIDTH, VALID_THRU_HEIGHT);
  ctx.save();
  ctx.fillStyle = '#0F1115';
  ctx.font = '600 60px "JetBrains Mono", "SF Mono", "Roboto Mono", monospace';
  ctx.textAlign = 'left';
  ctx.textBaseline = 'middle';
  ctx.fillText('VALID THRU', 6, VALID_THRU_HEIGHT * 0.52);
  ctx.restore();
}

export function bakeDarkCharcoalFrontAtlas(canvas: HTMLCanvasElement): void {
  const ctx = canvas.getContext('2d')!;
  ctx.clearRect(0, 0, ATLAS_WIDTH, ATLAS_HEIGHT);

  const cellW = ATLAS_WIDTH / FRONT_ATLAS_COLS;
  const cellH = ATLAS_HEIGHT / ATLAS_ROWS;
  const font = '700 184px "JetBrains Mono", "SF Mono", "Roboto Mono", monospace';

  for (let i = 0; i < FRONT_ATLAS_CELLS.length; i++) {
    const ch = FRONT_ATLAS_CELLS[i];
    const col = i % FRONT_ATLAS_COLS;
    const row = Math.floor(i / FRONT_ATLAS_COLS);
    const x0 = col * cellW;
    const y0 = row * cellH;
    const cx = x0 + cellW * 0.5;
    const cy = y0 + cellH * 0.51;

    ctx.save();
    ctx.beginPath();
    ctx.rect(x0 + 8, y0 + 6, cellW - 16, cellH - 12);
    ctx.clip();

    if (ch === '•') {
      ctx.fillStyle = '#0F1115';
      ctx.beginPath();
      ctx.arc(cx, cy, 16, 0, Math.PI * 2);
      ctx.fill();
    } else {
      ctx.font = font;
      ctx.textAlign = 'center';
      ctx.textBaseline = 'middle';
      ctx.fillStyle = '#0F1115';
      ctx.fillText(ch, cx, cy);
    }

    ctx.restore();
  }
}

export function bakeDarkCharcoalValidThruLabel(canvas: HTMLCanvasElement): void {
  const ctx = canvas.getContext('2d')!;
  ctx.clearRect(0, 0, VALID_THRU_WIDTH, VALID_THRU_HEIGHT);
  ctx.save();
  ctx.fillStyle = '#0F1115';
  ctx.font = '600 60px "JetBrains Mono", "SF Mono", "Roboto Mono", monospace';
  ctx.textAlign = 'left';
  ctx.textBaseline = 'middle';
  ctx.fillText('VALID THRU', 6, VALID_THRU_HEIGHT * 0.52);
  ctx.restore();
}

export function bakeFrostedLegibilityStrip(canvas: HTMLCanvasElement): void {
  const ctx = canvas.getContext('2d')!;
  const w = canvas.width;
  const h = canvas.height;
  ctx.clearRect(0, 0, w, h);

  const pad = 4;
  const r = Math.min(34, (h - pad * 2) / 2);

  ctx.save();
  ctx.beginPath();
  ctx.moveTo(pad + r, pad);
  ctx.lineTo(w - pad - r, pad);
  ctx.quadraticCurveTo(w - pad, pad, w - pad, pad + r);
  ctx.lineTo(w - pad, h - pad - r);
  ctx.quadraticCurveTo(w - pad, h - pad, w - pad - r, h - pad);
  ctx.lineTo(pad + r, h - pad);
  ctx.quadraticCurveTo(pad, h - pad, pad, h - pad - r);
  ctx.lineTo(pad, pad + r);
  ctx.quadraticCurveTo(pad, pad, pad + r, pad);
  ctx.closePath();

  ctx.fillStyle = 'rgba(243, 237, 226, 0.92)';
  ctx.fill();

  ctx.strokeStyle = 'rgba(255, 255, 255, 0.50)';
  ctx.lineWidth = 1.5;
  ctx.stroke();
  ctx.restore();
}

export function bakeFrostedExpiryPill(canvas: HTMLCanvasElement): void {
  const ctx = canvas.getContext('2d')!;
  const w = canvas.width;
  const h = canvas.height;
  ctx.clearRect(0, 0, w, h);

  const pad = 4;
  const r = Math.min(40, (h - pad * 2) / 2);

  ctx.save();
  ctx.beginPath();
  ctx.moveTo(pad + r, pad);
  ctx.lineTo(w - pad - r, pad);
  ctx.quadraticCurveTo(w - pad, pad, w - pad, pad + r);
  ctx.lineTo(w - pad, h - pad - r);
  ctx.quadraticCurveTo(w - pad, h - pad, w - pad - r, h - pad);
  ctx.lineTo(pad + r, h - pad);
  ctx.quadraticCurveTo(pad, h - pad, pad, h - pad - r);
  ctx.lineTo(pad, pad + r);
  ctx.quadraticCurveTo(pad, pad, pad + r, pad);
  ctx.closePath();

  ctx.fillStyle = 'rgba(243, 237, 226, 0.92)';
  ctx.fill();

  ctx.strokeStyle = 'rgba(255, 255, 255, 0.50)';
  ctx.lineWidth = 1.5;
  ctx.stroke();
  ctx.restore();
}

export function bakeDarkGlassLegibilityStrip(canvas: HTMLCanvasElement): void {
  const ctx = canvas.getContext('2d')!;
  const w = canvas.width;
  const h = canvas.height;
  ctx.clearRect(0, 0, w, h);

  const pad = 12;
  const r = Math.min(24, (h - pad * 2) / 2);

  ctx.save();
  ctx.filter = 'blur(3.5px)';
  ctx.beginPath();
  ctx.moveTo(pad + r, pad);
  ctx.lineTo(w - pad - r, pad);
  ctx.quadraticCurveTo(w - pad, pad, w - pad, pad + r);
  ctx.lineTo(w - pad, h - pad - r);
  ctx.quadraticCurveTo(w - pad, h - pad, w - pad - r, h - pad);
  ctx.lineTo(pad + r, h - pad);
  ctx.quadraticCurveTo(pad, h - pad, pad, h - pad - r);
  ctx.lineTo(pad, pad + r);
  ctx.quadraticCurveTo(pad, pad, pad + r, pad);
  ctx.closePath();

  const grad = ctx.createLinearGradient(0, pad, 0, h - pad);
  grad.addColorStop(0.0, 'rgba(26, 28, 36, 0.64)');
  grad.addColorStop(0.5, 'rgba(24, 26, 34, 0.62)');
  grad.addColorStop(1.0, 'rgba(20, 22, 30, 0.66)');
  ctx.fillStyle = grad;
  ctx.fill();
  ctx.restore();

  ctx.save();
  ctx.beginPath();
  ctx.moveTo(pad + r, pad);
  ctx.lineTo(w - pad - r, pad);
  ctx.quadraticCurveTo(w - pad, pad, w - pad, pad + r);
  ctx.lineTo(w - pad, h - pad - r);
  ctx.quadraticCurveTo(w - pad, h - pad, w - pad - r, h - pad);
  ctx.lineTo(pad + r, h - pad);
  ctx.quadraticCurveTo(pad, h - pad, pad, h - pad - r);
  ctx.lineTo(pad, pad + r);
  ctx.quadraticCurveTo(pad, pad, pad + r, pad);
  ctx.closePath();
  ctx.strokeStyle = 'rgba(255, 255, 255, 0.14)';
  ctx.lineWidth = 1.5;
  ctx.stroke();
  ctx.restore();
}
