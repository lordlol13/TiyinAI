import { UZUM_TEX_HEIGHT, UZUM_TEX_WIDTH } from './uzumCardTextures.ts';
import type { UzumStaticMaps } from './uzumCardTextures.ts';
import { drawCanonicalVisaLogo } from './networkLogoVectors.ts';

let cachedTezMaps: UzumStaticMaps | null = null;
let cachedTezGrain: HTMLCanvasElement | null = null;

function createOffscreen(w = UZUM_TEX_WIDTH, h = UZUM_TEX_HEIGHT): HTMLCanvasElement {
  const c = document.createElement('canvas');
  c.width = w;
  c.height = h;
  return c;
}

function drawRoundedRectPath(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  r: number,
) {
  const radius = Math.min(r, w / 2, h / 2);
  ctx.beginPath();
  ctx.moveTo(x + radius, y);
  ctx.lineTo(x + w - radius, y);
  ctx.quadraticCurveTo(x + w, y, x + w, y + radius);
  ctx.lineTo(x + w, y + h - radius);
  ctx.quadraticCurveTo(x + w, y + h, x + w - radius, y + h);
  ctx.lineTo(x + radius, y + h);
  ctx.quadraticCurveTo(x, y + h, x, y + h - radius);
  ctx.lineTo(x, y + radius);
  ctx.quadraticCurveTo(x, y, x + radius, y);
  ctx.closePath();
}

function createTezMicroGrain(): HTMLCanvasElement {
  if (cachedTezGrain) return cachedTezGrain;
  const size = 256;
  const c = createOffscreen(size, size);
  const ctx = c.getContext('2d')!;
  const img = ctx.createImageData(size, size);
  let seed = 91827364;
  for (let i = 0; i < img.data.length; i += 4) {
    seed = (seed * 1664525 + 1013904223) >>> 0;
    const v = 114 + ((seed >>> 24) % 28);
    img.data[i] = v;
    img.data[i + 1] = v;
    img.data[i + 2] = v;
    img.data[i + 3] = 255;
  }
  ctx.putImageData(img, 0, 0);
  cachedTezGrain = c;
  return c;
}

function drawTezWordmark(
  colorCtx: CanvasRenderingContext2D,
  roughCtx: CanvasRenderingContext2D,
  bumpCtx: CanvasRenderingContext2D,
  originX: number,
  originY: number,
  scale: number,
) {
  const paint = (ctx: CanvasRenderingContext2D, fill: string) => {
    ctx.save();
    ctx.translate(originX, originY);
    ctx.scale(scale, scale);
    ctx.fillStyle = fill;

    ctx.fillRect(0, 0, 96, 22);
    ctx.fillRect(36, 20, 24, 98);

    ctx.beginPath();
    ctx.arc(145, 76, 44, Math.PI * 0.24, Math.PI * 2.02, false);
    ctx.lineTo(123, 83);
    ctx.lineTo(123, 68);
    ctx.lineTo(168, 68);
    ctx.arc(145, 76, 23, -Math.PI * 0.14, Math.PI * 1.15, true);
    ctx.closePath();

    ctx.beginPath();
    const ex = 144;
    const ey = 76;
    const rOut = 44;
    const rIn = 23.5;
    ctx.arc(ex, ey, rOut, 0.26 * Math.PI, 2.02 * Math.PI, false);
    ctx.lineTo(ex - rIn + 1, ey + 7);
    ctx.arc(ex, ey, rIn, 0.92 * Math.PI, 0.24 * Math.PI, true);
    ctx.closePath();
    ctx.fill();

    ctx.restore();
  };
  void paint;

  const paintClean = (ctx: CanvasRenderingContext2D, fill: string) => {
    ctx.save();
    ctx.translate(originX, originY);
    ctx.scale(scale, scale);
    ctx.fillStyle = fill;

    ctx.fillRect(0, 0, 94, 21.5);
    ctx.fillRect(35, 20, 24, 98);

    const ex = 141;
    const ey = 75.5;
    const rOut = 43.5;
    const rIn = 22.5;
    const barBot = ey + 7.5;
    const barTop = ey - 8.5;
    const cutAngle = 0.25 * Math.PI;

    ctx.beginPath();
    ctx.moveTo(ex + Math.cos(cutAngle) * rOut, ey + Math.sin(cutAngle) * rOut);
    ctx.arc(ex, ey, rOut, cutAngle, 2.0 * Math.PI + 0.07, false);
    ctx.lineTo(ex - rIn + 0.5, barBot);
    ctx.arc(ex, ey, rIn, Math.PI - 0.34, cutAngle + 0.04, true);
    ctx.closePath();

    const upperAngle = Math.asin((ey - barTop) / rIn);
    ctx.moveTo(ex - Math.cos(upperAngle) * rIn, barTop);
    ctx.lineTo(ex + Math.cos(upperAngle) * rIn, barTop);
    ctx.arc(ex, ey, rIn, -upperAngle, Math.PI + upperAngle, true);
    ctx.closePath();
    ctx.fill('evenodd');

    const zx = 198;
    const zy = 33.5;
    const zw = 70;
    const zh = 84.5;
    const barH = 19.5;
    const diagW = 24;

    ctx.beginPath();
    ctx.moveTo(zx, zy);
    ctx.lineTo(zx + zw, zy);
    ctx.lineTo(zx + zw, zy + barH);
    ctx.lineTo(zx + diagW + 4, zy + zh - barH);
    ctx.lineTo(zx + zw, zy + zh - barH);
    ctx.lineTo(zx + zw, zy + zh);
    ctx.lineTo(zx, zy + zh);
    ctx.lineTo(zx, zy + zh - barH);
    ctx.lineTo(zx + zw - diagW - 4, zy + barH);
    ctx.lineTo(zx, zy + barH);
    ctx.closePath();
    ctx.fill();

    ctx.restore();
  };

  paintClean(colorCtx, '#FFFFFF');
  paintClean(roughCtx, 'rgb(42, 42, 42)');
  paintClean(bumpCtx, 'rgb(152, 152, 152)');
}

function drawTezVisaLogo(
  colorCtx: CanvasRenderingContext2D,
  roughCtx: CanvasRenderingContext2D,
  bumpCtx: CanvasRenderingContext2D,
) {
  drawCanonicalVisaLogo(colorCtx, '#FFFFFF', UZUM_TEX_WIDTH, UZUM_TEX_HEIGHT);
  drawCanonicalVisaLogo(roughCtx, 'rgb(38, 38, 38)', UZUM_TEX_WIDTH, UZUM_TEX_HEIGHT);
  drawCanonicalVisaLogo(bumpCtx, 'rgb(150, 150, 150)', UZUM_TEX_WIDTH, UZUM_TEX_HEIGHT);
}

function paintDarkTealRimSheen(ctx: CanvasRenderingContext2D, W: number, H: number) {
  ctx.save();
  drawRoundedRectPath(ctx, 4, 4, W - 8, H - 8, 92);
  ctx.strokeStyle = 'rgba(13, 66, 70, 0.34)';
  ctx.lineWidth = 26;
  ctx.stroke();

  drawRoundedRectPath(ctx, 2, 2, W - 4, H - 4, 92);
  ctx.strokeStyle = 'rgba(16, 86, 90, 0.42)';
  ctx.lineWidth = 8;
  ctx.stroke();
  ctx.restore();
}

function buildTezBackStatic(
  backColor: HTMLCanvasElement,
  backRoughness: HTMLCanvasElement,
  backBump: HTMLCanvasElement,
) {
  const ctx = backColor.getContext('2d')!;
  const rCtx = backRoughness.getContext('2d')!;
  const bCtx = backBump.getContext('2d')!;
  const W = UZUM_TEX_WIDTH;
  const H = UZUM_TEX_HEIGHT;

  rCtx.fillStyle = 'rgb(219, 219, 219)';
  rCtx.fillRect(0, 0, W, H);
  bCtx.fillStyle = 'rgb(128, 128, 128)';
  bCtx.fillRect(0, 0, W, H);

  ctx.fillStyle = '#010203';
  ctx.fillRect(0, 0, W, H);

  const grain = createTezMicroGrain();
  const pat = ctx.createPattern(grain, 'repeat');
  if (pat) {
    ctx.save();
    ctx.globalAlpha = 0.012;
    ctx.fillStyle = pat;
    ctx.fillRect(0, 0, W, H);
    ctx.restore();

    bCtx.save();
    bCtx.globalAlpha = 0.05;
    bCtx.fillStyle = pat;
    bCtx.fillRect(0, 0, W, H);
    bCtx.restore();
  }

  paintDarkTealRimSheen(ctx, W, H);

  ctx.save();
  ctx.fillStyle = 'rgba(255, 255, 255, 0.48)';
  ctx.font = '600 22px "Plus Jakarta Sans", sans-serif';
  ctx.fillText('Служба поддержки 24/7  ·  +998 71 200 07 07  ·  tez.uz', 88, 92);
  ctx.restore();

  const stripeY = Math.round(H * 0.11);
  const stripeH = Math.round(H * 0.14);
  const stripeGrad = ctx.createLinearGradient(0, stripeY, W, stripeY + stripeH);
  stripeGrad.addColorStop(0.0, '#101316');
  stripeGrad.addColorStop(0.5, '#171B1F');
  stripeGrad.addColorStop(1.0, '#111417');
  ctx.fillStyle = stripeGrad;
  ctx.fillRect(0, stripeY, W, stripeH);
  ctx.fillStyle = 'rgba(255, 255, 255, 0.04)';
  ctx.fillRect(0, stripeY + stripeH * 0.36, W, 3);

  rCtx.fillStyle = 'rgb(142, 142, 142)';
  rCtx.fillRect(0, stripeY, W, stripeH);
  bCtx.fillStyle = 'rgb(112, 112, 112)';
  bCtx.fillRect(0, stripeY, W, stripeH);

  const nfcX = W - 154;
  const nfcY = Math.round(H * 0.435);
  ctx.save();
  ctx.strokeStyle = 'rgba(255, 255, 255, 0.72)';
  ctx.lineWidth = 6.5;
  ctx.lineCap = 'round';
  for (let i = 0; i < 4; i++) {
    ctx.beginPath();
    ctx.arc(nfcX - 18, nfcY, 16 + i * 16, -0.62, 0.62);
    ctx.stroke();
  }
  ctx.restore();

  const sigX = 88;
  const sigY = Math.round(H * 0.375);
  const sigW = 1044;
  const sigH = 128;

  ctx.save();
  drawRoundedRectPath(ctx, sigX, sigY, sigW, sigH, 16);
  ctx.fillStyle = '#F2F4F6';
  ctx.fill();
  ctx.clip();
  ctx.strokeStyle = 'rgba(13, 66, 70, 0.14)';
  ctx.lineWidth = 1.6;
  for (let gy = sigY + 12; gy < sigY + sigH; gy += 12) {
    ctx.beginPath();
    ctx.moveTo(sigX, gy);
    ctx.lineTo(sigX + sigW, gy);
    ctx.stroke();
  }
  ctx.fillStyle = 'rgba(24, 24, 27, 0.38)';
  ctx.font = '600 19px "Plus Jakarta Sans", sans-serif';
  ctx.fillText('ПОДПИСЬ ДЕРЖАТЕЛЯ / AUTHORIZED SIGNATURE', sigX + 26, sigY + sigH / 2 + 7);
  ctx.restore();

  rCtx.fillStyle = 'rgb(212, 212, 212)';
  rCtx.fillRect(sigX, sigY, sigW, sigH);

  const cvvX = 1160;
  const cvvY = sigY;
  const cvvW = 248;
  const cvvH = sigH;

  ctx.save();
  drawRoundedRectPath(ctx, cvvX, cvvY, cvvW, cvvH, 16);
  ctx.fillStyle = '#FFFFFF';
  ctx.fill();
  ctx.restore();

  rCtx.fillStyle = 'rgb(208, 208, 208)';
  rCtx.fillRect(cvvX, cvvY, cvvW, cvvH);

  ctx.save();
  ctx.fillStyle = 'rgba(255, 255, 255, 0.65)';
  ctx.font = '700 22px "Plus Jakarta Sans", sans-serif';
  ctx.fillText('CVV', cvvX + 10, cvvY - 18);
  ctx.restore();

  ctx.save();
  ctx.fillStyle = 'rgba(255, 255, 255, 0.42)';
  ctx.font = '500 20px "Plus Jakarta Sans", sans-serif';
  ctx.fillText(
    'Данная карта является собственностью Tez. Использование карты регулируется договором.',
    88,
    H * 0.67,
  );
  ctx.fillText(
    'Не передавайте карту и код CVV третьим лицам. При утере немедленно заблокируйте карту в приложении.',
    88,
    H * 0.72,
  );
  ctx.restore();

  drawTezWordmark(ctx, rCtx, bCtx, 88, H - 150, 0.56);

  ctx.save();
  ctx.fillStyle = 'rgba(255, 255, 255, 0.68)';
  ctx.font = '600 27px "Plus Jakarta Sans", sans-serif';
  ctx.textAlign = 'right';
  ctx.fillText('tez.uz', W - 88, H - 94);
  ctx.restore();
}

export function getOrBuildTezStaticMaps(): UzumStaticMaps {
  if (cachedTezMaps) return cachedTezMaps;

  const frontColor = createOffscreen();
  const frontMetalness = createOffscreen();
  const frontRoughness = createOffscreen();
  const frontBump = createOffscreen();
  const backColor = createOffscreen();
  const backRoughness = createOffscreen();
  const backBump = createOffscreen();

  const cCtx = frontColor.getContext('2d')!;
  const mCtx = frontMetalness.getContext('2d')!;
  const rCtx = frontRoughness.getContext('2d')!;
  const bCtx = frontBump.getContext('2d')!;
  const W = UZUM_TEX_WIDTH;
  const H = UZUM_TEX_HEIGHT;

  mCtx.fillStyle = 'rgb(0, 0, 0)';
  mCtx.fillRect(0, 0, W, H);
  rCtx.fillStyle = 'rgb(224, 224, 224)';
  rCtx.fillRect(0, 0, W, H);
  bCtx.fillStyle = 'rgb(128, 128, 128)';
  bCtx.fillRect(0, 0, W, H);

  const bg = cCtx.createLinearGradient(0, 0, W, H);
  bg.addColorStop(0.0, '#010203');
  bg.addColorStop(0.55, '#010203');
  bg.addColorStop(1.0, '#020405');
  cCtx.fillStyle = bg;
  cCtx.fillRect(0, 0, W, H);

  const grain = createTezMicroGrain();
  const pat = cCtx.createPattern(grain, 'repeat');
  if (pat) {
    cCtx.save();
    cCtx.globalAlpha = 0.012;
    cCtx.fillStyle = pat;
    cCtx.fillRect(0, 0, W, H);
    cCtx.restore();

    rCtx.save();
    rCtx.globalAlpha = 0.06;
    rCtx.fillStyle = pat;
    rCtx.fillRect(0, 0, W, H);
    rCtx.restore();

    bCtx.save();
    bCtx.globalAlpha = 0.06;
    bCtx.fillStyle = pat;
    bCtx.fillRect(0, 0, W, H);
    bCtx.restore();
  }

  paintDarkTealRimSheen(cCtx, W, H);

  drawTezWordmark(cCtx, rCtx, bCtx, 174, 156, 1.12);

  drawTezVisaLogo(cCtx, rCtx, bCtx);

  buildTezBackStatic(backColor, backRoughness, backBump);

  cachedTezMaps = {
    frontColor,
    frontMetalness,
    frontRoughness,
    frontBump,
    backColor,
    backRoughness,
    backBump,
  };
  return cachedTezMaps;
}
