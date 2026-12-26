<script setup lang="ts">
/**
 * 平台测试集列表（公共）。数据源：GET /api/v1/suites?page=&size=
 * 固定定义与 definitionHash；样本不足的榜单 entries=[]。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError, type Page } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { listSuites } from '@/lib/api/suites';
import type { SuiteView } from '@/lib/types';
import { statusStamp } from '@/lib/labels';
import { callno, shortHash } from '@/lib/format';
import { BCatCard, BEmptyPlate, BErrorPlate, BLoadingPlate, BPage, BPageHeader, BPager } from '@/components/bureau';
import RankingSwitch from '@/components/RankingSwitch.vue';

const route = useRoute();
const router = useRouter();

const PAGE_SIZE = 24;
const page = computed(() => Number(route.query.page ?? 0) || 0);

const data = ref<Page<SuiteView> | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await listSuites({ page: page.value, size: PAGE_SIZE });
    if (!gate.isCurrent(seq)) return;
    data.value = {
      items: res?.items ?? [],
      page: res?.page ?? 0,
      size: res?.size ?? PAGE_SIZE,
      totalElements: res?.totalElements ?? 0,
      totalPages: res?.totalPages ?? 0,
    };
  } catch (e) {
    if (!gate.isCurrent(seq)) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    data.value = null;
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}

watch(() => route.query.page, () => void load(), { immediate: true });

function setPage(p: number): void {
  void router.push({ name: 'suites', query: p > 0 ? { page: p } : {} });
}
</script>

<template>
  <BPage>
    <BPageHeader
      
      eyebrow="基准集"
      title="基准集"
      lede="按主题整理测试，查看成员题目与综合排行榜。"
    >
      <template #actions>
        <RouterLink class="btn seal" to="/new/suite">创建基准集</RouterLink>
        <RouterLink class="btn" to="/agent#suite">让 Agent 创建</RouterLink>
      </template>
    </BPageHeader>

    <RankingSwitch active="suites" />

    <BLoadingPlate v-if="loading" shape="cards" :count="3" label="正在读取基准集" />

    <BErrorPlate v-else-if="error" :error="error" @retry="load" />

    <BEmptyPlate v-else-if="!data || data.items.length === 0" title="尚无已发布基准集">
      选择测试创建基准集，审核发布后会出现在这里。
      <template #actions><RouterLink class="btn seal" to="/new/suite">创建基准集</RouterLink></template>
    </BEmptyPlate>

    <TransitionGroup v-else tag="div" name="riffle" class="drawer" appear>
      <BCatCard
        v-for="(s, i) in data.items"
        :key="s.id"
        :style="{ '--i': i }"
        :to="`/suites/${s.id}`"
        :callno="`${callno(s.slug ?? '')} · v${s.number}`"
        :title="s.title ?? ''"
        :stamp-variant="statusStamp(s.status).variant"
        :stamp-text="statusStamp(s.status).text"
      >
        <p v-if="s.definition?.description" class="prov">{{ s.definition.description }}</p>
        <span class="suite-stats">
          <span><b>{{ s.definition?.members?.length ?? 0 }}</b> 项测试</span>
          <span v-if="s.definition?.rankingEnabled !== false">每项最低样本 <b>{{ s.definition?.minimumRuns ?? '—' }}</b></span>
        </span>
        <template #foot>
          <span>定义 {{ shortHash(s.definitionHash) }}</span>
          <span style="margin-left:auto">查看基准集</span>
        </template>
      </BCatCard>
    </TransitionGroup>

    <BPager
      v-if="data && data.totalPages > 1"
      :page="page"
      :total="data.totalPages"
      :count="data.totalElements"
      unit="个基准集"
      :has-more="page + 1 < data.totalPages"
      :loading="loading"
      @update:page="setPage"
    />
  </BPage>
</template>

<style scoped>
.suite-stats { display: flex; flex-wrap: wrap; gap: 6px 20px; font-family: var(--mono); font-size: var(--text-small); color: var(--ink-3); }
.suite-stats b { color: var(--ink); font-size: var(--text-emphasis); }
</style>
