<script setup lang="ts">
/**
 * 登录（/login）。
 * 成功跳 redirect query 或 /me；400 字段错误落到对应输入框下。
 */
import { computed, onMounted, onBeforeUnmount, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError } from '@/lib/client';
import { loginError } from '@/lib/validation';
import { useAuthStore } from '@/stores/auth';
import { useToastStore } from '@/stores/toast';
import AuthLayout from '@/components/AuthLayout.vue';
import PasswordField from '@/components/PasswordField.vue';
import { emailCodeCapabilities, requestEmailCode } from '@/lib/api/pending';

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const toast = useToastStore();

const login = ref('');
const password = ref('');
const fieldErrors = ref<Record<string, string>>({});
const busy = ref(false);
const mode = ref<'password' | 'email'>('password'), emailEnabled = ref(false), email = ref(''), code = ref('');
const sending = ref(false), sent = ref(false), cooldownUntil = ref(0), clock = ref(Date.now());
const remaining = computed(() => Math.max(0, Math.ceil((cooldownUntil.value - clock.value) / 1000)));
let timer: number | undefined;
onMounted(() => {
  void emailCodeCapabilities().then(c => { emailEnabled.value = !!c?.enabled; }).catch(() => { emailEnabled.value = false; });
  timer = window.setInterval(() => { clock.value = Date.now(); }, 1000);
});
onBeforeUnmount(() => { if (timer !== undefined) window.clearInterval(timer); });
watch(email, () => { code.value = ''; sent.value = false; });
function selectMode(next: 'password' | 'email'): void { mode.value = next; fieldErrors.value = {}; }
function emailError(): string | null { return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.value) ? null : '请填写有效的邮箱地址。'; }
async function sendCode(): Promise<void> {
  if (sending.value || busy.value || remaining.value) return;
  const error = emailError(); fieldErrors.value = error ? { email: error } : {};
  if (error) return;
  sending.value = true;
  try {
    const result = await requestEmailCode({ email: email.value });
    clock.value = Date.now(); cooldownUntil.value = clock.value + (result?.resendAfterSeconds ?? 60) * 1000; sent.value = true; code.value = '';
  } catch (e) { toast.error(e, '验证码发送失败，请稍后重试'); }
  finally { sending.value = false; }
}
async function submitEmail(): Promise<void> {
  if (busy.value || sending.value) return;
  fieldErrors.value = {};
  const error = emailError(); if (error) fieldErrors.value.email = error;
  if (!/^[0-9]{6}$/.test(code.value)) fieldErrors.value.code = '请填写6位数字验证码。';
  if (Object.keys(fieldErrors.value).length) return;
  busy.value = true;
  try { await auth.emailCodeLogin({ email: email.value, code: code.value }); toast.ok('登录成功。'); void router.push(target()); }
  catch (e) { if (e instanceof ApiError && e.isUnauthorized) fieldErrors.value.code = '验证码无效或已过期，请重新获取。'; else toast.error(e, '登录失败'); }
  finally { busy.value = false; }
}

function target(): string {
  const r = route.query.redirect;
  return typeof r === 'string' && r.startsWith('/') && !r.startsWith('//') && !r.includes('\\') ? r : '/me';
}

async function submit(): Promise<void> {
  if (mode.value === 'email') { await submitEmail(); return; }
  if (busy.value) return;
  fieldErrors.value = {};
  const le = loginError(login.value);
  // 登录不套新密码长度下限：历史有效密码必须仍能登录。
  const pe = password.value ? null : '请填写密码。';
  if (le) fieldErrors.value.login = le;
  if (pe) fieldErrors.value.password = pe;
  if (le || pe) return;
  busy.value = true;
  try {
    await auth.login({ login: login.value, password: password.value });
    toast.ok(`登录成功，欢迎回来，${auth.user?.login ?? ''}。`);
    void router.push(target());
  } catch (e) {
    if (e instanceof ApiError && e.isFieldError && e.fields) {
      fieldErrors.value = e.fields;
    } else if (e instanceof ApiError && e.isUnauthorized) {
      fieldErrors.value.password = '账号 ID 或密码不符。';
    } else if (e instanceof ApiError && e.isRateLimited) {
      toast.error(e, '尝试过频，请稍候再登录');
    } else {
      toast.error(e, '登录失败');
    }
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <AuthLayout title="登录" kicker="欢迎回来">
    <form class="auth-form" novalidate @submit.prevent="submit">
      <p class="hint auth-note">此浏览器保持登录，退出后失效。</p>
      <div v-if="emailEnabled" class="auth-alt" role="group" aria-label="登录方式">
        <button class="btn sm" :class="{ seal: mode === 'password' }" type="button" :aria-pressed="mode === 'password'" :disabled="busy || sending" @click="selectMode('password')">账号密码</button>
        <button class="btn sm" :class="{ seal: mode === 'email' }" type="button" :aria-pressed="mode === 'email'" :disabled="busy || sending" @click="selectMode('email')">邮箱验证码</button>
      </div>
      <template v-if="mode === 'password'">
      <div class="form-field">
        <label for="lg-login">账号 ID</label>
        <input id="lg-login" v-model.trim="login" autocomplete="username" placeholder="账号 ID，大小写均可" :aria-invalid="!!fieldErrors.login || undefined" :disabled="busy">
        <div v-if="fieldErrors.login" class="err">{{ fieldErrors.login }}</div>
      </div>
      <PasswordField id="lg-pass" v-model="password" label="密码" autocomplete="current-password" placeholder="注册时设置的密码" :error="fieldErrors.password" :disabled="busy" />
      </template>
      <template v-else>
        <p class="hint auth-note">使用已绑定并验证的邮箱登录。尚未绑定时，请先用账号密码登录，在个人中心绑定邮箱。</p>
        <div class="form-field">
          <label for="lg-email">邮箱</label>
          <input id="lg-email" v-model.trim="email" type="email" autocomplete="email" placeholder="已绑定的邮箱地址" :aria-invalid="!!fieldErrors.email || undefined" :disabled="busy || sending">
          <div v-if="fieldErrors.email" class="err">{{ fieldErrors.email }}</div>
        </div>
        <div class="form-field">
          <label for="lg-code">验证码</label>
          <input id="lg-code" v-model.trim="code" inputmode="numeric" autocomplete="one-time-code" maxlength="6" placeholder="6位数字验证码" :aria-invalid="!!fieldErrors.code || undefined" :disabled="busy">
          <div v-if="fieldErrors.code" class="err">{{ fieldErrors.code }}</div>
        </div>
        <button class="btn" type="button" :disabled="sending || busy || remaining > 0" @click="sendCode">{{ sending ? '发送中…' : remaining ? `${remaining}秒后可重发` : sent ? '重新发送验证码' : '发送验证码' }}</button>
        <p v-if="sent" class="hint" role="status">若该邮箱已绑定可用账号，验证码将发送到邮箱。请在5分钟内使用；重发后旧码失效。</p>
      </template>
      <button class="btn seal" :class="{ busy }" type="submit" :disabled="busy || sending">{{ busy ? '登录中…' : '登录' }}</button>
      <p class="auth-alt">
        <span>还没有账号？<RouterLink :to="{ name: 'register', query: route.query }">注册账号</RouterLink></span>
        <RouterLink :to="{ name: 'reset-password' }">忘记密码</RouterLink>
      </p>
    </form>
  </AuthLayout>
</template>
