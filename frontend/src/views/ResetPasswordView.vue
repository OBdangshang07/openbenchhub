<script setup lang="ts">
/**
 * 找回密码（/reset-password）。两种模式：
 * - 无 token：填写账号 ID 申请重置邮件；无论账号是否存在都显示同一条通用成功消息，不泄露账号存在性；
 *   站点未配置邮件服务（recoveryCapabilities.enabled === false）时只提示联系管理员，不提供假可用的发送按钮。
 * - 有 token：/reset-password#token=... 进入设置新密码。token 从 URL fragment 读取后立即用
 *   history.replaceState 抹掉地址栏中的片段，只保留在组件内存中，绝不写入 localStorage/sessionStorage。
 *   重置成功后服务端使全部会话失效：onPasswordReset() 同步清除本地会话并广播，再跳回登录页。
 */
import { onMounted, onBeforeUnmount, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ApiError } from '@/lib/client';
import { recoveryCapabilities, recoveryRequest, recoveryReset, type RecoveryCapabilities } from '@/lib/api/pending';
import { loginError, passwordError } from '@/lib/validation';
import { useAuthStore } from '@/stores/auth';
import { useToastStore } from '@/stores/toast';
import AuthLayout from '@/components/AuthLayout.vue';
import PasswordField from '@/components/PasswordField.vue';
import { clearEmailTokenFragment } from '@/lib/email-token';

const router = useRouter();
const auth = useAuthStore();
const toast = useToastStore();

const mode = ref<'request' | 'reset'>('request');
/** 重置 token：仅存内存。 */
const token = ref('');
const capabilities = ref<RecoveryCapabilities | null>(null);
/** fragment 存在但 token 缺失/为空：退回申请模式并给出提示。 */
const malformedLink = ref(false);
/** token 无效/过期后退回申请模式时给出的说明。 */
const tokenRejected = ref(false);

function captureResetLink(): void {
  const hash = window.location.hash;
  if (hash.length > 1) {
    const t = new URLSearchParams(hash.slice(1)).get('token') ?? '';
    // 立即从地址栏移除 fragment，避免 token 留在历史记录/分享中
    clearEmailTokenFragment();
    if (t) {
      token.value = t;
      mode.value = 'reset';
      malformedLink.value = false;
      tokenRejected.value = false;
    } else {
      malformedLink.value = true;
    }
  }
}
onMounted(() => {
  captureResetLink();
  window.addEventListener('hashchange', captureResetLink);
  recoveryCapabilities()
    .then((c) => { capabilities.value = c; })
    .catch((e: unknown) => toast.error(e, '无法确认站点邮件配置'));
});
onBeforeUnmount(() => { window.removeEventListener('hashchange', captureResetLink); });

/* ---- 模式一：申请重置邮件 ---- */
const login = ref('');
const reqErrors = ref<Record<string, string>>({});
const reqBusy = ref(false);
const reqDone = ref(false);

async function submitRequest(): Promise<void> {
  if (reqBusy.value) return;
  reqErrors.value = {};
  const le = loginError(login.value);
  if (le) { reqErrors.value.login = le; return; }
  reqBusy.value = true;
  try {
    await recoveryRequest({ login: login.value });
    // 通用成功消息：不区分账号是否存在、是否绑定邮箱
    reqDone.value = true;
  } catch (e) {
    if (e instanceof ApiError && e.isFieldError && e.fields) {
      reqErrors.value = e.fields;
    } else {
      // 429 由 describeError 带等待秒数；网络错误给连接提示
      toast.error(e, '发送找回邮件失败');
    }
  } finally {
    reqBusy.value = false;
  }
}

/* ---- 模式二：凭 token 设置新密码 ---- */
const newPassword = ref('');
const confirmPassword = ref('');
const resetErrors = ref<Record<string, string>>({});
const resetBusy = ref(false);

async function submitReset(): Promise<void> {
  if (resetBusy.value) return;
  resetErrors.value = {};
  const pe = passwordError(newPassword.value);
  if (pe) resetErrors.value.newPassword = pe;
  if (!pe && newPassword.value !== confirmPassword.value) resetErrors.value.confirm = '两次输入的新密码不一致。';
  if (Object.keys(resetErrors.value).length > 0) return;
  resetBusy.value = true;
  try {
    await recoveryReset({ token: token.value, newPassword: newPassword.value });
    token.value = '';
    // 服务端已使全部会话失效：本地同步清除并广播
    auth.onPasswordReset();
    toast.ok('密码已重置，请使用新密码重新登录。');
    void router.push({ name: 'login' });
  } catch (e) {
    if (e instanceof ApiError && e.isFieldError && e.fields) {
      resetErrors.value = e.fields;
    } else if (e instanceof ApiError && (e.status === 400 || e.isNotFound || e.isGone)) {
      // 重置链接无效或已过期：退回申请模式重新获取
      token.value = '';
      tokenRejected.value = true;
      newPassword.value = '';
      confirmPassword.value = '';
      mode.value = 'request';
    } else {
      toast.error(e, '重置密码失败');
    }
  } finally {
    resetBusy.value = false;
  }
}
</script>

<template>
  <AuthLayout :title="mode === 'request' ? '找回密码' : '设置新密码'" kicker="账户恢复">
    <!-- 申请重置邮件 -->
    <form v-if="mode === 'request'" class="auth-form" novalidate @submit.prevent="submitRequest">
      <p class="hint auth-note">填写账号 ID；若该账号绑定了邮箱，将收到一封密码重置邮件。</p>
      <p v-if="tokenRejected" class="notice seal">重置链接无效或已过期，请重新申请。</p>
      <p v-if="malformedLink" class="notice seal">重置链接不完整，请核对邮件中的链接，或直接在此重新申请。</p>
      <template v-if="reqDone">
        <p class="notice olive">如果该账号绑定了邮箱，重置邮件已发送，请查收。</p>
        <p class="auth-alt"><RouterLink :to="{ name: 'login' }">返回登录</RouterLink></p>
      </template>
      <template v-else-if="capabilities && !capabilities.enabled">
        <p class="notice">站点未配置邮件服务，暂时无法发送找回邮件，请联系站点管理员处理。</p>
        <p class="auth-alt"><RouterLink :to="{ name: 'login' }">返回登录</RouterLink></p>
      </template>
      <template v-else>
        <div class="form-field">
          <label for="rp-login">账号 ID</label>
          <input id="rp-login" v-model.trim="login" autocomplete="username" placeholder="注册时使用的账号 ID" :disabled="reqBusy">
          <div v-if="reqErrors.login" class="err">{{ reqErrors.login }}</div>
        </div>
        <button class="btn seal" :class="{ busy: reqBusy }" type="submit" :disabled="reqBusy">{{ reqBusy ? '发送中…' : '发送重置邮件' }}</button>
        <p class="auth-alt"><span>想起密码了？<RouterLink :to="{ name: 'login' }">返回登录</RouterLink></span></p>
      </template>
    </form>

    <!-- 凭 token 设置新密码 -->
    <form v-else class="auth-form" novalidate @submit.prevent="submitReset">
      <p class="hint auth-note">重置成功后所有设备均需重新登录。</p>
      <PasswordField id="rp-new" v-model="newPassword" label="新密码" autocomplete="new-password" hint="至少 6 个字符，且不超过 72 个 UTF-8 字节" :error="resetErrors.newPassword" :disabled="resetBusy" />
      <PasswordField id="rp-cf" v-model="confirmPassword" label="确认密码" autocomplete="new-password" :error="resetErrors.confirm" :disabled="resetBusy" />
      <button class="btn seal" :class="{ busy: resetBusy }" type="submit" :disabled="resetBusy">{{ resetBusy ? '重置中…' : '重置密码' }}</button>
    </form>
  </AuthLayout>
</template>
