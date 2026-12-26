<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { BPage, BPageHeader, BLoadingPlate, BEmptyPlate } from '@/components/bureau';
import { quickStartComparison } from '@/lib/api/pairs';
import { ApiError } from '@/lib/client';
import { describeError } from '@/lib/errors';
import { createRequestGate } from '@/lib/reqseq';
import { rememberQuickRound } from '@/lib/quick-comparison';
import { useAuthStore } from '@/stores/auth';
import type { QuickComparisonView } from '@/lib/types';

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const loading = ref(true);
const result = ref<QuickComparisonView | null>(null);
const error = ref<unknown>(null);
const gate = createRequestGate();
let controller: AbortController | null = null;
onUnmounted(() => { gate.invalidate(); controller?.abort(); });

async function match(): Promise<void> {
  const seq = gate.next();
  controller?.abort(); controller = new AbortController();
  const userId = auth.user?.id; const epoch = auth.sessionEpoch;
  loading.value = true; error.value = null; result.value = null;
  try {
    const raw = typeof route.query.afterVersion === 'string' ? route.query.afterVersion : '';
    const avoid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(raw) ? raw : undefined;
    const response = await quickStartComparison(avoid, controller.signal);
    if (!gate.isCurrent(seq)) return;
    if (!userId || auth.user?.id !== userId || auth.sessionEpoch !== epoch)
      throw new ApiError(auth.isAuthenticated ? 409 : 401, 'SESSION_CHANGED', '登录账号已变化，请重新匹配匿名对比。');
    if (!response) throw new ApiError(502, 'EMPTY_RESPONSE', '暂时无法取得匹配结果，请重试。');
    if (response.versionId && response.round) {
      rememberQuickRound(response.round, userId, epoch);
      await router.replace({ name: 'pairs', params: { id: response.versionId } });
    } else result.value = response;
  } catch (e) {
    if (gate.isCurrent(seq)) error.value = e instanceof ApiError && e.isUnauthorized
      ? new ApiError(401, e.code, '登录状态已失效，请登录后继续。') : e;
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}
watch(() => route.query.afterVersion, () => void match(), { immediate: true });
</script>

<template>
  <BPage class="quick-comparison">
    <BPageHeader :crumbs="[{ label: '首页', to: '/' }, { label: '参加匿名对比' }]"
      lede="自动寻找你尚不知来源的作品，或续接可继续投票的轮次。每轮最多五组，结束本轮后揭晓模型。">
      <template #title>参加<em>匿名对比</em></template>
    </BPageHeader>
    <BLoadingPlate v-if="loading" shape="cards" :count="2" label="正在寻找你可以参与的匿名对比…" />
    <BEmptyPlate v-else-if="error" title="暂时无法匹配" tone="error">
      {{ describeError(error) }}
      <template #actions>
        <RouterLink v-if="error instanceof ApiError && error.isUnauthorized" class="btn seal"
          :to="{ name: 'login', query: { redirect: route.fullPath } }">登录后继续</RouterLink>
        <button v-else class="btn seal" @click="match">重新匹配</button>
        <RouterLink class="btn" to="/">返回首页</RouterLink>
      </template>
    </BEmptyPlate>
    <BEmptyPlate v-else-if="result" title="暂时没有你可参加的匿名对比">
      {{ result.message }}
      <p v-if="result.communityVersionId" class="prov quick-note">社区对比允许评价本人上传或已知道来源的作品，同样先隐藏模型、结束后揭晓；投票计入作品偏好榜。</p>
      <template #actions>
        <RouterLink v-if="result.communityVersionId" class="btn seal"
          :to="{ name: 'pairs', params: { id: result.communityVersionId }, query: { mode: 'COMMUNITY' } }">参加社区对比</RouterLink>
        <RouterLink class="btn" to="/explore">浏览基准库</RouterLink>
        <button class="btn" @click="match">重新匹配</button>
      </template>
    </BEmptyPlate>
  </BPage>
</template>

<style scoped>
.quick-note { margin-top: 16px; max-width: 64ch; }
</style>
