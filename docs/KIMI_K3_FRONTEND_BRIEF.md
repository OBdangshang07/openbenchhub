# Kimi Code / Kimi K3：OpenBenchHub 全站前端精修任务

状态：**实际 Kimi K3 全站精修已完成，Codex 整合验收通过**。Kimi Code 1.49.0，模型别名 kimi-code/k3，provider model k3，会话 8c93ca43-cb72-4989-837d-1d274c644c5e。本文件是任务书，最终结果见 FRONTEND_POLISH_REVIEW.md。项目总管和后端负责人为 Codex，前端实现指定使用 Kimi Code 中的 Kimi K3。启动前核实实际可用模型；如 K3 不可用，应回报，不静默换用其他模型。

## 范围和规则

项目实际位于 G:/projects/openbenchhub。本轮后端工作副本、待合并补丁及真实验证状态见 BACKEND_POLISH_REVIEW.md 和 IMPLEMENTATION_STATUS.md。先检查当前目录和 Git 状态，再读取 AGENTS.md、FRONTEND_HANDOFF.md、READABILITY_REVIEW.md、RANKING_GUIDE.md 与 AGENT_SUITE_WORKFLOW.md。不得覆盖尚未提交的已有工作。

精修全部前端页面与公共组件，继续使用 Vue 3、TypeScript、现有 bureau 组件与设计语言。保持颜色、字体族、纸纹、印章、首页五幕和整体主题；可优化字号、留白、宽度、信息主次、表单/表格、交互、状态反馈和无障碍。用户重点设备是 4:3 桌面，曾反馈留白过多、字小和功能名难懂。使用“基准、基准集、作品、排行榜、审核”等明确用语。

仅编辑 frontend/ 下的产品源码、必要测试，以及本任务的交接/验证文档。后端功能缺口与接口需求交给 Codex；不自行改 Java、数据库、评分规则、凭据或手改生成契约。部署、生产数据和真实收费模型调用不属于本任务。

## 代码阅读已经发现的优先项

这些是待修问题或明确接入需求，仍需在浏览器重现和验收：

1. ExploreView.load 对快速切换筛选没有请求序号/取消机制，旧响应可能覆盖新筛选结果。检查相同模式的列表、管理员审核与个人页面；确保过期成功和过期失败都不覆盖新状态。
2. SuiteEditView.load 在同组件路由变更时存在异步结果覆盖机会，新建流程未统一重置 minimumRuns/revision/loading；保存动作缺少函数级 busy 防重入。保存草稿按钮也要执行基本字段校验；浏览器失联重试应使用稳定的基准集创建幂等键。
3. 检查所有作者表单的未保存离开提醒。需要区分用户离开、成功保存后的跳转和请求进行中，避免离开警告阻止正常完成流程。不要把私有判题配置或授权令牌写进 localStorage。
4. BenchmarkPicker.search 有成功结果序号保护，但 catch 分支缺少过期请求判断；选择成员时的异步版本查询也需检查竞态。
5. AgentGuide 的“选择基准”仍链接 /，但基准库已迁到 /explore。/agent#suite 的区块由 API 加载后出现，确保路由锚点在异步渲染后真正滚到区块。
6. AgentGrantsView 目前使用最近 100 条接口；接入新的分页/状态筛选及撤销全部 Agent 功能，保留授权范围与到期时间的可读展示。
7. client.ts/ApiError 与 toast 尚未读取 Retry-After。支持限流秒数提示和合适的按钮状态，不自动重发写入。
8. BenchmarkDetailView.pickLatest 仅比较 publishedAt。与后端同步：发布时间相同使用 id 字典序较大者；避免目录、协议链接和前端详情选中不同版本。
9. 当前部分服务器错误直接以英文消息加代码显示；为已知业务错误提供清楚中文操作建议，保留 requestId 供排查。不能把所有错误泛化成“网络错误”。

## 必须覆盖的页面分组

以 frontend/src/router/index.ts 的当前全部实际路由为准，不只改以下代表文件。逐组记录发现、修改和实际验收，不需要为了数量对每个页面硬改。

| 分组 | 页面与重点 |
|---|---|
| 首页 | HomeView、home/*：入口清晰；4:3 不挤压内容；滚动、缩窄、reduced-motion、WebGL 降级保持有效；不重做主题 |
| 基准发现 | /explore、/b/:slug、固定版本页：筛选/分页状态、并发请求、版本选择、收藏、复制固定链接、退回列表 |
| 内容组织 | /collections、合集详情、我的合集：列表、空状态、编辑和审核提示；区别专题合集与计分基准集 |
| 排行榜 | /rankings、/suites、基准集详情、RankingPanel/Board：来源、版本、最低样本、覆盖率、分项、候选和历史失效说明；不捏造分数或名次 |
| 作者工作流 | 新建/编辑基准、SuiteEdit、SubmitView：分组、必填提示、错误定位、离开提醒、防重入、成功后跳转、断网后可继续 |
| 六领域作品 | SubmissionDetail、Frontend/Backend/Math/Algorithm/Research/WritingBody：长文、代码、引用、用例、待评分与失败信息，按实际后端能力展示 |
| 评审与对比 | PairVote、Compare、ReviewWorkbench、CitationReview：可操作区域、盲评匿名、同步滚动、过期配对、表单错误与结果反馈 |
| Agent | /agent、授权页、/me/agents：三类指令、独立 scope、新题审核等待、分页筛选、单条/全部撤销和确认框 |
| 个人中心 | 草稿、作品、收藏、基准集、任务、受控运行、举报：状态定位、详情回跳、分页、取消确认、失败重试 |
| 后台 | 所有 /admin 路由：审核、基准池/发布、用户、举报、评审、模型/Harness、执行节点、受控运行、审计；操作反馈与权限边界 |
| 公共交互 | 登录/注册、导航、403/404、BDialog/BPager/表格/提示：键盘、焦点、屏幕阅读名称、对比度、移动端与无整页横向溢出 |

## 后端接入约定

先从运行中的更新服务重新导出 contracts/openapi.json、contracts/api-types.d.ts；由 Codex 负责后端启动和导出协调。旧契约没有新端点时，不能通过 as any 或手改生成文件掩盖问题。

- 新 GET /api/v1/me/agent-grants/page?status=ALL&page=0&size=20，返回标准 PageResult<GrantView>；status 还可为 ACTIVE/EXPIRED/REVOKED。
- 新 DELETE /api/v1/me/agent-grants，无请求体，成功 204；只撤销当前用户 Agent 授权，浏览器登录和已上传内容保留。确认框说清影响。
- POST /api/v1/suites 支持可选 Idempotency-Key。稳定键只复用同一份创建内容，内容改变后不能把旧键配给新正文。
- Agent CLI 0.3 独立 suites:write；新题上传额外 benchmarks:write。老 token 不自动扩权。
- 新的 429 Retry-After 为整数秒，已通过 CORS 暴露。读取失败不能误显示为无限等待。
- 参数校验错误返回 400；409 仍表示内容、版本、状态或幂等键冲突。

## 验收与证据

1. npm run typecheck、npm run build，在正确依赖与工作目录中真实执行。
2. 浏览器检查 1440×1080、1280×960、1024×768 和 390×844；记录横向溢出、遮挡、错误和关键截图。桌面是重点，不能只看宽屏。
3. 测试使用独立 smoke API/前端和 openbenchhub_test，先验证实例标记；不在业务库制造示例分数，不读取或提交 .env/凭据。
4. 覆盖匿名、普通用户、作者、管理员；空数据、已有数据、长标题、长文/代码、错误/待评分/不足样本状态。
5. 对竞态修复，用受控延迟让旧请求晚于新请求返回，分别覆盖成功和失败；不能仅凭正常加载截图证明。
6. 对关键表单测试双击、回车、断网重试、409、离开/返回及成功后导航。
7. 对 Agent 管理实际建立超过 100 条隔离测试授权，验证分页/筛选/单条撤销/全部撤销，确认浏览器和另一账户不受影响。
8. 从网页复制三类 Agent 指令并核对参数、权限与固定版本地址；等待审核不得显示成成功发布。
9. 交付 docs/FRONTEND_POLISH_REVIEW.md：按路由分组列出修改、验证、截图路径、未完成项和新增接口需求；未跑的检查明确写未跑。

必须回报实际模型、会话/进程标识和终态，便于 Codex 跟踪与复核。当前任务尚未成功启动，不存在可等待的 Kimi 活跃会话。
