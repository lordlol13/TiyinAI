export const WALLET_TEX_WIDTH = 1360;
export const WALLET_TEX_HEIGHT = 2000;

export interface LeatherWalletMaps {
  frontColor: HTMLCanvasElement;
  frontBump: HTMLCanvasElement;
  frontRoughness: HTMLCanvasElement;
  backColor: HTMLCanvasElement;
  backBump: HTMLCanvasElement;
  backRoughness: HTMLCanvasElement;
}

let cachedWalletMaps: LeatherWalletMaps | null = null;

function createOffscreen(w: number, h: number): HTMLCanvasElement {
  const c = document.createElement('canvas');
  c.width = w;
  c.height = h;
  return c;
}

function hash2(ix: number, iy: number, seed: number): number {
  let n = Math.imul(ix, 374761393) + Math.imul(iy, 668265263) + Math.imul(seed, 1442695041);
  n = (n ^ (n >>> 13)) >>> 0;
  n = Math.imul(n, 1274126177) >>> 0;
  return ((n ^ (n >>> 16)) >>> 0) / 4294967296;
}

function smoothstep(t: number): number {
  return t * t * (3 - 2 * t);
}

function tileableValueNoise(
  u: number,
  v: number,
  periodX: number,
  periodY: number,
  seed: number,
): number {
  const x = u * periodX;
  const y = v * periodY;
  const x0 = Math.floor(x);
  const y0 = Math.floor(y);
  const fx = smoothstep(x - x0);
  const fy = smoothstep(y - y0);

  const ix0 = ((x0 % periodX) + periodX) % periodX;
  const iy0 = ((y0 % periodY) + periodY) % periodY;
  const ix1 = (ix0 + 1) % periodX;
  const iy1 = (iy0 + 1) % periodY;

  const n00 = hash2(ix0, iy0, seed);
  const n10 = hash2(ix1, iy0, seed);
  const n01 = hash2(ix0, iy1, seed);
  const n11 = hash2(ix1, iy1, seed);

  const nx0 = n00 + (n10 - n00) * fx;
  const nx1 = n01 + (n11 - n01) * fx;
  return nx0 + (nx1 - nx0) * fy;
}

function softWorleyPebble(
  u: number,
  v: number,
  cellsX: number,
  cellsY: number,
  seed: number,
): number {
  const x = u * cellsX;
  const y = v * cellsY;
  const cx = Math.floor(x);
  const cy = Math.floor(y);

  let d1 = 10.0;
  let d2 = 10.0;

  for (let dy = -1; dy <= 1; dy++) {
    const ny = cy + dy;
    const wy = ((ny % cellsY) + cellsY) % cellsY;
    for (let dx = -1; dx <= 1; dx++) {
      const nx = cx + dx;
      const wx = ((nx % cellsX) + cellsX) % cellsX;

      const jx = 0.16 + hash2(wx, wy, seed) * 0.68;
      const jy = 0.16 + hash2(wx, wy, seed + 97) * 0.68;

      const px = nx + jx - x;
      const py = ny + jy - y;
      const dist = Math.sqrt(px * px + py * py);

      if (dist < d1) {
        d2 = d1;
        d1 = dist;
      } else if (dist < d2) {
        d2 = dist;
      }
    }
  }

  const edge = Math.min(1.0, (d2 - d1) * 1.72);
  return Math.pow(smoothstep(edge), 0.52);
}

function buildIsotropicPebbledCalfskinBase(
  w: number,
  h: number,
  pebbleX: number,
  pebbleY: number,
  seed: number,
): {
  color: HTMLCanvasElement;
  bump: HTMLCanvasElement;
  roughness: HTMLCanvasElement;
} {
  const colorCanvas = createOffscreen(w, h);
  const bumpCanvas = createOffscreen(w, h);
  const roughCanvas = createOffscreen(w, h);

  const cCtx = colorCanvas.getContext('2d')!;
  const bCtx = bumpCanvas.getContext('2d')!;
  const rCtx = roughCanvas.getContext('2d')!;

  const cImg = cCtx.createImageData(w, h);
  const bImg = bCtx.createImageData(w, h);
  const rImg = rCtx.createImageData(w, h);

  const cData = cImg.data;
  const bData = bImg.data;
  const rData = rImg.data;

  const aspectY = h / w;

  for (let py = 0; py < h; py++) {
    const v = py / h;
    const edgeV = Math.min(v, 1 - v);

    for (let px = 0; px < w; px++) {
      const u = px / w;
      const edgeU = Math.min(u, 1 - u);

      const w1x = (tileableValueNoise(u, v, 4, 6, seed + 13) - 0.5) * 0.026;
      const w1y = (tileableValueNoise(u, v, 4, 6, seed + 29) - 0.5) * 0.018;
      const w2x = (tileableValueNoise(u, v, 10, 15, seed + 47) - 0.5) * 0.009;
      const w2y = (tileableValueNoise(u, v, 10, 15, seed + 61) - 0.5) * 0.006;

      const wu = (u + w1x + w2x + 2) % 1;
      const wv = (v + w1y + w2y + 2) % 1;

      const pebbleMain = softWorleyPebble(wu, wv, pebbleX, pebbleY, seed + 431);
      const pebbleFine = softWorleyPebble(
        wu,
        wv,
        Math.round(pebbleX * 1.48),
        Math.round(pebbleY * 1.48),
        seed + 547,
      );
      const pebbledGrain = pebbleMain * 0.74 + pebbleFine * 0.26;

      const physX = wu;
      const physY = wv * aspectY;
      const r1u = ((physX * 0.829 + physY * 0.559) % 1 + 1) % 1;
      const r1v = (((-physX * 0.559 + physY * 0.829) / aspectY) % 1 + 1) % 1;
      const r2u = ((physX * 0.616 - physY * 0.788) % 1 + 1) % 1;
      const r2v = (((physX * 0.788 + physY * 0.616) / aspectY) % 1 + 1) % 1;

      const n1 = tileableValueNoise(r1u, r1v, 7, 10, seed + 101);
      const n2 = tileableValueNoise(r2u, r2v, 11, 16, seed + 211);
      const crease1 = Math.pow(1 - Math.min(1, Math.abs(n1 - 0.5) * 2.4), 4.4);
      const crease2 = Math.pow(1 - Math.min(1, Math.abs(n2 - 0.5) * 2.6), 4.8);
      const subtleCreases = Math.min(1, crease1 * 0.55 + crease2 * 0.45);

      const broadHide =
        tileableValueNoise(u, v, 3, 4, seed + 659) * 0.65 +
        tileableValueNoise(u, v, 6, 9, seed + 773) * 0.35;

      const baseHeight = 0.14 + pebbledGrain * 0.72 + broadHide * 0.14;
      const height = Math.max(0, Math.min(1, baseHeight - subtleCreases * 0.17));

      let edgeFactor = 1.0;
      const minEdge = Math.min(edgeU, edgeV * 1.4);
      if (minEdge < 0.055) {
        edgeFactor = 0.82 + 0.18 * smoothstep(minEdge / 0.055);
      }

      const idx = (py * w + px) * 4;

      const crownPop = Math.pow(Math.max(0, height - 0.16) / 0.84, 1.35);
      const luma =
        (8.5 + height * 9.5 + crownPop * 8.5 + (broadHide - 0.5) * 1.8 - subtleCreases * 1.8) *
        edgeFactor;
      const r = Math.round(Math.max(6, Math.min(28, luma * 0.98)));
      const g = Math.round(Math.max(6, Math.min(29, luma * 1.0)));
      const b = Math.round(Math.max(8, Math.min(33, luma * 1.08)));
      cData[idx] = r;
      cData[idx + 1] = g;
      cData[idx + 2] = b;
      cData[idx + 3] = 255;

      const bumpVal = Math.round(10 + Math.pow(height, 0.92) * 242);
      bData[idx] = bumpVal;
      bData[idx + 1] = bumpVal;
      bData[idx + 2] = bumpVal;
      bData[idx + 3] = 255;

      const crownSheen = smoothstep(Math.max(0, Math.min(1, (height - 0.22) / 0.68)));
      const roughNorm = 0.82 - crownSheen * 0.54 + subtleCreases * 0.06;
      const roughVal = Math.round(Math.max(68, Math.min(220, roughNorm * 255)));
      rData[idx] = roughVal;
      rData[idx + 1] = roughVal;
      rData[idx + 2] = roughVal;
      rData[idx + 3] = 255;
    }
  }

  cCtx.putImageData(cImg, 0, 0);
  bCtx.putImageData(bImg, 0, 0);
  rCtx.putImageData(rImg, 0, 0);

  return { color: colorCanvas, bump: bumpCanvas, roughness: roughCanvas };
}

interface StitchPoint {
  x: number;
  y: number;
  tx: number;
  ty: number;
}

function buildSymmetricalStitchLoop(W: number, H: number): Array<{ x: number; y: number }> {
  const insetSide = Math.round(W * 0.048);
  const insetBot = insetSide;
  const insetTop = Math.round(H * 0.031);

  const outerBotRPx = Math.round((0.34 / 2.46) * W);
  const rBot = Math.max(24, outerBotRPx - insetSide);
  const rTop = 18;

  const xL = insetSide;
  const xR = W - insetSide;
  const yT = insetTop;
  const yB = H - insetBot;

  const pts: Array<{ x: number; y: number }> = [];
  const pushArc = (
    cx: number,
    cy: number,
    r: number,
    a0: number,
    a1: number,
    steps: number,
  ) => {
    for (let i = 0; i <= steps; i++) {
      const a = a0 + (a1 - a0) * (i / steps);
      pts.push({ x: cx + Math.cos(a) * r, y: cy + Math.sin(a) * r });
    }
  };

  pushArc(xL + rTop, yT + rTop, rTop, Math.PI, Math.PI * 1.5, 8);
  pts.push({ x: xR - rTop, y: yT });
  pushArc(xR - rTop, yT + rTop, rTop, -Math.PI / 2, 0, 8);
  pts.push({ x: xR, y: yB - rBot });
  pushArc(xR - rBot, yB - rBot, rBot, 0, Math.PI / 2, 24);
  pts.push({ x: xL + rBot, y: yB });
  pushArc(xL + rBot, yB - rBot, rBot, Math.PI / 2, Math.PI, 24);
  pts.push({ x: xL, y: yT + rTop });

  return pts;
}

function sampleClosedStitchPath(
  raw: Array<{ x: number; y: number }>,
  spacingPx: number,
): StitchPoint[] {
  const closed = [...raw, raw[0]];
  const cumLen: number[] = [0];
  let totalLen = 0;
  for (let i = 1; i < closed.length; i++) {
    totalLen += Math.hypot(closed[i].x - closed[i - 1].x, closed[i].y - closed[i - 1].y);
    cumLen.push(totalLen);
  }

  const count = Math.max(60, Math.round(totalLen / spacingPx));
  const step = totalLen / count;
  const sampled: StitchPoint[] = [];

  let seg = 1;
  for (let i = 0; i < count; i++) {
    const targetD = i * step;
    while (seg < cumLen.length - 1 && cumLen[seg] < targetD) {
      seg++;
    }
    const d0 = cumLen[seg - 1];
    const d1 = cumLen[seg];
    const t = d1 > d0 ? (targetD - d0) / (d1 - d0) : 0;
    const p0 = closed[seg - 1];
    const p1 = closed[seg];
    const x = p0.x + (p1.x - p0.x) * t;
    const y = p0.y + (p1.y - p0.y) * t;
    const dx = p1.x - p0.x;
    const dy = p1.y - p0.y;
    const len = Math.hypot(dx, dy) || 1;
    sampled.push({ x, y, tx: dx / len, ty: dy / len });
  }

  return sampled;
}

function traceClosedLoop(ctx: CanvasRenderingContext2D, pts: Array<{ x: number; y: number }>) {
  if (pts.length === 0) return;
  ctx.beginPath();
  ctx.moveTo(pts[0].x, pts[0].y);
  for (let i = 1; i < pts.length; i++) {
    ctx.lineTo(pts[i].x, pts[i].y);
  }
  ctx.closePath();
}

function paintSymmetricalSaddleStitching(
  cCtx: CanvasRenderingContext2D,
  bCtx: CanvasRenderingContext2D,
  rCtx: CanvasRenderingContext2D,
  W: number,
  H: number,
) {
  const loop = buildSymmetricalStitchLoop(W, H);

  cCtx.save();
  traceClosedLoop(cCtx, loop);
  cCtx.strokeStyle = 'rgba(2, 2, 3, 0.82)';
  cCtx.lineWidth = 13;
  cCtx.lineJoin = 'round';
  cCtx.stroke();
  cCtx.restore();

  bCtx.save();
  traceClosedLoop(bCtx, loop);
  bCtx.strokeStyle = 'rgba(222, 222, 222, 0.34)';
  bCtx.lineWidth = 26;
  bCtx.lineJoin = 'round';
  bCtx.stroke();

  bCtx.strokeStyle = 'rgb(22, 22, 22)';
  bCtx.lineWidth = 11;
  bCtx.stroke();
  bCtx.restore();

  rCtx.save();
  traceClosedLoop(rCtx, loop);
  rCtx.strokeStyle = 'rgb(218, 218, 218)';
  rCtx.lineWidth = 13;
  rCtx.lineJoin = 'round';
  rCtx.stroke();
  rCtx.restore();

  const stitchPitch = 34;
  const pts = sampleClosedStitchPath(loop, stitchPitch);
  const halfLen = 10.6;
  const slantRad = (12 * Math.PI) / 180;
  const cosS = Math.cos(slantRad);
  const sinS = Math.sin(slantRad);

  for (let i = 0; i < pts.length; i++) {
    const p = pts[i];
    const next = pts[(i + 1) % pts.length];

    const holeX = (p.x + next.x) * 0.5;
    const holeY = (p.y + next.y) * 0.5;
    const holeAngle = Math.atan2(p.ty, p.tx);

    cCtx.save();
    cCtx.translate(holeX, holeY);
    cCtx.rotate(holeAngle);
    cCtx.fillStyle = '#020203';
    cCtx.beginPath();
    cCtx.ellipse(0, 0, 5.0, 3.2, 0, 0, Math.PI * 2);
    cCtx.fill();
    cCtx.restore();

    bCtx.save();
    bCtx.translate(holeX, holeY);
    bCtx.rotate(holeAngle);
    bCtx.fillStyle = 'rgb(5, 5, 5)';
    bCtx.beginPath();
    bCtx.ellipse(0, 0, 5.6, 3.8, 0, 0, Math.PI * 2);
    bCtx.fill();
    bCtx.restore();

    rCtx.save();
    rCtx.translate(holeX, holeY);
    rCtx.rotate(holeAngle);
    rCtx.fillStyle = 'rgb(244, 244, 244)';
    rCtx.beginPath();
    rCtx.ellipse(0, 0, 5.2, 3.6, 0, 0, Math.PI * 2);
    rCtx.fill();
    rCtx.restore();

    const sx = p.tx * cosS - p.ty * sinS;
    const sy = p.tx * sinS + p.ty * cosS;
    const x0 = p.x - sx * halfLen;
    const y0 = p.y - sy * halfLen;
    const x1 = p.x + sx * halfLen;
    const y1 = p.y + sy * halfLen;

    cCtx.save();
    cCtx.strokeStyle = 'rgba(2, 2, 3, 0.94)';
    cCtx.lineWidth = 9.4;
    cCtx.lineCap = 'round';
    cCtx.beginPath();
    cCtx.moveTo(x0, y0 + 1.4);
    cCtx.lineTo(x1, y1 + 1.4);
    cCtx.stroke();

    cCtx.strokeStyle = '#363A45';
    cCtx.lineWidth = 7.2;
    cCtx.beginPath();
    cCtx.moveTo(x0, y0);
    cCtx.lineTo(x1, y1);
    cCtx.stroke();

    cCtx.strokeStyle = '#686F80';
    cCtx.lineWidth = 2.6;
    cCtx.beginPath();
    cCtx.moveTo(x0, y0 - 1.0);
    cCtx.lineTo(x1, y1 - 1.0);
    cCtx.stroke();
    cCtx.restore();

    bCtx.save();
    bCtx.strokeStyle = 'rgb(6, 6, 6)';
    bCtx.lineWidth = 10.6;
    bCtx.lineCap = 'round';
    bCtx.beginPath();
    bCtx.moveTo(x0, y0 + 1.4);
    bCtx.lineTo(x1, y1 + 1.4);
    bCtx.stroke();

    bCtx.strokeStyle = 'rgb(255, 255, 255)';
    bCtx.lineWidth = 6.8;
    bCtx.beginPath();
    bCtx.moveTo(x0, y0);
    bCtx.lineTo(x1, y1);
    bCtx.stroke();
    bCtx.restore();

    rCtx.save();
    rCtx.strokeStyle = 'rgb(58, 58, 58)';
    rCtx.lineWidth = 6.8;
    rCtx.lineCap = 'round';
    rCtx.beginPath();
    rCtx.moveTo(x0, y0);
    rCtx.lineTo(x1, y1);
    rCtx.stroke();
    rCtx.restore();
  }
}

export function getOrBuildLeatherWalletMaps(): LeatherWalletMaps {
  if (cachedWalletMaps) return cachedWalletMaps;

  const W = WALLET_TEX_WIDTH;
  const H = WALLET_TEX_HEIGHT;

  const frontBase = buildIsotropicPebbledCalfskinBase(680, 1000, 60, 88, 2411);
  const backBase = buildIsotropicPebbledCalfskinBase(680, 1000, 60, 88, 8191);

  const upscale = (src: HTMLCanvasElement, dstW: number, dstH: number): HTMLCanvasElement => {
    const out = createOffscreen(dstW, dstH);
    const ctx = out.getContext('2d')!;
    ctx.imageSmoothingEnabled = true;
    ctx.imageSmoothingQuality = 'high';
    ctx.drawImage(src, 0, 0, dstW, dstH);
    return out;
  };

  const frontColor = upscale(frontBase.color, W, H);
  const frontBump = upscale(frontBase.bump, W, H);
  const frontRoughness = upscale(frontBase.roughness, W, H);

  const backColor = upscale(backBase.color, W, H);
  const backBump = upscale(backBase.bump, W, H);
  const backRoughness = upscale(backBase.roughness, W, H);

  paintSymmetricalSaddleStitching(
    frontColor.getContext('2d')!,
    frontBump.getContext('2d')!,
    frontRoughness.getContext('2d')!,
    W,
    H,
  );
  paintSymmetricalSaddleStitching(
    backColor.getContext('2d')!,
    backBump.getContext('2d')!,
    backRoughness.getContext('2d')!,
    W,
    H,
  );

  cachedWalletMaps = {
    frontColor,
    frontBump,
    frontRoughness,
    backColor,
    backBump,
    backRoughness,
  };

  return cachedWalletMaps;
}
