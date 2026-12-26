<script setup lang="ts">
/**
 * 评审分配：评审任务。
 * 指派 POST /admin/review-assignments {submissionId, reviewerId, dueAt}；
 * 取消 POST /admin/review-assignments/{id}/cancel。
 * 注意：后端未提供管理端指派总账接口，本页仅列本次会话中经此页指派的记录；
 * 既存指派可凭指派号取消。获指派者在「评审工作台」见其任务。
 */
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { ApiError } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { adminAssignReview, adminCancelAssignment, adminUsers } from '@/lib/api/admin';
import type { AssignmentView, UserView } from '@/lib/types';
import { statusStamp } from '@/lib/labels';
import { formatDateTime, shortId } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import { BDialog, BEmptyPlate, BIdCell, BLedgerTable, BPage, BPageHeader, BStamp } from '@/components/bureau';
import AdminLayout from './AdminLayout.vue';

const toast = useToastStore();

/* ---- 评审人候选（从用户管理记录拉取，排除已禁用） ---- */
const users = ref<UserView[]>([]);
const usersError = ref<ApiError | null>(null);
const usersGate = createRequestGate();
onUnmounted(() => usersGate.invalidate());

async function loadUsers(): Promise<void> {
  const seq = usersGate.next();
  usersError.value = null;
  try {
    const res = await adminUsers({ page: 0, size: 100 });
    if (!usersGate.isCurrent(seq)) return;
    users.value = (res?.items ?? []).filter((u) => !u.disabled);
  } catch (e) {
    if (!usersGate.isCurrent(seq)) return;
    usersError.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '网络不可达');
    users.value = [];
  }
}

onMounted(() => void loadUsers());

/* ---- 指派表单 ---- */
const submissionId = ref('');
const reviewerId = ref('');
const dueAtLocal = ref('');
const assignBusy = ref(false);
const assignErr = ref('');

const dueMin = computed(() => {
  const d = new Date(Date.now() + 3600_000);
  return toLocalInput(d);
});
const dueMax = computed(() => toLocalInput(new Date(Date.now() + 90 * 86400_000)));

function toLocalInput(d: Date): string {
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`;
}

function validate(): string {
  if (!submissionId.value.trim()) return '请填写作品 ID。';
  if (!reviewerId.value) return '请选择评审人。';
  if (!dueAtLocal.value) return '请选择截止日期。';
  const due = new Date(dueAtLocal.value);
  if (Number.isNaN(due.getTime())) return '截止日期无法识读。';
  if (due.getTime() <= Date.now()) return '截止日期须在今后。';
  if (due.getTime() > Date.now() + 90 * 86400_000) return '截止日期须在九十日之内。';
  return '';
}

/** 本次会话经此页指派的记录（后端无管理端总账接口，见页首说明）。 */
const assigned = ref<AssignmentView[]>([]);

async function submitAssign(): Promise<void> {
  if (assignBusy.value) return;
  assignErr.value = validate();
  if (assignErr.value) return;
  assignBusy.value = true;
  try {
    const view = await adminAssignReview({
      submissionId: submissionId.value.trim(),
      reviewerId: reviewerId.value,
      dueAt: new Date(dueAtLocal.value).toISOString(),
    });
    if (view) assigned.value.unshift(view);
    toast.ok('已指派。获指派者可评分及核查引用，不能自评。');
    submissionId.value = '';
    reviewerId.value = '';
    dueAtLocal.value = '';
  } catch (e) {
    toast.error(e, '指派失败');
  } finally {
    assignBusy.value = false;
  }
}

/* ---- 取消（列表行或凭号） ---- */
const cancelId = ref('');
const cancelling = ref<string | null>(null); // 待确认的指派 id
const cancelBusy = ref(false);

function askCancel(id: string): void {
  cancelling.value = id;
}

function askCancelById(): void {
  if (!cancelId.value.trim()) {
    toast.error(new Error('请填写拟取消的指派号。'));
    return;
  }
  cancelling.value = cancelId.value.trim();
}

async function submitCancel(): Promise<void> {
  const id = cancelling.value;
  if (!id || cancelBusy.value) return;
  cancelBusy.value = true;
  try {
    await adminCancelAssignment(id);
    toast.ok('指派已取消。');
    assigned.value = assigned.value.map((a) => (a.id === id ? { ...a, status: 'CANCELLED' } : a));
    cancelling.value = null;
    cancelId.value = '';
  } catch (e) {
    toast.error(e, '取消失败');
  } finally {
    cancelBusy.value = false;
  }
}

function reviewerLabel(id: string | undefined): string {
  const u = users.value.find((x) => x.id === id);
  return u?.login ?? shortId(id);
}
</script>

<template>
  <BPage>
    <AdminLayout>
      <BPageHeader compact eyebrow="管理后台 · 评审分配" title="评审任务" />

      <div class="notice">
        获指派者可对作品评分及核查引用，不能自评（作者本人不可被指派）。后端暂无管理端指派总账接口：
        本页仅列本次会话经此页指派的记录；既存指派可凭指派号取消。
      </div>

      <!-- 指派表单 -->
      <div class="form-block" style="max-width:520px">
        <h2>分配评审</h2>
        <div class="form-field">
          <label>作品 ID</label>
          <input v-model="submissionId" placeholder="拟评审作品的 ID" style="width:100%">
        </div>
        <div class="form-field">
          <label>评审人</label>
          <select v-model="reviewerId" style="width:100%">
            <option value="" disabled>请选择已有账户</option>
            <option v-for="u in users" :key="u.id" :value="u.id">
              {{ u.login }}（{{ u.role === 'SUPER_ADMIN' ? '超级管理员' : u.role === 'ADMIN' ? '管理员' : '用户' }}）
            </option>
          </select>
          <div v-if="usersError" class="err">候选账户调取失败：{{ usersError.message }}</div>
        </div>
        <div class="form-field">
          <label>截止日期</label>
          <input v-model="dueAtLocal" type="datetime-local" :min="dueMin" :max="dueMax" style="width:100%">
          <div class="hint">须在今后九十日之内（服务端校验）。</div>
        </div>
        <div v-if="assignErr" class="form-field"><span class="err">{{ assignErr }}</span></div>
        <button class="btn seal" :disabled="assignBusy" @click="submitAssign">
          {{ assignBusy ? '提交中…' : '指派' }}
        </button>
      </div>

      <!-- 本次会话指派记录 -->
      <div class="catalogue-rule">
        <span class="label">Assigned · 本次会话指派录</span><div class="line"></div>
      </div>

      <BEmptyPlate v-if="assigned.length === 0" title="暂无数据" detail="本次会话尚未经此页指派；既存指派可凭号取消。" />

      <BLedgerTable v-else>
        <template #head>
          <tr><th>指派号</th><th>作品</th><th>评审人</th><th>截止</th><th>状态</th><th></th></tr>
        </template>
        <tr v-for="a in assigned" :key="a.id">
          <td class="mono" style="font-size:var(--text-meta)"><BIdCell v-if="a.id" :id="a.id" :short="false" /></td>
          <td>
            <RouterLink
              :to="{ name: 'submission-detail', params: { id: a.submissionId } }"
              class="mono"
              style="font-size:var(--text-meta);color:var(--seal)"
            >{{ shortId(a.submissionId) }}</RouterLink>
          </td>
          <td>{{ reviewerLabel(a.reviewerId) }}</td>
          <td class="mono" style="font-size:var(--text-meta)">{{ formatDateTime(a.dueAt) }}</td>
          <td><BStamp :variant="statusStamp(a.status).variant">{{ statusStamp(a.status).text }}</BStamp></td>
          <td>
            <button
              v-if="a.status === 'ASSIGNED'"
              class="btn sm"
              @click="askCancel(a.id!)"
            >取消</button>
          </td>
        </tr>
      </BLedgerTable>

      <!-- 凭号取消 -->
      <div class="aside-block" style="max-width:560px;margin-top:24px">
        <h4>凭号取消</h4>
        <div style="display:flex;gap:8px;padding-top:10px">
          <input v-model="cancelId" placeholder="指派号" class="mono" style="flex:1;border:1px solid var(--hairline-dark);background:var(--paper);padding:7px 10px;font-size:var(--text-small);color:var(--ink)">
          <button class="btn" @click="askCancelById">取消…</button>
        </div>
      </div>

      <!-- 取消确认 -->
      <BDialog v-if="cancelling" danger title="取消指派" @close="cancelling = null">
        <p>即将取消指派 <code>{{ cancelling }}</code>。取消后该评审人不再因此指派获得评审权限。</p>
        <template #foot>
          <button class="btn" @click="cancelling = null">取消</button>
          <button class="btn seal" :disabled="cancelBusy" @click="submitCancel">
            {{ cancelBusy ? '提交中…' : '确认取消' }}
          </button>
        </template>
      </BDialog>
    </AdminLayout>
  </BPage>
</template>
