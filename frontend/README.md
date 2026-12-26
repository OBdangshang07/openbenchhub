# OpenBenchHub 前端（度量衡档案局 · The Bureau of Measures）

Vite 5 + Vue 3（script setup SFC）+ TypeScript strict + vue-router 4 + Pinia。
无 UI 组件库、无 axios；主题沿用已批准的样张 `frontend/design-demo/index.html`，实际布局、字号和功能文案已根据用户反馈调整，最新记录见 `../docs/READABILITY_REVIEW.md`。

## 启动

```bash
# 前置：后端已在 http://localhost:18080 运行（/actuator/health = UP）
cd frontend
npm install
npm run dev        # http://localhost:5173，/api 代理到 18080
npm run build      # vue-tsc 类型检查 + 产物构建（提交前必须零错误）
npm run typecheck  # 仅类型检查
npm run preview    # http://localhost:5173，先停止 dev；同样代理 /api
```

没有数据时执行 `python scripts/seed_examples.py`（仓库根，幂等）导入示例基准。

dev 与 preview 默认均使用 5173 并拒绝自动换端口，匹配独立作品预览的允许来源。可设置 `OBH_API_TARGET` 改变代理目标（默认 `http://localhost:18080`）；生产服务器须自行配置 `/api` 反向代理和 SPA 深链接回退。

Agent 接入新增 `/agent`、`/agent/authorize?code=…`、`/me/agents`。后端 `FRONTEND_BASE_URL` 应指向实际前端 origin；授权链接通过登录守卫保留查询参数，用户显式确认后才批准。协议与联调见 `../docs/AGENT_WORKFLOW.md`。

## 目录结构

```
frontend/
├── index.html
├── vite.config.ts            # 端口 5173，proxy /api → http://localhost:18080
├── tsconfig.json             # strict；include 到仓库根 ../contracts（生成类型只读引用）
└── src/
    ├── main.ts               # 挂载 + 预热 auth/catalog store
    ├── App.vue               # 刊头 / 索引条导航 / 页脚 colophon / toast 宿主
    ├── styles/bureau.css     # 设计系统全局 CSS（:root 变量 + 全部 .bureau 类）
    ├── styles/layout.css     # 页宽、网格、表单、详情栏与响应式布局
    ├── styles/readability.css # 统一阅读字号与大屏断点，最后加载
    ├── components/
    │   ├── bureau/           # 设计系统组件（B 前缀），index.ts 桶式导出
    │   └── AppToasts.vue     # 批条（toast）
    ├── lib/
    │   ├── client.ts         # fetch 封装：ApiError、Page<T>、幂等键、401 处理
    │   ├── types.ts          # contracts 类型 re-export（唯一类型出口）
    │   ├── labels.ts         # 统一中文名称：六个领域 / 状态 / 来源
    │   ├── format.ts         # 日期、档号、短哈希、中文数字
    │   ├── markdown.ts       # marked + DOMPurify（禁原始 HTML，URL 仅 http(s)）
    │   └── api/              # 每域一个端点文件（auth/benchmarks/versions/…）
    ├── stores/               # auth（内存令牌）、catalog（能力发现）、toast
    ├── router/               # 全量路由表 + 守卫；meta: title/requiresAuth/requiresAdmin
    └── views/                # 全部真实视图（公共 / me/ / authoring/ / admin/ / submission/ 正文子组件）
```

## 设计系统约定

- 一切样式用 `bureau.css` 里的类与变量，不新增颜色/字体；朱砂 `--seal` 只用于印章与强调。
- 样式依次加载 `bureau.css`、`layout.css`、`readability.css`。共享容器使用随窗口变化的边距，正文 18px、主要控件 16px、辅助文字通常 14px；使用 `--text-*` 变量。表单使用 `form-grid`，表格通过 `BLedgerTable` 的滚动容器展示。
- 组件放 `src/components/bureau/`：`BPage`（页面容器）、`BStamp`（variant: sealed/pending/draft/ok）、
  `BCatCard`（目录卡片，slot: mark/默认/foot，事件 open）、`BLedgerTable`（slot: head/默认）、
  `BScale`（mean/low/high/min/max，95% 区间刻度尺）、`BEmptyPlate`（title 默认「暂无数据」）、
  `BCertificate`（双线框证书，props: category/title/sub/seal/sealSub，slot: 默认/aside/ledger）、
  `BDomainMark`（category → 「算法」等中文名称）、`BStat`（plate 行）、`BFolioTabs`（v-model）。
- `BCertificate` 另提供 `actions` 插槽，将主要操作放在固定链接下面；没有 aside 时正文自动占满宽度。小于等于 1350px 时正文与元信息改为上下排列。
- 保留纸色、字体族、印章与线框；功能名称直接使用“登录、收藏、提交作品、管理后台”等常用说法，避免用装饰性称呼代替功能。
- 状态印章统一走 `labels.ts` 的 `statusStamp(status)`，不要自己造文案。
- 分数 null 记「—」（`labels.ts` 的 `reading()`），**不以零充数**。

## API 层用法

```ts
import { listBenchmarks } from '@/lib/api/benchmarks';   // 端点函数按域分文件
import { ApiError } from '@/lib/client';
import type { BenchmarkCard, Page } from '@/lib/types';  // Page 也从 client 导出

try {
  const page = await listBenchmarks({ category: 'MATH', q: '', page: 0, size: 24 });
} catch (e) {
  if (e instanceof ApiError) { /* e.status / e.code / e.requestId / e.fields；e.isConflict 等分类 */ }
}
```

- 路径与参数/返回类型全部由 `contracts/api-types.d.ts` 约束；新增端点函数照抄现有文件的写法。
- 写操作需要幂等键时传第三个参数或默认自动生成（`createSubmission`、`adminStartControlledRun`）。
- 401：client 只在当前令牌仍等于该请求令牌时清会话，GET 会匿名重试一次；受保护页转登录。成功的 200 空正文和 204 都正常接受。令牌只在内存，刷新后需重新登录（UI 已提示）。
- 用户内容走 `renderMarkdown()`；数学证明走 `renderMathMarkdown()`，先保留公式 token 再消毒正文、受限渲染 KaTeX。其余不可信文本用 Vue 插值或 `escapeText()`，不直接使用 v-html。
- 馆藏目录的 `kind/tag/category/q` 全部交给服务端在分页前筛选。`HOSTED` 表示「站内托管」，并不代表官方作者。
- 量表纠错使用 `EvaluationView.authoredByMe && current` 选择本人的现行记录；研究引用核查在评审工作台提交并通过 supersedesId 追加纠错。
- 提交结果不确定时，`SubmitView` 锁定正文和幂等键，重试复用同一份请求。不要只保留幂等键却允许正文随表单变化。

## 状态

- `useAuthStore()`：`login/register/logout/logoutAll/changePassword/fetchMe`，`isAuthenticated`、`isAdmin`。
- `useCatalogStore()`：启动时已 `load()`；`codeExecutionOffline` 为 true 时展示「◌ 等待执行节点」空状态，不隐藏排队入口。
- `useToastStore()`：`toast.error(e)`（自动带 code/requestId）、`toast.ok(msg)`。

## 路由与守卫

路由表见 `src/router/index.ts`（公共 / `meta.requiresAuth` / `meta.requiresAdmin` 三段）。
未登录访问受限页 → 跳 `/login?redirect=…`；非 admin 进 `/admin` → 403 页。

### 页面清单（40 条路由，全部为真实视图；PlaceholderView 仅用于 404）

| 路由 | 视图 | 说明 |
|---|---|---|
| `/` | ExploreView | 馆藏目录：分类/标签/关键词筛选 ↔ query 同步，分页 |
| `/b/:slug`、`/b/:slug/v/:number` | BenchmarkDetailView | 检定证书：版本切换、提交列表、票数统计、盲评/呈交/举报入口 |
| `/collections`、`/collections/:id` | CollectionsView / CollectionDetailView | 专题合集（公开只读已发布） |
| `/models`、`/harnesses` | ModelsView / HarnessesView | 器型/驾具目录（注册目录可为空，属真实状态） |
| `/suites`、`/suites/:id` | SuitesView / SuiteDetailView | 受控测试集与衡器榜（BScale 95% 区间；样本不足 entries=[]） |
| `/submissions/:id` | SubmissionDetailView | 作品详情：证书布局 + 六领域正文子组件 + 评分历史 + 研究证据 |
| `/versions/:id/pairs` | PairVoteView | 盲评局（需登录）；样本不足/无新配对为空状态 |
| `/login`、`/register` | LoginView / RegisterView | 验印/申领新印 |
| `/me` | MeView | 我的案卷八卷入口 |
| `/me/versions` | MyVersionsView | 我的基准：草稿修订、呈请检定、派生新版本 |
| `/me/submissions` | MySubmissionsView | 我的作品：封存入口、评测状态 |
| `/me/bookmarks` | BookmarksView | 我的入藏（slug 数组） |
| `/me/collections` | MyCollectionsView | 我的合集：新建草稿、绑定固定版本 |
| `/me/jobs` | JobsView | 执行任务：3–5s 轮询、取消、attempt 历史 |
| `/me/review-assignments` | ReviewWorkbenchView | 评审工作台：量表评分、引用核查、追加纠错 |
| `/me/controlled-runs` | ControlledRunsView | 受控运行记录与取消 |
| `/me/reports` | ReportsView | 我的举报；`?targetType=&targetId=` 预填 |
| `/new/benchmark` | BenchmarkCreateView | 立卷（支持 `?derive=<slug>` 派生） |
| `/versions/:id/edit` | VersionEditView | 修订草稿：spec、numeric-key/grader 私有配置（仅作者） |
| `/versions/:id/submit` | SubmitView | 呈交作品：TEXT/FILES/STATIC_SITE、幂等键、封存 |
| `/admin` + 11 个子路由 | AdminHomeView 等 | 管理局：待审/合集/举报/账户/评审分配/器型/驾具/测试集/执行节点/受控运行/审计 |
| `/403`、`/*` | ForbiddenView / PlaceholderView | 无权限与查无此卷 |

## 部署边界（页面上的这些空状态是真实状态，不是 bug）

- **代码执行离线**：`catalog.codeExecution.enabled=false`（无 runsc worker）→ 探索页/详情页/提交页/任务页显示「◌ 等待执行节点」，成果仍可封存排队。
- **供应商未配置**：`controlledModelRuns` / `auxiliaryJudge` 不可用 → 受控运行发起、辅助评语入口按能力隐藏或置空。
- **预览独立 origin**：`previewUrl` 指向 :18081，iframe 固定 `sandbox="allow-scripts"`，隐藏作品预览 404。
- **空目录**：`/models`、`/harnesses`、`/suites`、合集、榜单样本不足时 `entries=[]`，均走 `BEmptyPlate`。

## 已知取舍（来自各开发组的如实记录）

- 评审指派无「管理端列表」接口：AdminAssignmentsView 只能新建/注销指派，列表展示基于本地会话内已创建记录。
- 受控运行无管理端跨用户总账接口：AdminControlledRunsView 列表即 `/me/controlled-runs`（管理员自己发起的运行）。
- 代码判题结果表格（每用例状态/wallMilliseconds）因 worker 离线无法实测渲染，仅按契约类型实现。
- 管理端 12 页已用隔离 API 和 ADMIN 账户导航检查，并验证权限和弹窗键盘操作；尚未逐一执行所有管理写操作。`.env` 中的管理员密码不入库不入文。
- 已按路由分割：入口 JavaScript 122.73 kB（gzip 47.55 kB），最大异步页面块约 297.10 kB；公式相关脚本/字体按相关页面加载。该大小不是全站资源合计。

## 浏览器回归

2026-09-15：11 组 Chromium 回归、4 组发布检查通过，详细范围见 `../docs/FRONTEND_REVIEW.md`。回归写入只允许隔离的 `openbenchhub_test`，不会创建真实模型成绩。

1. 启动已构建的本地 API 镜像和独立测试服务：在仓库根运行 `./scripts/smoke-stack.ps1`，等 `http://localhost:18082/actuator/health` 为 UP；前端 dev 使用 5173。
2. Python 环境需要 Playwright 和 Chromium。本机已备妥，可在仓库根运行：

   ```powershell
   & ./.runtime/work/cli-env/Scripts/python.exe -X utf8 frontend/tests/browser_review.py
   ```

3. 测试检查 smoke 容器标签和数据库地址，将浏览器 API 请求转到 18082；HTML 作品在独立 18083 预览。截图、日志、测试账户与令牌只存忽略目录 `.runtime/frontend-review/`。
4. 同一个测试数据库可重复运行。若重建/重启 tmpfs 测试数据库，先移走或删除 `.runtime/frontend-review/fixtures.json`，让脚本重新创建夹具；不要复制这些夹具到业务库。
5. 测试结束在仓库根运行 `./scripts/smoke-stack.ps1 -Stop`，再停止专用 test-db/test-s3 服务；保留业务数据库卷。

## 新页面怎么写（约定）

1. 在 `src/views/` 建视图，模板根部用 `<BPage>`，参考 **`src/views/ExploreView.vue`**（筛选↔路由 query 同步、加载/空/错误三态、翻页签都是范本）。
2. 数据从 `src/lib/api/` 的端点函数取；缺端点就按现有写法补一个，类型从 `contracts` 取，不猜字段。
3. 在路由表里把对应占位组件替换成新视图（保留 meta）。
4. 空状态用 `BEmptyPlate`；空榜、离线 worker、未配置供应商都必须有可用空状态。
5. 提交前 `npm run build` 必须零错误。
