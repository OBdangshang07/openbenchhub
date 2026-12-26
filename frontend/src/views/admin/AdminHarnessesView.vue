<script setup lang="ts">
/**
 * 运行配置：Harness 目录注册（POST /admin/harnesses）+ 现有目录（GET /harnesses，数组）。
 * 当前 Harness 执行方式固定为 SINGLE_RESPONSE_NO_TOOLS_V1：一次 Responses 调用，
 * 不使用浏览器、Shell 或多轮 Agent。注册后配置不可覆盖，变更将创建新 revision。
 */
import { onMounted, onUnmounted, ref } from 'vue';
import { ApiError } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { adminCreateHarness } from '@/lib/api/admin';
import { listHarnesses } from '@/lib/api/harnesses';
import type { HarnessView } from '@/lib/types';
import { shortHash, shortId } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import { BEmptyPlate, BErrorPlate, BLedgerTable, BLoadingPlate, BPage, BPageHeader } from '@/components/bureau';
import AdminLayout from './AdminLayout.vue';

const toast = useToastStore();

const items = ref<HarnessView[]>([]);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await listHarnesses();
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

/* ---- 注册表单 ---- */
const name = ref('');
const revision = ref('');
const maxOutputTokens = ref<number | null>(4096);
const maxTotalTokens = ref<number | null>(100000);
const busy = ref(false);
const formErr = ref('');

function validate(): string {
  if (!name.value.trim() || name.value.trim().length > 100) return '名称必填，至多 100 字符。';
  if (!revision.value.trim() || revision.value.trim().length > 160) return '修订号必填，至多 160 字符。';
  const out = Number(maxOutputTokens.value);
  if (!Number.isInteger(out) || out < 16 || out > 16000) return '输出上限须为 16–16000 的整数。';
  const total = Number(maxTotalTokens.value);
  if (!Number.isInteger(total) || total < 1 || total > 1000000) return '总量上限须为 1–1000000 的整数。';
  return '';
}

async function submit(): Promise<void> {
  if (busy.value) return;
  formErr.value = validate();
  if (formErr.value) return;
  busy.value = true;
  try {
    await adminCreateHarness({
      name: name.value.trim(),
      revision: revision.value.trim(),
      maxOutputTokens: Number(maxOutputTokens.value),
      maxTotalTokens: Number(maxTotalTokens.value),
    });
    toast.ok(`运行配置「${name.value.trim()}」已注册。`);
    name.value = '';
    revision.value = '';
    maxOutputTokens.value = 4096;
    maxTotalTokens.value = 100000;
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
      <BPageHeader compact eyebrow="管理后台 · 运行配置" title="运行配置 · Harness 目录" />

      <div class="notice seal">
        <b>注册后配置不可覆盖。</b>任何变更将创建新 revision，旧记录保留。
      </div>
      <div class="notice">
        当前执行方式固定为 <code>SINGLE_RESPONSE_NO_TOOLS_V1</code>：一次 Responses 调用，
        可生成文本、单 HTML 或源码 JSON，不使用浏览器、Shell 或多轮 Agent；题目资源仅支持有界文本输入。
      </div>

      <!-- 注册表单 -->
      <div class="form-block" style="max-width:520px">
        <h2>注册运行配置</h2>
        <div class="form-field">
          <label>名称 · name</label>
          <input v-model="name" placeholder="如 single-response" style="width:100%">
        </div>
        <div class="form-field">
          <label>修订号 · revision</label>
          <input v-model="revision" placeholder="如 v1" style="width:100%">
        </div>
        <div class="form-field">
          <label>输出上限 · maxOutputTokens</label>
          <input v-model.number="maxOutputTokens" type="number" min="16" max="16000" style="width:100%">
          <div class="hint">16–16000（服务端校验）。</div>
        </div>
        <div class="form-field">
          <label>总量上限 · maxTotalTokens</label>
          <input v-model.number="maxTotalTokens" type="number" min="1" max="1000000" style="width:100%">
          <div class="hint">1–1000000（服务端校验）。预算按输入计数与输出上限先行预留。</div>
        </div>
        <div v-if="formErr" class="form-field"><span class="err">{{ formErr }}</span></div>
        <button class="btn seal" :disabled="busy" @click="submit">
          {{ busy ? '提交中…' : '注册' }}
        </button>
      </div>

      <div class="catalogue-rule">
        <span class="label">Registry · 已注册运行配置</span><div class="line"></div>
      </div>

      <BLoadingPlate v-if="loading" />

      <BErrorPlate v-else-if="error" :error="error" @retry="load" />

      <BEmptyPlate v-else-if="items.length === 0" title="暂无数据" detail="目录为空——尚未注册任何运行配置。" />

      <BLedgerTable v-else>
        <template #head>
          <tr><th>运行配置</th><th>修订</th><th>输出上限</th><th>总量上限</th><th>配置指纹</th><th>执行方式</th></tr>
        </template>
        <tr v-for="h in items" :key="h.id">
          <td>
            <b>{{ h.name }}</b><br>
            <span class="mono" style="font-size:var(--text-meta);color:var(--ink-3)">{{ shortId(h.id) }}</span>
          </td>
          <td class="mono" style="font-size:var(--text-meta)">{{ h.revision }}</td>
          <td class="mono" style="font-size:var(--text-meta)">{{ h.configuration?.maxOutputTokens ?? '—' }}</td>
          <td class="mono" style="font-size:var(--text-meta)">{{ h.configuration?.maxTotalTokens ?? '—' }}</td>
          <td class="mono" style="font-size:var(--text-meta)">{{ shortHash(h.configurationHash) }}</td>
          <td class="mono" style="font-size:var(--text-meta)">{{ h.executionMode ?? '—' }}</td>
        </tr>
      </BLedgerTable>
    </AdminLayout>
  </BPage>
</template>
