<script setup lang="ts">
import EngagementBar from '@/components/EngagementBar.vue';
/**
 * 基准集详情：抬头（版本、状态、测试数、最低样本）+ 版本切换 + 成员测试 + 独立排行榜。
 * 作者本人可编辑草稿/被驳回版本，或基于已发布版本创建新版本。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { getSuite, suiteHistory } from '@/lib/api/suites';
import { createRequestGate } from '@/lib/reqseq';
import { setDetailHead } from '@/lib/seo';
import type { SuiteView } from '@/lib/types';
import RankingPanel from '@/components/RankingPanel.vue';
import { BEmptyPlate, BErrorPlate, BFacts, BLoadingPlate, BPage, BPageHeader, BStamp } from '@/components/bureau';
import { statusStamp } from '@/lib/labels';
import { callno, shortHash } from '@/lib/format';

const route = useRoute();
const suite = ref<SuiteView>();
const history = ref<SuiteView[]>([]);
const busy = ref(false);
const error = ref<unknown>(null);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load() {
  const seq = gate.next();
  busy.value = true;
  error.value = null;
  suite.value = undefined;
  try {
    const id = String(route.params.id);
    const [s, h] = await Promise.all([getSuite(id), suiteHistory(id)]);
    if (!gate.isCurrent(seq) || String(route.params.id) !== id) return;
    suite.value = s;
    history.value = h ?? [];
    if (s?.title) setDetailHead(s.title, `基准集 ${s.title} 的独立排行榜。`);
  } catch (e) {
    if (!gate.isCurrent(seq)) return;
    error.value = e;
  } finally {
    if (gate.isCurrent(seq)) busy.value = false;
  }
}
watch(() => route.params.id, load, { immediate: true });

const stamp = computed(() => statusStamp(suite.value?.status));
const facts = computed(() => [
  { k: '版本', v: `v${suite.value?.number ?? '—'}`, mono: true },
  { k: '测试数', v: suite.value?.definition?.members?.length ?? 0, mono: true },
  ...(suite.value?.definition?.rankingEnabled === false ? [] : [{ k: '每项最低样本', v: suite.value?.definition?.minimumRuns ?? null, mono: true }]),
  { k: '定义摘要', v: shortHash(suite.value?.definitionHash), mono: true },
]);
</script>

<template>
  <BPage>
    <BLoadingPlate v-if="busy" shape="lines" :count="4" label="正在读取基准集" />
    <BErrorPlate v-else-if="error" :error="error" not-found-text="基准集不存在或尚未发布。" @retry="load"><template #actions><RouterLink class="btn" to="/suites">返回基准集榜</RouterLink></template></BErrorPlate>
    <template v-else-if="suite">
      <BPageHeader :crumbs="[{ label: '基准集', to: '/suites' }, { label: suite.title ?? '' }]" :title="suite.title" :lede="suite.definition?.description">
        <template #eyebrow><span>基准集 · {{ callno(suite.slug ?? '') }}</span><BStamp :variant="stamp.variant">{{ stamp.text }}</BStamp></template>
        <template v-if="suite.authoredByMe" #actions>
          <RouterLink v-if="['DRAFT', 'REJECTED'].includes(suite.status ?? '')" class="btn seal" :to="`/suites/${suite.id}/edit`">编辑并送审</RouterLink>
          <RouterLink v-if="['PUBLISHED', 'WITHDRAWN'].includes(suite.status ?? '')" class="btn" :to="{ path: '/new/suite', query: { from: suite.id } }">创建新版本</RouterLink>
        </template>
        <template #meta><BFacts layout="inline" :items="facts" /><EngagementBar v-if="suite.status === 'PUBLISHED' && suite.id" type="SUITE" :id="suite.id" /></template>
      </BPageHeader>

      <nav v-if="history.length > 1" class="suite-versions" aria-label="基准集版本">
        <span class="filter-label">版本</span>
        <RouterLink
          v-for="s in history"
          :key="s.id"
          class="tab-chip"
          :class="{ active: s.id === suite.id }"
          :aria-current="s.id === suite.id ? 'page' : undefined"
          :to="`/suites/${s.id}`"
        >v{{ s.number }} · {{ statusStamp(s.status).text }}</RouterLink>
      </nav>

      <p v-if="suite.reviewNote" class="notice seal">审核意见：{{ suite.reviewNote }}</p>

      <h2 class="section-title">测试列表</h2>
      <ol class="suite-members">
        <li v-for="member in suite.members" :key="member.versionId">
          <RouterLink v-if="member.available" :to="`/b/${member.slug}/v/${member.number}`">{{ member.title }}</RouterLink>
          <span v-else>{{ member.title }}</span>
          <span v-if="member.available" class="prov">v{{ member.number }}</span>
          <span v-if="suite.definition?.rankingEnabled !== false" class="prov">权重 {{ member.weight }}</span>
        </li>
      </ol>
      <template v-if="suite.definition?.rankingEnabled !== false">
        <h2 class="section-title">排行榜 <span class="prov">按已发布的测试版本与权重汇总</span></h2>
        <RankingPanel v-if="suite.status === 'PUBLISHED' && suite.id" :id="suite.id" scope="suite" />
        <BEmptyPlate v-else title="基准集尚未发布" tone="locked">通过管理员审核后公开排行榜。</BEmptyPlate>
      </template>
      <p v-else class="notice">此基准集用于整理测试。创建新版本时可开启综合排行榜。</p>
    </template>
  </BPage>
</template>

<style scoped>
.suite-versions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 18px; }
.suite-members { padding-left:24px; margin:20px 0 32px; }
.suite-members li { padding:14px 0; border-bottom:1px solid var(--hairline); overflow-wrap:anywhere; }
.suite-members .prov { margin-left:14px; }
</style>
