<script setup lang="ts">
/**
 * ALGORITHM · 算法：源码下载、固定语言/入口、隐藏测试组结果分类。
 */
import { computed, ref } from 'vue';
import { downloadAsset } from '@/lib/api/assets';
import { useToastStore } from '@/stores/toast';
import type { EvaluationView, PublicGraderConfig, SubmissionView, VersionView } from '@/lib/types';
import { RUNTIME_LABELS, saveBlob } from './details';
import EvalDetails from './EvalDetails.vue';

const props = defineProps<{
  submission: SubmissionView;
  version: VersionView;
  grader?: PublicGraderConfig | null;
  current?: EvaluationView | null;
}>();

const toast = useToastStore();
const downloading = ref(false);

const runtimeLabel = computed(() => RUNTIME_LABELS[props.grader?.runtime ?? ''] ?? props.grader?.runtime ?? '—');

async function download(): Promise<void> {
  const asset = props.submission.asset;
  if (!asset?.id) return;
  downloading.value = true;
  try {
    const blob = await downloadAsset(asset.id);
    saveBlob(blob, asset.filename ?? `submission-${props.submission.id}.zip`);
  } catch (e) {
    toast.error(e, '下载失败');
  } finally {
    downloading.value = false;
  }
}
</script>

<template>
  <div>
    <div class="aside-block" style="background:var(--card)">
      <h4>固定执行档位</h4>
      <div class="kv"><span class="k">语言 · 入口</span><span class="v">{{ runtimeLabel }}</span></div>
      <div class="kv"><span class="k">测试组数</span><span class="v">{{ grader?.testCount ?? '—' }}</span></div>
      <div class="kv"><span class="k">单例时限</span><span class="v">{{ grader?.timeoutSeconds != null ? `${grader.timeoutSeconds} s` : '—' }}</span></div>
      <div class="kv"><span class="k">内存上限</span><span class="v">{{ grader?.memoryMiB != null ? `${grader.memoryMiB} MiB` : '—' }}</span></div>
    </div>

    <p>
      <button v-if="submission.asset?.id" class="btn" :disabled="downloading" @click="download">
        {{ downloading ? '下载中…' : `下载源码包（${submission.asset.filename ?? 'ZIP'}）` }}
      </button>
    </p>
    <p class="prov">当前执行配置仅支持 Python 3.12（入口 main.py）与 Node 22（入口 main.mjs）两个固定档位；stdout 仅统一 CRLF/LF，其余空白保留。</p>

    <template v-if="current">
      <div class="catalogue-rule"><span class="label">隐藏测试评测</span><div class="line"></div></div>
      <EvalDetails :evaluation="current" />
    </template>
    <p v-else class="prov">尚无执行结果（任务可能仍在队列中）。</p>
  </div>
</template>
