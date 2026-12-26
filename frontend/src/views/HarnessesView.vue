<script setup lang="ts">
/**
 * 运行配置（Harness，公共）。数据源：GET /api/v1/harnesses（数组，可以为空）。
 */
import { computed, onUnmounted, ref } from 'vue';
import { ApiError } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { listHarnesses } from '@/lib/api/harnesses';
import type { HarnessView } from '@/lib/types';
import { shortHash, shortId } from '@/lib/format';
import { Search, X } from 'lucide-vue-next';
import { BEmptyPlate, BErrorPlate, BLedgerTable, BLoadingPlate, BPage, BPageHeader } from '@/components/bureau';

const items = ref<HarnessView[] | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

/* 客户端检索：按名称 / REVISION / 执行方式子串过滤，大小写不敏感 */
const q = ref('');
const filtered = computed(() => {
  const s = q.value.trim().toLowerCase();
  const list = items.value ?? [];
  if (!s) return list;
  return list.filter((h) =>
    [h.name, h.revision, h.executionMode].some((v) => (v ?? '').toLowerCase().includes(s)),
  );
});

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = (await listHarnesses()) ?? [];
    if (!gate.isCurrent(seq)) return;
    items.value = res;
  } catch (e) {
    if (!gate.isCurrent(seq)) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    items.value = null;
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}

void load();
</script>

<template>
  <BPage>
    <BPageHeader
      :crumbs="[{ label: '模型目录', to: '/models' }, { label: '运行配置' }]"
      eyebrow="运行配置 · HARNESS"
      title="运行配置"
      lede="平台运行所用的固定 Harness 配置。注册后配置不可覆盖，修改时需要创建新的配置版本。"
    />

    <BLoadingPlate v-if="loading" shape="rows" :count="4" label="正在读取运行配置" />

    <BErrorPlate v-else-if="error" :error="error" @retry="load" />

    <BEmptyPlate v-else-if="!items || items.length === 0" title="运行配置暂空">
      管理后台尚未注册 Harness。
    </BEmptyPlate>

    <template v-else>
      <div class="toolbar-row" role="search">
        <div class="search-field">
          <Search :size="18" aria-hidden="true" />
          <input id="harnesses-q" v-model="q" type="search" aria-label="按名称 / REVISION / 执行方式检索" placeholder="按名称 / REVISION / 执行方式检索">
          <button v-if="q" type="button" class="sf-clear" aria-label="清除检索" @click="q = ''"><X :size="16" aria-hidden="true" /></button>
        </div>
        <span class="result-count"><b>{{ filtered.length }}</b> / {{ items.length }} 项</span>
      </div>
      <BLedgerTable>
        <template #head>
          <tr><th>运行配置</th><th>REVISION</th><th>执行方式</th><th>配置摘要</th><th style="text-align:right">输出上限</th><th style="text-align:right">总量上限</th><th>标识</th></tr>
        </template>
        <tr v-for="h in filtered" :key="h.id">
          <td><b class="serif" style="font-size:var(--text-body)">{{ h.name }}</b></td>
          <td class="mono">{{ h.revision }}</td>
          <td class="mono" style="font-size:var(--text-meta)">{{ h.executionMode ?? '—' }}</td>
          <td class="mono" style="font-size:var(--text-meta)">{{ shortHash(h.configurationHash) }}</td>
          <td style="text-align:right" class="mono">{{ h.configuration?.maxOutputTokens ?? '—' }}</td>
          <td style="text-align:right" class="mono">{{ h.configuration?.maxTotalTokens ?? '—' }}</td>
          <td class="mono" style="font-size:var(--text-meta)">{{ shortId(h.id) }}</td>
        </tr>
        <tr v-if="filtered.length === 0">
          <td colspan="7" class="prov" style="text-align:center">没有匹配「{{ q }}」的运行配置记录。</td>
        </tr>
      </BLedgerTable>
    </template>
  </BPage>
</template>
