<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import { imageManifest } from '@/lib/api/images';
import type { components } from '../../../contracts/api-types';
type Image = components['schemas']['io.openbenchhub.review.ReviewService.BlindImage'];
const props = defineProps<{ assetId?: string; images?: Image[] | null; originals?: boolean }>();
const loaded = ref<Image[]>([]); const active = ref(0); const error = ref(''); const originalNames = ref<Record<string, string>>({}); let sequence = 0;
const skipped=ref(0);
watch(() => props.assetId, async id => { const seq = ++sequence; loaded.value = []; error.value = ''; active.value = 0; if (!id) return;
  try { const data = await imageManifest(id); if (seq !== sequence) return; skipped.value=data?.skippedFiles?.length??0; loaded.value = (data?.items ?? []).map(i => ({ id:i.id, width:i.width, height:i.height, displayUrl:`/api/v1/assets/${id}/images/${i.id}/display`, thumbUrl:`/api/v1/assets/${id}/images/${i.id}/thumb` })); originalNames.value = Object.fromEntries((data?.items ?? []).map(i => [i.id!, i.filename ?? '图片'])); }
  catch (ex) { if (seq === sequence) error.value = (ex as Error).message; }
}, { immediate:true });
watch(() => props.images, () => { active.value = 0; error.value = ''; });
onBeforeUnmount(() => { sequence++; });
const all = computed(() => props.images ?? loaded.value); const current = computed(() => all.value[active.value]);
const visible = computed(() => all.value.slice(Math.max(0, active.value - 15), Math.max(30, active.value + 15)));
const direction = ref<1 | -1>(1);
function move(delta:number) { if(!all.value.length)return;direction.value = delta >= 0 ? 1 : -1;active.value = (active.value + delta + all.value.length) % all.value.length; error.value = ''; }
function pick(i: number) { direction.value = i >= active.value ? 1 : -1; active.value = i; error.value = ''; }
/* 胶片条：当前缩略图滚入视野 */
const strip = ref<HTMLElement | null>(null);
watch(active, async () => { await nextTick(); const el = strip.value?.querySelector<HTMLElement>('[aria-pressed="true"]'); if (el && strip.value) strip.value.scrollLeft = Math.max(0, el.offsetLeft - strip.value.clientWidth / 2 + el.offsetWidth / 2); });
/* 触屏横滑切换（水平位移明显大于竖直位移时才翻页，不妨碍页面纵向滚动） */
let sx = 0; let sy = 0; let tracking = false;
function touchStart(e: PointerEvent) { if (e.pointerType === 'mouse') return; sx = e.clientX; sy = e.clientY; tracking = true; }
function touchEnd(e: PointerEvent) { if (!tracking) return; tracking = false; const dx = e.clientX - sx; const dy = e.clientY - sy; if (Math.abs(dx) > 48 && Math.abs(dx) > Math.abs(dy) * 1.4) move(dx < 0 ? 1 : -1); }
</script>
<template>
  <div class="image-gallery" tabindex="0" aria-label="图片查看器，左右方向键切换" @keydown.left.prevent="move(-1)" @keydown.right.prevent="move(1)">
    <div v-if="current" class="image-stage" @pointerdown="touchStart" @pointerup="touchEnd" @pointercancel="tracking = false">
      <Transition :name="direction > 0 ? 'lt-next' : 'lt-prev'">
        <img :key="current.displayUrl" :src="current.displayUrl" :alt="`图片 ${active + 1}`" decoding="async" referrerpolicy="no-referrer" draggable="false" @error="error = '图片加载失败，可以切换后重试。'">
      </Transition>
      <span class="lt-count mono" aria-hidden="true">{{ active + 1 }} / {{ all.length }}</span>
      <button v-if="all.length > 1" type="button" class="lt-nav prev" aria-label="上一张" @click="move(-1)">‹</button>
      <button v-if="all.length > 1" type="button" class="lt-nav next" aria-label="下一张" @click="move(1)">›</button>
    </div>
    <p v-if="error" class="err" role="alert">{{ error }}</p>
    <div v-if="all.length" class="image-controls">
      <button type="button" class="btn sm" :disabled="all.length < 2" @click="move(-1)">上一张</button>
      <label>第 <select v-model.number="active" aria-label="选择图片"><option v-for="(image, i) in all" :key="image.id" :value="i">{{ i + 1 }}</option></select> / {{ all.length }} 张</label>
      <button type="button" class="btn sm" :disabled="all.length < 2" @click="move(1)">下一张</button>
      <a v-if="originals && assetId && current" class="btn sm" :href="`/api/v1/assets/${assetId}/images/${current.id}/original`" target="_blank" rel="noopener">查看原图</a>
    </div>
    <div ref="strip" class="image-thumbs"><button v-for="image in visible" :key="image.id" type="button" :aria-label="`查看 ${image.id}`" :aria-pressed="current?.id === image.id" @click="pick(all.indexOf(image))"><img :src="image.thumbUrl" alt="" loading="lazy" decoding="async" referrerpolicy="no-referrer"></button></div>
    <p v-if="originals && current" class="hint">{{ originalNames[current.id!] }} · {{ current.width }} × {{ current.height }}；展示图用于快速查看，原图完整保留。</p>
    <p v-if="originals && skipped" class="hint">原 ZIP 另有 {{skipped}} 个非图片或系统文件，未放入图片查看器，下载原包时仍会包含。</p>
  </div>
</template>
<style scoped>
.image-gallery { min-width:0; width:100%; display:flex; flex-direction:column; gap:10px; }
.image-gallery:focus-visible { outline: 2px solid var(--seal); outline-offset: 3px; }
/* 灯箱：纸面上的看片台，图片切换时横向错位淡入 */
.image-stage { position: relative; overflow: hidden; min-height:240px; height: min(60vh, 600px); display:grid; place-items:center; background: radial-gradient(circle at 50% 40%, var(--card), var(--paper-2)); border: 1px solid var(--hairline-dark); touch-action: pan-y; }
.image-stage img { grid-area: 1 / 1; max-width:100%; max-height:100%; object-fit:contain; box-shadow: 0 6px 24px -10px rgba(34,29,19,.35); user-select: none; }
.lt-next-enter-active, .lt-prev-enter-active { transition: transform 360ms var(--ease-out-emphasis), opacity 280ms ease; }
.lt-next-leave-active, .lt-prev-leave-active { transition: transform 300ms ease, opacity 240ms ease; }
.lt-next-enter-from { transform: translateX(28px); opacity: 0; }
.lt-next-leave-to { transform: translateX(-28px); opacity: 0; }
.lt-prev-enter-from { transform: translateX(-28px); opacity: 0; }
.lt-prev-leave-to { transform: translateX(28px); opacity: 0; }
.lt-count { position: absolute; right: 10px; bottom: 8px; font-size: var(--text-meta); color: var(--ink-3); background: rgba(243,239,227,.85); padding: 1px 8px; }
.lt-nav { position: absolute; top: 50%; transform: translateY(-50%); width: 40px; height: 56px; border: 1px solid var(--hairline-dark); background: rgba(248,245,235,.9); color: var(--ink-2); font-size: 28px; line-height: 1; cursor: pointer; opacity: 0; transition: opacity var(--dur-base), color var(--dur-fast); }
.lt-nav.prev { left: 8px; } .lt-nav.next { right: 8px; }
.image-stage:hover .lt-nav, .lt-nav:focus-visible { opacity: 1; }
.lt-nav:hover { color: var(--seal); }
@media (hover: none) { .lt-nav { opacity: .9; } }
.image-controls { display:flex; align-items:center; justify-content:center; flex-wrap:wrap; gap:10px; }
.image-controls select { width:auto; }
.image-thumbs { display:flex; gap:6px; overflow-x:auto; max-width:100%; scroll-behavior: smooth; padding: 4px 2px; background: var(--ink); scrollbar-width: thin; }
.image-thumbs button { flex:0 0 64px; height:64px; padding:2px; border:1px solid transparent; background:var(--paper-2); cursor:pointer; opacity: .62; transition: opacity var(--dur-fast), transform var(--dur-base) var(--ease-press); }
.image-thumbs button:hover { opacity: .9; }
.image-thumbs button[aria-pressed=true] { opacity: 1; border:2px solid var(--seal); transform: translateY(-2px); }
.image-thumbs img { width:100%; height:100%; object-fit:contain; }
@media(max-width:600px) { .image-stage { min-height:200px; height:45vh; } }
@media (prefers-reduced-motion: reduce) { .image-thumbs { scroll-behavior: auto; } }
</style>
