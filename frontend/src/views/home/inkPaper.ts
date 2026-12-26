/**
 * 宣纸墨层 —— 原始 WebGL 片元着色器，无三方依赖。
 * fbm 噪声生成纸纤维；指针划过处落下墨滴，随时间晕染扩散、淡出留痕。
 * 降级：无 WebGL / prefers-reduced-motion / 窄屏 → 返回 null，调用方走静态纸纹。
 * 返回清理函数；页面隐藏或滚出视口时自动暂停渲染。
 */

const MAX_DROPS = 16;

const VERT = `
attribute vec2 a_pos;
void main() { gl_Position = vec4(a_pos, 0.0, 1.0); }
`;

const FRAG = `
precision highp float;
uniform vec2 u_res;
uniform float u_time;
uniform vec4 u_drops[${MAX_DROPS}]; /* xy: 像素坐标(y 向上); z: 落墨时刻; w: 随机种子 */
uniform int u_count;

float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float noise(vec2 p) {
  vec2 i = floor(p); vec2 f = fract(p);
  vec2 u = f * f * (3.0 - 2.0 * f);
  return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), u.x),
             mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), u.x), u.y);
}
float fbm(vec2 p) {
  float v = 0.0; float a = 0.5;
  for (int i = 0; i < 5; i++) { v += a * noise(p); p *= 2.03; a *= 0.5; }
  return v;
}
/* 手写 Hermite 插值替代 smoothstep：反向边界（edge0 > edge1）在 GLSL ES 中是
   未定义行为，各驱动结果不一；正序手写后行为跨驱动一致 */
float ss(float e0, float e1, float x) {
  float t = clamp((x - e0) / (e1 - e0), 0.0, 1.0);
  return t * t * (3.0 - 2.0 * t);
}

void main() {
  vec2 uv = gl_FragCoord.xy;
  vec2 st = uv / u_res;
  float aspect = u_res.x / u_res.y;

  /* 纸：米白底 + 纤维起伏 */
  float grain = fbm(st * vec2(aspect, 1.0) * 7.0);
  float fiber = fbm(st * vec2(aspect, 1.0) * 28.0);
  vec3 paper = vec3(0.953, 0.937, 0.890) - grain * 0.030 - fiber * 0.018;

  /* 墨：落墨先快速绽开、后缓慢爬行（爬行渐近饱和，不致无限扩张），
     边缘用噪声撕出晕染；浓度约十余秒内淡出，只余微痕，避免旧墨淤积成泥 */
  float ink = 0.0;
  for (int i = 0; i < ${MAX_DROPS}; i++) {
    if (i >= u_count) break;
    vec4 d = u_drops[i];
    float age = u_time - d.z;
    if (age < 0.0) continue;
    float dist = distance(uv, d.xy);
    float base = u_res.y * 0.15;
    float grow = 1.0 - exp(-age * 0.9);
    float creep = 1.0 - exp(-age * 0.12);
    float r = base * (0.25 + 0.75 * grow) + creep * u_res.y * 0.05;
    float rag = fbm((uv - d.xy) * 0.02 + d.w * 23.0) * r * 0.5;
    float body = 1.0 - ss((r + rag) * 0.55, r + rag, dist);
    float halo = (1.0 - ss(r + rag, (r + rag) * 1.5, dist)) * 0.35;
    float fade = exp(-age * 0.22) * 0.94 + 0.06;
    ink = max(ink, (body + halo) * fade);
  }

  vec3 inkCol = vec3(0.133, 0.114, 0.075);
  vec3 col = mix(paper, inkCol, clamp(ink, 0.0, 1.0) * 0.70);
  gl_FragColor = vec4(col, 1.0);
}
`;

function compile(gl: WebGLRenderingContext, type: number, src: string): WebGLShader | null {
  const sh = gl.createShader(type);
  if (!sh) return null;
  gl.shaderSource(sh, src);
  gl.compileShader(sh);
  if (!gl.getShaderParameter(sh, gl.COMPILE_STATUS)) return null;
  return sh;
}

export function mountInkPaper(container: HTMLElement): (() => void) | null {
  const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  const narrow = window.matchMedia('(max-width: 760px)').matches;
  if (reduce || narrow) return null;

  const canvas = document.createElement('canvas');
  canvas.setAttribute('aria-hidden', 'true');
  container.appendChild(canvas);
  const gl = canvas.getContext('webgl', { alpha: false, antialias: false });
  if (!gl) { canvas.remove(); return null; }

  const vs = compile(gl, gl.VERTEX_SHADER, VERT);
  const fs = compile(gl, gl.FRAGMENT_SHADER, FRAG);
  const prog = gl.createProgram();
  if (!vs || !fs || !prog) { canvas.remove(); return null; }
  gl.attachShader(prog, vs);
  gl.attachShader(prog, fs);
  gl.linkProgram(prog);
  if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) { canvas.remove(); return null; }
  gl.useProgram(prog);

  const buf = gl.createBuffer();
  gl.bindBuffer(gl.ARRAY_BUFFER, buf);
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), gl.STATIC_DRAW);
  const loc = gl.getAttribLocation(prog, 'a_pos');
  gl.enableVertexAttribArray(loc);
  gl.vertexAttribPointer(loc, 2, gl.FLOAT, false, 0, 0);

  const uRes = gl.getUniformLocation(prog, 'u_res');
  const uTime = gl.getUniformLocation(prog, 'u_time');
  /* ANGLE(D3D) 后端对数组 uniform 只认 'u_drops[0]'，先取带下标名再回退 */
  const uDrops = gl.getUniformLocation(prog, 'u_drops[0]') ?? gl.getUniformLocation(prog, 'u_drops');
  const uCount = gl.getUniformLocation(prog, 'u_count');

  /* 墨滴以容器 CSS 像素存储（y 向上），渲染时按当前 dpr 缩放，
     避免窗口尺寸/缩放变化后坐标失真 */
  const drops = new Float32Array(MAX_DROPS * 4);
  const scaled = new Float32Array(MAX_DROPS * 4);
  let count = 0;
  let cursor = 0;
  const t0 = performance.now();
  const now = (): number => (performance.now() - t0) / 1000;

  function resize(): void {
    const dpr = Math.min(window.devicePixelRatio || 1, 1.5);
    const w = Math.max(1, Math.floor(container.clientWidth * dpr));
    const h = Math.max(1, Math.floor(container.clientHeight * dpr));
    if (canvas.width !== w || canvas.height !== h) {
      canvas.width = w;
      canvas.height = h;
      gl!.viewport(0, 0, w, h);
    }
  }

  function dropAt(clientX: number, clientY: number): void {
    const rect = container.getBoundingClientRect();
    if (clientX < rect.left || clientX > rect.right || clientY < rect.top || clientY > rect.bottom) return;
    const i = cursor * 4;
    drops[i] = clientX - rect.left;
    drops[i + 1] = rect.height - (clientY - rect.top); /* y 翻转 */
    drops[i + 2] = now();
    drops[i + 3] = Math.random();
    cursor = (cursor + 1) % MAX_DROPS;
    count = Math.min(count + 1, MAX_DROPS);
  }

  /* 开场自然落墨几滴，避免初始画面过空 */
  const rect0 = container.getBoundingClientRect();
  [[0.30, 0.38], [0.62, 0.55], [0.45, 0.30]].forEach(([fx, fy], k) => {
    window.setTimeout(() => dropAt(rect0.left + rect0.width * fx!, rect0.top + rect0.height * fy!), 500 + k * 900);
  });

  let lastDrop = 0;
  const onMove = (e: PointerEvent): void => {
    const t = performance.now();
    if (t - lastDrop < 140) return;
    lastDrop = t;
    dropAt(e.clientX, e.clientY);
  };
  window.addEventListener('pointermove', onMove, { passive: true });

  let raf = 0;
  let inView = true;
  const render = (): void => {
    raf = 0;
    if (document.hidden || !inView) return;
    resize();
    const dpr = canvas.width / Math.max(1, container.clientWidth);
    for (let i = 0; i < MAX_DROPS * 4; i += 4) {
      scaled[i] = drops[i]! * dpr;
      scaled[i + 1] = drops[i + 1]! * dpr;
      scaled[i + 2] = drops[i + 2]!;
      scaled[i + 3] = drops[i + 3]!;
    }
    gl!.uniform2f(uRes, canvas.width, canvas.height);
    gl!.uniform1f(uTime, now());
    gl!.uniform4fv(uDrops, scaled);
    gl!.uniform1i(uCount, count);
    gl!.drawArrays(gl!.TRIANGLES, 0, 3);
    raf = requestAnimationFrame(render);
  };
  const kick = (): void => { if (!raf && !document.hidden && inView) raf = requestAnimationFrame(render); };

  const io = new IntersectionObserver(([entry]) => { inView = !!entry?.isIntersecting; kick(); });
  io.observe(container);
  const onVis = (): void => kick();
  document.addEventListener('visibilitychange', onVis);

  kick();

  return () => {
    window.removeEventListener('pointermove', onMove);
    document.removeEventListener('visibilitychange', onVis);
    io.disconnect();
    if (raf) cancelAnimationFrame(raf);
    canvas.remove();
  };
}
