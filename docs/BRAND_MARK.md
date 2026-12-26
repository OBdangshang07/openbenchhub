# OpenBenchHub 品牌标记

2026-09-24 用户在三方案对比中明确选择「01 几何框」。最终以可编辑 SVG 实现两段开放边框和中央方点，朱砂与墨色沿用 tokens.css；不更改页面主题、字体、纸纹和首页五幕结构。

## 交付与接入

- `frontend/src/components/BrandMark.vue`：页头使用 48px；首页既有朱砂底品牌印记使用反白版。
- `frontend/public/brand/openbenchhub-mark.svg`：独立品牌资产，viewBox 0 0 64 64。
- `frontend/public/favicon.svg`：同一几何；深色浏览器主题下将墨色部分改成纸色，保证辨识度。
- `frontend/index.html`：SVG favicon 带 geometric-1 版本参数，避免旧图标缓存。
- 页面组件使用 `--seal` / `--ink` / `--seal-on`。独立文件使用对应色值 #AE3A20 / #221D13 / #F6F1E4。修改主几何时须同步三份资产。

品牌图形为装饰性 SVG（aria-hidden），链接可访问名称来自旁边的 OpenBenchHub 文本。没有引入新的依赖或位图下载。

## 探索过程

Codex 与实际 Kimi Code `kimi-code/k3` 做过设计讨论。第一版杆秤被用户否决，已撤回，草稿归档到忽略目录 `.runtime/polish-20260924/rejected-brand`，不随 frontend/public 发布。

随后使用内置 image_gen（imagegen 技能，未使用 API/CLI fallback）生成三方向对比板；用户选定几何框后，由 Codex 将该方向制作成原生 SVG。图像生成结果是方向预览，生产资产是矢量文件。预览与实际页头截图位于 `.runtime/polish-20260924/brand-*`。

### 方向板生成提示词

Use case: logo-brand. Create a beautifully art-directed identity exploration board for OpenBenchHub, a community AI benchmark registry and evaluation platform. THREE DISTINCT logo proposals side by side on warm ivory #F3EFE3, restrained deep cinnabar #AE3A20 and near-black #272720 only. Very refined editorial modernism, a research institute meets a thoughtful software brand. Pure flat vector-like shapes, bold clear silhouettes, optical precision, ample but controlled whitespace. NO Chinese characters, NO scales, NO scales-of-justice, NO ruler drawing, NO literal book, NO leaf, NO gear, NO robot, NO stars/sparkles, NO circuits, NO gradients, NO shadows, NO mock paper texture. Candidate 01: an abstract open square aperture formed by two interlocking thick geometric brackets, with an offset small square indicating a shared reference point; compact and distinctive. Candidate 02: a highly refined compact custom OB ligature or monogram, single coherent continuous silhouette, sophisticated and legible, NOT a normal font typed in a circle. Candidate 03: an abstract circular aperture with three carefully spaced reference cuts, asymmetric but balanced, meaning openness and measurement, NOT a chart or power button. Each column shows its large mark, then the same small mark beside the exact wordmark 'OpenBenchHub' in a confident editorial serif, then a row of crisp tiny reproductions at apparent 16, 24, 32 pixels so suitability in an app can be judged. Small labels only '01', '02', '03'. Arrange on one wide professional design presentation board. Marks should feel purposeful, quiet and mature, not clipart or a generic logo template. These are new alternatives to a rejected literal steelyard logo; prioritize aesthetic quality and instantly recognizable silhouette.
