<script setup lang="ts">
import { describeError } from '@/lib/errors';
import { onUnmounted, ref, watch } from 'vue';
import { mySuites } from '@/lib/api/suites';
import { createRequestGate } from '@/lib/reqseq';
import type { SuiteView } from '@/lib/types';
import { statusStamp } from '@/lib/labels';
import { BEmptyPlate, BLoadingPlate, BPage, BPageHeader, BPager, BStamp } from '@/components/bureau';
const entries = ref<SuiteView[]>([]); const page = ref(0); const more = ref(false); const busy = ref(false); const error = ref(''); const gate = createRequestGate(); onUnmounted(() => gate.invalidate());
async function load() { const seq = gate.next(); busy.value = true; error.value = ''; try { const res = await mySuites(page.value); if (!gate.isCurrent(seq)) return; entries.value = res?.items ?? []; more.value = page.value + 1 < (res?.totalPages ?? 0); } catch(e) { if (!gate.isCurrent(seq)) return; error.value = describeError(e, '加载失败'); } finally { if (gate.isCurrent(seq)) busy.value = false; } }
watch(page, load, { immediate: true });
</script>
<template>
  <BPage>
    <BPageHeader compact eyebrow="个人中心 · 我的内容" title="我的基准集" lede="整理多项测试、编辑草稿并提交审核，可开启综合排行榜。">
      <template #actions><RouterLink class="btn seal" to="/new/suite">创建基准集</RouterLink><RouterLink class="btn" to="/agent#suite">让 Agent 创建</RouterLink></template>
    </BPageHeader>
    <BLoadingPlate v-if="busy" shape="rows" :count="3" label="正在读取基准集" />
    <BEmptyPlate v-else-if="error" title="加载失败" tone="error">{{ error }}<template #actions><button class="btn" @click="load">重试</button></template></BEmptyPlate>
    <BEmptyPlate v-else-if="!entries.length" title="尚未创建基准集">选择测试创建基准集，整理题目并按需要启用综合排行榜。<template #actions><RouterLink class="btn seal" to="/new/suite">创建基准集</RouterLink></template></BEmptyPlate>
    <TransitionGroup v-else tag="ul" name="list" class="record-list" appear>
      <li v-for="(s, i) in entries" :key="s.id" class="record ws-record" :style="{ '--i': i }">
        <div class="rec-main">
          <div class="rec-meta"><span class="mono">v{{ s.number }}</span><span>{{ s.definition?.members?.length ?? 0 }} 项测试</span></div>
          <h3 class="rec-title"><RouterLink :to="`/suites/${s.id}`">{{ s.title }}</RouterLink></h3>
          <p v-if="s.reviewNote" class="review-note">审核意见：{{ s.reviewNote }}</p>
        </div>
        <div class="rec-side">
          <BStamp :variant="statusStamp(s.status).variant">{{ statusStamp(s.status).text }}</BStamp>
          <RouterLink v-if="['DRAFT','REJECTED'].includes(s.status ?? '')" class="btn seal sm" :to="`/suites/${s.id}/edit`">编辑并送审</RouterLink>
          <RouterLink v-else-if="['PUBLISHED', 'WITHDRAWN'].includes(s.status ?? '')" class="btn sm" :to="{ path: '/new/suite', query: { from: s.id } }">创建新版本</RouterLink>
          <span v-else class="prov">等待审核</span>
        </div>
      </li>
    </TransitionGroup>
    <BPager v-if="page || more" v-model:page="page" :has-more="more" :loading="busy" />
  </BPage>
</template>
