<script setup lang="ts">
/**
 * 执行节点：Worker 注册 / 撤销。
 * GET/POST /admin/workers，DELETE /admin/workers/{id}。
 * 新建回执中的 token 只在本次响应出现一次——「立录」面板展示，须复制确认后方可关闭；
 * 关闭或刷新后永不再见。在线判定沿用服务端口径：enabled 且 lastSeenAt 在 90 秒内。
 */
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { ApiError } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { adminRegisterWorker, adminRevokeWorker, adminWorkers } from '@/lib/api/admin';
import type { WorkerCredential, WorkerView } from '@/lib/types';
import { formatDateTime, shortId } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import { BDialog, BEmptyPlate, BErrorPlate, BLedgerTable, BLoadingPlate, BPage, BPageHeader, BStamp } from '@/components/bureau';
import AdminLayout from './AdminLayout.vue';

const toast = useToastStore();

const items = ref<WorkerView[]>([]);
const loading = ref(true);
const error = ref<ApiError | null>(null);
/** 用于在线判定的当前时刻，每 15 秒校一次 */
const now = ref(Date.now());
let clock: ReturnType<typeof setInterval> | null = null;
const gate = createRequestGate();

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await adminWorkers();
    if (!gate.isCurrent(seq)) return;
    items.value = res ?? [];
  } catch (e) {
    if (!gate.isCurrent(seq)) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    items.value = [];
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}

onMounted(() => {
  void load();
  clock = setInterval(() => { now.value = Date.now(); }, 15000);
});
onUnmounted(() => { gate.invalidate(); if (clock) clearInterval(clock); });

function isOnline(w: WorkerView): boolean {
  if (!w.enabled || !w.lastSeenAt) return false;
  const t = new Date(w.lastSeenAt).getTime();
  return !Number.isNaN(t) && now.value - t < 90_000;
}

const onlineCount = computed(() => items.value.filter(isOnline).length);

/* ---- 注册表单 ---- */
const name = ref('');
const profile = ref<'PYTHON_312_V1' | 'NODE_22_V1'>('PYTHON_312_V1');
const registerBusy = ref(false);
const formErr = ref('');

/** 一次性立录面板：token 只在此出现，关闭即焚。 */
const credential = ref<WorkerCredential | null>(null);
const copied = ref(false);

async function submitRegister(): Promise<void> {
  if (registerBusy.value) return;
  if (!name.value.trim() || name.value.trim().length > 100) {
    formErr.value = '节点名必填，至多 100 字符。';
    return;
  }
  formErr.value = '';
  registerBusy.value = true;
  try {
    const cred = await adminRegisterWorker({ name: name.value.trim(), profile: profile.value });
    credential.value = cred ?? null;
    copied.value = false;
    name.value = '';
    await load();
  } catch (e) {
    toast.error(e, '注册失败');
  } finally {
    registerBusy.value = false;
  }
}

async function copyToken(): Promise<void> {
  const token = credential.value?.token;
  if (!token) return;
  try {
    await navigator.clipboard.writeText(token);
    copied.value = true;
    toast.ok('已复制令牌。');
  } catch {
    toast.error(new Error('剪贴板不可用，请手动复制令牌。'));
  }
}

function closeCredential(): void {
  if (!copied.value) {
    toast.error(new Error('令牌只显示一次，请先复制保存再关闭。'));
    return;
  }
  credential.value = null;
}

/* ---- 撤销 ---- */
const revoking = ref<WorkerView | null>(null);
const revokeAck = ref(false);
const revokeBusy = ref(false);

function openRevoke(w: WorkerView): void {
  revoking.value = w;
  revokeAck.value = false;
}

async function submitRevoke(): Promise<void> {
  const w = revoking.value;
  if (!w?.id || revokeBusy.value) return;
  if (!revokeAck.value) {
    toast.error(new Error('请先勾选确认。'));
    return;
  }
  revokeBusy.value = true;
  try {
    await adminRevokeWorker(w.id);
    toast.ok(`节点「${w.name}」已撤销，其令牌即刻失效。`);
    revoking.value = null;
    await load();
  } catch (e) {
    toast.error(e, '撤销失败');
  } finally {
    revokeBusy.value = false;
  }
}
</script>

<template>
  <BPage>
    <AdminLayout>
      <BPageHeader compact eyebrow="管理后台 · 执行节点" title="执行节点" />

      <div class="notice">
        节点凭令牌认领任务（/internal/worker/* 为节点专用，不作浏览器 API）。令牌只在注册回执中出现一次，
        服务端仅存其哈希；遗失须撤销重注。撤销即刻失效。
      </div>

      <!-- 注册表单 -->
      <div class="form-block" style="max-width:520px">
        <h2>注册节点</h2>
        <div class="form-field">
          <label>节点名 · name</label>
          <input v-model="name" placeholder="如 sandbox-01" style="width:100%">
        </div>
        <div class="form-field">
          <label>档位 · profile</label>
          <select v-model="profile" style="width:100%">
            <option value="PYTHON_312_V1">PYTHON_312_V1 · Python 3.12（入口 main.py）</option>
            <option value="NODE_22_V1">NODE_22_V1 · Node 22（入口 main.mjs）</option>
          </select>
        </div>
        <div v-if="formErr" class="form-field"><span class="err">{{ formErr }}</span></div>
        <button class="btn seal" :disabled="registerBusy" @click="submitRegister">
          {{ registerBusy ? '提交中…' : '注册' }}
        </button>
      </div>

      <div class="catalogue-rule">
        <span class="label">Registry · 已有节点（在线 {{ onlineCount }} / {{ items.length }}）</span><div class="line"></div>
      </div>

      <BLoadingPlate v-if="loading" />

      <BErrorPlate v-else-if="error" :error="error" @retry="load" />

      <BEmptyPlate v-else-if="items.length === 0" title="暂无数据">
        尚无执行节点。代码任务可先行排队，待节点上线后认领执行。
      </BEmptyPlate>

      <BLedgerTable v-else>
        <template #head>
          <tr><th>节点</th><th>档位</th><th>令牌状态</th><th>近况</th><th>在线</th><th></th></tr>
        </template>
        <tr v-for="w in items" :key="w.id">
          <td>
            <b>{{ w.name }}</b><br>
            <span class="mono" style="font-size:var(--text-meta);color:var(--ink-3)">{{ shortId(w.id) }}</span>
          </td>
          <td class="mono" style="font-size:var(--text-meta)">{{ w.profile }}</td>
          <td><BStamp :variant="w.enabled ? 'ok' : 'draft'">{{ w.enabled ? '在用' : '已撤销' }}</BStamp></td>
          <td class="mono" style="font-size:var(--text-meta)">{{ w.lastSeenAt ? formatDateTime(w.lastSeenAt) : '尚未连接' }}</td>
          <td>
            <span v-if="isOnline(w)" class="mono" style="font-size:var(--text-meta);color:var(--olive)">● 在线</span>
            <span v-else class="mono" style="font-size:var(--text-meta);color:var(--ink-3)">○ 离线</span>
          </td>
          <td>
            <button
              v-if="w.enabled"
              class="btn sm"
              @click="openRevoke(w)"
            >撤销</button>
          </td>
        </tr>
      </BLedgerTable>

      <!-- 立录面板：token 一次性展示 -->
      <BDialog v-if="credential" title="保存节点令牌" @close="closeCredential">
        <div class="notice seal">
          <b>令牌只显示一次。</b>关闭或刷新后无法再次查看，请先复制保存。
        </div>
        <div class="aside-block" style="margin-bottom:14px">
          <div class="kv"><span class="k">节点</span><span class="v">{{ credential.name }}</span></div>
          <div class="kv"><span class="k">档位</span><span class="v">{{ credential.profile }}</span></div>
          <div class="kv"><span class="k">ID</span><span class="v">{{ credential.id }}</span></div>
        </div>
        <div class="form-field">
          <label>令牌 · token</label>
          <code class="token-slip">{{ credential.token }}</code>
        </div>
        <template #foot>
          <button class="btn" @click="copyToken">{{ copied ? '已复制 ✓' : '复制令牌' }}</button>
          <button class="btn seal" :disabled="!copied" @click="closeCredential">关闭（请先复制）</button>
        </template>
      </BDialog>

      <!-- 撤销确认 -->
      <BDialog v-if="revoking" danger title="撤销节点" @close="revoking = null">
        <div class="notice seal">
          撤销节点「<b>{{ revoking.name }}</b>」后，其令牌即刻失效，无法认领任务。操作将保存在审计日志中。
        </div>
        <label style="display:flex;gap:8px;align-items:flex-start;font-size:var(--text-small);color:var(--ink-2);cursor:pointer">
          <input v-model="revokeAck" type="checkbox" style="margin-top:3px">
          我已知晓：撤销即刻生效，令牌不可恢复。
        </label>
        <template #foot>
          <button class="btn" @click="revoking = null">取消</button>
          <button class="btn seal" :disabled="revokeBusy || !revokeAck" @click="submitRevoke">
            {{ revokeBusy ? '提交中…' : '确认撤销' }}
          </button>
        </template>
      </BDialog>
    </AdminLayout>
  </BPage>
</template>

<style scoped>
.token-slip {
  display: block; word-break: break-all; user-select: all;
  background: var(--paper-2); border: 1px dashed var(--hairline-dark);
  padding: 10px 12px; font-size:var(--text-small); color: var(--ink);
}
</style>
