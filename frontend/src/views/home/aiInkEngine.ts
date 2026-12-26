/**
 * Native Canvas 2D ink, adapted from the user-supplied portfolio's src/ink.ts.
 * SVG alpha silhouettes replace font rasterisation. One particle pool, bounded
 * fixed simulation steps, transparent trails, and no global pointer listeners.
 */
import { AI_INK_LOGOS, inkPhase, type InkPhase } from './aiInkLogos';

type Point = { x: number; y: number };
type Particle = Point & { vx: number; vy: number; tx: number; ty: number; seed: number; on: boolean; red: boolean };
type State = { index: number; phase: InkPhase };
const PERIOD = 6.2;
const STEP = 1 / 60;

function imageFrom(src: string, signal: AbortSignal): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const image = new Image();
    let timeout = 0;
    const clear = () => {
      window.clearTimeout(timeout);
      image.onload = image.onerror = null;
      signal.removeEventListener('abort', abort);
    };
    const abort = () => { clear(); image.removeAttribute('src'); reject(new Error('Ink image cancelled')); };
    if (signal.aborted) { abort(); return; }
    image.onload = () => { clear(); resolve(image); };
    image.onerror = () => { clear(); reject(new Error('Ink image unavailable')); };
    signal.addEventListener('abort', abort, { once: true });
    timeout = window.setTimeout(() => { clear(); reject(new Error('Ink image timeout')); }, 8000);
    image.src = src;
  });
}

/** Sample full SVG render (including transforms and even-odd holes), normalised by visible bounds. */
function silhouette(image: HTMLImageElement): Point[] {
  const side = 384;
  const canvas = document.createElement('canvas');
  canvas.width = canvas.height = side;
  const ctx = canvas.getContext('2d', { willReadFrequently: true });
  if (!ctx) throw new Error('Canvas unavailable');
  ctx.drawImage(image, 8, 8, side - 16, side - 16);
  const data = ctx.getImageData(0, 0, side, side).data;
  const points: Point[] = [];
  let left = side, top = side, right = 0, bottom = 0;
  for (let y = 0; y < side; y += 2) for (let x = 0; x < side; x += 2) {
    if (data[(y * side + x) * 4 + 3]! < 160) continue;
    points.push({ x, y });
    left = Math.min(left, x); right = Math.max(right, x);
    top = Math.min(top, y); bottom = Math.max(bottom, y);
  }
  if (points.length < 100) throw new Error('Empty ink silhouette');
  const size = Math.max(right - left, bottom - top);
  for (const p of points) { p.x = (p.x - (left + right) / 2) / size; p.y = (p.y - (top + bottom) / 2) / size; }
  // Stable shuffled coverage avoids favouring the first rows and preserves thin arms.
  let seed = 7349;
  for (let i = points.length - 1; i > 0; i--) {
    seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
    const j = seed % (i + 1);
    [points[i], points[j]] = [points[j]!, points[i]!];
  }
  return points;
}

export class AIInkEngine {
  private readonly ctx: CanvasRenderingContext2D;
  private readonly abort = new AbortController();
  private readonly ro: ResizeObserver;
  private readonly io: IntersectionObserver;
  private masks: Point[][] = [];
  private particles: Particle[] = [];
  private width = 0;
  private height = 0;
  private size = 0;
  private dpr = 1;
  private frame = 0;
  private last = 0;
  private accumulator = 0;
  private elapsed = 0;
  private time = 0;
  private selected = 0;
  private phase: InkPhase = 'scatter';
  private playing = true;
  private oneShot = false;
  private inView = false;
  private ready = false;
  private disposed = false;
  private narrow = false;
  private ink = '#221D13';
  private accent = '#AE3A20';
  private pointer = { x: -9999, y: -9999, vx: 0, vy: 0 };

  constructor(private canvas: HTMLCanvasElement, private stage: HTMLElement, private onState: (state: State) => void) {
    const ctx = canvas.getContext('2d');
    if (!ctx) throw new Error('Canvas unavailable');
    this.ctx = ctx;
    this.ro = new ResizeObserver(() => this.resize());
    this.io = new IntersectionObserver(([entry]) => {
      this.inView = !!entry?.isIntersecting;
      this.sync();
    });
    this.ro.observe(stage); this.io.observe(stage);
    stage.addEventListener('pointermove', this.move, { passive: true });
    stage.addEventListener('pointerleave', this.leave);
    document.addEventListener('visibilitychange', this.sync);
    this.resize();
  }

  async load(): Promise<void> {
    const images = await Promise.all(AI_INK_LOGOS.map(logo => imageFrom(logo.src, this.abort.signal)));
    if (this.disposed) return;
    this.masks = images.map(silhouette);
    this.ready = true;
    this.retarget();
    if (!this.playing && !this.oneShot) this.settle();
    else this.draw(1);
    this.sync();
  }

  select(index: number, animate = true): void {
    if (this.disposed || index < 0 || index >= AI_INK_LOGOS.length) return;
    this.selected = index;
    // Selection restarts this shape's cycle without changing the playback policy.
    // Otherwise every click ends in a permanently frozen single-shot animation.
    this.oneShot = animate;
    this.elapsed = animate ? 0 : 1.85;
    this.phase = inkPhase(this.elapsed);
    this.retarget();
    if (animate) for (const p of this.particles) { p.vx += (Math.random() - .5) * 5; p.vy += (Math.random() - .5) * 5; }
    if (!animate) this.settle();
    this.onState({ index, phase: this.phase });
    this.sync();
  }

  setPlaying(value: boolean): void {
    this.playing = value;
    this.oneShot = false;
    this.sync();
  }

  private retarget(): void {
    const mask = this.masks[this.selected];
    if (!mask) return;
    const used = Math.min(mask.length, Math.floor(this.particles.length * .91));
    this.particles.forEach((p, i) => {
      p.on = i < used;
      if (p.on) {
        const pt = mask[i]!;
        p.tx = this.width / 2 + pt.x * this.size;
        p.ty = this.height / 2 + pt.y * this.size;
      }
    });
  }

  private resize(): void {
    if (this.disposed) return;
    const box = this.stage.getBoundingClientRect();
    const w = Math.round(box.width), h = Math.round(box.height);
    if (!w || !h) return;
    const dpr = Math.min(window.devicePixelRatio || 1, 1.75);
    if (w === this.width && h === this.height && dpr === this.dpr) return;
    const oldW = this.width || w, oldH = this.height || h;
    this.width = w; this.height = h; this.dpr = dpr;
    this.narrow = window.matchMedia('(max-width: 760px)').matches;
    this.size = Math.min(w, h) * .67;
    this.canvas.width = Math.round(w * dpr); this.canvas.height = Math.round(h * dpr);
    this.ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    const tokens = getComputedStyle(this.stage);
    this.ink = tokens.getPropertyValue('--ink').trim() || this.ink;
    this.accent = tokens.getPropertyValue('--seal').trim() || this.accent;
    for (const p of this.particles) { p.x *= w / oldW; p.y *= h / oldH; }
    const count = this.narrow ? 1000 : 2400;
    while (this.particles.length < count) this.particles.push({
      x: Math.random() * w, y: Math.random() * h, vx: 0, vy: 0, tx: 0, ty: 0,
      seed: Math.random(), on: false, red: Math.random() < .13,
    });
    this.particles.length = count;
    this.retarget();
    if (this.ready) {
      if (!this.playing && !this.oneShot) this.settle();
      else this.draw(1);
    }
    this.sync();
  }

  private settle(): void {
    for (const p of this.particles) if (p.on) { p.x = p.tx; p.y = p.ty; p.vx = p.vy = 0; }
    this.draw(1);
    // Match the accumulated ink density of a settled animation without keeping RAF alive.
    this.draw(0); this.draw(0);
  }

  private move = (event: PointerEvent): void => {
    if (event.pointerType === 'touch' || !this.playing) return;
    const r = this.stage.getBoundingClientRect();
    const x = event.clientX - r.left, y = event.clientY - r.top;
    const old = this.pointer;
    old.vx = old.x < -999 ? 0 : Math.max(-25, Math.min(25, x - old.x));
    old.vy = old.y < -999 ? 0 : Math.max(-25, Math.min(25, y - old.y));
    old.x = x; old.y = y;
  };
  private leave = (): void => { this.pointer.x = this.pointer.y = -9999; };

  private sync = (): void => {
    if (this.disposed) return;
    const active = this.ready && this.inView && !document.hidden && (this.playing || this.oneShot);
    if (!active) {
      cancelAnimationFrame(this.frame); this.frame = 0; this.last = 0; this.accumulator = 0;
    } else if (!this.frame) this.frame = requestAnimationFrame(this.tick);
  };

  private tick = (now: number): void => {
    this.frame = 0;
    if (this.disposed || !this.inView || document.hidden || (!this.playing && !this.oneShot)) { this.last = 0; return; }
    if (!this.last) this.last = now - 1000 / 60;
    const gap = now - this.last;
    if (gap < (this.narrow ? 1000 / 30 : 1000 / 60) - .8) { this.frame = requestAnimationFrame(this.tick); return; }
    this.last = now;
    const dt = Math.min(.05, gap / 1000);
    this.accumulator += dt;
    while (this.accumulator >= STEP) { this.step(); this.accumulator -= STEP; }
    this.draw(1 - Math.pow(.76, dt * 60));
    if (this.oneShot && this.phase === 'formed') this.oneShot = false;
    this.sync();
  };

  private step(): void {
    this.elapsed += STEP; this.time += STEP;
    if (this.playing && this.elapsed >= PERIOD) {
      this.elapsed = 0; this.selected = (this.selected + 1) % AI_INK_LOGOS.length;
      this.retarget();
      for (const p of this.particles) { p.vx += (Math.random() - .5) * 8; p.vy += (Math.random() - .5) * 8; }
    }
    const phase = inkPhase(this.elapsed);
    if (phase !== this.phase) { this.phase = phase; this.onState({ index: this.selected, phase }); }
    const blend = Math.max(0, Math.min(1, (this.elapsed - .62) / .42));
    const { x: mx, y: my, vx: pvx, vy: pvy } = this.pointer;
    for (let i = 0; i < this.particles.length; i++) {
      const p = this.particles[i]!;
      const a = (Math.sin(p.x * .006 + this.time * .7) + Math.cos(p.y * .006 - this.time * .5)) * 2;
      const free = !p.on || phase === 'scatter';
      p.vx += Math.cos(a) * (free ? .09 : .009);
      p.vy += Math.sin(a) * (free ? .09 : .009);
      if (!free) {
        const angle = i * 2.39996 + this.time * .5;
        const radius = this.size * (.4 + .04 * Math.sin(p.seed * 50));
        const rx = this.width / 2 + Math.cos(angle) * radius;
        const ry = this.height / 2 + Math.sin(angle) * radius;
        const tx = rx * (1 - blend) + p.tx * blend;
        const ty = ry * (1 - blend) + p.ty * blend;
        p.vx += (tx - p.x) * .04; p.vy += (ty - p.y) * .04;
      }
      const dx = p.x - mx, dy = p.y - my, d2 = dx * dx + dy * dy;
      if (d2 < 4900) {
        const f = 1 - d2 / 4900;
        p.vx += (pvx * .04 - dy * .0018) * f;
        p.vy += (pvy * .04 + dx * .0018) * f;
      }
      const damp = free ? .93 : .76;
      p.vx *= damp; p.vy *= damp; p.x += p.vx; p.y += p.vy;
      if (free) {
        if (p.x < -8) p.x = this.width + 8; if (p.x > this.width + 8) p.x = -8;
        if (p.y < -8) p.y = this.height + 8; if (p.y > this.height + 8) p.y = -8;
      }
    }
    this.pointer.vx *= .85; this.pointer.vy *= .85;
  }

  private draw(fade: number): void {
    const g = this.ctx;
    // Fade alpha rather than painting a differently coloured rectangle over the site's paper.
    g.globalCompositeOperation = 'destination-out';
    g.fillStyle = `rgba(0,0,0,${fade})`; g.fillRect(0, 0, this.width, this.height);
    g.globalCompositeOperation = 'source-over'; g.lineCap = 'round';
    for (let group = 0; group < 3; group++) {
      g.beginPath();
      for (const p of this.particles) {
        const which = p.on ? 0 : p.red ? 2 : 1;
        if (which !== group) continue;
        const speed = Math.hypot(p.vx, p.vy);
        const len = Math.min(11, 1.4 + speed * 1.7);
        const a = speed < .12 ? p.seed * 6.28 : Math.atan2(p.vy, p.vx);
        const dx = Math.cos(a) * len / 2, dy = Math.sin(a) * len / 2;
        g.moveTo(p.x - dx, p.y - dy); g.lineTo(p.x + dx, p.y + dy);
      }
      g.strokeStyle = group === 2 ? this.accent : this.ink;
      g.globalAlpha = group === 0 ? .74 : group === 1 ? .22 : .5;
      g.lineWidth = group === 0 ? (this.narrow ? 1 : 1.2) : .85;
      g.stroke();
    }
    g.globalAlpha = 1;
  }

  destroy(): void {
    if (this.disposed) return;
    this.disposed = true;
    this.abort.abort(); cancelAnimationFrame(this.frame); this.frame = 0;
    this.ro.disconnect(); this.io.disconnect();
    this.stage.removeEventListener('pointermove', this.move);
    this.stage.removeEventListener('pointerleave', this.leave);
    document.removeEventListener('visibilitychange', this.sync);
    this.particles = []; this.masks = [];
  }
}
