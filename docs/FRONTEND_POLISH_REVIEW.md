# 前端全站精修审查与验证（2026-09-24，Kimi K3）

本文是 `docs/KIMI_K3_FRONTEND_BRIEF.md` 对应任务的实际执行记录。范围仅限 `frontend/` 产品源码与测试、本文档；未改 Java、数据库结构、凭据或部署配置，未手改 `contracts/` 生成文件（契约由 Codex 从更新后的隔离服务重新导出，前端直接使用生成类型）。未读取 `.env`，未触发产品内的真实供应商模型调用，全部测试写入仅在 `openbenchhub_test`。

执行体：Kimi Code CLI 中的 Kimi K3（任务书指定模型，实际可用并全程使用）。会话标识：`657cfd9475ddaea9b42b1e6c5a2b193a`（本收尾仍在同一会话继续）。

## 终态

- `npx vue-tsc --noEmit -p tsconfig.json`：零错误（含收尾两处串页修复后复检）。
- `npm run build`（vue-tsc + vite build）：通过，入口 132.36 kB（gzip 51.36 kB），HomeView 137.65 kB（gzip 56.99 kB）。
- 浏览器各专项验收通过、页面脚本错误为 0（明细见下「验证证据」）。
- 主题保留：颜色、字体族（Noto Serif SC / IBM Plex Mono 自托管）、纸纹、朱砂印章、双线边框、首页五幕叙事与 WebGL 墨层均未改动；功能用语沿用「基准库 / 排行榜 / 基准集 / 作品 / 审核」等直白名称。

## 环境

- Smoke API `http://localhost:18082`（容器标签 `io.openbenchhub.purpose=smoke`，数据库 `openbenchhub_test`，脚本内断言核实后才写入）；smoke preview 18083；smoke 前端 `http://localhost:5176`（Vite dev，`OBH_API_TARGET=http://localhost:18082`，由 Codex 启动，热更新加载本轮源码）。
- 契约在执行中途由 Codex 重新生成，已含 `GET /api/v1/me/agent-grants/page`、`DELETE /api/v1/me/agent-grants`、`POST /api/v1/suites` 的可选 `Idempotency-Key`。前端曾短暂以显式本地 DTO + 受控通道接入，契约更新后**已切换回 `request()` 类型化路径并删除临时通道**（`src/lib/client.ts` 无残留，已 grep 核实）。

## 新增公共模块

| 文件 | 作用 |
|---|---|
| `src/lib/reqseq.ts` | 请求序号闸：过期响应（成功与失败）一律丢弃，卸载时失效；全站列表/详情加载统一使用 |
| `src/lib/errors.ts` | `describeError`：已知业务码给中文操作建议（含 429 等待秒数），未知错误保留服务端原文与 code，不泛化为「网络错误」；requestId 继续单独展示 |
| `src/lib/unsaved.ts` | `useUnsavedGuard`：路由离开与**同组件路由更新（onBeforeRouteUpdate）**都用 BDialog 确认、关页走 beforeunload；保存成功 `markClean` 后正常跳转不拦截。**集成复查后由 Codex 修正**：页面内导航在 dirty 时一律拦截，dirty 且保存进行中（busy）时直接阻止导航（不再是「busy 不拦截」），重复导航由后一次取代前一次且不遗留未决守卫 |

## 任务书九项优先问题的处理

1. **ExploreView 竞态**：`load()` 全量过序号闸，过期成功与过期失败均不覆盖新筛选状态；同模式排查覆盖全部列表、个人中心与管理页（33 个视图文件统一接入闸）。
2. **SuiteEditView**：`load()` 过闸并在每次加载统一重置 slug/number/title/minimumRuns/revision/loading/editable；`save()` 函数级 busy 防重入；保存草稿同样执行完整字段校验（名称/地址标识/版本号/最低样本/成员与权重）；创建携带稳定幂等键——同一正文重试复用同一键，正文一旦改变即换新键（不拿旧键配新正文）；409 显示中文冲突说明。
3. **未保存离开提醒**：新建基准、修订草稿、提交作品、创建/编辑基准集四个作者表单全部接入 `useUnsavedGuard`；区分用户离开（BDialog 拦截，含同组件参数路由切换）、保存成功后跳转（`markClean`）、保存进行中（阻止页面内导航，防止在途保存结果落到另一个页面）。修订页将「任务定义 / grader / 标准答案」分开跟踪，保存哪部分只清哪部分。已 grep 核实：私有判题配置与令牌不进 localStorage/sessionStorage（仅对比篮用 sessionStorage 存作品 id）。
4. **BenchmarkPicker**：搜索的 catch 分支补过期判断；版本查询（pick）加独立序号闸，新搜索会使在途 pick 失效。
5. **AgentGuide**：「选择基准」改指 `/explore`；指令区块由接口返回后渲染，加载完成后补一次锚点滚动，`/agent#suite` 真正到位。
6. **AgentGrantsView**：改接 `GET /me/agent-grants/page`，状态筛选（全部/有效/已过期/已撤销）与分页入 `route.query`；保留授权范围与到期时间展示；新增「撤销全部授权」危险确认框，明说浏览器登录不退出、已上传内容保留；撤销后重读，末页清空自动回退一页；加载过闸。
7. **429 Retry-After**：`client.ts` 解析 `Retry-After` 整数秒进 `ApiError.retryAfterSeconds`（解析失败保持 undefined，不显示无限等待）；toast 提示「请等待约 N 秒后再试。写操作不会自动重发」；各表单维持 busy 按钮态，无自动重发。
8. **pickLatest**：与后端对齐——`publishedAt` 优先，完全相同取 `id` 字典序较大者。
9. **错误中文化**：`describeError` 覆盖 INVALID_CREDENTIALS/NOT_FOUND/FORBIDDEN/CONFLICT/VALIDATION_ERROR/INVALID_REQUEST/UPLOAD_TOO_LARGE/INSUFFICIENT_COMPARABLE_SUBMISSIONS/NO_NEW_PAIRS/PAIR_EXPIRED/INTERNAL_ERROR/NETWORK；页面内联错误展示（BEmptyPlate）统一改用 `describeError`，requestId 行保留。

## 路由分组复查记录

以 `src/router/index.ts` 当前 50 条路由 + 7 个作品详情实例 = 57 个页面为准，全部经真实浏览器四种视口（1440×1080、1280×960、1024×768、390×844）检查，共 228 次页面检查；角色按路由权限选取（匿名/作者/评审/管理员各访问自己有权看的页面，不是每页再乘四）。结果：无整页横向溢出、无空正文、无页面脚本错误。

| 分组 | 发现与修改 | 验收 |
|---|---|---|
| 首页 | 未改五幕与墨层；ActArchive/ActScale 数据加载加闸（卸载/切换来源后旧响应不写状态）；空榜保持真实「总榜尚未开榜」 | 路由审查四尺寸通过；截图 `home-*.png` |
| 基准发现（/explore、/b/:slug、固定版本） | Explore 竞态修复；详情页 load/loadSubs/loadStats 三闸；pickLatest 对齐后端；错误展示中文化 | 受控延迟竞态测试通过（旧成功空页与旧失败 500 均不覆盖新结果）；pickLatest 并列发布时间实测选中 id 较大者 |
| 内容组织（/collections、详情、我的合集） | 三视图加闸 + 错误中文化；合集搜索成员函数同样加闸 | 路由审查通过（含长标题合集实例） |
| 排行榜（/rankings、/suites、详情、Panel/Board） | 既有候选/最低样本/历史批次说明保留；各视图加闸；RankingsView/SuiteDetailView 的 error 为字符串型，维持原展示 | 路由审查通过；未伪造任何分数或名次 |
| 作者工作流（新建/编辑基准、SuiteEdit、Submit） | 见优先项 2/3；SubmitView 的 load 加闸，填写后未提交离开提醒，重置/成功后清标记。**收尾修复**：SubmitView 在版本 id 变化时完整重置作答/run/资产/待确认正文/回执/幂等键（同版本重试不丢编辑），loadQuestions 与提交/发布的在途响应校验请求序号与版本 id；VersionEditView 补重置数值答案表单，私有配置读取（getNumericKey/getGraderPrivate/getGrader）与保存/送审的在途响应跨版本一律丢弃，dirty 标记按 任务定义/grader/标准答案 三路如实跟踪 | 专项脚本验证：草稿校验前置、断网重试幂等键复用、离开后拦截/放弃/继续、成功后跳转不拦截、编辑→新建同组件切换完整重置；真实 409 乐观锁冲突浏览器回归（scripts/polish_form_smoke.py，含丢失响应重试、在途导航、同 id 取消/放弃共 4 组）由 Codex 编写执行并通过 |
| 六领域作品详情 | SubmissionDetail 多面板加载各自加闸；错误展示中文化 | 路由审查以 MATH/WRITING/RESEARCH 等真实作品实例通过 |
| 评审与对比（PairVote、Compare、ReviewWorkbench、CitationReview） | 各加载函数加闸（评审工作台列表/作品窗格/证据各自独立闸）；410 过期配对由 PAIR_EXPIRED 中文建议覆盖 | 路由审查通过（匿名/评审角色） |
| Agent（/agent、授权页、/me/agents） | 见优先项 5/6；授权页维持只列请求过的权限、不扩权 | 105 条合成授权（仅测试库）：翻页到最旧页、三种状态筛选、单条撤销、全部撤销后 ACTIVE=0/REVOKED=105、浏览器会话与另一账户不受影响；三类指令复制核对 scope 与固定版本链接 |
| 个人中心（草稿/作品/收藏/基准集/任务/受控运行/举报） | 各分页列表加闸 + 错误中文化；MeView 仅单次读取与写操作，无需闸 | 路由审查通过；分页状态保持入 route.query |
| 后台（全部 /admin 路由） | 13 个管理视图全部加闸 + 错误中文化；写操作后重载逻辑不变 | 路由审查以管理员角色通过 |
| 公共交互（登录/注册/导航/403/404/组件） | toast 统一走 describeError；登录 429 提示具体秒数；BDialog/BPager/焦点圈定沿用既有实现 | 429 拦截实测提示「42 秒」且只发一次请求；390×844 无横向溢出 |

## 验证证据

- `docs/polish-route-verification.json`：(50 条路由 + 7 个作品详情实例) × 4 视口 = 228 次检查，角色按页面权限选取，failures=[]、pageErrors=[]。
- `docs/polish-interaction-verification.json`：105 条授权分页/筛选/单条与全部撤销/账户隔离；Explore 受控延迟竞态（成功与失败两种）；/agent#suite 锚点与两种基准集指令 scope 核对。
- `docs/polish-frontend-extra-verification.json`（本轮新增 `frontend/tests/polish_extra.py`）：429 Retry-After 秒数提示且不自动重发；SuiteEdit 草稿校验前置、未保存离开三种分支、断网重试幂等键复用、保存后跳转不拦截、编辑→新建重置；pickLatest 并列发布时间 tie-break（测试库真实两版本并列实测，事后还原）。
- `docs/polish-agent-copy-verification.json`（本轮新增 `frontend/tests/polish_agent_copy.py`）：基准详情复制执行指令含固定版本 URL 与 submissions:write；创建指令仅 benchmarks:write 且明示不得把待审说成上架；「选择基准」指向 /explore；占位版执行指令核对。
- 关键截图：`.runtime/polish-20260924/browser/`（grants-100-active-1024、suite-edit-1024、explore-1024、home-1024、me-agents-390 等，全部四种尺寸）。

## 未完成 / 限制（如实记录）

- BenchmarkPicker 的搜索/选版本竞态为代码级修复（与 Explore 同一闸模式），未单独做受控延迟浏览器验证。
- 真实服务端 429 未触发（避免对 smoke 限流计数施压）；以拦截 429 + Retry-After 头验证提示链路。
- 首页 reduced-motion 与 WebGL 降级路径本轮未复测（相关代码未改）。
- 后端 56 项 Java 测试、23 项 CLI 测试、5 组基准集 CLI 实测、12 组原 Agent 工作流、真实 409 表单回归（polish_form_smoke.py）与最终整合验收均由 Codex 编写执行，不属于本文的前端验证范围。
- 会话仍仅存内存（刷新需重新登录）、收藏列表只显示 slug、SuiteDetail 榜单行不可链接到作品：均为既有 API 边界，维持原状。

## 品牌与主题

用户审查设计板后明确选定 **01 几何开放框** 标识；BrandMark.vue、`brand/openbenchhub-mark.svg`、favicon 及 App.vue / ActSeal 接入由 Codex 完成，本任务保留该集成不动。此前被用户否决的秤杆设计已归档，不得恢复。调色板、字体族、纸纹、其余印章与首页五幕均未变。

## 后续维护入口

- 新增列表/详情加载一律使用 `src/lib/reqseq.ts`；新表单离开提醒用 `src/lib/unsaved.ts`；新错误展示用 `src/lib/errors.ts` 的 `describeError`。
- 若后端再增端点：先由 Codex 重新导出契约，前端只走 `request()` 类型化路径。

## Codex 最终整合验收补充

2026-09-24，实际 Kimi K3 主任务与收尾会话均 exitCode=0。Codex 在其实现上补齐 Agent 分页生成类型的可空处理、SuiteEdit 错误描述与 label 关联、共享未保存守卫的同组件路由保护，以及 VersionEdit 保存期间全表单禁用和函数级防重入。私有配置读请求增加独立序号检查，在切题、重新加载、开始保存或组件卸载时失效，避免迟到的内容重新进入编辑器。

- `scripts/polish_author_guards.py` / `docs/polish-author-guards-verification.json`：8 组实际浏览器检查通过。覆盖新建基准、修改基准、提交作品三个表单的干净/脏状态离开；确认放弃后清空旧题答案与模型声明；已提交回执不进入下一题；私有数值输入清空；延迟私有答案不覆盖新题；保存时锁定编辑与脏状态导航、保存成功可离开。
- `scripts/polish_form_smoke.py`：基准集 4 组通过，包含真实 409、服务端已提交但响应丢失的幂等重试、保存防重入与同组件路由保护。
- 正常 `npm run build` 最终通过（含 TypeScript），日志 `.runtime/polish-20260924/frontend-build-final.log`。全路由 228 检查在新图标接入后通过；后续两处作者页收尾由上述专项覆盖。
- 主入口 `http://localhost:5175` 已恢复；主 API/预览完成更新，业务 8 张表数量与备份前一致。品牌在主站 1280×960、1024×768、390×844 三页共 9 次只读检查通过，favicon 16/24/32/48/64px 明暗背景已查看。

此次交付是本地精修与集成。Linux SSH 部署、独立 runsc 准入与真实供应商调用仍留待用户本地检查后安排。
