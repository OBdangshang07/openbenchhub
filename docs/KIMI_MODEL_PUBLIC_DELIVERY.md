# Kimi 前端交付说明 · 公开模型功能（本轮）

范围：仅公开模型功能（规范模型目录 / 模型档案 / 榜单链接 / 提交关联 / 作品身份链接）。
账户与管理员界面由另一会话负责，本交付未触碰 `lib/types.ts`、auth、`App.vue`、admin 视图、`lib/client.ts` 与 `contracts/`。

## 改动清单

| 文件 | 改动 |
| --- | --- |
| `frontend/src/lib/api/modelIdentities.ts` | 新增。公开封装：`listModelIdentities` / `getModelIdentity` / `getModelProfile` / `listModelResults` / `listModelArtifacts` / `resolveModelIdentity`，并导出契约响应类型别名（ModelIdentityView、ModelIdentityPage、ModelProfile、ModelVersionResult(Page)、ModelArtifact(Page)、Resolution、Alias、各 Query 类型）。类型全部取自生成契约，无手写字段。 |
| `frontend/src/components/DomainRadar.vue` | 新增。原生 SVG 六轴雷达，轴序 FRONTEND/BACKEND/MATH/ALGORITHM/RESEARCH/WRITING，刻度 0–100。**缺测轴不取点、不按 0 处理**：六轴齐全才画闭合填充多边形，部分覆盖只画开放虚线折线 + 实测点，轴标签逐个标实测值或「—」。带 `role="img"` 与 aria-label。 |
| `frontend/src/views/ModelsView.vue` | 重写为规范模型身份目录：服务端检索（300ms 防抖 + 请求闸）、状态筛选（全部/已归名确认/待确认，默认隐藏 MERGED）、BPager 分页、长名称/描述换行截断、加载/空/错误重试三态。受控执行目录说明保留为文案，不再在此页展示。 |
| `frontend/src/views/ModelDetailView.vue` | 新增 `/models/:id` 模型档案：头部（名称/厂商/修订/变体/来源/描述/状态章，PENDING 明示「待管理员归名确认、社区身份未核验」）；MERGED + canonicalId 时 `router.replace` 跳正身并保留 query；成绩面板 = 左雷达 + 右综合分/名次/覆盖率/达标测试/有效样本/状态 + 下方分项表；track（社区/平台）与 configuration 选择器写回 query 便于分享；多配置未选时不默选、提示用户选择；GLOBAL 显示固定批次（snapshot 标题/时间），SUITE/VERSION 缺 contextId 时给提示而非打 400；实时全结果（按版本分页、原榜名次不重排、领域筛选）与产物清单（链接原作品页）分区展示，各自独立闸与三态。 |
| `frontend/src/components/ModelPicker.vue` | 新增。提交用身份选择器：关键词检索目录（防抖 + 请求闸），下拉 listbox 键盘可达（↑↓/Enter/Esc），选中仅关联 `modelIdentityId` 不改写 run 原始声明；未找到时提示可自由声明待确认，不阻止提交；外部清空（表单重置/版本切换）同步复位。 |
| `frontend/src/views/authoring/SubmitView.vue` | 集成 ModelPicker；CreateInput 顶层携带 `modelIdentityId`；版本切换完整重置与「重置表单」均清空关联；加入 dirty 监听。**幂等键、pendingBody 锁定、未保存离开守卫、发布确认等原有门控全部保留未动。** |
| `frontend/src/components/RankingBoard.vue` | 模型名可点击：`/models/{modelIdentityId}?track=&configuration={identity.key}&scope={board.scope}&contextId={board.id}`（GLOBAL 的 board.id 即 snapshot ID，已对照后端核实）；`id="unpublished"` 占位与无身份行不生成链接；COMMUNITY 行按 `modelStatus` 显示「身份已归名确认 / 身份未核验」。三层榜单（总榜/基准集/单题）共用此组件，全部生效。 |
| `frontend/src/views/SubmissionDetailView.vue` | 运行声明栏新增「模型身份」：有 `modelIdentity` 时链接到档案页，PENDING 附注「待归名确认」；原声明 model 行保持原文展示。 |
| `frontend/src/router/index.ts` | 新增公共路由 `/models/:id`（name: `model-detail`，标题「模型档案」），懒加载。 |

## 设计/口径说明

- 主题沿用宣纸/墨色/朱砂与 bureau 组件（BPage/BLedgerTable/BFolioTabs/BPager/BStamp/BEmptyPlate），雷达仅用 token 变量；1280×960 下左右双栏，≤860px 单列堆叠。
- 分数全部来自 API；页面不做任何加权/平均计算。`RankingService.calculate` 已为所有 scope 计算 `domains`（SUITE/VERSION 缺领域 score=null），雷达直接消费。
- UNCONFIRMED_MODEL / INSUFFICIENT_SAMPLES / MISSING / AWAITING_SCORE / DISCONNECTED 等状态均有自然中文。
- 新模型（无成绩）页面完整：雷达区显示「尚无公开成绩」空态，结果/产物为空态牌，不报错。

## 验证记录（2026-09-24，合成 fixture 环境）

- `npm run build`（vue-tsc + vite）通过，无类型错误。
- 后端 :18082 / 前端 :5176 实测：
  - `GET /model-identities` 分页检索返回 fixture 身份；
  - `profile?track=COMMUNITY&scope=GLOBAL` 返回 selectedConfiguration、snapshot（六维榜单演示）、1 条 entry（rank 1, score 78.17, 六维 domains 齐全）；
  - `results` 名次保留原榜（rank=1，parts 含 samples/artifacts），`artifacts` 链接作品 id；
  - `/rankings/global` board.id = snapshot id，identity 含 modelIdentityId/modelStatus；
  - `/models` 与 `/models/{id}?track=COMMUNITY&scope=GLOBAL` 页面 200。
- 未做任何 git 操作；frontend 未跟踪用户工作保持原样。

## QA 修正（第二轮，Codex 走查反馈）

- **ModelPicker 竞态与可达性**：检索词变化 / 选中 / 清除 / 外部重置 / 卸载统一走 `discardPending()`——立即作废请求闸、清防抖定时器、清旧选项与错误，迟到响应不再回填已变化的检索词；`choose` 与键盘操作在 `disabled` 时直接返回；`aria-expanded` 绑定实际展开态，补 `aria-activedescendant` 与逐项 option id；Escape 在空结果时也可关闭；目录匹配超过 8 项时提供「显示更多（还有 N 项）」累加加载（limit 步进 8，沿用同一请求闸）。
- **ModelsView**：卸载时取消防抖定时器；检索词变化立即作废在途请求；`q` 支持从 URL `?q=` 预填。
- **措辞用户化**：实时全结果→各基准成绩、产物清单→作品列表、已归一名称→常用名称；档案页头部新增说明「归名确认仅归并名称，不核验社区模型调用，已确认模型同样如此」；SubmitView 标签改为「关联模型（可选）」，不再暴露 `modelIdentityId` 字样；run 原始声明与后端校验未动。
- 修正后 `npm run build`（vue-tsc + vite）再次通过；改动仅限本轮公开页面文件，未触碰后端/admin/auth/contracts。

## 待联调/遗留

- Codex 最终集成已验证 PLATFORM 无成绩空态、双配置显式选择及结果筛选，以及三层榜单上下文跳转。
- 选择器最终改为固定 size=8、递增 page 的真正分页，避免不断增大 size 超过 API 上限；「显示更多」支持键盘 Enter。延迟真实搜索响应与分页均通过 Chromium 验收。
- 管理端路由及合并/撤销由 Codex 完成实际浏览器联调。终验记录见 `account-model-verification.json`，不安排真实供应商模型调用。
