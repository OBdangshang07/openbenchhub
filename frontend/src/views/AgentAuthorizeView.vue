<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import AuthLayout from '@/components/AuthLayout.vue';
import { inspectAgentRequest, decideAgentRequest } from '@/lib/api/agents';
import { AGENT_SCOPES } from '@/lib/agent-instructions';
import type { AgentDeviceView } from '@/lib/types';
import { formatDateTime } from '@/lib/format';
import { useAuthStore } from '@/stores/auth';
import { useToastStore } from '@/stores/toast';

const route = useRoute();
const auth = useAuthStore();
const toast = useToastStore();
const code = ref('');
const inspectedCode = ref('');
const device = ref<AgentDeviceView | null>(null);
const scopes = ref<string[]>([]);
const busy = ref(false);
const error = ref('');
const confirmed = ref(false);
const choices = computed(() => AGENT_SCOPES.filter(s => device.value?.requestedScopes?.includes(s.id)));
const canApprove = computed(() => confirmed.value && scopes.value.length > 0 && (!scopes.value.includes('submissions:publish') || scopes.value.includes('submissions:write')));
const states: Record<string, string> = { APPROVED: '已同意授权，请回到 Agent 等待连接完成。', CONSUMED: 'Agent 已领取授权，可继续执行任务。', DENIED: '已拒绝本次请求。', EXPIRED: '授权请求已过期，请让 Agent 重新发起登录。' };
async function inspect() {
  busy.value = true; error.value = ''; device.value = null; confirmed.value = false;
  inspectedCode.value = code.value.trim().toUpperCase();
  try { device.value = (await inspectAgentRequest(inspectedCode.value)) ?? null; scopes.value = [...(device.value?.requestedScopes ?? [])]; }
  catch (e) { error.value = '授权码无效或暂时无法读取，请核对后重试。'; toast.error(e, '授权请求读取失败'); }
  finally { busy.value = false; }
}
async function decide(approve: boolean) {
  if (approve && !canApprove.value) return;
  busy.value = true;
  try {
    device.value = (await decideAgentRequest({ userCode: inspectedCode.value, approve, scopes: approve ? scopes.value : [] })) ?? null;
    toast.ok(approve ? '已授权，请回到 Agent 继续' : '已拒绝授权');
  } catch (e) { toast.error(e, '授权处理失败'); }
  finally { busy.value = false; }
}
watch(() => route.query.code, (value) => { code.value = typeof value === 'string' ? value : ''; if (code.value) void inspect(); }, { immediate: true });
</script>

<template>
  <AuthLayout title="允许 Agent 使用你的账户" kicker="Agent 授权" wide>
    <section class="authorization">
      <p>当前账户：<b>{{ auth.user?.displayName || auth.user?.login }}</b>（账号 ID @{{ auth.user?.login }}）。请核对 Agent 显示的授权码和所需权限。</p>
      <form class="code-form" @submit.prevent="inspect">
        <div class="form-field"><label for="agent-code">授权码</label><input id="agent-code" v-model="code" maxlength="16" autocomplete="off" placeholder="XXXX-XXXX" :disabled="busy"></div>
        <button class="btn" :disabled="busy || !code.trim()">读取请求</button>
      </form>
      <p v-if="busy" role="status">正在处理…</p>
      <p v-if="error" class="notice seal" role="alert">{{ error }}</p>
      <template v-if="device">
        <dl class="request-details"><dt>请求名称</dt><dd>{{ device.clientName }}</dd><dt>本次授权码</dt><dd class="mono">{{ inspectedCode }}</dd><dt>授权有效期</dt><dd>{{ device.tokenHours }} 小时（领取后开始计算）</dd><dt>请求截止时间</dt><dd>{{ formatDateTime(device.expiresAt) }}</dd></dl>
        <template v-if="device.status === 'PENDING'">
          <fieldset :disabled="busy"><legend>允许的操作（可取消不需要的权限）</legend>
            <label v-for="scope in choices" :key="scope.id" class="scope-choice"><input v-model="scopes" type="checkbox" :value="scope.id"><span><b>{{ scope.title }}</b><span>{{ scope.description }}</span></span></label>
          </fieldset>
          <p v-if="scopes.includes('submissions:publish') && !scopes.includes('submissions:write')" class="notice">公开发布作品需要同时允许上传作品。</p>
          <label class="scope-choice"><input v-model="confirmed" type="checkbox" :disabled="busy"><span>我已核对，这是我刚才让 Agent 发起的请求，授权码一致。</span></label>
          <div class="decision-actions"><button class="btn seal" :disabled="busy || !canApprove" @click="decide(true)">同意授权</button><button class="btn" :disabled="busy" @click="decide(false)">拒绝</button></div>
        </template>
        <p v-else class="notice olive" role="status">{{ states[device.status ?? ''] ?? '请求已结束，请让 Agent 重新发起登录。' }}</p>
      </template>
      <p class="authorization-foot">授权可在 <RouterLink to="/me/agents">Agent 授权管理</RouterLink> 随时撤销。请求名称由客户端填写，请以你实际发起的操作和授权码为准。</p>
    </section>
  </AuthLayout>
</template>

<style scoped>
.authorization { max-width: none; }
.code-form { display: flex; align-items: end; gap: 16px; flex-wrap: wrap; margin: 22px 0; }
.code-form .form-field { margin: 0; flex: 1; max-width: 400px; }
.request-details { display: grid; grid-template-columns: max-content minmax(0, 1fr); gap: 10px 24px; padding: 20px 0; border-top: 1px solid var(--hairline); }
.request-details dt { color: var(--ink-3); }.request-details dd { margin: 0; overflow-wrap: anywhere; }
fieldset { border: 0; border-top: 3px double var(--ink); padding: 14px 0 4px; margin: 16px 0; }
legend { padding: 0 8px; }
.scope-choice { display: flex; align-items: start; gap: 12px; margin: 10px 0; padding: 12px 14px; cursor: pointer; border: 1px solid var(--hairline-dark); background: var(--paper); transition: border-color var(--dur-fast), background var(--dur-fast); }
.scope-choice:has(input:checked) { border-color: var(--seal); background: var(--seal-soft); }
.scope-choice:hover { border-color: var(--ink-3); }
.scope-choice input { flex: 0 0 auto; margin-top: 6px; width: 18px; height: 18px; accent-color: var(--seal); }
.scope-choice span span { display: block; color: var(--ink-2); margin-top: 5px; }
.decision-actions { display: flex; flex-wrap: wrap; gap: 12px; margin: 22px 0; }
.authorization-foot { margin-top: 24px; color: var(--ink-3); }
@media (max-width: 600px) { .request-details { grid-template-columns: 1fr; gap: 4px; }.request-details dd { margin-bottom: 12px; } }
</style>
