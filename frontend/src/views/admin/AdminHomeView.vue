<script setup lang="ts">
/**
 * 管理后台首页：管理入口卡片 + 真实待办计数。
 * 计数全部来自各列表接口的真实响应（数组长度或 totalElements），取不到记「—」，不造数。
 */
import { describeError } from '@/lib/errors';
import { onMounted, computed, ref } from 'vue';
import { ApiError } from '@/lib/client';
import {
  adminCollections, adminPendingReviews, adminReports, adminUsers, adminWorkers, adminContentSubmissions,
} from '@/lib/api/admin';
import { adminWorkbench, type AdminWorkbench } from '@/lib/api/pending';
import { workbenchKindLabel } from './workbench-next';
import { formatDateTime } from '@/lib/format';
import { myControlledRuns } from '@/lib/api/me';
import { listModels } from '@/lib/api/models';
import { listHarnesses } from '@/lib/api/harnesses';
import { useToastStore } from '@/stores/toast';
import { BEmptyPlate, BLoadingPlate, BOdometer, BPage, BPageHeader } from '@/components/bureau';
import AdminLayout from './AdminLayout.vue';

const toast = useToastStore();

interface DeskCard {
  label: string;
  sub: string;
  to: string;
  count: string;
  countLabel: string;
  warn?: boolean;
}

const desks = ref<DeskCard[]>([
  { label: '基准审核', sub: '查看内容 · 审核 · 状态检索', to: '/admin/reviews', count: '…', countLabel: '待审' },
  { label: '作品管理', sub: '按模型与上传者搜索 · 隐藏 · 恢复', to: '/admin/submissions', count: '…', countLabel: '全部作品' },
  { label: '基准集管理', sub: '审核 · 发布 · 下架', to: '/admin/suite-reviews', count: '…', countLabel: '已有基准集' },
  { label: '举报管理', sub: '举报处理 · 隐藏作品', to: '/admin/reports', count: '…', countLabel: '已有举报' },
  { label: '用户管理', sub: '账户状态 · 管理员任免', to: '/admin/users', count: '…', countLabel: '已有账户' },
  { label: '评审分配', sub: '评审任务 · 取消', to: '/admin/review-assignments', count: '—', countLabel: '' },
  { label: '模型管理', sub: '模型注册', to: '/admin/models', count: '…', countLabel: '已注册模型' },
  { label: '运行配置', sub: 'Harness 注册', to: '/admin/harnesses', count: '…', countLabel: '已注册运行配置' },
  { label: '执行节点', sub: 'Worker 注册 · 撤销', to: '/admin/workers', count: '…', countLabel: '已注册节点' },
  { label: '平台运行', sub: '发起 · 取消', to: '/admin/controlled-runs', count: '…', countLabel: '我发起的运行' },
  { label: '审计日志', sub: '操作记录', to: '/admin/audit', count: '—', countLabel: '' },
]);

const loading = ref(true);
const failed = ref(false);

/* ---- 统一待办（GET /admin/workbench） ---- */
const workbench = ref<AdminWorkbench | null>(null);
const workbenchState = ref<'loading' | 'ok' | 'error'>('loading');

async function loadWorkbench(): Promise<void> {
  workbenchState.value = 'loading';
  try {
    workbench.value = (await adminWorkbench()) ?? null;
    workbenchState.value = 'ok';
  } catch {
    workbench.value = null;
    workbenchState.value = 'error';
  }
}

const workbenchCounters = computed(() => workbench.value ? [
  { label: '待审版本', to: '/admin/reviews', value: workbench.value.pendingVersions },
  { label: '待审基准集', to: '/admin/suite-reviews', value: workbench.value.pendingSuites },
  { label: '待审模型', to: '/admin/model-identities', value: workbench.value.pendingModels },
  { label: '未结举报', to: '/admin/reports', value: workbench.value.openReports },
] : []);

function setCount(label: string, count: string, countLabel?: string, warn = false): void {
  const d = desks.value.find((x) => x.label === label);
  if (!d) return;
  d.count = count;
  if (countLabel !== undefined) d.countLabel = countLabel;
  d.warn = warn;
}

onMounted(async () => {
  void loadWorkbench();
  const results = await Promise.allSettled([
    adminPendingReviews(),
    adminContentSubmissions({page:0,size:1}),
    adminCollections({ page: 0, size: 1 }),
    adminReports({ page: 0, size: 1 }),
    adminUsers({ page: 0, size: 1 }),
    adminWorkers(),
    listModels(),
    listHarnesses(),
    myControlledRuns({ page: 0, size: 1 }),
  ]);
  const labels = ['基准审核', '作品管理', '基准集管理', '举报管理', '用户管理', '执行节点', '模型管理', '运行配置', '平台运行'];
  const failedLabels: string[] = [];
  let firstError: unknown;
  results.forEach((r, i) => {
    const label = labels[i]!;
    if (r.status === 'rejected') {
      failed.value = true;
      setCount(label, '—');
      const e = r.reason;
      if (e instanceof ApiError && e.isForbidden) return; // 403 由守卫兜底，不必逐条提示
      failedLabels.push(label);
      firstError ??= e;
      return;
    }
    const v = r.value;
    if (Array.isArray(v)) {
      setCount(label, String(v.length));
    } else if (v && typeof v === 'object' && 'totalElements' in v) {
      setCount(label, String((v as { totalElements?: number }).totalElements ?? 0));
    } else {
      setCount(label, '—');
    }
  });
  // 多项计数同时失败（常见于服务中断）合并为一条提示，点名受影响的计数
  if (failedLabels.length) {
    toast.push('error', `${failedLabels.map((l) => `「${l}」`).join('、')}计数调取失败：${describeError(firstError)}`, firstError instanceof ApiError ? firstError.requestId : undefined);
  }
  loading.value = false;
});
</script>

<template>
  <BPage>
    <AdminLayout>
      <BPageHeader compact eyebrow="管理后台 · 概览" title="管理概览" lede="审核社区内容、管理评测配置，并查看执行状态与操作日志。" />
      <div class="notice">
        此浏览器保持登录，退出后失效。管理功能仅对管理员开放。
      </div>

      <section class="workbench" aria-label="统一待办">
        <h2>统一待办</h2>
        <p v-if="workbenchState === 'loading'" class="mono" style="font-size:var(--text-meta);color:var(--ink-3)">待办调取中…</p>
        <BEmptyPlate v-else-if="workbenchState === 'error'" title="待办加载失败">
          工作台待办调取失败，下方管理入口不受影响。<br>
          <button class="btn" @click="loadWorkbench">重试</button>
        </BEmptyPlate>
        <template v-else-if="workbench">
          <div class="wb-counters">
            <RouterLink v-for="c in workbenchCounters" :key="c.label" :to="c.to" class="wb-counter">
              <span class="n mono"><BOdometer :value="typeof c.value === 'number' ? c.value : null" /></span><span class="l">{{ c.label }}</span>
            </RouterLink>
          </div>
          <BEmptyPlate v-if="!workbench.items?.length" title="待办已清空">当前没有待处理事项。</BEmptyPlate>
          <ul v-else class="wb-items">
            <li v-for="it in workbench.items" :key="`${it.kind}:${it.id}`">
              <span class="wb-kind">{{ workbenchKindLabel(it.kind) }}</span>
              <RouterLink v-if="it.href" class="wb-title" :to="it.href">{{ it.title }}</RouterLink>
              <span v-else class="wb-title">{{ it.title }}</span>
              <span class="wb-time mono">{{ formatDateTime(it.createdAt) }}</span>
            </li>
          </ul>
        </template>
      </section>

      <BLoadingPlate v-if="loading" shape="cards" :count="4" label="正在读取管理计数" />

      <div v-else class="drawer">
        <RouterLink v-for="d in desks" :key="d.to" :to="d.to" class="admin-desk-card">
          <div class="top">
            <h3>{{ d.label }}</h3>
            <span class="count" :class="{ warn: d.warn }"><BOdometer v-if="typeof d.count === 'number'" :value="d.count" /><template v-else>{{ d.count }}</template></span>
          </div>
          <div class="sub">{{ d.sub }}</div>
          <div class="foot mono">
            <span v-if="d.countLabel">{{ d.countLabel }}</span>
            <span style="margin-left:auto">查看 →</span>
          </div>
        </RouterLink>
      </div>

      <p v-if="failed" class="mono" style="margin-top:18px;font-size:var(--text-meta);color:var(--ink-3)">
        部分计数调取失败，详见提示；页面功能不受影响。
      </p>
    </AdminLayout>
  </BPage>
</template>

<style scoped>
.wb-counter { color:inherit; text-decoration:none; }
.wb-counter:hover, .wb-counter:focus-visible { outline:2px solid var(--seal); outline-offset:2px; }
.admin-desk-card {
  display: block; text-decoration: none; color: var(--ink);
  background: var(--card); border: 1px solid var(--hairline-dark);
  padding: 18px 20px 14px; box-shadow: 2px 2px 0 rgba(34,29,19,.1);
  transition: transform .15s ease;
}
.admin-desk-card:hover { transform: translateY(-3px); box-shadow: 4px 6px 0 rgba(34,29,19,.12); }
.admin-desk-card .top { display: flex; justify-content: space-between; align-items: baseline; }
.admin-desk-card h3 { font-family: var(--serif); font-size:var(--text-emphasis); font-weight: 700; }
.admin-desk-card .count { font-family: var(--mono); font-size:var(--text-section-title); font-weight: 700; color: var(--seal); }
.admin-desk-card .count.warn { color: var(--amber); }
.admin-desk-card .sub {
  color: var(--ink-2); font-size:var(--text-small); padding: 8px 0;
  border-top: 1px solid var(--hairline); border-bottom: 1px solid var(--hairline); margin-top: 8px;
}
.admin-desk-card .foot { display: flex; padding-top: 8px; font-size:var(--text-meta); color: var(--ink-3); letter-spacing: .06em; }
.mono { font-family: var(--mono); }
.workbench { margin: 18px 0 26px; }
.workbench h2 { font-family: var(--serif); font-size: var(--text-card-title); font-weight: 700; margin-bottom: 12px; }
.wb-counters { display: flex; flex-wrap: wrap; gap: 10px; margin-bottom: 14px; }
.wb-counter {
  display: flex; align-items: baseline; gap: 8px;
  background: var(--card); border: 1px solid var(--hairline-dark);
  padding: 10px 14px; box-shadow: 2px 2px 0 rgba(34,29,19,.1);
}
.wb-counter .n { font-size: var(--text-section-title); font-weight: 700; color: var(--seal); }
.wb-counter .l { font-size: var(--text-small); color: var(--ink-2); }
.wb-items { list-style: none; margin: 0; padding: 0; border-top: 1px solid var(--hairline-dark); }
.wb-items li {
  display: flex; flex-wrap: wrap; align-items: baseline; gap: 6px 12px;
  padding: 10px 0; border-bottom: 1px solid var(--hairline);
}
.wb-kind {
  flex: none; font-size: var(--text-meta); color: var(--seal);
  border: 1px solid var(--seal); padding: 1px 6px; letter-spacing: .06em;
}
.wb-title { color: var(--ink); overflow-wrap: anywhere; }
.wb-time { margin-left: auto; font-size: var(--text-meta); color: var(--ink-3); }
</style>
