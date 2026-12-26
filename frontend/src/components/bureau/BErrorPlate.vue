<script setup lang="ts">
/**
 * 读取失败底板：统一给出中文原因（describeError）、requestId 与重试。
 * notFound 为 true 且错误为 404 时改用「内容不存在」口径。
 */
import { computed } from 'vue';
import { ApiError } from '@/lib/client';
import { describeError } from '@/lib/errors';
import BEmptyPlate from './BEmptyPlate.vue';

const props = withDefaults(defineProps<{
  error: unknown;
  title?: string;
  notFoundText?: string;
  retryLabel?: string;
}>(), { title: '加载失败', notFoundText: '', retryLabel: '再试一次' });

const emit = defineEmits<{ (e: 'retry'): void }>();

const isNotFound = computed(() => props.error instanceof ApiError && props.error.isNotFound && !!props.notFoundText);
const message = computed(() => (isNotFound.value ? props.notFoundText : describeError(props.error)));
const requestId = computed(() => (props.error instanceof ApiError ? props.error.requestId : undefined));
</script>

<template>
  <BEmptyPlate :title="isNotFound ? '内容不存在' : title" :tone="isNotFound ? 'empty' : 'error'">
    {{ message }}
    <span v-if="requestId" class="ep-req">requestId: {{ requestId }}</span>
    <template #actions>
      <slot name="actions" />
      <button type="button" class="btn" @click="emit('retry')">{{ retryLabel }}</button>
    </template>
  </BEmptyPlate>
</template>
