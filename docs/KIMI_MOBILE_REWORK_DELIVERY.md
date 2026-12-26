# Kimi K3 移动端重做交付（2026-09-25，第二轮）

执行模型：kimi-code / k3（本会话实际执行者，未换模型）。范围遵守 `docs/KIMI_MOBILE_REWORK_BRIEF.md`（含顶部新增底栏小节）与 `docs/KIMI_MOBILE_REWORK_FEEDBACK.md`：仅改动 `frontend/src` 产品代码与本文件；未动后端、契约、锁文件、Docker、scripts、.env；隔离环境只读浏览，未创建内容或投票。

## 一、第二轮反馈的处理对应

| 反馈项 | 处理 |
| --- | --- |
| 390px 页头 166px、目录按钮换行 | 页头收紧到约 64–76px（实测 67px）：隐藏副标题与刊头注记，品牌章缩至 36px，品牌名 22px；420px 以下 19px、按钮缩小；360px 以下 18px。实测 320px 时品牌与「搜索/更多」按钮同行且不重叠（间距 10px）。 |
| 普通列表仍是桌面宽表 | `BLedgerTable` 在 ≤760px 默认转为**带字段名的纵向卡片**：组件运行时读取 `thead` 文字按列注入 `td[data-label]`，CSS 渲染「字段名 + 值」块；`colspan` 行（展开详情/空状态）不打标签、占整卡。覆盖全部 30+ 使用处（个人基准/作品、后台用户、审核/作品管理、举报、模型目录等），无需逐页改模板、无双份 DOM。**真实矩阵 opt-in**：`RankingBoard` 加 `class="matrix"`，保留局部横滚（虚线滚动框 + 常显细滚动条 + 列内折行）。桌面表格完全不变。 |
| 样式优先级（layout.css 早于 readability.css） | 新增 **`frontend/src/styles/mobile.css`**，在 `main.ts` 中最后加载；第一轮写入 layout.css 的移动规则已全部迁移至此并清理，layout.css 恢复原貌。无新增无命名 `!important`（仅 reduced-motion 标准段）。 |
| 小按钮 28px/22px | `(pointer: coarse)` 下 `.icon-btn`（含 BIdCell 复制、toast 关闭）点击区域扩至 44×44px，图标本身不放大；按钮/tab/分页/菜单项同样 ≥44px；表单控件 16px 防 iOS 自动放大。 |
| 底栏遮挡协调 | 层级：底栏 z-index 110 < compare-bar 120 < 弹窗遮罩 150 < toast 200；`.page` 与页脚为底栏留出 `56px + safe-area`；toast/对比栏底部偏移到底栏之上；盲评投票吸附条用 `--bottom-bar-h` 变量让位；输入框/文本域聚焦时底栏隐藏（`.kb-hidden`），失焦恢复；桌面不渲染底栏。 |
| 底栏主导航 | 固定四入口 **首页 / 基准库 / 排行榜 / 我的**，序号+文字沿用主题 token，当前项朱红 + `aria-current="page"`；「我的」未登录跳 `/login?redirect=/me`；只切换页面，不含提交/破坏性操作；顶部「更多」打开完整菜单（全部 6 个栏目 + 搜索 + 账号 + 新建基准），「搜索」钮直接展开菜单并聚焦搜索框。 |

## 二、第一轮保留的改动（仍有效）

- `App.vue`：菜单 `aria-expanded`/`aria-controls`、Escape 关闭并还焦、路由变化自动关闭、打开后焦点移入、流内面板（不遮罩正文、无需背景滚动锁）、未登录菜单内含注册入口（`.mobile-only`，桌面不渲染）。
- `BDialog.vue`：flex 列布局，头/脚固定、仅内容内部滚动；≤640px 满宽、safe-area、关闭钮 44px、底部按钮整行；busy 锁定与焦点恢复未动。
- `AdminLayout.vue`：≤900px 侧导航折叠为「管理菜单」开关（aria 状态、选路自动收起），≤560px 单列。
- `BSubmissionPane.vue` / `FrontendBody.vue`：预览/阅读高度经 CSS 变量下发，小屏以 `62svh`/`70svh` 封顶。
- `PairVoteView.vue`：≤760px 单栏依次阅读，投票区 sticky 吸附（底栏之上），匿名逻辑未动。
- `home.css`：馆藏卡片 `min(340px, 80vw)`、首幕间距收紧、按钮整行。
- `RankingBoard.vue`：≤760px 身份列收窄、分项 min-width 归零、summary 44px。
- `mobile.css`：`prefers-reduced-motion` 全局支持。

## 三、实际验证（已执行）

- `npm run build`（含 `vue-tsc --noEmit` 类型检查）——通过，exit 0（最终构建含全部改动）。
- 浏览器实测（Playwright + headless Chromium，隔离实例 `localhost:5186` + API `18086`）：
  - 页头高度：390/360/320/430/768 均为 **67px**；1280 桌面 256px（原样）。
  - 底栏：≤900 `display:flex`、桌面 `none`；菜单开合与 Escape 后 `aria-expanded=false` 脚本断言通过。
  - 无整页横向溢出：首页/基准库/排行榜/基准详情/模型目录 @ 320–430 与 768、1280、1440 全部 `hOverflow=0`。
  - 卡片化表格：模型目录 @390 截图确认「模型/厂商/修订/状态/标识」字段名纵向呈现，无横滚。
  - 桌面回归：首页 @1440/1280 与基准详情 @1280 视觉与改版前一致（刊头、双线导航、证书双栏、无注册按钮、无底栏）。
  - 截图与脚本在 `.runtime/kimi-mobile-shots/`（r2-/r3- 前缀为第二轮结果）。

## 四、未验证 / 需 Codex 验收

- 需登录或管理员会话的页面（`/me/*`、`/new/*`、提交作品、盲评实际投票、`/admin/*` 全路由、BDialog 实弹窗、底栏「我的」登录跳转）未做浏览器交互验收——卡片化与弹窗走共享组件，代码层面已复核；fixtures 已有，可由 Codex 全路由巡检确认。
- 矩阵榜横滚外观：隔离数据总榜未发布，RankingBoard 矩阵模式仅有代码与样式审查，无真实多行数据截图。
- 输入法弹起时底栏隐藏：基于 focusin/focusout，headless 无法模拟软键盘，真机待验。
- 触屏 44px 规则在 `(pointer: coarse)` 下生效，headless（fine 指针）未触发，桌面不受影响已实测。

## 五、协作边界确认

未修改 `scripts/`、后端、契约、锁文件、Docker、`.env`；未访问生产；隔离环境仅只读浏览。最终审查/回归与部署由 Codex 负责。

## Codex 整合后的补充

以上为 Kimi 退出时的交付记录。随后 Codex 修正了 320px 实际文字重叠（搜索改为图标）、底栏编号和可访问名称、非文本控件误判、搜索关闭后的焦点、失焦恢复底栏截断触屏提交、卡片长标识换行和 Safari 输入框收缩，并为横滚榜单补充可见提示。`layout.css` 的空行差异已清理。

登录、发布、投票、管理员弹窗、实际合成榜单和模型面板的最终验收见 MOBILE_REWORK.md 及 `.runtime/mobile-rework-20260925/verification.json`；这些是 Codex 后续执行的验证，不追溯计入 Kimi 的原始验证范围。
