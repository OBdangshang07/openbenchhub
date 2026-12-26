<script setup lang="ts">
import BDomainMark from './BDomainMark.vue';

// 双线框评测证书容器。
// slots: 默认 = 正文；aside = 版本信息/服务状态；ledger = 固定链接；actions = 主要操作。
defineProps<{
  category?: string | null;
  title?: string;
  sub?: string;
  seal?: string;
  sealSub?: string;
}>();
</script>

<template>
  <div class="certificate">
    <div class="certificate-inner">
      <div v-if="title || seal" class="cert-heading">
        <div v-if="title" class="cert-head">
          <BDomainMark :category="category" />
          <h2>{{ title }}</h2>
          <p v-if="sub" class="sub">{{ sub }}</p>
        </div>
        <div v-if="seal" class="cert-seal">{{ seal }}<small v-if="sealSub">{{ sealSub }}</small></div>
      </div>
      <slot name="ledger" />
      <div v-if="$slots.actions" class="cert-actions"><slot name="actions" /></div>
      <div class="cert-body" :class="{ 'cert-body-solo': !$slots.aside }">
        <div class="cert-content"><slot /></div>
        <aside v-if="$slots.aside" class="cert-aside"><slot name="aside" /></aside>
      </div>
    </div>
  </div>
</template>
