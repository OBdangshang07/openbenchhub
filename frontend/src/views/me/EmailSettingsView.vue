<script setup lang="ts">
/**
 * 邮箱设置（/me/email，需登录）。
 * 已验证邮箱用于验证码登录与找回密码，注册不需要邮箱。绑定/换绑需验证当前密码并点击邮件链接完成；
 * 站点未配置邮件服务（recoveryCapabilities.enabled === false）时提示并禁用绑定提交，不提供假可用按钮。
 * 解绑走 BDialog 危险确认，同样需当前密码。
 */
import { onMounted, ref } from 'vue';
import { ApiError } from '@/lib/client';
import {
  bindEmail, deleteEmail, getEmail, recoveryCapabilities,
  type RecoveryCapabilities,
} from '@/lib/api/pending';
import { useToastStore } from '@/stores/toast';
import { BDialog, BPage, BPageHeader } from '@/components/bureau';

const toast = useToastStore();

const loading = ref(true);
const currentEmail = ref<string | null>(null);
const capabilities = ref<RecoveryCapabilities | null>(null);

async function load(): Promise<void> {
  loading.value = true;
  try {
    const [emailView, caps] = await Promise.all([
      getEmail(),
      recoveryCapabilities(),
    ]);
    currentEmail.value = emailView?.email ?? null;
    capabilities.value = caps ?? null;
  } catch (e) {
    toast.error(e, '邮箱信息读取失败');
  } finally {
    loading.value = false;
  }
}

onMounted(() => { void load(); });

/* ---- 绑定 / 换绑：提交后需点击验证邮件中的链接才生效 ---- */
const email = ref('');
const bindPassword = ref('');
const bindErrors = ref<Record<string, string>>({});
const bindBusy = ref(false);
const bindSent = ref(false);

async function submitBind(): Promise<void> {
  if (bindBusy.value) return;
  bindErrors.value = {};
  if (!email.value.trim()) bindErrors.value.email = '请填写邮箱地址。';
  if (!bindPassword.value) bindErrors.value.currentPassword = '请填写当前密码。';
  if (Object.keys(bindErrors.value).length > 0) return;
  bindBusy.value = true;
  try {
    await bindEmail({ email: email.value.trim(), currentPassword: bindPassword.value });
    bindSent.value = true;
    bindPassword.value = '';
  } catch (e) {
    if (e instanceof ApiError && e.isFieldError && e.fields) {
      bindErrors.value = e.fields;
    } else if (e instanceof ApiError && (e.isUnauthorized || e.isForbidden)) {
      bindErrors.value.currentPassword = '当前密码不正确。';
    } else {
      // 429 由 describeError 带等待秒数
      toast.error(e, '验证邮件发送失败');
    }
  } finally {
    bindBusy.value = false;
  }
}

/* ---- 解绑：危险确认 + 当前密码 ---- */
const unbindOpen = ref(false);
const unbindPassword = ref('');
const unbindError = ref('');
const unbindBusy = ref(false);

function openUnbind(): void {
  unbindPassword.value = '';
  unbindError.value = '';
  unbindOpen.value = true;
}

async function submitUnbind(): Promise<void> {
  if (unbindBusy.value) return;
  unbindError.value = '';
  if (!unbindPassword.value) { unbindError.value = '请填写当前密码。'; return; }
  unbindBusy.value = true;
  try {
    await deleteEmail({ currentPassword: unbindPassword.value });
    unbindOpen.value = false;
    bindSent.value = false;
    toast.ok('邮箱已解绑。');
    await load();
  } catch (e) {
    if (e instanceof ApiError && e.isFieldError && e.fields) {
      unbindError.value = e.fields.currentPassword ?? Object.values(e.fields).join('；');
    } else if (e instanceof ApiError && (e.isUnauthorized || e.isForbidden)) {
      unbindError.value = '当前密码不正确。';
    } else {
      toast.error(e, '解绑失败');
      unbindOpen.value = false;
    }
  } finally {
    unbindBusy.value = false;
  }
}
</script>

<template>
  <BPage>
    <BPageHeader compact eyebrow="个人中心 · 账户与接入" title="邮箱设置" lede="绑定并验证邮箱后，可用于验证码登录和找回密码；注册不需要邮箱。" />

    <form class="form-block" style="max-width:720px" @submit.prevent="submitBind">

      <p v-if="loading" class="hint">读取中…</p>
      <template v-else>
        <div class="form-field">
          <label>当前邮箱</label>
          <p v-if="currentEmail" style="margin:0">{{ currentEmail }}</p>
          <p v-else class="hint" style="margin:0">未绑定</p>
        </div>

        <p v-if="capabilities && !capabilities.enabled" class="err" style="margin-bottom:14px">
          站点未配置邮件服务，暂时无法发送验证邮件，请联系站点管理员。
        </p>

        <template v-if="capabilities?.enabled">
          <p v-if="bindSent" style="margin-bottom:14px">验证邮件已发送，请查收并点击邮件中的链接完成绑定。</p>
          <div class="form-field">
            <label for="em-addr">{{ currentEmail ? '新邮箱地址' : '邮箱地址' }}</label>
            <input id="em-addr" v-model="email" type="email" autocomplete="email" placeholder="用于接收登录验证码和密码重置邮件">
            <div v-if="bindErrors.email" class="err">{{ bindErrors.email }}</div>
          </div>
          <div class="form-field">
            <label for="em-pass">当前密码</label>
            <input id="em-pass" v-model="bindPassword" type="password" autocomplete="current-password">
            <div v-if="bindErrors.currentPassword" class="err">{{ bindErrors.currentPassword }}</div>
          </div>
          <div style="display:flex;gap:10px;flex-wrap:wrap">
            <button class="btn seal" type="submit" :disabled="bindBusy">{{ bindBusy ? '发送中…' : currentEmail ? '换绑邮箱' : '绑定邮箱' }}</button>
            <button v-if="currentEmail" class="btn" type="button" @click="openUnbind">解绑邮箱</button>
          </div>
        </template>
      </template>
    </form>

    <BDialog v-if="unbindOpen" danger title="解绑邮箱" :busy="unbindBusy" @close="unbindOpen = false">
      <p style="margin-top:0">解绑后将无法通过邮箱找回密码。请输入当前密码确认操作。</p>
      <div class="form-field">
        <label for="em-unbind-pass">当前密码</label>
        <input id="em-unbind-pass" v-model="unbindPassword" type="password" autocomplete="current-password">
        <div v-if="unbindError" class="err">{{ unbindError }}</div>
      </div>
      <template #foot>
        <button class="btn" :disabled="unbindBusy" @click="unbindOpen = false">取消</button>
        <button class="btn seal" :disabled="unbindBusy" @click="submitUnbind">{{ unbindBusy ? '解绑中…' : '确认解绑' }}</button>
      </template>
    </BDialog>
  </BPage>
</template>
