<script setup lang="ts">
/**
 * FRONTEND · 前端：独立 iframe 预览 + 原始文件下载 + 同题作品墙。
 * 预览规则（手册 §4）：sandbox="allow-scripts" referrerpolicy="no-referrer"，
 * 绝不加 allow-same-origin / 弹窗 / 顶层导航；隐藏作品的预览会 404，给出提示。
 */
import { ref } from 'vue';
import { downloadAsset } from '@/lib/api/assets';
import { useToastStore } from '@/stores/toast';
import type { SubmissionView, VersionView } from '@/lib/types';
import { saveBlob } from './details';
import { BSubmissionPane } from '@/components/bureau';

const props = defineProps<{
  submission: SubmissionView;
  version: VersionView;
}>();

const toast = useToastStore();
const downloading = ref(false);

async function download(): Promise<void> {
  const asset = props.submission.asset;
  if (!asset?.id) return;
  downloading.value = true;
  try {
    const blob = await downloadAsset(asset.id);
    saveBlob(blob, asset.filename ?? `submission-${props.submission.id}`);
  } catch (e) {
    toast.error(e, '下载失败');
  } finally {
    downloading.value = false;
  }
}
</script>

<template>
  <div>
    <div class="notice">
      作品在<b>独立预览站点</b>的沙箱中渲染，不在本站 DOM 内执行；浏览器沙箱不构成对全部外网导航的严格禁止证明。
    </div>

    <!-- 预览 -->
    <div v-if="submission.status === 'HIDDEN' || submission.status === 'OWNER_HIDDEN'" class="empty-plate">
      <div class="t">预览已随作品隐藏</div>
      作品被隐藏后，预览端点同步返回 404，无法再行查看。
    </div>
    <template v-else-if="submission.previewUrl">
      <BSubmissionPane :artifact="{ previewUrl: submission.previewUrl }" :height="560" fullscreen-enabled side-label="作品" />
      <p class="prov" style="margin-top:8px">
        预览地址 <code>{{ submission.previewUrl }}</code>
        · <a :href="submission.previewUrl" target="_blank" rel="noreferrer noopener">新窗口开启</a>
      </p>
    </template>
    <div v-else class="empty-plate">
      <div class="t">{{ submission.asset?.preview?.status === 'NEEDS_BUILD' ? '需要提供构建后的网页' : submission.asset?.preview?.status === 'CHOOSE_ENTRY' ? '需要选择网页入口' : '暂时没有网页预览' }}</div>
      {{ submission.asset?.preview?.message || '请检查作品状态和附件中的 HTML 入口，可在草稿工作台选择入口后发布。' }}
    </div>

    <!-- 原始文件与作品墙 -->
    <div class="drawer-filters" style="margin-top:16px">
      <button v-if="submission.asset?.id" class="btn" :disabled="downloading" @click="download">
        {{ downloading ? '下载中…' : `下载原始文件（${submission.asset.filename ?? 'asset'}）` }}
      </button>
      <RouterLink v-if="version.slug" class="btn" :to="{ name: 'benchmark-version', params: { slug: version.slug, number: version.number } }">
        同题作品墙 →
      </RouterLink>
    </div>
    <p class="prov">匿名对比偏好不构成模型总能力的证明；原始票数见基准页的社区统计。</p>
  </div>
</template>
