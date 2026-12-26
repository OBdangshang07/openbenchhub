<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { Eye, Heart, Star } from 'lucide-vue-next';
import { getEngagement, recordView, likeContent, unlikeContent, type EngagementStats, type EngagementType } from '@/lib/api/engagement';
import { createRequestGate } from '@/lib/reqseq';
import { useAuthStore } from '@/stores/auth';
import { useToastStore } from '@/stores/toast';

const props = defineProps<{ type: EngagementType; id: string }>();
const auth = useAuthStore();
const toast = useToastStore();
const route = useRoute();
const router = useRouter();
const stats = ref<EngagementStats>();
const busy = ref(false);
let refreshAfterMutation = false;
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());
const count = (value: number | undefined) => value === undefined ? '—' : value.toLocaleString('zh-CN');

async function load(track = false) {
  if (busy.value && !track) { refreshAfterMutation = true; return; }
  const seq = gate.next();
  const { type, id } = props;
  try {
    let result;
    if (track) {
      try { result = await recordView(type, id); }
      catch { result = await getEngagement(type, id); }
    } else result = await getEngagement(type, id);
    if (gate.isCurrent(seq)) stats.value = result;
  } catch { /* Activity failure must not block reading the content. */ }
}
async function refresh() { await load(); }
defineExpose({ refresh });
watch(() => [props.type, props.id], () => { stats.value = undefined; busy.value = false; refreshAfterMutation = false; void load(true); }, { immediate: true });
watch(() => auth.user?.id, () => { stats.value = undefined; busy.value = false; refreshAfterMutation = false; void load(); });

async function toggleLike() {
  if (!auth.isAuthenticated) {
    void router.push({ name: 'login', query: { redirect: route.fullPath } });
    return;
  }
  if (busy.value || !stats.value) return;
  busy.value = true;
  const seq = gate.next();
  try {
    const result = stats.value.likedByMe ? await unlikeContent(props.type, props.id) : await likeContent(props.type, props.id);
    if (gate.isCurrent(seq)) stats.value = result;
  } catch (error) { if (gate.isCurrent(seq)) toast.error(error); }
  finally {
    if (gate.isCurrent(seq)) {
      busy.value = false;
      if (refreshAfterMutation) { refreshAfterMutation = false; void load(); }
    }
  }
}
</script>

<template>
  <div class="engagement" aria-label="浏览与点赞">
    <span class="activity-count" title="同一账号或浏览器对同一内容当天重复访问只计一次（UTC）；从 1.2.0 开始累计。"><Eye :size="16" aria-hidden="true" /><b class="mono">{{ count(stats?.views) }}</b> 浏览</span>
    <button type="button" class="btn like-button" :class="{ on: stats?.likedByMe }" :aria-pressed="stats?.likedByMe ?? false" :aria-label="stats?.likedByMe ? '取消点赞' : '点赞'" :disabled="busy || (auth.isAuthenticated && !stats)" @click="toggleLike">
      <Heart :size="16" aria-hidden="true" :fill="stats?.likedByMe ? 'currentColor' : 'none'" />{{ stats?.likedByMe ? '已点赞' : '点赞' }} <b class="mono" aria-live="polite">{{ count(stats?.likes) }}</b>
    </button>
    <span v-if="type === 'BENCHMARK'" class="activity-count"><Star :size="15" aria-hidden="true" /><b class="mono">{{ count(stats?.bookmarks) }}</b> 收藏</span>
  </div>
</template>

<style scoped>
.engagement { display: flex; flex-wrap: wrap; gap: 10px 18px; align-items: center; padding-top: 12px; }
.activity-count { display: inline-flex; align-items: center; gap: 6px; color: var(--ink-3); font-size: var(--text-small); }
.activity-count b { color: var(--ink-2); font-weight: 500; }
.like-button { gap: 7px; }
.like-button.on { color: var(--seal); }
.like-button.on svg { animation: like-press 250ms ease-out; }
@keyframes like-press { 50% { transform: scale(1.2); } }
@media (prefers-reduced-motion: reduce) { .like-button.on svg { animation: none; } }
</style>
