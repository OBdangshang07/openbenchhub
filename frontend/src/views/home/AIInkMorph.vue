<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref } from 'vue';
import { AI_INK_LOGOS, type InkPhase } from './aiInkLogos';
import type { AIInkEngine } from './aiInkEngine';

const stage = ref<HTMLElement | null>(null);
const canvas = ref<HTMLCanvasElement | null>(null);
const selected = ref(0);
const playing = ref(true);
const reduced = ref(false);
const ready = ref(false);
const phase = ref<InkPhase>('scatter');
const logo = computed(() => AI_INK_LOGOS[selected.value]!);
const nextLogo = computed(() => AI_INK_LOGOS[(selected.value + 1) % AI_INK_LOGOS.length]!);
let engine: AIInkEngine | null = null;
let generation = 0;
let disposed = false;
let preference: MediaQueryList | null = null;

function stop(): void {
  generation++;
  engine?.destroy(); engine = null; ready.value = false;
}

async function start(): Promise<void> {
  const seq = ++generation;
  if (reduced.value || disposed || !stage.value || !canvas.value) return;
  try {
    const { AIInkEngine } = await import('./aiInkEngine');
    if (seq !== generation || disposed || !stage.value || !canvas.value) return;
    const next = new AIInkEngine(canvas.value, stage.value, state => {
      if (seq !== generation || disposed) return;
      selected.value = state.index; phase.value = state.phase;
    });
    engine = next;
    next.setPlaying(playing.value);
    next.select(selected.value, playing.value);
    await next.load();
    if (seq !== generation || disposed) return;
    ready.value = true;
  } catch {
    if (seq !== generation || disposed) return;
    stop(); playing.value = false;
  }
}

function select(index: number): void {
  selected.value = index;
  engine?.select(index);
}

function motionPreference(): void {
  reduced.value = preference?.matches ?? false;
  stop();
  playing.value = !reduced.value;
  if (playing.value) void start();
}

onMounted(() => {
  preference = window.matchMedia('(prefers-reduced-motion: reduce)');
  reduced.value = preference.matches;
  preference.addEventListener('change', motionPreference);
  if (reduced.value) playing.value = false;
  else void start();
});
onBeforeUnmount(() => {
  disposed = true;
  preference?.removeEventListener('change', motionPreference);
  stop();
});
</script>

<template>
  <section class="ai-ink" aria-label="AI 图标墨迹展示" :data-logo="logo.id" :data-phase="phase" :data-playing="playing" :data-renderer="ready ? 'canvas' : 'static'">
    <button ref="stage" type="button" class="ai-ink-stage" :aria-label="`当前 ${logo.name} 图标，点击切换为 ${nextLogo.name}`" title="点击图形切换" @click="select((selected + 1) % AI_INK_LOGOS.length)">
      <canvas ref="canvas" class="ai-ink-canvas" :class="{ visible: ready }" aria-hidden="true"></canvas>
      <span v-if="!ready" class="ai-ink-static" :style="{ maskImage: `url(${logo.src})`, WebkitMaskImage: `url(${logo.src})` }"></span>
    </button>
    <div class="ai-ink-caption">
      <span class="ai-ink-caption-rule" aria-hidden="true"></span>
      <span class="ai-ink-name">{{ logo.name }}</span>
      <span class="ai-ink-hint">点击图形切换</span>
    </div>
  </section>
</template>

<style scoped>
.ai-ink { min-width: 0; width: 100%; align-self: center; }
.ai-ink-stage { position: relative; display: block; width: 100%; height: clamp(320px, 32vw, 460px); isolation: isolate; touch-action: pan-y; padding: 0; border: 0; border-radius: 0; background: transparent; cursor: pointer; }
.ai-ink-stage:focus-visible { outline: 2px solid var(--seal); outline-offset: 3px; }
.ai-ink-canvas { width: 100%; height: 100%; display: block; opacity: 0; }
.ai-ink-canvas.visible { opacity: 1; }
.ai-ink-static { position: absolute; inset: 16.5%; background: var(--ink); mask: no-repeat center / contain; -webkit-mask: no-repeat center / contain; }
.ai-ink-caption { display: flex; gap: 12px; align-items: center; min-height: 36px; padding: 0 4px; }
.ai-ink-caption-rule { height: 1px; width: 32px; background: var(--seal); }
.ai-ink-name { font-family: var(--serif); font-size: var(--text-emphasis); font-weight: 700; letter-spacing: .04em; }
.ai-ink-hint { margin-left: auto; color: var(--ink-3); font-size: var(--text-meta); }
@media (max-width: 760px) {
  .ai-ink { max-width: 420px; margin-inline: auto; }
  .ai-ink-stage { height: clamp(220px, 62vw, 280px); }
  .ai-ink-name { font-size: var(--text-body); }
}
</style>
