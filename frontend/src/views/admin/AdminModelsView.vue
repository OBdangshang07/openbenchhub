<script setup lang="ts">
/**
 * 模型管理：模型目录注册（POST /admin/models）+ 现有目录（GET /models，数组）。
 * 显著提示：注册后配置不可覆盖，变更将创建新 revision。
 */
import { onMounted, onUnmounted, ref, computed, nextTick, watch } from 'vue';
import { useRoute } from 'vue-router';
import { ApiError } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { adminCreateModel } from '@/lib/api/admin';
import { listModels } from '@/lib/api/models';
import type { ModelView } from '@/lib/types';
import { shortId } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import { BEmptyPlate, BErrorPlate, BLedgerTable, BLoadingPlate, BPage, BPageHeader, BStamp } from '@/components/bureau';
import AdminLayout from './AdminLayout.vue';

const toast = useToastStore();

const items = ref<ModelView[]>([]);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await listModels();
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

onMounted(() => void load());

/* 工作台深链：?model=<id> 定位并高亮对应模型 */
const route = useRoute();
const focusId = computed(() => (typeof route.query.model === 'string' ? route.query.model : ''));
watch([items, focusId], async () => {
  if (!focusId.value) return;
  await nextTick();
  document.getElementById(`model-${focusId.value}`)?.scrollIntoView({ block: 'center' });
});

/* ---- 注册表单 ---- */
const provider = ref('');
const modelKey = ref('');
const displayName = ref('');
const revision = ref('');
const busy = ref(false);
const formErr = ref('');

const PROVIDER_RE = /^[a-z0-9_-]{1,80}$/;

function validate(): string {
  if (!PROVIDER_RE.test(provider.value.trim())) return '供应商名须为 1–80 位小写字母、数字、下划线或连字符。';
  if (!modelKey.value.trim() || modelKey.value.trim().length > 160) return '模型键必填，至多 160 字符。';
  if (!displayName.value.trim() || displayName.value.trim().length > 160) return '示名必填，至多 160 字符。';
  if (!revision.value.trim() || revision.value.trim().length > 160) return '修订号必填，至多 160 字符。';
  return '';
}

async function submit(): Promise<void> {
  if (busy.value) return;
  formErr.value = validate();
  if (formErr.value) return;
  busy.value = true;
  try {
    await adminCreateModel({
      provider: provider.value.trim(),
      modelKey: modelKey.value.trim(),
      displayName: displayName.value.trim(),
      revision: revision.value.trim(),
    });
    toast.ok(`模型「${displayName.value.trim()}」已注册。`);
    provider.value = '';
    modelKey.value = '';
    displayName.value = '';
    revision.value = '';
    await load();
  } catch (e) {
    toast.error(e, '注册失败');
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <BPage>
    <AdminLayout>
      <BPageHeader compact eyebrow="管理后台 · 模型管理" title="模型管理 · 模型目录" />

      <div class="notice seal">
        <b>注册后配置不可覆盖。</b>同一模型的任何变更将创建新 revision，旧记录保留且不可修改。
      </div>

      <!-- 注册表单 -->
      <div class="form-block" style="max-width:520px">
        <h2>注册模型</h2>
        <div class="form-field">
          <label>供应商 · provider</label>
          <input v-model="provider" placeholder="如 openai" style="width:100%">
          <div class="hint">1–80 位小写字母 / 数字 / _ / -；须与服务端部署的供应商凭据相对应。</div>
        </div>
        <div class="form-field">
          <label>模型键 · modelKey</label>
          <input v-model="modelKey" placeholder="供应商侧的模型标识" style="width:100%">
        </div>
        <div class="form-field">
          <label>示名 · displayName</label>
          <input v-model="displayName" placeholder="对外展示的名称" style="width:100%">
        </div>
        <div class="form-field">
          <label>修订号 · revision</label>
          <input v-model="revision" placeholder="如 2025-01-01" style="width:100%">
        </div>
        <div v-if="formErr" class="form-field"><span class="err">{{ formErr }}</span></div>
        <button class="btn seal" :disabled="busy" @click="submit">
          {{ busy ? '提交中…' : '注册' }}
        </button>
      </div>

      <div class="catalogue-rule">
        <span class="label">Registry · 已注册模型</span><div class="line"></div>
      </div>

      <BLoadingPlate v-if="loading" />

      <BErrorPlate v-else-if="error" :error="error" @retry="load" />

      <BEmptyPlate v-else-if="items.length === 0" title="暂无数据" detail="目录为空——尚未注册任何模型。" />

      <BLedgerTable v-else>
        <template #head>
          <tr><th>模型</th><th>供应商</th><th>模型键</th><th>修订</th><th>状态</th></tr>
        </template>
        <tr v-for="m in items" :key="m.id" :id="`model-${m.id}`" :class="{ 'focus-row': m.id === focusId }">
          <td>
            <b>{{ m.displayName }}</b><br>
            <span class="mono" style="font-size:var(--text-meta);color:var(--ink-3)">{{ shortId(m.id) }}</span>
          </td>
          <td class="mono" style="font-size:var(--text-meta)">{{ m.provider }}</td>
          <td class="mono" style="font-size:var(--text-meta)">{{ m.modelKey }}</td>
          <td class="mono" style="font-size:var(--text-meta)">{{ m.revision }}</td>
          <td><BStamp :variant="m.enabled ? 'ok' : 'draft'">{{ m.enabled ? '在用' : '停用' }}</BStamp></td>
        </tr>
      </BLedgerTable>
    </AdminLayout>
  </BPage>
</template>

<style scoped>
.focus-row { outline: 2px solid var(--seal); outline-offset: -2px; }
</style>
