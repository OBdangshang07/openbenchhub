<script setup lang="ts">
/**
 * 个人中心（/me）。进入时 fetchMe 从服务端确认角色；
 * 含显示名修改（与密码分离）、各常用功能、退出登录、修改密码（成功后所有会话失效 → 重新登录）。
 */
import { computed, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { ApiError } from '@/lib/client';
import { displayNameError, passwordError } from '@/lib/validation';
import { useAuthStore } from '@/stores/auth';
import { useToastStore } from '@/stores/toast';
import { BDialog, BOdometer, BPage, BPageHeader } from '@/components/bureau';
import PasswordField from '@/components/PasswordField.vue';
import { myReviewAssignments, mySubmissions, myVersions } from '@/lib/api/me';
import { useNotificationStore } from '@/stores/notifications';

const router = useRouter();
const auth = useAuthStore();
const toast = useToastStore();

onMounted(() => { void auth.fetchMe().catch((e: unknown) => toast.error(e, '账户读取失败')); void loadCounts(); });

/* ---- 工作台计数：只读真实总数（每类取 1 条以获得 totalElements），失败不影响入口 ---- */
const notifications = useNotificationStore();
const counts = ref<{ versions: number | null; submissions: number | null; reviews: number | null }>({ versions: null, submissions: null, reviews: null });
const countsFailed = ref(false);
async function loadCounts(): Promise<void> {
  const [v, s, r] = await Promise.allSettled([
    myVersions({ page: 0, size: 1 }),
    mySubmissions({ page: 0, size: 1 }),
    myReviewAssignments({ page: 0, size: 1 }),
  ]);
  counts.value = {
    versions: v.status === 'fulfilled' ? v.value?.totalElements ?? 0 : null,
    submissions: s.status === 'fulfilled' ? s.value?.totalElements ?? 0 : null,
    reviews: r.status === 'fulfilled' ? r.value?.totalElements ?? 0 : null,
  };
  countsFailed.value = [v, s, r].some((x) => x.status === 'rejected');
}
const tiles = computed(() => [
  { to: '/me/versions', label: '我的基准', value: counts.value.versions, note: '草稿 · 审核 · 已发布' },
  { to: '/me/submissions', label: '我的作品', value: counts.value.submissions, note: '草稿可稍后发布' },
  { to: '/me/review-assignments', label: '评审任务', value: counts.value.reviews, note: '管理员分配的人工评分' },
  { to: '/me/notifications', label: '未读通知', value: notifications.unread, note: '审核与作品处理结果' },
]);
const roleLabel = computed(() => (auth.isSuperAdmin ? '超级管理员' : auth.isAdmin ? '管理员' : '普通用户'));


/* ---- 显示名：与密码修改分离；1–40 Unicode 字符，可重复，关键位置同时显示 @账户名 ---- */
const displayName = ref('');
const displayNameTouched = ref(false);
const dnError = ref('');
const dnBusy = ref(false);

watch(
  () => auth.user?.displayName,
  (value) => {
    if (!displayNameTouched.value) displayName.value = value ?? '';
  },
  { immediate: true },
);

async function saveDisplayName(): Promise<void> {
  if (dnBusy.value) return;
  dnError.value = displayNameError(displayName.value) ?? '';
  if (dnError.value) return;
  dnBusy.value = true;
  try {
    await auth.updateProfile(displayName.value.trim());
    displayNameTouched.value = false;
    toast.ok('显示名已更新。');
  } catch (e) {
    if (e instanceof ApiError && e.isFieldError && e.fields) {
      dnError.value = e.fields.displayName ?? Object.values(e.fields).join('；');
    } else if (e instanceof ApiError && e.isRateLimited) {
      toast.error(e, '尝试过频，请稍候再试');
    } else {
      toast.error(e, '显示名更新失败');
    }
  } finally {
    dnBusy.value = false;
  }
}

/* ---- 修改密码：成功后所有会话立即失效 ---- */
const currentPassword = ref('');
const newPassword = ref('');
const confirmPassword = ref('');
const pwErrors = ref<Record<string, string>>({});
const pwBusy = ref(false);

async function changePw(): Promise<void> {
  pwErrors.value = {};
  if (!currentPassword.value) pwErrors.value.currentPassword = '请填写当前密码。';
  const pe = passwordError(newPassword.value);
  if (pe) pwErrors.value.newPassword = pe;
  if (!pe && newPassword.value !== confirmPassword.value) pwErrors.value.confirm = '两次输入的新密码不一致。';
  if (Object.keys(pwErrors.value).length > 0) return;
  pwBusy.value = true;
  try {
    await auth.changePassword(currentPassword.value, newPassword.value);
    toast.ok('密码已改，所有设备均已退出登录，请重新登录。');
    void router.push({ name: 'login', query: { redirect: '/me' } });
  } catch (e) {
    if (e instanceof ApiError && e.isFieldError && e.fields) {
      pwErrors.value = e.fields;
    } else if (e instanceof ApiError && e.isRateLimited) {
      toast.error(e, '尝试过频，请稍候再试');
    } else {
      toast.error(e, '修改密码失败');
    }
  } finally {
    pwBusy.value = false;
  }
}

async function doLogout(): Promise<void> {
  try { await auth.logout(); } catch (e) { toast.error(e, '退出未确认：请检查网络后重试，本机仍保持登录'); return; }
  toast.ok('已退出登录。');
  void router.push({ name: 'explore' });
}

const logoutAllOpen = ref(false);

async function doLogoutAll(): Promise<void> {
  try { await auth.logoutAll(); } catch (e) { toast.error(e, '退出未确认：请检查网络后重试，本机仍保持登录'); return; }
  toast.ok('已退出所有设备。');
  void router.push({ name: 'login' });
}
</script>

<template>
  <BPage>
    <BPageHeader compact eyebrow="个人中心 · 概览">
      <template #title>{{ auth.user?.displayName || auth.user?.login }}<span class="me-login">@{{ auth.user?.login }}</span></template>
      <template #lede>{{ roleLabel }} · 此浏览器保持登录，退出后失效。</template>
      <template #actions>
        <button class="btn" @click="doLogout">退出登录</button>
        <button class="btn" @click="logoutAllOpen = true">退出所有设备</button>
      </template>
    </BPageHeader>

    <section class="desk" aria-labelledby="desk-title">
      <h2 id="desk-title" class="section-title">我的工作台</h2>
      <div class="desk-grid">
        <RouterLink v-for="(t, i) in tiles" :key="t.to" :to="t.to" class="desk-tile enter-item" :style="{ '--i': i }">
          <span class="dt-k">{{ t.label }}</span>
          <span class="dt-v"><BOdometer :value="t.value" /></span>
          <span class="dt-note">{{ t.note }}</span>
          <span class="dt-go" aria-hidden="true">→</span>
        </RouterLink>
      </div>
      <p v-if="countsFailed" class="prov">部分计数暂未取得，入口仍可正常使用。</p>
    </section>

    <section class="quick" aria-labelledby="quick-title">
      <h2 id="quick-title" class="section-title">常用操作</h2>
      <div class="quick-row">
        <RouterLink class="quick-card" to="/new/benchmark"><b>新建基准</b><span>填写题目与评分规则，送审后发布</span></RouterLink>
        <RouterLink class="quick-card" to="/explore"><b>提交作品</b><span>在基准库选择基准，交给 Agent 或手动提交</span></RouterLink>
        <RouterLink class="quick-card" to="/me/agents"><b>Agent 授权</b><span>查看客户端权限与有效期，随时撤销</span></RouterLink>
        <RouterLink v-if="auth.isAdmin" class="quick-card admin" to="/admin"><b>管理后台</b><span>审核内容、管理评测配置与账户</span></RouterLink>
      </div>
    </section>

    <section class="settings" aria-labelledby="settings-title">
      <h2 id="settings-title" class="section-title">账户设置</h2>
      <div class="settings-grid">
        <form class="panel" novalidate @submit.prevent="saveDisplayName">
          <h3 class="panel-title">显示名</h3>
          <div class="form-field">
            <label for="dn-name">显示名</label>
            <input id="dn-name" v-model="displayName" autocomplete="nickname" placeholder="1–40 个字符，支持中文" @input="displayNameTouched = true">
            <div class="hint">可重复、可随时修改；关键位置同时标注 @账号 ID，同名显示名不会混淆。</div>
            <div v-if="dnError" class="err">{{ dnError }}</div>
          </div>
          <button class="btn seal" :class="{ busy: dnBusy }" type="submit" :disabled="dnBusy">{{ dnBusy ? '保存中…' : '保存显示名' }}</button>
        </form>
        <form class="panel" novalidate @submit.prevent="changePw">
          <h3 class="panel-title">修改密码 <span class="prov">修改成功后所有会话立即失效，需重新登录</span></h3>
          <PasswordField id="pw-cur" v-model="currentPassword" label="当前密码" autocomplete="current-password" :error="pwErrors.currentPassword" />
          <PasswordField id="pw-new" v-model="newPassword" label="新密码" autocomplete="new-password" hint="至少 6 个字符，且不超过 72 个 UTF-8 字节；当前密码不受新密码长度下限影响" :error="pwErrors.newPassword" />
          <PasswordField id="pw-cf" v-model="confirmPassword" label="确认密码" autocomplete="new-password" :error="pwErrors.confirm" />
          <button class="btn seal" :class="{ busy: pwBusy }" type="submit" :disabled="pwBusy">{{ pwBusy ? '修改中…' : '修改密码' }}</button>
        </form>
      </div>
    </section>

    <BDialog v-if="logoutAllOpen" danger title="退出所有设备" @close="logoutAllOpen = false">
      包括本机在内的所有登录态都将失效，之后需要重新登录。
      <template #foot>
        <button class="btn" @click="logoutAllOpen = false">取消</button>
        <button class="btn seal" @click="logoutAllOpen = false; doLogoutAll()">确认退出</button>
      </template>
    </BDialog>
  </BPage>
</template>

<style scoped>
.me-login { font-family: var(--mono); font-size: var(--text-small); color: var(--ink-3); font-weight: 400; margin-left: 12px; }
.desk-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); border: 1px solid var(--ink); background: var(--card); box-shadow: var(--shadow-stamp-md); }
.desk-tile { position: relative; display: grid; gap: 2px; padding: 18px 20px 16px; text-decoration: none; color: var(--ink); border-right: 1px solid var(--hairline); transition: background var(--dur-fast); }
.desk-tile:last-child { border-right: 0; }
.desk-tile:hover { background: var(--hover-wash); color: var(--ink); }
.desk-tile::after { content: ""; position: absolute; left: 20px; right: 20px; bottom: 0; height: 3px; background: var(--seal); transform: scaleX(0); transform-origin: left; transition: transform var(--dur-slow) var(--ease-out-emphasis); }
.desk-tile:hover::after, .desk-tile:focus-visible::after { transform: scaleX(1); }
.dt-k { font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); }
.dt-v { font-family: var(--mono); font-size: 36px; font-weight: 600; line-height: 1.2; }
.dt-note { font-size: var(--text-meta); color: var(--ink-3); }
.dt-go { position: absolute; right: 18px; top: 16px; color: var(--seal); font-family: var(--mono); transition: transform var(--dur-base) var(--ease-out-emphasis); }
.desk-tile:hover .dt-go { transform: translateX(4px); }
.quick-row { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 240px), 1fr)); gap: 14px; }
.quick-card { display: grid; gap: 4px; padding: 14px 16px; border: 1px solid var(--hairline-dark); background: var(--paper); text-decoration: none; color: var(--ink); border-left: 3px solid var(--ink); transition: border-color var(--dur-fast), transform var(--dur-base) var(--ease-out-emphasis); }
.quick-card:hover { border-left-color: var(--seal); transform: translateX(3px); color: var(--ink); }
.quick-card b { font-family: var(--serif); }
.quick-card span { font-size: var(--text-meta); color: var(--ink-3); }
.quick-card.admin { border-left-color: var(--seal); }
.settings-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; align-items: start; }
.settings-grid .panel + .panel { margin-top: 0; }
@media (max-width: 1100px) { .desk-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } .desk-tile:nth-child(2) { border-right: 0; } .desk-tile:nth-child(n+3) { border-top: 1px solid var(--hairline); } }
@media (max-width: 760px) { .settings-grid { grid-template-columns: minmax(0, 1fr); } .dt-v { font-size: 28px; } .me-login { display: block; margin: 4px 0 0; } }
</style>
