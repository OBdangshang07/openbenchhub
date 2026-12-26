/**
 * 启动目录：枚举与能力发现。App 启动时加载一次；
 * codeExecution.enabled=false 表示无在线 worker，显示「◌ 等待执行节点」，成果可先排队。
 */
import { computed, ref } from 'vue';
import { defineStore } from 'pinia';
import { getCatalog } from '@/lib/api/catalog';
import type { Capability, Catalog } from '@/lib/types';

export const useCatalogStore = defineStore('catalog', () => {
  const catalog = ref<Catalog | null>(null);
  const error = ref<string | null>(null);
  let inflight: Promise<void> | null = null;

  const categories = computed(() => catalog.value?.categories ?? []);
  const kinds = computed(() => catalog.value?.kinds ?? []);
  const evaluationModes = computed(() => catalog.value?.evaluationModes ?? []);
  const capabilities = computed(() => catalog.value?.capabilities ?? {});

  function capability(name: string): Capability | null {
    return capabilities.value[name] ?? null;
  }

  const codeExecution = computed(() => capability('codeExecution'));
  /** true = 无在线执行节点：显示空状态，不隐藏排队入口。 */
  const codeExecutionOffline = computed(() => codeExecution.value?.enabled === false);

  async function load(): Promise<void> {
    if (catalog.value) return;
    error.value = null;
    inflight ??= getCatalog()
      .then((c) => { catalog.value = c ?? null; })
      .catch((e: unknown) => { error.value = e instanceof Error ? e.message : String(e); })
      .finally(() => { inflight = null; });
    return inflight;
  }

  return { catalog, error, categories, kinds, evaluationModes, capabilities, capability, codeExecution, codeExecutionOffline, load };
});
