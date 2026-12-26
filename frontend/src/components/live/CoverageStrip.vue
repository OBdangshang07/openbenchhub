<script setup lang="ts">
/**
 * 覆盖条带：一眼看出某模型的分数依据。
 * - 总榜：七段（固定领域顺序），段宽按收录基准数；每项基准一格。
 * - 基准集：每个成员一段，段宽按成员权重。
 * - 字形：实心=已计入；半填=样本不足（按进度）；空心=待评分；虚线=未测；
 *   断链=缺少对比链接；问号=模型待归名；斜线=已排除/不可用；无收录基准的领域为点线空段。
 * 整条为 role="img"，文字替代逐段说明；不依赖颜色区分状态。
 */
import { computed } from 'vue';
import type { LiveBoard, LiveRow } from '@/lib/api/liveRankings';
import { partStatus, stripSegments, stripText } from '@/lib/live-ranking';

const props = withDefaults(defineProps<{ board: LiveBoard; row: LiveRow; label?: string; size?: 'sm' | 'md' }>(), { size: 'sm' });
const segments = computed(() => stripSegments(props.board, props.row));
const alt = computed(() => `${props.label ? `${props.label} ` : ''}覆盖：${stripText(segments.value, props.board.scope)}`);
const showLabels = computed(() => props.size === 'md');
</script>

<template>
  <div class="strip" :class="`s-${size}`" role="img" :aria-label="alt">
    <div
      v-for="seg in segments"
      :key="seg.key"
      class="seg"
      :class="{ empty: seg.empty }"
      :style="{ flexGrow: seg.grow }"
      :title="seg.empty ? `${seg.label}：暂无收录基准` : seg.label"
    >
      <span class="ticks" aria-hidden="true">
        <i
          v-for="t in seg.ticks"
          :key="t.id"
          class="tick"
          :class="`g-${partStatus(t.status).glyph}`"
          :style="t.status === 'INSUFFICIENT_SAMPLES' ? { '--fill': `${Math.round(t.fill * 100)}%` } : undefined"
          :title="`${t.title}：${partStatus(t.status).label}`"
        ></i>
      </span>
      <span v-if="showLabels" class="seg-label" aria-hidden="true">{{ seg.label }}</span>
    </div>
  </div>
</template>

<style scoped>
.strip { display: flex; gap: 4px; width: 100%; min-width: 0; align-items: flex-start; }
.seg { flex-basis: 0; min-width: 10px; display: grid; gap: 3px; }
.ticks { display: flex; gap: 2px; height: 14px; padding: 2px; border-top: 1px solid var(--ink-2); }
.s-md .ticks { height: 20px; }
.seg.empty .ticks { border-top: 1px dotted var(--hairline-dark); }
.seg-label { font-family: var(--mono); font-size: 12px; color: var(--ink-3); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.seg.empty .seg-label { color: var(--hairline-dark); }

.tick { flex: 1 1 0; min-width: 3px; max-width: 28px; border: 1px solid var(--ink-2); background: transparent; box-sizing: border-box; position: relative; }
.g-ranked { background: var(--ink); border-color: var(--ink); }
.g-short { border-color: var(--amber); background: linear-gradient(to top, var(--amber) var(--fill, 0%), transparent var(--fill, 0%)); }
.g-awaiting { border-color: var(--ink-3); }
.g-missing { border: 1px dashed var(--hairline-dark); }
.g-disconnected { border-color: var(--amber); background: linear-gradient(to right, transparent 40%, var(--paper) 40% 60%, transparent 60%); }
.g-disconnected::after { content: ""; position: absolute; left: 50%; top: 15%; bottom: 15%; width: 1px; background: var(--amber); transform: rotate(25deg); }
.g-unconfirmed { border-color: var(--amber); border-style: dotted; background: color-mix(in srgb, var(--amber) 22%, transparent); }
.g-excluded { border-color: var(--hairline-dark); background: repeating-linear-gradient(135deg, transparent 0 2px, var(--hairline-dark) 2px 3px); }
</style>
