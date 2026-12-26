<script setup lang="ts">
/**
 * 用户管理：账户记录（GET /admin/users，分页）。
 * 禁用/启用 POST /admin/users/{id}/disable {disabled,note}——note 必填，入审计日志。
 * 管理员账户不显示禁用按钮：接口本身拒绝，前端亦不提供入口。
 */
import { onMounted, onUnmounted, ref } from 'vue';
import { ApiError, type Page } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { adminDisableUser, adminSetUserRole, adminUsers } from '@/lib/api/admin';
import type { UserView } from '@/lib/types';
import { useToastStore } from '@/stores/toast';
import { useAuthStore } from '@/stores/auth';
import { BDialog, BEmptyPlate, BErrorPlate, BLedgerTable, BLoadingPlate, BPage, BPageHeader, BPager, BStamp } from '@/components/bureau';
import AdminLayout from './AdminLayout.vue';

const toast = useToastStore();
const auth = useAuthStore();
const query = ref('');
const activeQuery = ref('');
function search(): void { activeQuery.value = query.value.trim(); page.value = 0; void load(); }

const data = ref<Page<UserView> | null>(null);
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
    const res = await adminUsers({ page: page.value, size: 20, q: activeQuery.value });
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

function goto(p: number): void {
  page.value = p;
  void load();
}

/* ---- 禁用 / 启用 ---- */
const editing = ref<UserView | null>(null);
/** true = 禁用，false = 启用 */
const targetDisabled = ref(true);
const note = ref('');
const busy = ref(false);
const roleEditing = ref<UserView | null>(null);
function openRole(u: UserView): void { roleEditing.value = u; note.value = ''; }
async function submitRole(): Promise<void> {
  const u = roleEditing.value;
  if (!u?.id || busy.value || !note.value.trim() || (u.role !== 'ADMIN' && u.role !== 'USER')) return;
  busy.value = true;
  try {
    await adminSetUserRole(u.id, { role: u.role === 'USER' ? 'ADMIN' : 'USER', expectedRole: u.role, note: note.value.trim() });
    toast.ok(u.role === 'USER' ? '已任命为管理员，对方重新登录后生效。' : '已取消管理员身份，对方的旧登录和 Agent 授权已失效。');
    roleEditing.value = null;
    await load();
  } catch (e) { toast.error(e, '角色变更失败'); }
  finally { busy.value = false; }
}

function openToggle(u: UserView): void {
  editing.value = u;
  targetDisabled.value = !u.disabled;
  note.value = '';
}

async function submitToggle(): Promise<void> {
  const u = editing.value;
  if (!u?.id || busy.value) return;
  if (!note.value.trim()) {
    toast.error(new Error('备注必填，将入审计日志。'));
    return;
  }
  busy.value = true;
  try {
    await adminDisableUser(u.id, { disabled: targetDisabled.value, note: note.value.trim() });
    toast.ok(targetDisabled.value
      ? `账户 ${u.login} 已禁用，其全部会话即刻取消。`
      : `账户 ${u.login} 已启用。`);
    editing.value = null;
    await load();
  } catch (e) {
    toast.error(e, '操作失败');
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <BPage>
    <AdminLayout>
      <BPageHeader compact eyebrow="管理后台 · 用户管理" title="用户管理" />

      <div class="notice">
        <template v-if="auth.isSuperAdmin">可任命或取消管理员。角色变更后，对方需要重新登录，原 Agent 授权也会失效。超级管理员身份不可在此更改。</template>
        <template v-else>可管理普通用户的账户状态；管理员的任命与取消由超级管理员操作。</template>
      </div>

      <form class="user-search" @submit.prevent="search">
        <input v-model="query" aria-label="搜索用户" maxlength="100" placeholder="搜索账号 ID、显示名或用户编号">
        <button class="btn" type="submit">搜索</button>
        <button v-if="query || activeQuery" class="btn" type="button" @click="query = ''; search()">清空</button>
      </form>

      <BLoadingPlate v-if="loading" />

      <BErrorPlate v-else-if="error" :error="error" @retry="load" />

      <BEmptyPlate v-else-if="!data || data.items.length === 0" title="未找到用户">请尝试其他账号 ID 或显示名。</BEmptyPlate>

      <template v-else>
        <BLedgerTable>
          <template #head>
            <tr><th>账户</th><th>角色</th><th>状态</th><th></th></tr>
          </template>
          <tr v-for="u in data.items" :key="u.id">
            <td>
              <b>{{ u.displayName || u.login }}</b> <span class="mono" style="font-size:var(--text-meta);color:var(--ink-3)">@{{ u.login }}</span><br>
              <span class="mono" style="font-size:var(--text-meta);color:var(--ink-3)">{{ u.id }}</span>
            </td>
            <td>
              <BStamp v-if="u.role === 'SUPER_ADMIN'" variant="sealed">超级管理员</BStamp>
              <BStamp v-else-if="u.role === 'ADMIN'" variant="sealed">管理员</BStamp>
              <span v-else>普通用户</span>
            </td>
            <td>
              <BStamp :variant="u.disabled ? 'draft' : 'ok'">{{ u.disabled ? '已禁用' : '正常' }}</BStamp>
            </td>
            <td>
              <div class="user-actions">
              <button v-if="auth.isSuperAdmin && u.role !== 'SUPER_ADMIN' && !u.disabled" class="btn sm" @click="openRole(u)">{{ u.role === 'ADMIN' ? '取消管理员' : '任命管理员' }}</button>
              <button
                v-if="u.role === 'USER'"
                class="btn sm"
                :class="{ seal: !u.disabled }"
                @click="openToggle(u)"
              >{{ u.disabled ? '启用' : '禁用' }}</button>
              <span v-else style="font-size:var(--text-meta);color:var(--ink-3)">{{ u.role === 'SUPER_ADMIN' ? '受保护账户' : '取消管理员后可禁用' }}</span>
              </div>
            </td>
          </tr>
        </BLedgerTable>

        <template v-if="data.totalPages > 1">
          <BPager :page="data.page" :has-more="data.page + 1 < data.totalPages" :loading="loading" @update:page="goto" />
          <p class="prov" style="text-align:center;margin-top:6px">共 {{ data.totalElements }} 户</p>
        </template>
      </template>

      <!-- 禁用/启用对话框 -->
      <BDialog
        v-if="editing"
        :busy="busy"
        :danger="targetDisabled"
        :title="targetDisabled ? `禁用账户 · ${editing.login}` : `启用账户 · ${editing.login}`"
        @close="editing = null"
      >
        <div v-if="targetDisabled" class="notice seal">
          禁用后，该账户所有登录状态立即失效，无法再登录或调用接口。操作和备注将保存在审计日志中。
        </div>
        <div v-else class="notice olive">
          启用后，该账户可重新登录。操作和备注将保存在审计日志中。
        </div>
        <div class="form-field">
          <label>备注（必填）</label>
          <textarea v-model="note" rows="3" maxlength="2000" placeholder="禁用 / 启用缘由" style="width:100%"></textarea>
        </div>
        <template #foot>
          <button class="btn" :disabled="busy" @click="editing = null">取消</button>
          <button class="btn seal" :disabled="busy || !note.trim()" @click="submitToggle">
            {{ busy ? '提交中…' : targetDisabled ? '确认禁用' : '确认启用' }}
          </button>
        </template>
      </BDialog>
      <BDialog v-if="roleEditing" :busy="busy" :danger="roleEditing.role === 'ADMIN'" :title="roleEditing.role === 'ADMIN' ? '取消管理员' : '任命管理员'" @close="roleEditing = null">
        <p>目标账户：<b>{{ roleEditing.displayName || roleEditing.login }}</b>（@{{ roleEditing.login }}）</p>
        <div class="notice" style="margin-top:16px">
          {{ roleEditing.role === 'ADMIN' ? '取消后恢复为普通用户，立即失去管理权限，已发布的基准和作品会保留。' : '任命后可审核基准、管理作品与普通用户，但不能任免管理员。' }}
          对方的全部登录和 Agent 授权将失效，需重新登录或授权。
        </div>
        <div class="form-field"><label for="role-note">操作原因（必填）</label><textarea id="role-note" v-model="note" rows="3" maxlength="2000" placeholder="简要说明原因，便于日后查询" style="width:100%"></textarea></div>
        <template #foot><button class="btn" :disabled="busy" @click="roleEditing = null">取消</button><button class="btn seal" :disabled="busy || !note.trim()" @click="submitRole">{{ busy ? '提交中…' : roleEditing.role === 'ADMIN' ? '确认取消管理员' : '确认任命' }}</button></template>
      </BDialog>
    </AdminLayout>
  </BPage>
</template>

<style scoped>
.user-search { display:flex; flex-wrap:wrap; gap:10px; margin:18px 0; }
.user-search input { flex:1; min-width:180px; }
.user-actions { display:flex; flex-wrap:wrap; align-items:center; gap:8px; }
</style>
