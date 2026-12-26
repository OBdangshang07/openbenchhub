<script setup lang="ts">
import { computed } from 'vue';
import { DOMAIN_META, type DomainKey } from '@/lib/labels';

const props = defineProps<{ category?: string | null }>();

const meta = computed(() => DOMAIN_META[(props.category ?? '') as DomainKey] ?? null);
</script>

<template>
  <span class="domain-mark">{{ meta ? meta.bureau : (category ?? '—') }}</span>
</template>
