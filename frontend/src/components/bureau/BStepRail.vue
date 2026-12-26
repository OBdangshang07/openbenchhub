<script setup lang="ts">
/**
 * 长表单步骤导轨：列出各分节与状态，滚动时高亮当前分节（scroll-spy），
 * 点击跳转并把焦点移到分节标题。宽屏为左侧吸附导轨；窄屏为顶部横向进度。
 */
import { onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { reducedMotion } from '@/lib/motion';

export interface RailStep { id: string; label: string; state?: 'todo' | 'done' | 'error' | 'optional' }

const props = withDefaults(defineProps<{ steps: RailStep[]; title?: string }>(), { title: '填写进度' });

const current = ref(props.steps[0]?.id ?? '');
let io: IntersectionObserver | null = null;

function observe(): void {
  io?.disconnect();
  if (typeof IntersectionObserver === 'undefined') return;
  const seen = new Map<string, number>();
  io = new IntersectionObserver((entries) => {
    for (const e of entries) seen.set(e.target.id, e.isIntersecting ? e.intersectionRatio : 0);
    const first = props.steps.find((s) => (seen.get(s.id) ?? 0) > 0);
    if (first) current.value = first.id;
  }, { rootMargin: '-15% 0px -55% 0px', threshold: [0, 0.01, 0.5] });
  for (const s of props.steps) {
    const el = document.getElementById(s.id);
    if (el) io.observe(el);
  }
}

function go(id: string, e: Event): void {
  const el = document.getElementById(id);
  if (!el) return;
  e.preventDefault();
  el.scrollIntoView({ behavior: reducedMotion.value ? 'auto' : 'smooth', block: 'start' });
  current.value = id;
  el.querySelector<HTMLElement>('[tabindex="-1"]')?.focus({ preventScroll: true });
}

onMounted(observe);
watch(() => props.steps.map((s) => s.id).join('|'), () => setTimeout(observe));
onBeforeUnmount(() => io?.disconnect());

const doneCount = () => props.steps.filter((s) => s.state === 'done').length;
</script>

<template>
  <nav class="b-step-rail" :aria-label="title">
    <p class="sr-title">{{ title }} <span class="sr-count">{{ doneCount() }} / {{ steps.filter((s) => s.state !== 'optional').length }}</span></p>
    <ol>
      <li v-for="(s, i) in steps" :key="s.id" :class="[`st-${s.state ?? 'todo'}`, { current: current === s.id }]">
        <a :href="`#${s.id}`" :aria-current="current === s.id ? 'step' : undefined" @click="go(s.id, $event)">
          <span class="sr-dot" aria-hidden="true">{{ s.state === 'done' ? '✓' : s.state === 'error' ? '!' : i + 1 }}</span>
          <span class="sr-label">{{ s.label }}</span>
          <span v-if="s.state === 'error'" class="sr-only">（需修正）</span>
          <span v-else-if="s.state === 'done'" class="sr-only">（已填写）</span>
        </a>
      </li>
    </ol>
    <slot />
  </nav>
</template>
