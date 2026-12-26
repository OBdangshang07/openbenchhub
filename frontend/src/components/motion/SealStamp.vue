<script setup lang="ts">
/**
 * 落印层：渲染 stampSeal() 发出的印章。印章自上方落下、压实、留下边缘粗糙的朱泥印痕，随后淡出。
 * 印痕边缘由 SVG feTurbulence + feDisplacementMap 生成（小尺寸、短时，无 GPU 也可承受）。
 * 纯装饰：aria-hidden，不拦截指针。
 */
import { impressions } from '@/lib/seal';
</script>

<template>
  <Teleport to="body">
    <div class="seal-layer" aria-hidden="true">
      <svg width="0" height="0" class="seal-defs" focusable="false">
        <filter id="seal-rough" x="-10%" y="-10%" width="120%" height="120%">
          <feTurbulence type="fractalNoise" baseFrequency="0.85" numOctaves="2" seed="7" result="n" />
          <feDisplacementMap in="SourceGraphic" in2="n" scale="3.2" xChannelSelector="R" yChannelSelector="G" result="d" />
          <feComponentTransfer in="n" result="speck"><feFuncA type="discrete" tableValues="1 1 1 0.55 1 1 0.4 1" /></feComponentTransfer>
          <feComposite in="d" in2="speck" operator="in" />
        </filter>
      </svg>
      <div
        v-for="s in impressions"
        :key="s.id"
        class="seal-stamp"
        :class="[`t-${s.tone}`, { reduced: s.reduced }]"
        :style="{ left: `${s.x}px`, top: `${s.y}px`, '--size': `${s.size}px` }"
      >
        <span class="seal-shadow"></span>
        <span class="seal-bleed"></span>
        <svg class="seal-face" viewBox="0 0 120 120">
          <g filter="url(#seal-rough)">
            <rect x="5" y="5" width="110" height="110" rx="7" fill="none" stroke="currentColor" stroke-width="7" />
            <rect x="15" y="15" width="90" height="90" rx="3" fill="none" stroke="currentColor" stroke-width="1.6" />
            <text x="60" :y="s.sub ? 60 : 69" text-anchor="middle" class="seal-text" :style="{ fontSize: s.text.length > 3 ? '22px' : '27px' }">{{ s.text }}</text>
            <text v-if="s.sub" x="60" y="86" text-anchor="middle" class="seal-sub">{{ s.sub }}</text>
          </g>
        </svg>
      </div>
    </div>
  </Teleport>
</template>

<style>
.seal-layer { position: fixed; inset: 0; pointer-events: none; z-index: 260; }
.seal-defs { position: absolute; }
.seal-stamp {
  position: absolute; width: var(--size); height: var(--size); color: var(--seal);
  transform: translate(-50%, -50%); animation: seal-drop 1500ms both;
}
.seal-stamp.t-olive { color: var(--olive); }
.seal-stamp.t-ink { color: var(--ink); }
.seal-face { position: absolute; inset: 0; width: 100%; height: 100%; mix-blend-mode: multiply; }
.seal-text { font-family: var(--serif); font-weight: 700; fill: currentColor; letter-spacing: .06em; }
.seal-sub { font-family: var(--mono); font-size: 8.5px; letter-spacing: .18em; fill: currentColor; }
.seal-shadow {
  position: absolute; left: 10%; right: 10%; bottom: -18%; height: 22%; border-radius: 50%;
  background: radial-gradient(ellipse, rgba(34,29,19,.28), transparent 70%); animation: seal-shadow 1500ms both;
}
.seal-bleed {
  position: absolute; inset: 4%; border-radius: 8%;
  background: radial-gradient(circle, transparent 55%, rgba(174,58,32,.18) 70%, transparent 76%);
  opacity: 0; animation: seal-bleed 1500ms both;
}
.seal-stamp.t-olive .seal-bleed { background: radial-gradient(circle, transparent 55%, rgba(76,91,60,.2) 70%, transparent 76%); }
/* 落下（0–36%）→ 冲击压实（36–46%）→ 落定（46–60%）→ 停留 → 印痕淡出（82–100%） */
@keyframes seal-drop {
  0%   { transform: translate(-50%, -78%) scale(1.85) rotate(-16deg); opacity: 0; animation-timing-function: cubic-bezier(.55, 0, .85, .35); }
  10%  { opacity: .9; }
  36%  { transform: translate(-50%, -50%) scale(.93) rotate(-5deg); opacity: 1; animation-timing-function: cubic-bezier(.2, .8, .3, 1); }
  46%  { transform: translate(-50%, -50%) scale(1.02) rotate(-6.5deg); }
  60%  { transform: translate(-50%, -50%) scale(1) rotate(-6deg); }
  82%  { transform: translate(-50%, -50%) scale(1) rotate(-6deg); opacity: .95; }
  100% { transform: translate(-50%, -50%) scale(.97) rotate(-6deg); opacity: 0; }
}
@keyframes seal-shadow {
  0% { transform: translateY(46%) scale(1.6); opacity: 0; }
  30% { opacity: .9; }
  36% { transform: none; opacity: .5; }
  46%, 100% { transform: none; opacity: 0; }
}
@keyframes seal-bleed {
  0%, 35% { opacity: 0; transform: scale(.92); }
  46% { opacity: 1; transform: scale(1); }
  70% { opacity: .6; transform: scale(1.08); }
  100% { opacity: 0; transform: scale(1.12); }
}
.seal-stamp.reduced { animation: seal-fade 900ms both; transform: translate(-50%, -50%) rotate(-6deg); }
.seal-stamp.reduced .seal-shadow, .seal-stamp.reduced .seal-bleed { display: none; }
@keyframes seal-fade { 0% { opacity: 0; } 15%, 75% { opacity: .95; } 100% { opacity: 0; } }
/* 被盖的纸面：冲击时下沉 1px 并极轻微压缩，随即回弹 */
.seal-recoil { animation: seal-recoil 420ms cubic-bezier(.3, 1.6, .5, 1); }
@keyframes seal-recoil { 0% { transform: none; } 30% { transform: translateY(2px) scale(.994); } 100% { transform: none; } }
</style>
