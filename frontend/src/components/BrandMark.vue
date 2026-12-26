<script setup lang="ts">
/** Approved open-frame mark. Geometry is shared with the standalone SVG and favicon. */
withDefaults(defineProps<{ inverse?: boolean }>(), { inverse: false });
</script>

<template>
  <svg class="brand-mark" :class="{ inverse }" viewBox="0 0 64 64" aria-hidden="true" focusable="false">
    <path class="accent" d="M20 4h40v40H48V16H20zM27 27h12v12H27z" />
    <path class="frame" d="M4 20h12v28h28v12H4z" />
  </svg>
</template>

<style scoped>
.brand-mark { display: block; width: 48px; height: 48px; flex: 0 0 auto; }
@media (max-width: 900px) { .brand-mark { width: 36px; height: 36px; } }
.accent { fill: var(--seal); }
.frame { fill: var(--ink); }
.inverse .accent, .inverse .frame { fill: var(--seal-on, #f3ede0); }
</style>
