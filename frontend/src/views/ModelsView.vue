<script setup lang="ts">
/**
 * 模型目录（公共规范身份目录）。数据源：GET /api/v1/model-identities（分页，默认隐藏 MERGED）。
 * 社区作品中声明的模型名归一到这里；PENDING 身份待管理员归名确认，社区身份未核验。
 * 受控执行目录（/api/v1/models）仍由管理后台维护，不在此页展示。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { ApiError } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { listModelIdentities, type ModelIdentityPage } from '@/lib/api/modelIdentities';
import { shortId } from '@/lib/format';
import { Search, X } from 'lucide-vue-next';
import { BEmptyPlate, BErrorPlate, BLoadingPlate, BPage, BPageHeader, BPager, BSegmented, BStamp } from '@/components/bureau';

const route = useRoute();

const page0 = ref<ModelIdentityPage | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const gate = createRequestGate();

/* 检索词可用 URL ?q= 预填（分享链接直达检索结果） */
const q = ref(String(route.query.q ?? ''));
const status = ref(''); // '' 全部（隐藏 MERGED） | CONFIRMED | PENDING
const page = ref(0);
const SIZE = 20;

const items = computed(() => page0.value?.items ?? []);
const hasMore = computed(() => page.value + 1 < (page0.value?.totalPages ?? 0));

const STATUS_OPTIONS = [
  { value: '', label: '全部' },
  { value: 'CONFIRMED', label: '已归名确认' },
  { value: 'PENDING', label: '待确认' },
];

const STATUS_STAMP: Record<string, { variant: 'ok' | 'pending' | 'draft'; text: string }> = {
  CONFIRMED: { variant: 'ok', text: '已归名确认' },
  PENDING: { variant: 'pending', text: '待归名确认' },
  MERGED: { variant: 'draft', text: '已合并' },
};
const stampOf = (s?: string) => STATUS_STAMP[s ?? ''] ?? { variant: 'draft' as const, text: s ?? '未知' };

let debounce: ReturnType<typeof setTimeout> | undefined;

onUnmounted(() => {
  clearTimeout(debounce);
  gate.invalidate();
});

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await listModelIdentities({
      q: q.value.trim() || undefined,
      status: status.value || undefined,
      page: page.value,
      size: SIZE,
    });
    if (!gate.isCurrent(seq)) return;
    page0.value = res ?? null;
  } catch (e) {
    if (!gate.isCurrent(seq)) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    page0.value = null;
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}

/* 检索词防抖：词变化立即作废弃在途响应，防抖到期才发新请求 */
watch(q, () => {
  gate.next();
  clearTimeout(debounce);
  debounce = setTimeout(() => {
    page.value = 0;
    void load();
  }, 300);
});
watch(status, () => {
  page.value = 0;
  void load();
});
watch(page, () => void load());

void load();
</script>

<template>
  <BPage>
    <BPageHeader
      eyebrow="模型目录 · MODELS"
      title="模型目录"
      lede="规范模型身份目录：社区作品的模型声明归一到这里。待确认身份由管理员归名核对，社区身份未核验不代表平台背书。"
    >
      <template #actions><RouterLink class="btn" to="/harnesses">运行配置目录</RouterLink></template>
    </BPageHeader>

    <div class="toolbar-row" role="search">
      <div class="search-field">
        <Search :size="18" aria-hidden="true" />
        <input id="models-q" v-model="q" type="search" aria-label="按名称 / 厂商 / 修订检索模型" placeholder="按名称 / 厂商 / 修订检索">
        <button v-if="q" type="button" class="sf-clear" aria-label="清除检索" @click="q = ''"><X :size="16" aria-hidden="true" /></button>
      </div>
      <BSegmented v-model="status" :options="STATUS_OPTIONS" label="归名状态" size="sm" />
      <span class="grow"></span>
      <span v-if="page0 && !loading" class="result-count">共 <b>{{ page0.totalElements ?? items.length }}</b> 个模型身份</span>
    </div>

    <BLoadingPlate v-if="loading" shape="rows" :count="5" label="正在读取模型目录" />

    <BErrorPlate v-else-if="error" :error="error" @retry="load" />

    <BEmptyPlate v-else-if="items.length === 0" :title="q || status ? '没有匹配的模型身份' : '模型目录暂空'">
      {{ q || status ? '没有匹配当前检索条件的模型记录。' : '尚无公开的模型身份；社区提交作品声明模型后会在此归名。' }}
      <template v-if="q || status" #actions><button class="btn" @click="q = ''; status = ''">清除检索与筛选</button></template>
    </BEmptyPlate>

    <template v-else>
      <TransitionGroup tag="ul" name="list" class="record-list" appear>
        <li v-for="(m, i) in items" :key="m.id" class="record model-record" :style="{ '--i': i }">
          <div class="rec-main">
            <h3 class="rec-title"><RouterLink class="stretch" :to="{ name: 'model-detail', params: { id: m.id } }">{{ m.displayName }}</RouterLink></h3>
            <div class="rec-meta">
              <span>厂商 <b>{{ m.manufacturer || '—' }}</b></span>
              <span>修订 <b>{{ m.revision || '—' }}</b><template v-if="m.variant"> · {{ m.variant }}</template></span>
              <span class="mono">{{ shortId(m.id) }}</span>
            </div>
            <p v-if="m.description" class="model-desc">{{ m.description }}</p>
          </div>
          <div class="rec-side">
            <BStamp :variant="stampOf(m.status).variant" :text="stampOf(m.status).text" />
            <span class="rec-go" aria-hidden="true">档案 →</span>
          </div>
        </li>
      </TransitionGroup>
      <BPager :page="page" :has-more="hasMore" :total="page0?.totalPages ?? 0" :count="page0?.totalElements" unit="个" :loading="loading" @update:page="page = $event" />
    </template>
  </BPage>
</template>

<style scoped>
.model-desc { color: var(--ink-2); font-size: var(--text-small); display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.rec-go { font-family: var(--mono); font-size: var(--text-meta); color: var(--seal); opacity: 0; transform: translateX(-4px); transition: opacity var(--dur-base), transform var(--dur-base); }
.model-record:hover .rec-go, .model-record:focus-within .rec-go { opacity: 1; transform: none; }
</style>
