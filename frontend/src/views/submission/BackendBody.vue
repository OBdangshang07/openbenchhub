<script setup lang="ts">
/**
 * BACKEND · 后端：源码 ZIP 下载、运行环境说明、HTTP 用例结果。
 * 隐藏题库内容不展示；明确注明无 QPS / 内存峰值认证数据。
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
  /** current=true 的执行类评测（HTTP_TESTS_V1），可无。 */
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
      <h4>运行环境</h4>
      <div class="kv"><span class="k">运行时</span><span class="v">{{ runtimeLabel }}</span></div>
      <div class="kv"><span class="k">用例总数</span><span class="v">{{ grader?.testCount ?? '—' }}</span></div>
      <div class="kv"><span class="k">单例时限</span><span class="v">{{ grader?.timeoutSeconds != null ? `${grader.timeoutSeconds} s` : '—' }}</span></div>
      <div class="kv"><span class="k">内存上限</span><span class="v">{{ grader?.memoryMiB != null ? `${grader.memoryMiB} MiB` : '—' }}</span></div>
      <div class="kv"><span class="k">比较方式</span><span class="v">{{ grader?.comparison ?? '结构比较 · 忽略空格与对象键序' }}</span></div>
    </div>

    <p>
      <button v-if="submission.asset?.id" class="btn" :disabled="downloading" @click="download">
        {{ downloading ? '下载中…' : `下载源码包（${submission.asset.filename ?? 'ZIP'}）` }}
      </button>
    </p>
    <p class="prov">源码仅供查阅，不在本站执行；不自动安装依赖。</p>

    <template v-if="current">
      <div class="catalogue-rule"><span class="label">HTTP 用例评测</span><div class="line"></div></div>
      <EvalDetails :evaluation="current" />
    </template>
    <p v-else class="prov">尚无执行结果（任务可能仍在队列中）。</p>

    <div class="notice">用例的请求与期望内容属<b>隐藏题库</b>，此处不展示；本平台<b>不提供 QPS / 内存峰值认证数据</b>。</div>
  </div>
</template>
