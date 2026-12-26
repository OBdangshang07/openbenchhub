<script setup lang="ts">
/**
 * 我的基准（/me/versions）。GET /me/versions 返回分页对象。
 * 草稿可「编辑草稿」「提交审核」；已发布只能「创建新版本」。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError, type Page } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { myVersions } from '@/lib/api/me';
import { requestReview } from '@/lib/api/versions';
import type { VersionView } from '@/lib/types';
import { statusStamp } from '@/lib/labels';
import { callno, formatDate } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import { stampSeal } from '@/lib/seal';
import { BEmptyPlate, BErrorPlate, BLoadingPlate, BPage, BPageHeader, BPager, BStamp } from '@/components/bureau';

const route = useRoute();
const router = useRouter();
const toast = useToastStore();

const PAGE_SIZE = 20;
const page = computed(() => Number(route.query.page ?? 0) || 0);

function setPage(p: number): void {
  void router.push({ name: 'me-versions', query: p > 0 ? { page: p } : {} });
}

const data = ref<Page<VersionView> | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const busyId = ref<string | null>(null);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await myVersions({ page: page.value, size: PAGE_SIZE });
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

function stamp(v: VersionView) {
  return statusStamp(v.status);
}

async function sendForReview(v: VersionView): Promise<void> {
  if (!v.id || busyId.value) return;
  busyId.value = v.id;
  try {
    await requestReview(v.id);
    toast.ok(`「${v.spec?.title ?? callno(v.slug)}」已提交审核，等待管理员审核。`);
    stampSeal({ text: '送审', sub: 'IN REVIEW', tone: 'ink', anchor: document.querySelector(`[data-version="${v.id}"]`) });
    await load();
  } catch (e) {
    toast.error(e, '提交审核失败，可进入编辑页查看当前状态和所需配置');
  } finally {
    busyId.value = null;
  }
}

function derive(v: VersionView): void {
  if (v.slug) void router.push({ name: 'new-benchmark', query: { derive: v.slug, from: v.id } });
}
</script>

<template>
  <BPage>
    <BPageHeader compact eyebrow="个人中心 · 我的内容" title="我的基准" lede="草稿、审核中与已发布的版本。草稿可编辑和提交审核；已发布版本只能派生新版本。">
      <template #actions><RouterLink to="/new/benchmark" class="btn seal">新建基准</RouterLink></template>
    </BPageHeader>

    <BLoadingPlate v-if="loading" shape="rows" :count="4" label="正在读取我的基准" />

    <BErrorPlate v-else-if="error" :error="error" @retry="load" />

    <BEmptyPlate v-else-if="!data || data.items.length === 0" title="还没有基准">
      创建一个基准，或前往基准库浏览其他用户分享的基准。
      <template #actions><RouterLink to="/new/benchmark" class="btn seal">创建基准</RouterLink><RouterLink to="/explore" class="btn">浏览基准库</RouterLink></template>
    </BEmptyPlate>

    <template v-else>
      <TransitionGroup tag="ul" name="list" class="record-list" appear>
        <li v-for="(v, i) in data.items" :key="v.id" class="record ws-record" :data-version="v.id" :style="{ '--i': i }">
          <div class="rec-main">
            <div class="rec-meta"><span class="mono">{{ callno(v.slug) }} · v{{ v.number }}</span><span v-if="v.publishedAt">发布于 {{ formatDate(v.publishedAt) }}</span></div>
            <h3 class="rec-title">
              <RouterLink v-if="v.status === 'PUBLISHED'" :to="{ name: 'benchmark-version', params: { slug: v.slug, number: v.number } }">{{ v.spec?.title || '未命名基准' }}</RouterLink>
              <RouterLink v-else :to="{ name: 'version-edit', params: { id: v.id } }">{{ v.spec?.title || '未命名基准' }}</RouterLink>
            </h3>
            <p class="next-step"><span class="ns-dot" :class="v.status?.toLowerCase()" aria-hidden="true"></span>{{ v.status === 'DRAFT' ? '尚未送审，准备好后提交审核' : v.status === 'REJECTED' ? '按审核说明修改后重新送审' : v.status === 'IN_REVIEW' ? '等待管理员审核，无需重复提交' : v.status === 'WITHDRAWN' ? '已停止公开，可查看下架说明' : '已公开，其他用户可以参与' }}</p>
            <p v-if="v.reviewNote" class="review-note">审核说明：{{ v.reviewNote }}</p>
          </div>
          <div class="rec-side">
            <BStamp :variant="stamp(v).variant">{{ stamp(v).text }}</BStamp>
            <template v-if="v.status === 'DRAFT' || v.status === 'REJECTED'">
              <RouterLink class="btn sm" :to="{ name: 'version-edit', params: { id: v.id } }">编辑草稿</RouterLink>
              <button v-if="v.status === 'DRAFT'" class="btn seal sm" :class="{ busy: busyId === v.id }" :disabled="busyId === v.id" @click="sendForReview(v)">提交审核</button>
            </template>
            <template v-else-if="v.status === 'PUBLISHED'">
              <RouterLink class="btn sm" :to="{ name: 'benchmark-version', params: { slug: v.slug, number: v.number } }">查看基准</RouterLink>
              <button class="btn sm" @click="derive(v)">创建新版本</button>
            </template>
            <RouterLink v-else class="btn sm" :to="{ name: 'version-edit', params: { id: v.id } }">查看状态</RouterLink>
          </div>
        </li>
      </TransitionGroup>

      <BPager v-if="data.totalPages > 1" :page="page" :total="data.totalPages" :count="data.totalElements" :has-more="page + 1 < data.totalPages" :loading="loading" @update:page="setPage" />
    </template>
  </BPage>
</template>
