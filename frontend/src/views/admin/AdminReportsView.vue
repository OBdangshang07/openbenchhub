<script setup lang="ts">
/**
 * 举报管理：举报记录（GET /admin/reports，分页）。
 * 处理完成 POST /admin/reports/{id}/resolve（status=RESOLVED/DISMISSED + note）。
 * 显著提示：处理完成不会自动删除/隐藏被举报内容；隐藏作品是另一项显式操作
 * （POST /admin/submissions/{id}/hide，note 必填），本页对 SUBMISSION 目标提供入口。
 */
import { onMounted, onUnmounted, ref, computed, nextTick, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError, type Page } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { adminHideSubmission, adminReports, adminResolveReport } from '@/lib/api/admin';
import type { ReportView } from '@/lib/types';
import { statusStamp } from '@/lib/labels';
import { formatDateTime, shortId } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import { BCopyButton, BDialog, BEmptyPlate, BErrorPlate, BIdCell, BLedgerTable, BLoadingPlate, BPage, BPageHeader, BPager, BStamp } from '@/components/bureau';
import AdminLayout from './AdminLayout.vue';
import { nextWorkbenchTodo, workbenchKindLabel } from './workbench-next';
import type { WorkbenchItem } from '@/lib/api/pending';

const toast = useToastStore();

/* ---- 下一项待办：处理完成后重读工作台，用户点击才跳转 ---- */
const nextItem = ref<WorkbenchItem | null>(null);
const todoCleared = ref(false);
async function offerNextTodo(doneId: string): Promise<void> {
  nextItem.value = null; todoCleared.value = false;
  const next = await nextWorkbenchTodo(doneId);
  if (next === undefined) return; // 工作台接口不可用，静默降级
  if (next) nextItem.value = next;
  else todoCleared.value = true;
}

const data = ref<Page<ReportView> | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const page = ref(0);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await adminReports({ page: page.value, size: 20 });
    if (!gate.isCurrent(seq)) return;
    data.value = {
      items: res?.items ?? [],
      page: res?.page ?? 0,
      size: res?.size ?? 20,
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

onMounted(() => void load());

/* 工作台深链：?report=<id> 定位并高亮对应举报 */
const route = useRoute();
const router = useRouter();
const focusId = computed(() => (typeof route.query.report === 'string' ? route.query.report : ''));
function clearFocus(): void {
  void router.replace({ query: { ...route.query, report: undefined } });
}
watch([() => data.value?.items, focusId], async () => {
  if (!focusId.value) return;
  await nextTick();
  document.getElementById(`report-${focusId.value}`)?.scrollIntoView({ block: 'center' });
});

function goto(p: number): void {
  page.value = p;
  void load();
}

const TARGET_LABELS: Record<string, string> = { VERSION: '基准版本', SUBMISSION: '作品' };

/* ---- 处理完成 ---- */
const resolving = ref<ReportView | null>(null);
const resolution = ref<'RESOLVED' | 'DISMISSED'>('RESOLVED');
const resolveNote = ref('');
const resolveBusy = ref(false);

function openResolve(r: ReportView): void {
  resolving.value = r;
  resolution.value = 'RESOLVED';
  resolveNote.value = '';
}

async function submitResolve(): Promise<void> {
  const r = resolving.value;
  if (!r?.id || resolveBusy.value) return;
  if (!resolveNote.value.trim()) {
    toast.error(new Error('处理完成必须填写备注。'));
    return;
  }
  resolveBusy.value = true;
  try {
    await adminResolveReport(r.id, { status: resolution.value, note: resolveNote.value.trim() });
    toast.ok(resolution.value === 'RESOLVED' ? '已处理。注意：被举报内容未被隐藏。' : '已驳回该举报。');
    resolving.value = null;
    await load();
    await offerNextTodo(r.id);
  } catch (e) {
    toast.error(e, '处理完成失败');
  } finally {
    resolveBusy.value = false;
  }
}

/* ---- 隐藏作品（显式操作，独立于处理完成） ---- */
const hiding = ref<ReportView | null>(null);
const hideNote = ref('');
const hideAck = ref(false);
const hideBusy = ref(false);

function openHide(r: ReportView): void {
  hiding.value = r;
  hideNote.value = '';
  hideAck.value = false;
}

async function submitHide(): Promise<void> {
  const r = hiding.value;
  if (!r?.targetId || hideBusy.value) return;
  if (!hideNote.value.trim()) {
    toast.error(new Error('隐藏必须填写备注，入审计日志。'));
    return;
  }
  if (!hideAck.value) {
    toast.error(new Error('请先勾选确认。'));
    return;
  }
  hideBusy.value = true;
  try {
    await adminHideSubmission(r.targetId, { note: hideNote.value.trim() });
    toast.ok('该作品已隐藏，公开页与预览即刻不可见。');
    hiding.value = null;
  } catch (e) {
    toast.error(e, '隐藏失败');
  } finally {
    hideBusy.value = false;
  }
}
</script>

<template>
  <BPage>
    <AdminLayout>
      <BPageHeader compact eyebrow="管理后台 · 举报管理" title="举报记录" />

      <div class="notice seal">
        <b>处理完成 ≠ 隐藏。</b>「处理完成 / 驳回」仅结此举报，<b>不会</b>自动删除或隐藏被举报内容；
        如需隐藏作品，须另行执行「隐藏作品」显式操作。版本类内容的下架请前往基准审核。
      </div>

      <div v-if="nextItem" class="notice next-todo">
        <span>已结一项举报，下一项待办：【{{ workbenchKindLabel(nextItem.kind) }}】</span>
        <RouterLink v-if="nextItem.href" class="btn seal sm" :to="nextItem.href">处理下一项：{{ nextItem.title }}</RouterLink>
        <button class="linklike" type="button" @click="nextItem=null">稍后</button>
      </div>
      <p v-else-if="todoCleared" class="notice">待办已清空，没有更多待处理事项。</p>

      <BLoadingPlate v-if="loading" />

      <p v-if="focusId" class="notice">正在定位工作台指定举报；不在本页时可翻页查找。<button class="linklike" @click="clearFocus">清除定位</button></p>

      <BErrorPlate v-else-if="error" :error="error" @retry="load" />

      <BEmptyPlate v-else-if="!data || data.items.length === 0" title="暂无数据">暂无举报记录。</BEmptyPlate>

      <template v-else>
        <BLedgerTable>
          <template #head>
            <tr><th>举报</th><th>对象</th><th>缘由</th><th>举报于</th><th>状态</th><th></th></tr>
          </template>
          <tr v-for="r in data.items" :key="r.id" :id="`report-${r.id}`" :class="{ 'focus-row': r.id === focusId }">
            <td class="mono" style="font-size:var(--text-meta)"><BIdCell v-if="r.id" :id="r.id" /><template v-else>—</template></td>
            <td class="mono" style="font-size:var(--text-meta)">
              {{ TARGET_LABELS[r.targetType ?? ''] ?? r.targetType }}<br>
              <template v-if="r.targetId">
                <RouterLink
                  v-if="r.targetType === 'SUBMISSION' || r.targetType === 'VERSION'"
                  :to="{ path: r.targetType === 'SUBMISSION' ? '/admin/submissions' : '/admin/reviews', query: { id: r.targetId } }"
                  style="color:var(--seal)"
                >{{ shortId(r.targetId) }}</RouterLink>
                <span v-else>{{ shortId(r.targetId) }}</span>
                <BCopyButton :text="r.targetId" label="复制完整 ID" />
              </template>
            </td>
            <td style="max-width:280px">{{ r.reason }}</td>
            <td class="mono" style="font-size:var(--text-meta)">{{ formatDateTime(r.createdAt) }}</td>
            <td>
              <BStamp :variant="statusStamp(r.status).variant">{{ statusStamp(r.status).text }}</BStamp>
              <div v-if="r.resolution" class="mono" style="font-size:var(--text-meta);color:var(--ink-3);margin-top:4px;max-width:180px">{{ r.resolution }}</div>
            </td>
            <td style="white-space:nowrap">
              <template v-if="r.status === 'OPEN'">
                <button class="btn seal sm" style="margin-right:6px" @click="openResolve(r)">处理完成</button>
                <button
                  v-if="r.targetType === 'SUBMISSION'"
                  class="btn sm"
                  @click="openHide(r)"
                >隐藏作品</button>
              </template>
            </td>
          </tr>
        </BLedgerTable>

        <template v-if="data.totalPages > 1">
          <BPager :page="data.page" :has-more="data.page + 1 < data.totalPages" :loading="loading" @update:page="goto" />
          <p class="prov" style="text-align:center;margin-top:6px">共 {{ data.totalElements }} 条</p>
        </template>
      </template>

      <!-- 处理完成对话框 -->
      <BDialog v-if="resolving" title="处理完成举报" @close="resolving = null">
        <div class="aside-block" style="margin-bottom:14px">
          <div class="kv"><span class="k">对象</span><span class="v">{{ TARGET_LABELS[resolving.targetType ?? ''] ?? resolving.targetType }} · <BIdCell v-if="resolving.targetId" :id="resolving.targetId" /></span></div>
          <div class="kv"><span class="k">缘由</span><span class="v" style="white-space:normal">{{ resolving.reason }}</span></div>
        </div>
        <div class="notice" style="margin-bottom:14px">
          此操作仅结此举报，不会删除或隐藏被举报内容；隐藏须另行操作。
        </div>
        <div class="form-field">
          <label>批断</label>
          <div class="drawer-filters" style="margin-bottom:0">
            <button class="tab-chip" :class="{ active: resolution === 'RESOLVED' }" @click="resolution = 'RESOLVED'">处理完成 · 属实处理</button>
            <button class="tab-chip" :class="{ active: resolution === 'DISMISSED' }" @click="resolution = 'DISMISSED'">驳回 · 不予处理</button>
          </div>
        </div>
        <div class="form-field">
          <label>备注（必填）</label>
          <textarea v-model="resolveNote" rows="3" placeholder="处理完成备注将示于举报人" style="width:100%"></textarea>
        </div>
        <template #foot>
          <button class="btn" @click="resolving = null">取消</button>
          <button class="btn seal" :disabled="resolveBusy" @click="submitResolve">
            {{ resolveBusy ? '提交中…' : '处理完成' }}
          </button>
        </template>
      </BDialog>

      <!-- 隐藏作品对话框 -->
      <BDialog v-if="hiding" danger title="隐藏作品" @close="hiding = null">
        <div class="notice seal">
          隐藏作品 <code>{{ hiding.targetId }}</code> 为显式操作：作品即刻从公开页与预览移除（预览返回 404），
          操作和备注将保存在审计日志中。隐藏不替代处理完成，举报仍须另行处理完成。
        </div>
        <div class="form-field">
          <label>备注（必填）</label>
          <textarea v-model="hideNote" rows="3" placeholder="隐藏缘由" style="width:100%"></textarea>
        </div>
        <label style="display:flex;gap:8px;align-items:flex-start;font-size:var(--text-small);color:var(--ink-2);cursor:pointer">
          <input v-model="hideAck" type="checkbox" style="margin-top:3px">
          我已知晓：隐藏即刻生效，且与举报处理完成是两项独立操作。
        </label>
        <template #foot>
          <button class="btn" @click="hiding = null">取消</button>
          <button class="btn seal" :disabled="hideBusy || !hideAck" @click="submitHide">
            {{ hideBusy ? '提交中…' : '确认隐藏' }}
          </button>
        </template>
      </BDialog>
    </AdminLayout>
  </BPage>
</template>

<style scoped>
.next-todo { display: flex; flex-wrap: wrap; gap: 8px 12px; align-items: center; }
.focus-row { outline: 2px solid var(--seal); outline-offset: -2px; }
</style>
