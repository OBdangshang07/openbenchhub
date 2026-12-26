<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { getCollection } from '@/lib/api/collections';
import { ApiError } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { BErrorPlate, BLoadingPlate, BPage } from '@/components/bureau';

const route = useRoute();
const router = useRouter();
const gate = createRequestGate();
const loading = ref(true);
const error = ref<ApiError | null>(null);
onUnmounted(() => gate.invalidate());

async function load() {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  try {
    const collection = await getCollection(String(route.params.id));
    if (!gate.isCurrent(seq)) return;
    if (!collection?.suiteId) throw new Error('基准集链接暂时无法解析，请重试。');
    await router.replace({ path: `/suites/${collection.suiteId}`, query: route.query, hash: route.hash });
  } catch (failure) {
    if (gate.isCurrent(seq)) error.value = failure instanceof ApiError ? failure : new ApiError(0, 'NETWORK', '基准集链接暂时无法解析，请重试。');
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}
watch(() => route.params.id, load, { immediate:true });
</script>

<template>
  <BPage>
    <BLoadingPlate v-if="loading" label="正在打开基准集" />
    <BErrorPlate v-else-if="error" :error="error" not-found-text="基准集不存在或尚未发布。" @retry="load">
      <template #actions><RouterLink class="btn" to="/suites">返回基准集</RouterLink></template>
    </BErrorPlate>
  </BPage>
</template>
