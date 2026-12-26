<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref } from 'vue';
import { BDialog } from '@/components/bureau';
import PasswordField from '@/components/PasswordField.vue';
import { bindAdminConfirmation } from '@/lib/client';
import { adminConfirmation } from '@/lib/api/security';
const open = ref(false), busy = ref(false), password = ref(''), error = ref('');
let pending: Promise<void> | null = null;
let resolvePending: (() => void) | null = null;
let rejectPending: ((error: Error) => void) | null = null;
function requestConfirmation(): Promise<void> {
  if (pending) return pending;
  error.value = ''; password.value = ''; open.value = true;
  pending = new Promise<void>((resolve, reject) => { resolvePending = resolve; rejectPending = reject; });
  return pending;
}
function cancel(): void { password.value = ''; open.value = false; rejectPending?.(new Error('已取消管理操作验证。')); pending = null; resolvePending = null; rejectPending = null; }
async function confirm(): Promise<void> {
  if (busy.value || !password.value) return;
  busy.value = true; error.value = '';
  try { await adminConfirmation(password.value); open.value = false; resolvePending?.(); pending = null; resolvePending = null; rejectPending = null; }
  catch { error.value = '验证失败，请检查当前密码后重试。'; }
  finally { password.value = ''; busy.value = false; }
}
onMounted(() => bindAdminConfirmation(requestConfirmation));
onBeforeUnmount(() => { bindAdminConfirmation(null); cancel(); });
</script>
<template><BDialog v-if="open" title="验证管理身份" :busy="busy" @close="cancel"><form id="admin-confirmation" @submit.prevent="confirm"><p class="hint">请再次输入当前密码。本次验证仅对当前登录有效，10分钟内无需重复验证。</p><PasswordField id="admin-confirmation-password" v-model="password" label="当前密码" autocomplete="current-password" :error="error" :disabled="busy" /></form><template #foot><button type="button" class="btn" :disabled="busy" @click="cancel">取消操作</button><button type="submit" form="admin-confirmation" class="btn seal" :disabled="busy || !password">{{ busy ? '验证中…' : '验证并继续' }}</button></template></BDialog></template>
