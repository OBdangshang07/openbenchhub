<script setup lang="ts">
/**
 * 作品内容呈现栏（匿名对比 / 作品对比 / 评审工作台共用）：
 * 静态站点 iframe 沙箱预览、KaTeX 文本阅读栏、纯文件降级提示。
 * iframe 沙箱规则同详情页：sandbox="allow-scripts" referrerpolicy="no-referrer"，
 * 绝不加 allow-same-origin / 弹窗 / 顶层导航，也不开放作品自行 Fullscreen 权限。
 * 文本栏通过 defineExpose 暴露 scroller，供父级做同步滚动。
 *
 * 单侧全屏与桌面尺寸预览（docs/COMPARISON_FULLSCREEN.md，fullscreenEnabled 开启时）：
 * - 点击「全屏查看」优先使用浏览器 Fullscreen API；不支持/被拒绝时降级为
 *   占满页面的查看层（手机可用）。只扩展视图：不请求作品详情、不揭晓、不投票。
 * - iframe 始终保持同一 DOM 实例与同一 src：展开/退出/切换显示尺寸只原地切换
 *   容器样式，不 Teleport、不 v-if 重建，保留作品交互与滚动状态。
 * - 页面覆盖层：body 滚动锁、沿祖先链的背景 inert（保留原值、退出恢复）、Tab
 *   焦点圈定、focusin 守卫把落到背景的焦点拉回层内、退出后焦点归还、安全区
 *   padding；占满视口用 position:fixed inset:0（等价 100dvh 覆盖）。
 *   跨源 iframe 获焦后 Escape 不一定传至父页，故「退出全屏」按钮始终显示在工具栏，
 *   不承诺拦截 iframe 内键盘。原生全屏下用户按 Esc 由浏览器退出，经
 *   fullscreenchange 同步清理；请求被拒绝、卸载、作品切换均正确释放锁与焦点。
 * - 网页作品可选自适应窗口（默认）/ 桌面 1280×800 / 宽屏 1440×900：固定尺寸给
 *   iframe 真实 CSS 视口，外层等比缩放；「适合窗口」自动缩放，「原始大小」在
 *   面板内横纵滚动，绝不撑宽页面。可用空间由 ResizeObserver + window resize
 *   实测（含视口旋转/缩放）。文字稿只提供全屏阅读，纯文件/空内容无入口。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import type { BlindArtifact } from '@/lib/types';
import { renderMathMarkdown } from '@/lib/math-markdown';
import ImageGallery from '@/components/ImageGallery.vue';
import {
  claimPaneFullscreen,
  isCurrentPane,
  lockBackground,
  releasePaneFullscreen,
  unlockBackground,
  type PaneFullscreenHandle,
} from '@/lib/pane-fullscreen';

const props = withDefaults(defineProps<{
  artifact?: BlindArtifact | null;
  /** Authenticated/public asset view only; anonymous views use artifact.images. */
  imageAssetId?: string;
  imageOriginals?: boolean;
  /** 预览 / 阅读区高度（px，仅内嵌态生效；全屏态占满可用空间） */
  height?: number;
  /** 启用单侧全屏查看与网页视口控件（PairVoteView / CompareView 开启）。 */
  fullscreenEnabled?: boolean;
  /** 侧别标签：全屏标题与可访问名称；匿名场景只写「左侧作品」「右侧作品」。 */
  sideLabel?: string;
}>(), { height: 480, fullscreenEnabled: false, sideLabel: '' });

const html = computed(() => (props.artifact?.textContent ? renderMathMarkdown(props.artifact.textContent) : ''));
const previewUrl = computed(() => props.artifact?.previewUrl ?? '');
const frameElement = ref<HTMLIFrameElement | null>(null);
const frameState = ref<'loading' | 'loaded' | 'slow' | 'error'>('loading');
let frameTimer: ReturnType<typeof setTimeout> | undefined;
function loadingFrame(): void {
  clearTimeout(frameTimer);
  frameState.value = 'loading';
  if (previewUrl.value) frameTimer = setTimeout(() => { frameState.value = 'slow'; }, 20000);
}
function frameLoaded(): void { clearTimeout(frameTimer); frameState.value = 'loaded'; }
function frameFailed(): void { clearTimeout(frameTimer); frameState.value = 'error'; }
function reloadFrame(): void { loadingFrame(); if (frameElement.value) frameElement.value.src = previewUrl.value; }
watch(previewUrl, loadingFrame, { immediate: true });
onBeforeUnmount(() => clearTimeout(frameTimer));
const isWeb = computed(() => !!previewUrl.value);
const isImages = computed(() => !!props.imageAssetId || !!props.artifact?.images?.length);
const isText = computed(() => !isWeb.value && !!html.value);
const hasContent = computed(() => isWeb.value || isText.value || isImages.value);
const canFullscreen = computed(() => props.fullscreenEnabled && hasContent.value);

const frameTitle = computed(() => (props.sideLabel ? `${props.sideLabel}预览` : '作品预览'));
const fsTitle = computed(() => (props.sideLabel ? `${props.sideLabel} · 全屏查看` : '作品全屏查看'));

/* ---- 网页视口尺寸（仅网页作品；文字稿无尺寸控件） ---- */
type ViewportMode = 'auto' | 'desktop1280' | 'wide1440' | 'mobile390';
const VIEWPORTS: Record<Exclude<ViewportMode, 'auto'>, { w: number; h: number; label: string }> = {
  desktop1280: { w: 1280, h: 800, label: '桌面 1280×800' },
  wide1440: { w: 1440, h: 900, label: '宽屏 1440×900' },
  mobile390: { w: 390, h: 844, label: '手机 390×844' },
};
const viewportMode = ref<ViewportMode>('auto');
/** fit=适合窗口（等比缩放）；actual=原始大小（面板内滚动） */
const fitMode = ref<'fit' | 'actual'>('fit');
const fixedViewport = computed(() => (viewportMode.value === 'auto' ? null : VIEWPORTS[viewportMode.value]));

/* ---- 可用空间实测（ResizeObserver；视口旋转/缩放经 window resize 兜底） ---- */
const root = ref<HTMLElement | null>(null);
const stage = ref<HTMLElement | null>(null);
const exitBtn = ref<HTMLElement | null>(null);
const stageSize = ref({ w: 0, h: 0 });
function measure(): void {
  const el = stage.value;
  if (el) stageSize.value = { w: el.clientWidth, h: el.clientHeight };
}
let ro: ResizeObserver | null = null;
onMounted(() => {
  if (typeof ResizeObserver !== 'undefined' && stage.value) {
    ro = new ResizeObserver(measure);
    ro.observe(stage.value);
  }
  window.addEventListener('resize', measure);
  document.addEventListener('fullscreenchange', onFsChange);
});

/** 适合窗口时的等比缩放比；空间未测得（jsdom 等）时按 1 处理。 */
const scale = computed(() => {
  const vp = fixedViewport.value;
  if (!vp || fitMode.value !== 'fit') return 1;
  const { w, h } = stageSize.value;
  if (w <= 0 || h <= 0) return 1;
  return Math.min(w / vp.w, h / vp.h);
});

const stageClass = computed(() => ({
  'stage-images': isImages.value,
  /* 只有网页/文本栏占固定高度；空态/纯文件保持固有高度，不留大块空白 */
  'stage-framed': hasContent.value,
  'stage-fixed': !!fixedViewport.value,
  'stage-fit': !!fixedViewport.value && fitMode.value === 'fit',
  'stage-actual': !!fixedViewport.value && fitMode.value === 'actual',
}));
/* 高度经 CSS 变量下发：小屏在样式内用 svh 上限避免占满整屏；全屏态改为 flex 撑满 */
const stageStyle = computed(() => ({ '--pane-h': `${props.height}px` }));
const scalerStyle = computed(() => {
  const vp = fixedViewport.value;
  if (!vp) return { width: '100%', height: '100%' };
  if (fitMode.value === 'fit') {
    const s = scale.value;
    return { width: `${vp.w * s}px`, height: `${vp.h * s}px` };
  }
  return { width: `${vp.w}px`, height: `${vp.h}px` };
});
/** 固定视口：iframe 始终拿真实 CSS 视口尺寸，适合窗口时由 transform 等比缩放。 */
const frameStyle = computed(() => {
  const vp = fixedViewport.value;
  if (!vp) return undefined;
  const s = fitMode.value === 'fit' ? scale.value : 1;
  return {
    width: `${vp.w}px`,
    height: `${vp.h}px`,
    transform: `scale(${s})`,
    transformOrigin: 'top left',
  };
});

/* ---- 全屏状态 ---- */
const expanded = ref(false);
/** true=浏览器原生全屏；false=页面覆盖层后备 */
const nativeActive = ref(false);
let previousFocus: HTMLElement | null = null;
/** 展开会话代际：收起/重新展开后，迟到的 requestFullscreen 结果一律作废 */
let expandSeq = 0;

const handle: PaneFullscreenHandle = { collapse: () => { void collapse(); } };

async function expand(): Promise<void> {
  if (!canFullscreen.value || expanded.value) return;
  const seq = ++expandSeq;
  const originFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null;
  claimPaneFullscreen(handle); // 页面最多一份展开：先收起其他栏
  // 背景锁（滚动锁/动画禁用/祖先链 inert）带所有权，旧栏异步收尾不会误释
  if (root.value) lockBackground(handle, root.value);
  previousFocus = originFocus;
  expanded.value = true;
  await nextTick();
  if (seq !== expandSeq || !expanded.value || !isCurrentPane(handle)) return;
  // 跨源 iframe 内 Tab 不会冒泡到父页，focusin 守卫把落到背景的程序化焦点拉回层内
  document.addEventListener('focusin', onFocusIn);
  const el = root.value;
  let native = false;
  if (el && typeof el.requestFullscreen === 'function' && document.fullscreenEnabled) {
    try {
      await el.requestFullscreen();
      // 不以 resolve 为准：核验实际 fullscreenElement 是否仍为本栏
      native = document.fullscreenElement === el;
    } catch {
      // 同一栏重新展开时，旧请求可能已使此元素进入全屏，以浏览器实际状态为准。
      native = document.fullscreenElement === el;
    }
  }
  if (seq !== expandSeq || !expanded.value) {
    // 本次展开已被收起或重新展开接管：仅在无人接管时退出误得的全屏
    if (!expanded.value && native && document.fullscreenElement === el) {
      void document.exitFullscreen().catch(() => {});
    }
    return;
  }
  nativeActive.value = native;
  await nextTick();
  if (seq === expandSeq && expanded.value && isCurrentPane(handle)) {
    (exitBtn.value ?? root.value)?.focus();
  }
}

async function collapse(): Promise<void> {
  if (!expanded.value) return;
  if (nativeActive.value && document.fullscreenElement === root.value) {
    // 立即收尾视图与锁（模块所有权守卫确保不干扰已接管的新栏）；
    // fullscreenchange 随后到达时 onFsChange 幂等空转
    finishCollapse();
    try {
      await document.exitFullscreen();
    } catch {
      /* 忽略：状态已收尾 */
    }
    return;
  }
  finishCollapse();
}

/** 幂等收尾：恢复焦点/背景锁/全局标记；焦点仅在页面未被后续展开接管时归还。 */
function finishCollapse(): void {
  if (!expanded.value) return;
  expandSeq++;
  expanded.value = false;
  nativeActive.value = false;
  document.removeEventListener('focusin', onFocusIn);
  const restoreFocus = isCurrentPane(handle);
  unlockBackground(handle);
  releasePaneFullscreen(handle);
  const f = previousFocus;
  previousFocus = null;
  if (restoreFocus && f?.isConnected) f.focus();
}

/** 原生全屏被外部退出（用户 Esc / 浏览器 UI / 元素被移除）时同步状态。 */
function onFsChange(): void {
  if (!expanded.value || !isCurrentPane(handle)) return;
  if (document.fullscreenElement === root.value) nativeActive.value = true;
  else if (nativeActive.value) finishCollapse();
}

/** 焦点落到层外（背景未被 inert 拦住的程序化聚焦等）时拉回层内。
 *  仅限当前持有栏：交接期间旧栏守卫不再抢焦点，避免互相拉扯。 */
function onFocusIn(e: FocusEvent): void {
  if (!expanded.value || !isCurrentPane(handle)) return;
  const t = e.target;
  if (t instanceof Node && root.value && !root.value.contains(t)) {
    (exitBtn.value ?? root.value)?.focus();
  }
}

/* 换组/切模式导致作品变化：关闭预览并复位显示尺寸，避免旧内容全屏悬留。
   多源 watch 逐项比较原始值：父级重建等价 artifact 对象不会误触发。 */
watch(
  [
    () => props.artifact?.previewUrl ?? '',
    () => props.artifact?.textContent ?? '',
    () => props.artifact?.downloadableFileOnly ?? false,
    () => props.imageAssetId ?? '',
    () => props.artifact?.images?.map(i=>i.displayUrl).join('|') ?? '',
  ],
  () => {
    void collapse();
    viewportMode.value = 'auto';
    fitMode.value = 'fit';
  },
);

onBeforeUnmount(() => {
  expandSeq++; // 作废在途的 requestFullscreen 结果
  ro?.disconnect();
  ro = null;
  window.removeEventListener('resize', measure);
  document.removeEventListener('fullscreenchange', onFsChange);
  document.removeEventListener('focusin', onFocusIn);
  if (nativeActive.value && root.value && document.fullscreenElement === root.value) {
    void document.exitFullscreen().catch(() => {});
  }
  finishCollapse(); // 释放背景锁/焦点/全局标记，绝不遗留
});

const FOCUSABLE = 'button:not(:disabled),select:not(:disabled),input:not(:disabled),textarea:not(:disabled),a[href],iframe,[tabindex="0"]';
function trapTab(e: KeyboardEvent): void {
  const list = [...(root.value?.querySelectorAll<HTMLElement>(FOCUSABLE) ?? [])]
    .filter((el) => el.getClientRects().length > 0);
  if (!list.length) {
    e.preventDefault();
    root.value?.focus();
    return;
  }
  if (e.shiftKey && document.activeElement === list[0]) {
    e.preventDefault();
    list.at(-1)?.focus();
  } else if (!e.shiftKey && document.activeElement === list.at(-1)) {
    e.preventDefault();
    list[0]?.focus();
  }
}

function onKeydown(e: KeyboardEvent): void {
  if (!expanded.value) return;
  if (e.key === 'Escape') {
    // 原生全屏下 Esc 通常被浏览器拦截并自行退出（fullscreenchange 兜底）；
    // 页面覆盖层或事件仍能到达时在此直接退出。iframe 夺焦时收不到本事件，
    // 退出始终可点工具栏按钮完成。
    if (!nativeActive.value) {
      e.preventDefault();
      e.stopPropagation();
      void collapse();
    }
    return;
  }
  if (e.key === 'Tab') {
    trapTab(e);
    return;
  }
  // 方向键等不冒泡到父页快捷投票监听（父页另有 paneFullscreenActive 兜底）
  if (e.key === 'ArrowLeft' || e.key === 'ArrowRight' || e.key === 'ArrowUp' || e.key === 'ArrowDown') {
    e.stopPropagation();
  }
}

/** 可滚动元素（仅文本栏；iframe 跨域不可控、降级牌无滚动，均为 null）。 */
const scroller = ref<HTMLElement | null>(null);
defineExpose({ scroller });
</script>

<template>
  <div
    ref="root"
    class="b-submission-pane"
    :class="{ 'fs-open': expanded, 'fs-fallback': expanded && !nativeActive }"
    :role="expanded ? 'dialog' : undefined"
    :aria-modal="expanded ? true : undefined"
    :aria-label="expanded ? fsTitle : undefined"
    :tabindex="expanded ? -1 : undefined"
    @keydown="onKeydown"
  >
    <div v-if="$slots.header && !expanded" class="pane-header"><slot name="header" /></div>

    <!-- 全屏工具栏：标题与退出按钮同排始终可达；宽屏用按钮组，窄屏用紧凑下拉（选项一致） -->
    <div v-if="expanded" class="fs-bar">
      <span class="fs-title">{{ fsTitle }}</span>
      <button ref="exitBtn" type="button" class="btn seal fs-exit" @click="collapse">退出全屏</button>
      <div v-if="isWeb" class="fs-controls">
        <div class="fs-chips" role="group" aria-label="显示尺寸">
          <button
            type="button"
            class="tab-chip"
            :class="{ active: viewportMode === 'auto' }"
            :aria-pressed="viewportMode === 'auto'"
            @click="viewportMode = 'auto'"
          >自适应窗口</button>
          <button
            v-for="(vp, key) in VIEWPORTS"
            :key="key"
            type="button"
            class="tab-chip"
            :class="{ active: viewportMode === key }"
            :aria-pressed="viewportMode === key"
            @click="viewportMode = key"
          >{{ vp.label }}</button>
          <template v-if="fixedViewport">
            <button
              type="button"
              class="tab-chip"
              :class="{ active: fitMode === 'fit' }"
              :aria-pressed="fitMode === 'fit'"
              @click="fitMode = 'fit'"
            >适合窗口</button>
            <button
              type="button"
              class="tab-chip"
              :class="{ active: fitMode === 'actual' }"
              :aria-pressed="fitMode === 'actual'"
              @click="fitMode = 'actual'"
            >原始大小</button>
          </template>
        </div>
        <label class="tool-field fs-select">
          <span>显示尺寸</span>
          <select v-model="viewportMode" aria-label="显示尺寸">
            <option value="auto">自适应窗口</option>
            <option value="desktop1280">桌面 1280×800</option>
            <option value="wide1440">宽屏 1440×900</option>
            <option value="mobile390">手机 390×844</option>
          </select>
        </label>
        <label v-if="fixedViewport" class="tool-field fs-select">
          <span>缩放</span>
          <select v-model="fitMode" aria-label="缩放方式">
            <option value="fit">适合窗口</option>
            <option value="actual">原始大小</option>
          </select>
        </label>
      </div>
    </div>

    <!-- 内嵌紧凑控件：全屏入口 + 网页显示尺寸选择。展开时隐藏但不销毁，
         退出后焦点可归还到同一「全屏查看」按钮 -->
    <div v-if="canFullscreen" v-show="!expanded" class="pane-tools">
      <button type="button" class="btn sm tool-expand" :aria-label="`${sideLabel || '作品'}：全屏查看`" @click="expand">⛶ 全屏查看</button>
      <template v-if="isWeb">
        <label class="tool-field">
          <span>显示尺寸</span>
          <select v-model="viewportMode" aria-label="显示尺寸">
            <option value="auto">自适应窗口</option>
            <option value="desktop1280">桌面 1280×800</option>
            <option value="wide1440">宽屏 1440×900</option>
            <option value="mobile390">手机 390×844</option>
          </select>
        </label>
        <label v-if="fixedViewport" class="tool-field">
          <span>缩放</span>
          <select v-model="fitMode" aria-label="缩放方式">
            <option value="fit">适合窗口</option>
            <option value="actual">原始大小</option>
          </select>
        </label>
      </template>
    </div>

    <div ref="stage" class="pane-stage" :class="stageClass" :style="stageStyle">
      <!-- 单一 iframe 实例：视口模式/全屏切换只改外层样式，不重建、不换 src -->
      <div v-if="isWeb" class="vp-scaler" :style="scalerStyle">
        <iframe
          ref="frameElement"
          class="pane-frame"
          :style="frameStyle"
          :src="previewUrl"
          sandbox="allow-scripts"
          referrerpolicy="no-referrer"
          loading="lazy"
          :title="frameTitle"
          @load="frameLoaded"
          @error="frameFailed"
        ></iframe>
      </div>
      <ImageGallery v-else-if="isImages" :asset-id="imageAssetId" :images="artifact?.images" :originals="imageOriginals" />
      <div v-else-if="isText" ref="scroller" class="markdown pane-text" v-html="html"></div>
      <div v-else-if="artifact?.downloadableFileOnly" class="empty-plate">
        <div class="t">纯文件产物</div>
        此作品仅包含下载文件，请到作品详情页下载查看。
      </div>
      <div v-else class="empty-plate"><div class="t">暂无数据</div>此作品暂无可展示的内容。</div>
    </div>
    <div v-if="isWeb" class="preview-load-state" role="status">
      <span v-if="frameState === 'loading'">正在载入预览页面…</span>
      <span v-else-if="frameState === 'slow'">预览尚未完成加载，可重新载入或检查作品的外部资源。</span>
      <span v-else-if="frameState === 'error'">浏览器未能完成预览加载，请重试。</span>
      <span v-else>页面已载入，显示空白时可重新载入预览。</span>
      <button type="button" class="btn sm" @click="reloadFrame">重新载入预览</button>
    </div>
  </div>
</template>

<style scoped>
.b-submission-pane { display: flex; flex-direction: column; gap: 10px; min-width: 0; }
.preview-load-state { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:10px; color:var(--ink-3); font-size:var(--text-small); }
.stage-images { overflow:auto; }
.stage-images :deep(.image-gallery) { height:100%; }
.stage-images :deep(.image-stage) { flex:1; min-height:140px; height:auto; }
.pane-header { min-width: 0; }

.pane-tools { display: flex; flex-wrap: wrap; gap: 8px 12px; align-items: center; }
.tool-expand { letter-spacing: .06em; }
.tool-field { display: inline-flex; align-items: center; gap: 6px; font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); letter-spacing: .08em; }
.tool-field select {
  border: 1px solid var(--hairline-dark); background: var(--paper); border-radius: 2px;
  font-family: var(--mono); font-size: var(--text-meta); color: var(--ink); padding: 3px 6px;
}

.pane-stage { min-height: 0; min-width: 0; position: relative; }
/* 仅网页/文本栏占固定高度；空态/纯文件保持固有高度（含未开启全屏的使用者） */
.pane-stage.stage-framed { height: var(--pane-h); }
.vp-scaler { width: 100%; height: 100%; outline: 1px solid var(--hairline); outline-offset: -1px; }
/* iframe 自身无 border：固定视口模式下 innerWidth/innerHeight 恰好为 1280×800 / 1440×900，
   边框由外层 .vp-scaler 的 outline 承担（outline 不参与盒模型） */
.pane-frame { width: 100%; height: 100%; border: 0; background: #fff; display: block; }
.pane-text {
  height: 100%;
  overflow-y: auto; border: 1px solid var(--hairline);
  background: var(--paper); padding: 16px 20px;
  font-family: var(--serif); font-size: var(--text-body); line-height: 1.85;
}
/* 固定视口：适合窗口时居中且不外溢；原始大小时面板内横纵滚动，绝不撑宽页面 */
.stage-fixed.stage-fit { display: flex; align-items: center; justify-content: center; overflow: hidden; }
.stage-fixed.stage-fit .vp-scaler { flex: none; }
.stage-fixed.stage-actual { overflow: auto; }
.stage-fixed.stage-actual .vp-scaler { margin: 0 auto; }

/* 全屏（原生 :fullscreen 与页面覆盖层共用布局）：纸面底、安全区 padding、内容撑满 */
.b-submission-pane.fs-open { gap: 0; background: var(--paper); }
.b-submission-pane.fs-open:fullscreen,
.b-submission-pane.fs-fallback {
  display: flex; flex-direction: column; gap: 10px;
  padding:
    calc(10px + env(safe-area-inset-top, 0px))
    calc(12px + env(safe-area-inset-right, 0px))
    calc(12px + env(safe-area-inset-bottom, 0px))
    calc(12px + env(safe-area-inset-left, 0px));
  background: var(--paper);
}
/* 覆盖层：position:fixed inset:0 占满可视区域（等价 100dvh 覆盖，含动态工具栏），
   z-index 高于弹窗(150)与手机底栏(110)，背景不可点 */
.b-submission-pane.fs-fallback { position: fixed; inset: 0; z-index: 200; overflow: hidden; }
.b-submission-pane.fs-open .pane-stage { flex: 1 1 auto; height: auto; min-height: 0; }
.b-submission-pane.fs-open .vp-scaler { outline-color: var(--hairline-dark); }
.b-submission-pane.fs-open .pane-text { border-color: var(--hairline-dark); }

.fs-bar { flex: none; display: flex; align-items: center; flex-wrap: wrap; gap: 8px 14px; border-bottom: 3px double var(--ink); padding-bottom: 10px; }
.fs-title { font-family: var(--serif); font-weight: 700; font-size: var(--text-emphasis); letter-spacing: .08em; }
.fs-controls { display: flex; flex-wrap: wrap; gap: 8px 12px; align-items: center; order: 1; }
.fs-chips { display: flex; flex-wrap: wrap; gap: 8px; }
.fs-select { display: none; }
.fs-exit { margin-left: auto; min-height: 40px; order: 2; }

@media (max-width: 760px) {
  .pane-stage.stage-framed { height: min(var(--pane-h), 62svh); }
  .b-submission-pane.fs-open .pane-stage { height: auto; }
  .pane-text { padding: 14px 16px; }
  /* 窄屏工具栏：标题+退出同排，尺寸控件换成紧凑下拉，避免工具栏挤占作品区 */
  .fs-bar { gap: 6px 10px; padding-bottom: 8px; }
  .fs-title { font-size: var(--text-body); flex: 1 1 0; min-width: 0; overflow-wrap: anywhere; }
  .fs-exit { min-height: 44px; padding-top: 6px; padding-bottom: 6px; flex: 0 0 auto; order: 1; }
  .fs-controls { flex: 1 1 100%; gap: 6px 10px; order: 2; }
  .fs-chips { display: none; }
  .fs-select { display: inline-flex; }
  .fs-select select { min-height: 40px; }
}
</style>

<!-- BPage 进入动画（.view-rise 的 transform）期间会破坏覆盖层 fixed 定位：展开时禁用 -->
<style>
body.pane-fs-open .view-rise { animation: none; }
</style>
