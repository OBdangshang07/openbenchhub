<script setup lang="ts">
/**
 * 我的收藏（/me/bookmarks）。GET /me/bookmarks 返回收藏 slug 数组；
 * 取消收藏 DELETE /benchmarks/{slug}/bookmark。
 */
import { onMounted, onUnmounted, ref } from 'vue';
import { ApiError } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { listBookmarks, unbookmark } from '@/lib/api/bookmarks';
import { callno } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import { BEmptyPlate, BErrorPlate, BLoadingPlate, BPage, BPageHeader } from '@/components/bureau';

const toast = useToastStore();

const slugs = ref<string[]>([]);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const busySlug = ref<string | null>(null);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await listBookmarks();
    if (!gate.isCurrent(seq)) return;
    slugs.value = res ?? [];
  } catch (e) {
    if (!gate.isCurrent(seq)) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}

onMounted(() => void load());

async function remove(slug: string): Promise<void> {
  if (busySlug.value) return;
  busySlug.value = slug;
  try {
    await unbookmark(slug);
    slugs.value = slugs.value.filter((s) => s !== slug);
    toast.ok(`已移出收藏：${callno(slug)}`);
  } catch (e) {
    toast.error(e, '移出收藏失败');
  } finally {
    busySlug.value = null;
  }
}
</script>

<template>
  <BPage>
    <BPageHeader compact eyebrow="个人中心 · 我的内容" title="我的收藏" lede="收藏的基准。移出收藏不会影响基准本身。">
      <template #actions><RouterLink to="/explore" class="btn">浏览基准库</RouterLink></template>
    </BPageHeader>

    <BLoadingPlate v-if="loading" shape="rows" :count="3" label="正在读取收藏" />

    <BErrorPlate v-else-if="error" :error="error" @retry="load" />

    <BEmptyPlate v-else-if="slugs.length === 0" title="还没有收藏">
      在基准详情页点「收藏」，常用的基准会出现在这里。
      <template #actions><RouterLink to="/explore" class="btn seal">前往基准库</RouterLink></template>
    </BEmptyPlate>

    <TransitionGroup v-else tag="ul" name="shelf" class="record-list" appear>
      <li v-for="(slug, i) in slugs" :key="slug" class="record ws-record" :style="{ '--i': i }">
        <div class="rec-main">
          <h3 class="rec-title"><RouterLink class="stretch" :to="{ name: 'benchmark-detail', params: { slug } }">{{ callno(slug) }}</RouterLink></h3>
        </div>
        <div class="rec-side">
          <button class="btn sm" :class="{ busy: busySlug === slug }" :disabled="busySlug === slug" @click="remove(slug)">移出收藏</button>
        </div>
      </li>
    </TransitionGroup>
  </BPage>
</template>
