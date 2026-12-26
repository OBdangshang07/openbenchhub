<script setup lang="ts">
import { computed } from 'vue';
import { useRoute } from 'vue-router';
import SystemNotice from '@/components/SystemNotice.vue';

const route = useRoute();
const title = computed(() => (route.meta.title as string | undefined) ?? '页面');
const isNotFound = computed(() => route.name === 'not-found');
</script>

<template>
  <SystemNotice
    :seal="isNotFound ? '缺' : '筹'"
    :code="isNotFound ? '404' : 'WIP'"
    :title="isNotFound ? '查无此卷' : '营造中'"
    :detail="isNotFound ? `内容不存在：${route.fullPath}。可能地址有误，或内容已下架。` : `营造中 · ${title}`"
  >
    <RouterLink to="/" class="btn">返回首页</RouterLink>
    <RouterLink v-if="isNotFound" :to="{ name: 'explore' }" class="btn seal">前往基准库</RouterLink>
  </SystemNotice>
</template>
