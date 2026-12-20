import {
  UZUM_TEX_HEIGHT,
  UZUM_TEX_WIDTH,
  UzumStaticMaps,
} from './uzumCardTextures';
import type { CardBrandSpec } from './cardCatalog';
import {
  createHumoGoldGradient,
  drawCanonicalHumoWordmark,
  drawCanonicalUzcardAnchored,
  drawCanonicalUzcardLogo,
  drawUzcardUConduitPath,
} from './networkLogoVectors';

function createOffscreen(w: number, h: number): HTMLCanvasElement {
  const c = document.createElement('canvas');
  c.width = w;
  c.height = h;
  return c;
}

function createMicroGrainTile(seedOffset: number, alpha: number): HTMLCanvasElement {
  const tile = createOffscreen(256, 256);
  const ctx = tile.getContext('2d')!;
  const img = ctx.createImageData(256, 256);
  const d = img.data;
  let s = (246353 + seedOffset * 9157) >>> 0;
  for (let i = 0; i < d.length; i += 4) {
    s = (Math.imul(s, 1664525) + 1013904223) >>> 0;
    const v = (s >>> 24) & 0xff;
    d[i] = v;
    d[i + 1] = v;
    d[i + 2] = v;
    d[i + 3] = Math.round(alpha * 255);
  }
  ctx.putImageData(img, 0, 0);
  return tile;
}

function traceHumoRightWingFeathers(ctx: CanvasRenderingContext2D, W: number, H: number) {
  ctx.beginPath();
  ctx.moveTo(W * 0.562, H * 0.986);

  ctx.bezierCurveTo(W * 0.742, H * 0.842, W * 0.874, H * 0.445, W * 0.818, H * 0.022);
  ctx.bezierCurveTo(W * 0.892, H * 0.032, W * 0.922, H * 0.188, W * 0.896, H * 0.392);
  ctx.bezierCurveTo(W * 0.875, H * 0.545, W * 0.842, H * 0.684, W * 0.782, H * 0.796);

  ctx.bezierCurveTo(W * 0.864, H * 0.658, W * 0.926, H * 0.448, W * 0.930, H * 0.214);
  ctx.bezierCurveTo(W * 0.988, H * 0.264, W * 0.992, H * 0.492, W * 0.932, H * 0.676);
  ctx.bezierCurveTo(W * 0.890, H * 0.796, W * 0.834, H * 0.866, W * 0.758, H * 0.906);

  ctx.bezierCurveTo(W * 0.854, H * 0.880, W * 0.928, H * 0.786, W * 0.955, H * 0.662);
  ctx.bezierCurveTo(W * 0.984, H * 0.772, W * 0.946, H * 0.926, W * 0.784, H * 0.984);

  ctx.bezierCurveTo(W * 0.715, H * 0.988, W * 0.635, H * 0.988, W * 0.562, H * 0.986);
  ctx.closePath();
}

function traceHumoSlateBody(ctx: CanvasRenderingContext2D, W: number, H: number) {
  ctx.beginPath();
  ctx.moveTo(0, 0);
  ctx.lineTo(W * 0.786, 0);
  ctx.bezierCurveTo(W * 0.834, H * 0.255, W * 0.778, H * 0.725, W * 0.525, H);
  ctx.lineTo(0, H);
  ctx.closePath();
}

function paintGoldBrushedSheen(ctx: CanvasRenderingContext2D, W: number, H: number) {
  ctx.save();
  ctx.globalAlpha = 0.09;
  for (let i = 0; i < 64; i++) {
    const t = i / 64;
    ctx.strokeStyle = i % 2 === 0 ? '#FFF7C2' : '#7D5B0F';
    ctx.lineWidth = 3 + (i % 4) * 1.5;
    ctx.beginPath();
    ctx.moveTo(W * (0.45 + t * 0.6), 0);
    ctx.lineTo(W * (0.2 + t * 0.75), H);
    ctx.stroke();
  }
  ctx.restore();
}

let cachedHumoStaticMaps: UzumStaticMaps | null = null;

export function getOrBuildHumoClassicStaticMaps(): UzumStaticMaps {
  if (cachedHumoStaticMaps) return cachedHumoStaticMaps;

  const W = UZUM_TEX_WIDTH;
  const H = UZUM_TEX_HEIGHT;

  const frontColor = createOffscreen(W, H);
  const frontMetalness = createOffscreen(W, H);
  const frontRoughness = createOffscreen(W, H);
  const frontBump = createOffscreen(W, H);
  const backColor = createOffscreen(W, H);
  const backRoughness = createOffscreen(W, H);
  const backBump = createOffscreen(W, H);

  const grainTile = createMicroGrainTile(31, 0.04);

  const fc = frontColor.getContext('2d')!;
  fc.fillStyle = '#FFFFFF';
  fc.fillRect(0, 0, W, H);

  fc.save();
  traceHumoSlateBody(fc, W, H);
  const slateGrad = fc.createLinearGradient(0, 0, W * 0.78, H);
  slateGrad.addColorStop(0.0, '#364753');
  slateGrad.addColorStop(0.55, '#33434E');
  slateGrad.addColorStop(1.0, '#2C3B45');
  fc.fillStyle = slateGrad;
  fc.fill();

  fc.clip();
  const grainPat = fc.createPattern(grainTile, 'repeat');
  if (grainPat) {
    fc.globalCompositeOperation = 'overlay';
    fc.fillStyle = grainPat;
    fc.fillRect(0, 0, W, H);
  }
  fc.restore();

  fc.save();
  traceHumoRightWingFeathers(fc, W, H);
  const wingGoldGrad = fc.createLinearGradient(W * 0.56, H * 0.08, W * 0.98, H * 0.94);
  wingGoldGrad.addColorStop(0.0, '#B48A22');
  wingGoldGrad.addColorStop(0.24, '#D3B042');
  wingGoldGrad.addColorStop(0.46, '#F4DF83');
  wingGoldGrad.addColorStop(0.64, '#C99D2B');
  wingGoldGrad.addColorStop(0.82, '#F0DA7A');
  wingGoldGrad.addColorStop(1.0, '#B1861E');
  fc.fillStyle = wingGoldGrad;
  fc.fill();
  fc.clip();
  paintGoldBrushedSheen(fc, W, H);
  fc.restore();

  const humoLogoBox = {
    x: W * 0.11,
    y: H * 0.26,
    w: W * 0.51,
    h: H * 0.23,
  };
  drawCanonicalHumoWordmark(fc, {
    ...humoLogoBox,
    fillStyle: createHumoGoldGradient(
      fc,
      humoLogoBox.x,
      humoLogoBox.y,
      humoLogoBox.w,
      humoLogoBox.h,
    ),
  });

  const fm = frontMetalness.getContext('2d')!;
  fm.fillStyle = 'rgb(6, 6, 6)';
  fm.fillRect(0, 0, W, H);
  traceHumoRightWingFeathers(fm, W, H);
  fm.fillStyle = 'rgb(225, 225, 225)';
  fm.fill();
  drawCanonicalHumoWordmark(fm, { ...humoLogoBox, fillStyle: 'rgb(225, 225, 225)' });

  const fr = frontRoughness.getContext('2d')!;
  fr.fillStyle = 'rgb(88, 88, 88)';
  fr.fillRect(0, 0, W, H);
  traceHumoSlateBody(fr, W, H);
  fr.fillStyle = 'rgb(158, 158, 158)';
  fr.fill();
  traceHumoRightWingFeathers(fr, W, H);
  fr.fillStyle = 'rgb(61, 61, 61)';
  fr.fill();
  drawCanonicalHumoWordmark(fr, { ...humoLogoBox, fillStyle: 'rgb(61, 61, 61)' });

  const fb = frontBump.getContext('2d')!;
  fb.fillStyle = 'rgb(128, 128, 128)';
  fb.fillRect(0, 0, W, H);
  const bumpGrain = createMicroGrainTile(59, 0.08);
  const bPat = fb.createPattern(bumpGrain, 'repeat');
  if (bPat) {
    fb.save();
    fb.globalCompositeOperation = 'overlay';
    fb.fillStyle = bPat;
    fb.fillRect(0, 0, W, H);
    fb.restore();
  }
  traceHumoRightWingFeathers(fb, W, H);
  fb.fillStyle = 'rgb(152, 152, 152)';
  fb.fill();
  drawCanonicalHumoWordmark(fb, { ...humoLogoBox, fillStyle: 'rgb(156, 156, 156)' });

  const bc = backColor.getContext('2d')!;
  const backGrad = bc.createLinearGradient(0, 0, W, H);
  backGrad.addColorStop(0.0, '#32424D');
  backGrad.addColorStop(0.6, '#2C3A44');
  backGrad.addColorStop(1.0, '#25323B');
  bc.fillStyle = backGrad;
  bc.fillRect(0, 0, W, H);

  const stripeY = 148;
  const stripeH = 212;
  bc.fillStyle = '#181C22';
  bc.fillRect(0, stripeY, W, stripeH);

  const sigX = 140;
  const sigY = 474;
  const sigTotalW = 1280;
  const sigH = 148;
  bc.fillStyle = '#EAECEF';
  bc.fillRect(sigX, sigY, 1020, sigH);
  bc.fillStyle = 'rgba(51, 67, 78, 0.08)';
  for (let y = sigY + 14; y < sigY + sigH; y += 16) {
    bc.fillRect(sigX, y, 1020, 4);
  }
  bc.fillStyle = '#FFFFFF';
  bc.fillRect(1160, sigY, 260, sigH);

  bc.save();
  bc.fillStyle = 'rgba(244, 223, 131, 0.72)';
  bc.font = '600 24px "Space Grotesk", "Plus Jakarta Sans", sans-serif';
  bc.textAlign = 'center';
  bc.textBaseline = 'bottom';
  bc.fillText('CVV', 1160 + 124, sigY - 12);
  bc.restore();

  drawCanonicalHumoWordmark(bc, {
    x: W * 0.72,
    y: H * 0.80,
    w: W * 0.21,
    h: H * 0.11,
  });

  const br = backRoughness.getContext('2d')!;
  br.fillStyle = 'rgb(154, 154, 154)';
  br.fillRect(0, 0, W, H);
  br.fillStyle = 'rgb(206, 206, 206)';
  br.fillRect(0, stripeY, W, stripeH);
  br.fillStyle = 'rgb(218, 218, 218)';
  br.fillRect(sigX, sigY, sigTotalW, sigH);

  const bb = backBump.getContext('2d')!;
  bb.fillStyle = 'rgb(128, 128, 128)';
  bb.fillRect(0, 0, W, H);
  bb.fillStyle = 'rgb(120, 120, 120)';
  bb.fillRect(sigX, sigY, sigTotalW, sigH);

  cachedHumoStaticMaps = {
    frontColor,
    frontMetalness,
    frontRoughness,
    frontBump,
    backColor,
    backRoughness,
    backBump,
  };
  return cachedHumoStaticMaps;
}

let cachedUzcardStaticMaps: UzumStaticMaps | null = null;

export function getOrBuildUzcardClassicStaticMaps(): UzumStaticMaps {
  if (cachedUzcardStaticMaps) return cachedUzcardStaticMaps;

  const W = UZUM_TEX_WIDTH;
  const H = UZUM_TEX_HEIGHT;

  const frontColor = createOffscreen(W, H);
  const frontMetalness = createOffscreen(W, H);
  const frontRoughness = createOffscreen(W, H);
  const frontBump = createOffscreen(W, H);
  const backColor = createOffscreen(W, H);
  const backRoughness = createOffscreen(W, H);
  const backBump = createOffscreen(W, H);

  const grainTile = createMicroGrainTile(83, 0.038);

  const fc = frontColor.getContext('2d')!;
  const navyGrad = fc.createLinearGradient(0, H, W, 0);
  navyGrad.addColorStop(0.0, '#132D5E');
  navyGrad.addColorStop(0.52, '#173874');
  navyGrad.addColorStop(1.0, '#1C438A');
  fc.fillStyle = navyGrad;
  fc.fillRect(0, 0, W, H);

  const glow = fc.createRadialGradient(W * 0.78, H * 0.22, W * 0.04, W * 0.78, H * 0.22, W * 0.65);
  glow.addColorStop(0.0, 'rgba(64, 128, 232, 0.14)');
  glow.addColorStop(1.0, 'rgba(12, 28, 62, 0)');
  fc.fillStyle = glow;
  fc.fillRect(0, 0, W, H);

  const grainPat = fc.createPattern(grainTile, 'repeat');
  if (grainPat) {
    fc.save();
    fc.globalCompositeOperation = 'overlay';
    fc.fillStyle = grainPat;
    fc.fillRect(0, 0, W, H);
    fc.restore();
  }

  const watermarkBox = {
    x: -W * 0.055,
    y: -H * 0.16,
    w: W * 0.50,
    h: H * 0.84,
  };
  drawUzcardUConduitPath(
    fc,
    watermarkBox.x,
    watermarkBox.y,
    watermarkBox.w,
    watermarkBox.h,
    'rgba(255, 255, 255, 0.068)',
    'rgba(238, 124, 17, 0.17)',
  );

  drawCanonicalUzcardAnchored(fc, '#FFFFFF', '#EE7C11', W, H);

  const fm = frontMetalness.getContext('2d')!;
  fm.fillStyle = 'rgb(20, 20, 20)';
  fm.fillRect(0, 0, W, H);

  const fr = frontRoughness.getContext('2d')!;
  fr.fillStyle = 'rgb(98, 98, 98)';
  fr.fillRect(0, 0, W, H);
  drawUzcardUConduitPath(
    fr,
    watermarkBox.x,
    watermarkBox.y,
    watermarkBox.w,
    watermarkBox.h,
    'rgb(44, 44, 44)',
    'rgb(40, 40, 40)',
  );
  drawCanonicalUzcardAnchored(fr, 'rgb(38, 38, 38)', 'rgb(38, 38, 38)', W, H);

  const fb = frontBump.getContext('2d')!;
  fb.fillStyle = 'rgb(128, 128, 128)';
  fb.fillRect(0, 0, W, H);
  drawUzcardUConduitPath(
    fb,
    watermarkBox.x,
    watermarkBox.y,
    watermarkBox.w,
    watermarkBox.h,
    'rgb(138, 138, 138)',
    'rgb(140, 140, 140)',
  );
  drawCanonicalUzcardAnchored(fb, 'rgb(152, 152, 152)', 'rgb(152, 152, 152)', W, H);

  const bc = backColor.getContext('2d')!;
  const backGrad = bc.createLinearGradient(0, H, W, 0);
  backGrad.addColorStop(0.0, '#102752');
  backGrad.addColorStop(0.55, '#15336B');
  backGrad.addColorStop(1.0, '#1A3E80');
  bc.fillStyle = backGrad;
  bc.fillRect(0, 0, W, H);

  const stripeY = 148;
  const stripeH = 212;
  bc.fillStyle = '#0D1422';
  bc.fillRect(0, stripeY, W, stripeH);

  const sigX = 140;
  const sigY = 474;
  const sigTotalW = 1280;
  const sigH = 148;
  bc.fillStyle = '#ECEFF4';
  bc.fillRect(sigX, sigY, 1020, sigH);
  bc.fillStyle = 'rgba(25, 59, 120, 0.08)';
  for (let y = sigY + 14; y < sigY + sigH; y += 16) {
    bc.fillRect(sigX, y, 1020, 4);
  }
  bc.fillStyle = '#FFFFFF';
  bc.fillRect(1160, sigY, 260, sigH);

  bc.save();
  bc.fillStyle = 'rgba(255, 255, 255, 0.72)';
  bc.font = '600 24px "Space Grotesk", "Plus Jakarta Sans", sans-serif';
  bc.textAlign = 'center';
  bc.textBaseline = 'bottom';
  bc.fillText('CVV', 1160 + 124, sigY - 12);
  bc.restore();

  drawCanonicalUzcardLogo(bc, {
    primaryColor: '#FFFFFF',
    accentColor: '#EE7C11',
    x: W * 0.81,
    y: H * 0.70,
    w: W * 0.125,
    h: H * 0.195,
  });

  const br = backRoughness.getContext('2d')!;
  br.fillStyle = 'rgb(102, 102, 102)';
  br.fillRect(0, 0, W, H);
  br.fillStyle = 'rgb(206, 206, 206)';
  br.fillRect(0, stripeY, W, stripeH);
  br.fillStyle = 'rgb(218, 218, 218)';
  br.fillRect(sigX, sigY, sigTotalW, sigH);

  const bb = backBump.getContext('2d')!;
  bb.fillStyle = 'rgb(128, 128, 128)';
  bb.fillRect(0, 0, W, H);
  bb.fillStyle = 'rgb(120, 120, 120)';
  bb.fillRect(sigX, sigY, sigTotalW, sigH);

  cachedUzcardStaticMaps = {
    frontColor,
    frontMetalness,
    frontRoughness,
    frontBump,
    backColor,
    backRoughness,
    backBump,
  };
  return cachedUzcardStaticMaps;
}

export const HUMO_CLASSIC_SPEC: Omit<CardBrandSpec, 'id'> = {
  name: 'HUMO',
  swatchBg: '#33434E',
  swatchRing: '#D5B043',
  edgeColor: '#283640',
  edgeEmissive: '#141D24',
  edgeEmissiveIntensity: 0.08,
  edgeRoughness: 0.44,
  edgeMetalness: 0.08,
  edgeClearcoat: 0.22,
  edgeClearcoatRoughness: 0.36,
  edgeEnvMapIntensity: 0.52,
  frontClearcoat: 0.04,
  frontClearcoatRoughness: 0.46,
  frontEnvMapIntensity: 0.86,
  frontBumpScale: 0.02,
  frontSpecularIntensity: 0.42,
  backClearcoat: 0.04,
  backClearcoatRoughness: 0.48,
  backEnvMapIntensity: 0.48,
  backSpecularIntensity: 0.28,
  digitTheme: 'light-neutral',
  underlineColor: 0xffffff,
  frontNumStartXNorm: 0.066,
  frontNumStepScale: 0.82,
  frontNumYNorm: 0.67,
  frontValidThruYNorm: 0.795,
  frontExpYNorm: 0.862,
  frontLegibilityStrip: 'none',
  getStaticMaps: getOrBuildHumoClassicStaticMaps,
};

export const UZCARD_CLASSIC_SPEC: Omit<CardBrandSpec, 'id'> = {
  name: 'UZCARD',
  swatchBg: '#193B78',
  swatchRing: '#EE7C11',
  edgeColor: '#193B78',
  edgeEmissive: '#0B1E45',
  edgeEmissiveIntensity: 0.14,
  edgeRoughness: 0.34,
  edgeMetalness: 0.08,
  edgeClearcoat: 0.42,
  edgeClearcoatRoughness: 0.24,
  edgeEnvMapIntensity: 0.62,
  frontClearcoat: 0.14,
  frontClearcoatRoughness: 0.32,
  frontEnvMapIntensity: 0.68,
  frontBumpScale: 0.018,
  frontSpecularIntensity: 0.68,
  backClearcoat: 0.12,
  backClearcoatRoughness: 0.36,
  backEnvMapIntensity: 0.54,
  backSpecularIntensity: 0.52,
  digitTheme: 'light-neutral',
  underlineColor: 0xffffff,
  frontNumStartXNorm: 0.082,
  frontNumStepScale: 0.88,
  frontNumYNorm: 0.665,
  frontValidThruYNorm: 0.79,
  frontExpYNorm: 0.858,
  frontLegibilityStrip: 'none',
  getStaticMaps: getOrBuildUzcardClassicStaticMaps,
};
