<script setup lang="ts">
/**
 * 注册账号（/register）。
 * 校验：login 3–64 位 ASCII（大小写均可，服务端归一小写）；显示名可选，1–40 Unicode 字符，
 * 留空默认用 login；密码 ≥6 字符且 ≤72 UTF-8 字节（TextEncoder 计字节）。
 */
import { computed, onMounted, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError } from '@/lib/client';
import { displayNameError, loginError, passwordBytes, passwordError } from '@/lib/validation';
import { useAuthStore } from '@/stores/auth';
import { useToastStore } from '@/stores/toast';
import AuthLayout from '@/components/AuthLayout.vue';
import RegistrationChallenge from '@/components/RegistrationChallenge.vue';
import { registrationCapabilities, type RegistrationCapability } from '@/lib/api/security';
import PasswordField from '@/components/PasswordField.vue';

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const toast = useToastStore();

const login = ref('');
const displayName = ref('');
const password = ref('');
const confirm = ref('');
const fieldErrors = ref<Record<string, string>>({});
const busy = ref(false);
const capability = ref<RegistrationCapability | null>(null), capabilityError = ref(false), challengeToken = ref('');
const challenge = ref<InstanceType<typeof RegistrationChallenge> | null>(null);
async function loadCapabilities(): Promise<void> { capabilityError.value = false; try { capability.value = await registrationCapabilities(); } catch { capabilityError.value = true; } }
onMounted(() => { void loadCapabilities(); });

const bytes = computed(() => passwordBytes(password.value));

function target(): string {
  const r = route.query.redirect;
  return typeof r === 'string' && r.startsWith('/') && !r.startsWith('//') && !r.includes('\\') ? r : '/me';
}

async function submit(): Promise<void> {
  if (busy.value || !capability.value?.enabled) return;
  if (capability.value.challenge.required && !challengeToken.value) { toast.error(new Error('请先完成人机验证。')); return; }
  fieldErrors.value = {};
  const le = loginError(login.value);
  const de = displayName.value.trim() ? displayNameError(displayName.value) : null;
  const pe = passwordError(password.value);
  if (le) fieldErrors.value.login = le;
  if (de) fieldErrors.value.displayName = de;
  if (pe) fieldErrors.value.password = pe;
  if (!pe && password.value !== confirm.value) fieldErrors.value.confirm = '两次输入的密码不一致。';
  if (Object.keys(fieldErrors.value).length > 0) return;
  busy.value = true;
  try {
    await auth.register({
      challengeToken: challengeToken.value || undefined,
      login: login.value,
      password: password.value,
      displayName: displayName.value.trim() || undefined,
    });
    toast.ok(`注册成功，欢迎，${auth.user?.displayName ?? auth.user?.login ?? ''}。`);
    void router.push(target());
  } catch (e) {
    if (e instanceof ApiError && e.isFieldError && e.fields) {
      fieldErrors.value = e.fields;
    } else if (e instanceof ApiError && e.isConflict) {
      fieldErrors.value.login = '此账号 ID 已被占用，请换一个。';
    } else if (e instanceof ApiError && e.isRateLimited) {
      toast.error(e, '尝试过频，请稍候再试');
    } else {
      toast.error(e, '注册失败');
    }
  } finally {
    busy.value = false; challenge.value?.reset();
  }
}
</script>

<template>
  <AuthLayout title="注册账号" kicker="新建账户 · 无需邮箱">
    <form class="auth-form" novalidate @submit.prevent="submit">
      <p v-if="capabilityError" class="err" role="alert">暂时无法确认注册状态。<button class="btn sm" type="button" @click="loadCapabilities">重试</button></p>
      <p v-else-if="capability && !capability.enabled" class="notice" role="status">注册暂时暂停，已有账号仍可登录。恢复开放将另行公告。</p>
      <p class="hint auth-note">注册后可收藏基准、提交作品并参与评测。</p>
      <div class="form-field">
        <label for="rg-login">账号 ID</label>
        <input id="rg-login" v-model.trim="login" autocomplete="username" placeholder="如 archive-keeper" :aria-invalid="!!fieldErrors.login || undefined" :disabled="busy">
        <div class="hint">3–64 位 ASCII 字母或数字，首字符为字母或数字，可含 - 与 _；大小写均可，统一按小写记录</div>
        <div v-if="fieldErrors.login" class="err">{{ fieldErrors.login }}</div>
      </div>
      <div class="form-field">
        <label for="rg-name">显示名（可选）</label>
        <input id="rg-name" v-model="displayName" autocomplete="nickname" placeholder="如 档案保管员" :disabled="busy">
        <div class="hint">1–40 个字符，支持中文，可重复；留空默认用账号 ID。关键位置会同时显示 @账号 ID</div>
        <div v-if="fieldErrors.displayName" class="err">{{ fieldErrors.displayName }}</div>
      </div>
      <PasswordField id="rg-pass" v-model="password" label="密码" autocomplete="new-password" :hint="`至少 6 个字符，且不超过 72 个 UTF-8 字节（当前 ${bytes} 字节）`" :error="fieldErrors.password" :disabled="busy" />
      <div class="pw-meter" aria-hidden="true"><span :style="{ width: `${Math.min(100, (bytes / 72) * 100)}%` }" :class="{ low: bytes > 0 && bytes < 6, over: bytes > 72 }"></span></div>
      <PasswordField id="rg-confirm" v-model="confirm" label="确认密码" autocomplete="new-password" :error="fieldErrors.confirm" :disabled="busy" />
      <RegistrationChallenge v-if="capability?.enabled && capability.challenge.required" ref="challenge" :site-key="capability.challenge.siteKey" @token="challengeToken = $event" />
      <button class="btn seal" :class="{ busy }" type="submit" :disabled="busy || !capability?.enabled || (capability.challenge.required && !challengeToken)">{{ busy ? '注册中…' : '注册账号' }}</button>
      <p class="auth-alt"><span>已有账号？<RouterLink :to="{ name: 'login', query: route.query }">登录</RouterLink></span></p>
    </form>
  </AuthLayout>
</template>

<style scoped>
.pw-meter { height: 3px; background: var(--paper-2); margin: -10px 0 16px; overflow: hidden; }
.pw-meter span { display: block; height: 100%; background: var(--olive); transition: width var(--dur-base) var(--ease-out-emphasis), background var(--dur-base); }
.pw-meter span.low { background: var(--amber); }
.pw-meter span.over { background: var(--seal); }
</style>
