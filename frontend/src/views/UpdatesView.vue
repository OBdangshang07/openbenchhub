<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { request } from '@/lib/client';
import type { components } from '@/lib/types';
import { createRequestGate } from '@/lib/reqseq';
import { formatDateTime } from '@/lib/format';
import { BPage, BPageHeader, BStamp, BLoadingPlate, BErrorPlate, BEmptyPlate, BPager } from '@/components/bureau';

type Release = components['schemas']['io.openbenchhub.community.ReleaseService.Release'];
const route = useRoute();
const router = useRouter();
const items = ref<Release[]>([]);
const loading = ref(true);
const error = ref<unknown>();
const total = ref(0);
const totalPages = ref(0);
const page = computed(() => Math.max(0, Number(route.query.page) || 0));
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());
async function load() {
  const seq = gate.next();
  loading.value = true; error.value = undefined; items.value = [];
  try {
    if (route.params.version) {
      const release = await request('get', '/api/v1/releases/{version}', { path: { version: String(route.params.version) } });
      if (gate.isCurrent(seq)) { items.value = release ? [release] : []; totalPages.value = 1; }
    } else {
      const result = await request('get', '/api/v1/releases', { query: { page: page.value, size: 20 } });
      if (gate.isCurrent(seq)) { items.value = result?.items ?? []; total.value = result?.totalElements ?? 0; totalPages.value = result?.totalPages ?? 0; }
    }
  } catch (e) { if (gate.isCurrent(seq)) error.value = e; }
  finally { if (gate.isCurrent(seq)) loading.value = false; }
}
watch(() => [route.params.version, page.value], load, { immediate: true });
function setPage(value: number) { void router.push({ path: '/updates', query: value ? { page: value } : {} }); }
</script>

<template>
  <BPage>
    <BPageHeader eyebrow="更新记录 · RELEASES" title="更新公告" lede="了解 OpenBenchHub 的新功能与改进。每次版本更新会发送一次站内通知。">
      <template v-if="route.params.version" #actions><RouterLink class="btn" to="/updates">全部更新</RouterLink></template>
    </BPageHeader>
    <BLoadingPlate v-if="loading" shape="lines" :count="4" label="正在读取更新公告" />
    <BErrorPlate v-else-if="error" :error="error" @retry="load" />
    <BEmptyPlate v-else-if="!items.length" title="暂时没有更新公告" />
    <div v-else class="release-list">
      <article v-for="item in items" :key="item.version" class="release-entry">
        <div class="release-meta"><BStamp variant="sealed">v{{ item.version }}</BStamp><time class="prov" :datetime="item.publishedAt">{{ formatDateTime(item.publishedAt) }}</time></div>
        <h2 class="serif"><RouterLink :to="`/updates/${item.version}`">{{ item.title }}</RouterLink></h2>
        <p class="release-summary">{{ item.summary }}</p>
        <ul><li v-for="(change, index) in item.changes" :key="index">{{ change }}</li></ul>
      </article>
    </div>
    <BPager v-if="!route.params.version && totalPages > 1" :page="page" :total="totalPages" :count="total" unit="次更新" :has-more="page + 1 < totalPages" :loading="loading" @update:page="setPage" />
  </BPage>
</template>

<style scoped>
.release-list { max-width: 920px; }
.release-entry { border-top: 1px solid var(--hairline); padding: 28px 0 36px; }
.release-meta { display: flex; flex-wrap: wrap; align-items: center; gap: 14px; }
.release-entry h2 { margin: 18px 0 12px; font-size: clamp(24px, 3vw, 32px); }
.release-entry h2 a { color: inherit; text-decoration: none; }
.release-entry h2 a:hover { color: var(--seal); }
.release-summary { color: var(--ink-2); line-height: 1.8; }
.release-entry ul { padding-left: 1.4em; line-height: 1.9; }
.release-entry li + li { margin-top: 10px; }
</style>
