<script setup lang="ts">
/**
 * 举报（内容举报）—— GET /api/v1/me/reports 记录 + POST /api/v1/reports 新建。
 * 支持路由 query ?targetType=VERSION|SUBMISSION&targetId=… 预填（公共页/作品页的「举报」链接带参）。
 * 处理举报与隐藏内容是两项显式操作：resolve 不代表内容已删除。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError, type Page } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { describeError } from '@/lib/errors';
import { myReports } from '@/lib/api/me';
import { submitReport } from '@/lib/api/reports';
import type { ReportView } from '@/lib/types';
import { statusStamp } from '@/lib/labels';
import { formatDateTime } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import { BEmptyPlate, BIdCell, BLedgerTable, BLoadingPlate, BPage, BPageHeader, BPager, BStamp } from '@/components/bureau';

const route = useRoute();
const router = useRouter();
const toast = useToastStore();

const PAGE_SIZE = 20;
const page = computed(() => Number(route.query.page ?? 0) || 0);

function setPage(p: number): void {
  void router.push({
    name: 'me-reports',
    query: {
      ...(route.query.targetType ? { targetType: route.query.targetType } : {}),
      ...(route.query.targetId ? { targetId: route.query.targetId } : {}),
      ...(p > 0 ? { page: p } : {}),
    },
  });
}

const TARGET_LABELS: Record<string, string> = {
  VERSION: '基准版本',
  SUBMISSION: '作品',
};

/* ---- 新建举报表单（query 预填） ---- */
const targetType = ref<'VERSION' | 'SUBMISSION'>(
  route.query.targetType === 'SUBMISSION' ? 'SUBMISSION' : 'VERSION',
);
const targetId = ref(typeof route.query.targetId === 'string' ? route.query.targetId : '');
const reason = ref('');
const submitting = ref(false);
const receipt = ref<ReportView | null>(null);
const formError = ref<string | null>(null);

watch(
  () => [route.query.targetType, route.query.targetId],
  ([tt, tid]) => {
    if (tt === 'VERSION' || tt === 'SUBMISSION') targetType.value = tt;
    if (typeof tid === 'string' && tid) targetId.value = tid;
  },
);

async function submit(): Promise<void> {
  formError.value = null;
  receipt.value = null;
  if (!targetId.value.trim()) { formError.value = '请填写目标作品 ID（targetId）'; return; }
  if (!reason.value.trim()) { formError.value = '请填写举报理由'; return; }
  submitting.value = true;
  try {
    const res = await submitReport({
      targetType: targetType.value,
      targetId: targetId.value.trim(),
      reason: reason.value.trim(),
    });
    receipt.value = res ?? null;
    reason.value = '';
    toast.ok('举报已提交，可在下方查看处理进度');
    await load(true);
  } catch (e) {
    if (e instanceof ApiError && e.isConflict) {
      formError.value = '举报未受理：目标状态冲突或已举报过，请核对后重试。';
    } else if (e instanceof ApiError && e.isNotFound) {
      formError.value = '目标不存在或已下架，无法举报。';
    } else if (e instanceof ApiError && e.isFieldError) {
      formError.value = Object.values(e.fields ?? {}).join('；') || e.message;
    } else {
      toast.error(e, '举报未提交');
    }
  } finally {
    submitting.value = false;
  }
}

/* ---- 我的举报记录 ---- */
const data = ref<Page<ReportView> | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(quiet = false): Promise<void> {
  const seq = gate.next();
  if (!quiet) loading.value = true;
  error.value = null;
  try {
    const res = await myReports({ page: page.value, size: PAGE_SIZE });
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
    const err = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    if (quiet) toast.error(err);
    else { error.value = err; data.value = null; }
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}

watch(() => route.query.page, () => void load(), { immediate: true });

/** 状态注记：处理完成不等于内容已删除。 */
const RESOLUTION_NOTE = '处理举报与隐藏内容是两项显式操作，处理完成不代表内容已删除。';
</script>

<template>
  <BPage>
    <BPageHeader compact eyebrow="个人中心 · 账户与接入" title="我的举报" :lede="`对基准版本或作品提出异议。提交后可在下方查看处理结果。${RESOLUTION_NOTE}`" />

    <!-- 新建举报 -->
    <form class="form-block" style="max-width:640px;margin-bottom:36px" @submit.prevent="submit">
      <h2>新建举报</h2>
      <div class="form-field">
        <label for="rp-target-type">目标类型 · Target</label>
        <select id="rp-target-type" v-model="targetType">
          <option value="VERSION">基准版本（VERSION）</option>
          <option value="SUBMISSION">作品（SUBMISSION）</option>
        </select>
      </div>
      <div class="form-field">
        <label for="rp-target-id">目标 ID（基准版本或作品）</label>
        <input id="rp-target-id" v-model="targetId" type="text" placeholder="被举报对象的完整 ID" :disabled="submitting">
        <div class="hint">公共页与作品页的「举报」链接会自动带入目标。</div>
      </div>
      <div class="form-field">
        <label for="rp-reason">举报理由 · Reason</label>
        <textarea id="rp-reason" v-model="reason" rows="4" placeholder="请如实陈述问题所在" :disabled="submitting"></textarea>
      </div>
      <div v-if="formError" class="form-field"><div class="err">{{ formError }}</div></div>
      <button class="btn seal" type="submit" :disabled="submitting">
        {{ submitting ? '提交中…' : '提交举报' }}
      </button>

      <!-- 回执 -->
      <div v-if="receipt" class="aside-block" style="margin-top:18px;margin-bottom:0">
        <h4>举报回执</h4>
        <div class="kv"><span class="k">回执号</span><span class="v">{{ receipt.id }}</span></div>
        <div class="kv"><span class="k">目标</span><span class="v">{{ TARGET_LABELS[receipt.targetType ?? ''] ?? receipt.targetType }} · <BIdCell v-if="receipt.targetId" :id="receipt.targetId" /></span></div>
        <div class="kv"><span class="k">状态</span><span class="v">{{ statusStamp(receipt.status).text }}</span></div>
        <div class="kv"><span class="k">举报时间</span><span class="v">{{ formatDateTime(receipt.createdAt) }}</span></div>
      </div>
    </form>

    <div class="catalogue-rule">
      <span class="label">Ledger · 我的举报记录</span><div class="line"></div>
    </div>

    <!-- 加载态 -->
    <BLoadingPlate v-if="loading" />

    <!-- 错误态 -->
    <BEmptyPlate v-else-if="error" title="加载失败">
      {{ describeError(error) }}
      <template v-if="error.requestId"><br>requestId: {{ error.requestId }}</template>
      <br><br>
      <button class="btn" @click="load()">再试一次</button>
    </BEmptyPlate>

    <!-- 空态 -->
    <BEmptyPlate v-else-if="!data || data.items.length === 0" title="暂无数据">
      尚无举报记录。
    </BEmptyPlate>

    <!-- 记录表 -->
    <template v-else>
      <BLedgerTable>
        <template #head>
          <tr>
            <th>回执号</th><th>目标</th><th>理由</th><th>状态</th>
            <th>处理回执</th><th>举报时间</th><th>处理完成时间</th>
          </tr>
        </template>
        <tr v-for="r in data.items" :key="r.id">
          <td><BIdCell v-if="r.id" :id="r.id" /><template v-else>—</template></td>
          <td class="mono">
            <span class="prov">{{ TARGET_LABELS[r.targetType ?? ''] ?? r.targetType }}</span>
            <BIdCell v-if="r.targetId" :id="r.targetId" />
          </td>
          <td style="max-width:280px">{{ r.reason }}</td>
          <td>
            <BStamp :variant="statusStamp(r.status).variant" :text="statusStamp(r.status).text" />
          </td>
          <td style="max-width:240px">
            <template v-if="r.resolution">{{ r.resolution }}</template>
            <span v-else class="prov">—</span>
          </td>
          <td class="mono">{{ formatDateTime(r.createdAt) }}</td>
          <td class="mono">{{ formatDateTime(r.resolvedAt) }}</td>
        </tr>
      </BLedgerTable>
      <p class="prov" style="margin-top:10px">※ {{ RESOLUTION_NOTE }}</p>

      <template v-if="data.totalPages > 1">
        <BPager :page="page" :has-more="page + 1 < data.totalPages" :loading="loading" @update:page="setPage" />
        <p class="prov" style="text-align:center;margin-top:6px">共 {{ data.totalElements }} 条</p>
      </template>
    </template>
  </BPage>
</template>
