<script setup lang="ts">
/**
 * 确认邮箱（/account/email-confirm#token=...）。
 *
 * token 纪律：
 * - 从 URL fragment 读取后立即用 history.replaceState 抹掉地址栏片段；
 * - token 交给 lib/email-token 模块限时内存保管（SPA 登录往返有效），
 *   绝不写入 localStorage/sessionStorage，也绝不随登录跳转的 query.redirect 传递；
 * - 未登录时引导去登录，redirect 为固定的无 token 路径 /account/email-confirm；
 *   登录返回本页后从模块内存取回 token 继续确认；
 * - 整页刷新后内存丢失：提示用户重新打开邮件中的确认链接。
 */
import { onMounted, onBeforeUnmount, ref } from 'vue';
import { confirmEmail } from '@/lib/api/pending';
import { describeError } from '@/lib/errors';
import { clearEmailTokenFragment, hasEmailToken, holdEmailToken, takeEmailToken } from '@/lib/email-token';
import { useAuthStore } from '@/stores/auth';
import AuthLayout from '@/components/AuthLayout.vue';

const auth = useAuthStore();

type State = 'confirming' | 'need-login' | 'no-token' | 'success' | 'failure';
const state = ref<State>('confirming');
const failureMessage = ref('');
/** 本页内重试用副本（组件内存，不外传）。 */
const token = ref('');
let attempt = 0;

function captureConfirmation(): void {
  attempt++;
  const hash = window.location.hash;
  const fromHash = hash.length > 1 ? (new URLSearchParams(hash.slice(1)).get('token') ?? '') : '';
  if (hash.length > 1) {
    // 立即从地址栏移除 fragment，避免 token 留在历史记录/分享中
    clearEmailTokenFragment();
  }
  if (fromHash) holdEmailToken(fromHash);
  if (!hasEmailToken()) {
    state.value = 'no-token';
    return;
  }
  if (!auth.isAuthenticated) {
    state.value = 'need-login';
    return;
  }
  token.value = takeEmailToken();
  void confirm();
}
function changedHash(): void { if (window.location.hash.length > 1) captureConfirmation(); }
onMounted(() => { captureConfirmation(); window.addEventListener('hashchange', changedHash); });
onBeforeUnmount(() => { attempt++; window.removeEventListener('hashchange', changedHash); });

async function confirm(): Promise<void> {
  if (!token.value) {
    state.value = 'no-token';
    return;
  }
  state.value = 'confirming';
  const current = attempt;
  try {
    await confirmEmail({ token: token.value });
    if (current !== attempt) return;
    token.value = '';
    state.value = 'success';
  } catch (e) {
    if (current !== attempt) return;
    failureMessage.value = describeError(e, '邮箱确认失败，链接可能已过期。');
    state.value = 'failure';
  }
}
</script>

<template>
  <AuthLayout title="确认邮箱" kicker="账户 · 邮箱">
    <div class="auth-form" aria-live="polite">
      <template v-if="state === 'confirming'">
        <p class="hint confirming"><span class="spin" aria-hidden="true"></span>正在确认邮箱，请稍候…</p>
      </template>

      <template v-else-if="state === 'need-login'">
        <p>请先登录后再确认邮箱。登录后会回到本页自动继续确认。</p>
        <p class="auth-alt">
          <!-- redirect 为固定无 token 路径；token 只在模块内存中，登录返回后继续 -->
          <RouterLink class="btn seal" :to="{ name: 'login', query: { redirect: '/account/email-confirm' } }">前往登录</RouterLink>
        </p>
      </template>

      <template v-else-if="state === 'no-token'">
        <p>确认链接不完整或已离开当前页面，请重新打开邮件中的确认链接；也可以在邮箱设置中重新发送验证邮件。</p>
        <p class="auth-alt"><RouterLink :to="{ name: 'me-email' }">前往邮箱设置</RouterLink></p>
      </template>

      <template v-else-if="state === 'success'">
        <p class="notice olive">邮箱确认成功，现已可用于验证码登录和找回密码。</p>
        <p class="auth-alt"><RouterLink :to="{ name: 'me-email' }">返回邮箱设置</RouterLink></p>
      </template>

      <template v-else>
        <p class="notice seal">{{ failureMessage }}</p>
        <p class="auth-alt">
          <button type="button" class="btn" @click="confirm">重试</button>
          <RouterLink :to="{ name: 'me-email' }">前往邮箱设置重新发送验证邮件</RouterLink>
        </p>
      </template>
    </div>
  </AuthLayout>
</template>

<style scoped>
.confirming { display: flex; align-items: center; gap: 10px; }
.spin { width: 16px; height: 16px; border-radius: 50%; border: 2px solid var(--hairline-dark); border-top-color: var(--seal); animation: spin .8s linear infinite; }
</style>
