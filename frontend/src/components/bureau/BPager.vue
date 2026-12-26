<script setup lang="ts">
/**
 * 翻页。page 为 0 基页码；hasMore 表示是否有下一页。
 * 传入 total（总页数）时显示可直接跳转的页码（首尾 + 当前邻近页，其余省略）。
 * 用法：<BPager :page="page" :has-more="hasMore" :total="totalPages" @update:page="setPage" />
 */
import { computed } from 'vue';
import { ChevronLeft, ChevronRight } from 'lucide-vue-next';
import { pageTokens } from '@/lib/pagination';

const props = withDefaults(defineProps<{
  page: number;
  hasMore: boolean;
  loading?: boolean;
  total?: number;
  /** 总条数（可选，显示在右侧） */
  count?: number;
  unit?: string;
}>(), { loading: false, total: 0, count: undefined, unit: '条' });

const emit = defineEmits<{ (e: 'update:page', page: number): void }>();

const tokens = computed(() => (props.total > 1 ? pageTokens(props.page, props.total) : []));

function go(p: number): void {
  if (p < 0 || props.loading || p === props.page) return;
  if (props.total > 0 && p >= props.total) return;
  emit('update:page', p);
}
</script>

<template>
  <nav v-if="page > 0 || hasMore || total > 1" class="pager" aria-label="分页">
    <button type="button" class="btn pager-step" :disabled="page <= 0 || loading" @click="go(page - 1)">
      <ChevronLeft :size="16" aria-hidden="true" /><span>上一页</span>
    </button>
    <ol v-if="tokens.length" class="pager-pages">
      <li v-for="(t, i) in tokens" :key="i">
        <span v-if="t === 'gap'" class="pager-gap" aria-hidden="true">…</span>
        <button
          v-else
          type="button"
          class="pager-num"
          :class="{ current: t === page }"
          :aria-current="t === page ? 'page' : undefined"
          :aria-label="`第 ${t + 1} 页`"
          :disabled="loading && t !== page"
          @click="go(t)"
        >{{ t + 1 }}</button>
      </li>
    </ol>
    <span v-else class="pager-here">第 <span class="idx">{{ page + 1 }}</span> 页</span>
    <button type="button" class="btn pager-step" :disabled="!hasMore || loading" @click="go(page + 1)">
      <span>下一页</span><ChevronRight :size="16" aria-hidden="true" />
    </button>
    <span v-if="count !== undefined" class="pager-count">共 {{ count }} {{ unit }}</span>
  </nav>
</template>
