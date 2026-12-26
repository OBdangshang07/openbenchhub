# OpenBenchHub 前端交接文档

## 2026-10-29 · 邮箱验证码登录与发信接入

登录页沿用现有主题，保留账号密码方式；公开GET `/api/v1/auth/browser/email-code/capabilities`返回`enabled/expiresInSeconds/resendAfterSeconds`，仅enabled为true时展示邮箱验证码切换。POST同前缀`/request`接受`{email}`，统一返回`{resendAfterSeconds:60}`；POST `/login`接受`{email,code}`，只返回既有BrowserSession，依赖HttpOnly Cookie建立登录态，不把验证码或令牌写入localStorage。

只允许已绑定、已验证邮箱登录已有账号；不自动注册新账号。码6位数字、5分钟有效、最多5次错误、60秒重发间隔，重发使旧码失效。未知/停用邮箱申请响应相同，前端用条件式提示。401 `INVALID_EMAIL_CODE`显示统一错误并允许重发或切回密码；503 `EMAIL_LOGIN_UNAVAILABLE`保留密码入口；429使用原有Retry-After提示。

已有邮箱设置与链接验证、找回密码继续使用原接口；更新设置页说明以涵盖验证码登录。生产发信及收信已确认，新增功能的测试与发布状态见 [MAIL_2026_10_29.md](MAIL_2026_10_29.md)。

## 2026-10-12 · 1.2.2 作品自主管理与提交优化

模型声明使用一个输入框，输入时联想目录，允许不关联档案。创建输入新增可选 `associateModel`：false 不建立归属；省略保持旧客户端自动归名。草稿更新省略保留当前模式。详情新增 `ownerHidden` / `modelAssociationEnabled`。POST `/submissions/{id}/hide` 和 `/restore` 返回详情；DELETE 原路径支持草稿和已发布作品、重复删除幂等。

`OWNER_HIDDEN` 是自主隐藏，作者可恢复；`HIDDEN` 是管理方隐藏。作者和管理方的隐藏条件独立，恢复不能绕过另一方。删除不可恢复，已发布记录保留审计。公开预览和下载随状态关闭，列表、对比及当前排行只收录 `SEALED`。

普通文件上限 50 MiB，ZIP 仍限 256 项、展开 50 MiB。字段错误只认非空 fields；普通错误保留服务端说明，缺少必交文件显示具体文件名。详见 [RELEASE_1_2_2.md](RELEASE_1_2_2.md)。

## 2026-10-10 · 1.2.1 总榜分与已测表现

实时总榜使用后端 `score` 排名，新增 `observedScore` 保留原聚合成绩；`scoreAdjustment` 提供两项扣减及达标基准家族/独立参评证据数。榜单和模型核查展示总榜分、已测表现与计算依据。受控尝试/混合单位不可标为人数。基准集、单基准、领域原分与历史批次不应用新扣减，前端不自行计算分数。刷新签名包含 policy/原分/调整，最低0与缺失null仍区别。

沿用现有主题及组件。契约见 [LIVE_RANKING_FRONTEND_CONTRACT.en.md](LIVE_RANKING_FRONTEND_CONTRACT.en.md)，规则与边界见 [EVIDENCE_ADJUSTED_GLOBAL_RANKING.md](EVIDENCE_ADJUSTED_GLOBAL_RANKING.md)，实际验证及部署状态见 IMPLEMENTATION_STATUS.md。

## 2026-10-10 · 1.2.0 社区热度与更新公告

新增 `EngagementBar`，在公开基准、基准集、封存作品详情展示浏览量与点赞。基准收藏保留原入口，收藏成功后刷新热度。页面进入才调用 `/api/v1/engagement/{type}/{id}/view`，列表、刷新统计和匿名对比不自动记录访问；草稿与隐藏内容不挂载组件。点赞须登录，未登录跳转后返回当前页。不同版本的基准和基准集共用热度。

首页 `ActArchive` 请求 `sort=POPULAR`，显示热门及真实浏览/点赞/收藏数。默认基准库仍按最新发布排序，卡片补充统计。首页墨迹组件、滚动编排及主题保持原实现。综合热度公式：浏览量 + 点赞×5 + 收藏×10；不改变测评分数。

`/updates` 与 `/updates/:version` 接公开公告接口；已有通知页支持公告跳转与已读状态。页脚版本为 v1.2.0。通知自动发送与去重由后端负责，前端不得自行群发。版本清单、接口与后续发布方法见 [RELEASE_1_2_0.md](RELEASE_1_2_0.md)；实际测试/部署状态见 `IMPLEMENTATION_STATUS.md`。

## 2026-10-06 自动排行榜与部分覆盖

主榜 `/rankings` 默认使用 `/api/v1/rankings/live`。一项基准中本模型达到独立样本门槛即可上榜；无需覆盖所有领域，也无需管理员发布新批次。公开榜单、基准集和模型详情使用服务端名次、缺失值、分项和去重人数。作品偏好与按规则成绩、社区与平台来源分别读取。基准集保留已发布成员与权重，缺项按达标成员重新归一化。旧 `/rankings/global` 等接口只供历史批次和旧单项兼容，不能将旧准入条件当成新主榜规则。

Opus 5.5 high 独立完成前端设计与实现，源码已取回主项目。总榜含七领域覆盖、分项详情、模型档案链接、来源筛选、可见页面自动刷新和查看中暂存更新；管理页为自动收录池，排除/恢复须填原因，作用于整个基准含后续版本。历史界面保留为独立页签。首页墨迹文件及资产摘要保持不变；仅修正榜单相关说明文字。Codex 负责后端、真实API联调和直白术语校正。

用户确认后已上线 `release-20261006T141715Z` / V17，生产OpenAPI一致、历史证据保留；公网24项只读验收与10张实际图通过。当前发布记录见 [SERVER_DEPLOYMENT.md](SERVER_DEPLOYMENT.md) 最新节。

真实MySQL 64项相关回归、前端206项及生产构建通过；真实浏览器36项行为验收、23张截图覆盖1440/1024/390/360px，无整页溢出或脚本错误。浏览器直接连接隔离MySQL API，没有伪造响应；自动刷新专项通过推进浏览器时钟验证，服务器为实际运行服务。规则见 [AUTOMATIC_LEADERBOARDS.md](AUTOMATIC_LEADERBOARDS.md)，英文契约见 [LIVE_RANKING_FRONTEND_CONTRACT.en.md](LIVE_RANKING_FRONTEND_CONTRACT.en.md)，交付核验见 [AUTOMATIC_LEADERBOARDS_VERIFICATION.md](AUTOMATIC_LEADERBOARDS_VERIFICATION.md)。

## 2026-10-05 上传者显示名与讨论

Card/VersionView/SubmissionView新增 `uploaderDisplayName`，显示当前显示名，空值显示“用户”，不回退到账号ID或登录名。基准库、基准详情、作品列表、作品详情均已接入；匿名对比不得加入该字段。

基准详情通过 `?tab=discussion` 分享讨论页；`BenchmarkDiscussionPanel` 支持分页读取、幂等发帖、回复、作者/管理员软删除。各发布版本共享讨论，评论可标记版本。保持 `v-show` 与 active，不重新挂载页签；路由 slug/版本与账号ID使用多源监听，防止查询参数或同账号显示名刷新清空正文。BFolioTabs只滚动横向条，让手机当前页签可见。纯文本插值，删除权限取服务端canDelete，BDialog确认使用foot插槽；登录使用redirect返回讨论页。

真实MySQL/S3 133项、前端117项、类型/构建、实际浏览器1280/390/320px及独立运行契约核对通过。契约已从运行服务重新导出。已上线 `release-20261005T105509Z`，公网讨论/作品页5组专项和18组公共页面检查通过；原322张封存票与162条摘要保持。接续说明见 [AUTHOR_DISCUSSIONS.md](AUTHOR_DISCUSSIONS.md)；生产回执见SERVER_DEPLOYMENT.md。

## 2026-10-02 多模态

契约新增MULTIMODAL、IMAGE_SET、IMAGE_ANSWERS、vision、AssetView.imageSet及图片API，见 [MULTIMODAL.md](MULTIMODAL.md)。ImageSetUploader仅持久化上传编号，3路8 MiB分片，暂停/刷新后重选文件续传，网络失败保留回执。SpecForm按任务限制格式/评分选项；VisionKeyEditor保护私有答案和未保存状态。ImageGallery使用缩略图/固定预览，不在页面载入整个几百MB原包。BSubmissionPane可通过imageAssetId展示公开/本人资产，通过artifact.images展示匿名图片，匿名不得传imageAssetId或originals。MultimodalBody桌面并排、手机堆叠；已有全屏锁和投票快捷键保护沿用。PARTIAL不进入完整成绩，缺项不填0；DomainRadar兼容旧6轴及新7轴。主题保持。

## 2026-09-29 原始 ZIP 上传与预览

上传支持可选 multipart `entrypoint`，AssetView 新增 `preview`（READY / CHOOSE_ENTRY / NEEDS_BUILD / NO_ENTRY）。提交页自动展示入口结果，多入口使用原 File 重新上传并指定入口；切换基准或卸载取消上传且隔离旧回调。原文件与目录保留，中文/空格路径可用，不再要求用户把 index.html 移到 ZIP 根目录。STATIC_SITE 遇到非 READY 应显示服务端具体原因；FILES 仍接受原文件。恢复设备草稿后如需选择入口，须重新选择本机文件，不能假装 File 已保存。详见 [ORIGINAL_ARTIFACT_UPLOAD.md](ORIGINAL_ARTIFACT_UPLOAD.md)。

预览增加有限公共库与字体来源、Blob Workers、当前作品路径内数据读取，仍只用 `sandbox="allow-scripts"`。不得为了兼容作品改为 allow-same-origin 或去掉 sandbox。旧作品预览无需用户重新上传。纯框架源码自动构建未实现，不应宣传任意源码都可直接运行。

## 2026-09-25 完整优化：当前接口约定

本节覆盖下文历史会话描述。浏览器使用 `/api/v1/auth/browser/login|register|session|logout`，返回 `{user, expiresAt}`，不再向 JavaScript 提供或持久化登录 token。请求携带 cookie；写操作带 `X-OBH-Browser: 1`，服务端严格验证 Origin。生产 cookie 为 host-only `__Host-obh_session`，本地 HTTP 为 `obh_session`，有效期7天；退出、改密、权限变更仍在服务端撤销。Bearer 登录和 Agent 接口保留，不能把 Agent 授权存成浏览器登录。

新增生成契约：通知列表/已读/未读数、`/api/v1/admin/workbench`、资产 usage/manage/delete、可选邮箱绑定与找回。前端必须用 `contracts/api-types.d.ts`，不猜测响应。工作台深链分别带 `version/suite/model/report` 参数。通知只承诺已实现的审核、作品处理、人工评分、举报和账户变更，不宣称自动运行进度推送。

邮箱配置未接通时，`/auth/recovery/capabilities` 返回 `enabled:false`；注册不要求邮箱，密码最低6位。验证/重置链接令牌放URL片段，读取后立即移除，只保留短时内存；不能进入登录returnTo或本地存储。设备草稿按账户和表单隔离，页面离开须flush；发现服务端revision更新时禁止覆盖恢复；文件须重新选择，不能声称文件已随草稿保存。

中文文件名已支持；显示上传字节进度和服务端处理状态，取消必须真实中止XHR。账号默认1GiB/200文件额度；只有本人未被任何草稿或正式记录引用且上传满1小时的文件才能删除，服务端锁定资产防止删除/引用竞态。主站不能运行上传代码。

公开页面由Caddy转发到后端注入当前前端构建壳的标题、描述、canonical和OG；Agent固定协议路由保持原样。SPA异步加载公共详情后要同步实际名称，私有页保持noindex。保留原主题、桌面布局和移动底栏。执行分工/验收状态分别见 `KIMI_COMPREHENSIVE_DELIVERY.md` 和 `COMPREHENSIVE_POLISH_REPORT.md`。

最新补充（精简表单）：见 [SIMPLIFIED_AUTHORING.md](SIMPLIFIED_AUTHORING.md)。新建基准默认只填名称/领域/提示词；作品只填模型与内容。RunConfig 除 model 外可空，未知布尔不得显示成“否”；INCOMPLETE_DECLARATION 表示运行信息不足。请求 spec 使用可省略字段的 DraftInput schema，完整响应 spec 保持原结构。

当前接力任务：按用户确认的整轮计划，由 Codex 负责后端、Kimi Code 的 Kimi K3 精修全站前端。最新后端修复与真实验证见 BACKEND_POLISH_REVIEW.md；前端完整范围见 KIMI_K3_FRONTEND_BRIEF.md，最终结果见 FRONTEND_POLISH_REVIEW.md。实际模型为 kimi-code/k3，已在 G 盘项目实施；本机运行入口和最后验收状态见 IMPLEMENTATION_STATUS.md。

交付对象：维护网站 UI 的后续 Agent。前端已在 `frontend/` 实现，并于 2026-09-15 完成一次保留主题的功能复查，详见 `docs/FRONTEND_REVIEW.md`。本文对应当前仓库的真实后端；先读取 `AGENTS.md` 和 `contracts/openapi.json`。原先引用对话中的附件没有传入仓库，不能把本次交付称为对那 68 项任务的逐项验收。

最新界面规范见 `docs/READABILITY_REVIEW.md`：用户要求扩大大屏内容区、增大文字并改用直白功能名称。颜色、字体族、纸纹、印章和边框继续沿用原主题；字号、页宽和功能文案以当前源码为准。样式按 `bureau.css`、`layout.css`、`readability.css` 顺序加载，不要恢复旧的小字号或“立卷、验印、器型”等功能称呼。

2026-09-23 已新增三级排行榜与用户基准集，接口、计算规则、页面入口和兼容说明见 `docs/RANKING_GUIDE.md`。新页面使用 `/rankings/...` API；不要恢复为仅展示平台测试集榜。

2026-09-24 Agent 基准集与后端精修已写入 G 盘项目，56 项 Java 21 + MySQL/S3/协议测试通过，契约已从更新后的隔离服务重新生成。真实分发 CLI 0.3 的两类组集、审核与恢复验证通过；详见 AGENT_SUITE_WORKFLOW.md。Agent 授权管理已接入分页、状态筛选和全部撤销，浏览器会话不受撤销影响。

## 1. 启动与工作分工

- 后端：Java 21、Spring Boot 3.5.16、MySQL 8.4、Flyway；不需要改成本机 Java 版本。
- 前端位于 `frontend/`，使用 Vue 3 + TypeScript + Vite；保留用户指定的「度量衡档案局」主题，通过 API 集成，不直连 MySQL。
- `scripts/dev.ps1` 完整构建、测试、启动。已有服务时先检查健康，不要清空数据库或重置 `.env`。
- API `http://localhost:18080`；Swagger `http://localhost:18080/docs`；协议 `http://localhost:18080/v3/api-docs`。
- 2026-09-23 本机前端实际运行于 `http://localhost:5175`（5173 被其他项目占用）；本机 `.env` 的 Agent 回调、CORS 与 preview 允许源已同步。独立启动可用 `npm run dev -- --port 5175`，先确认端口上是否已有本项目进程。
- 作品预览 `http://localhost:18081`；开发 MySQL 仅绑定 `127.0.0.1:13306`。
- CORS 默认允许 `http://localhost:3000`、`http://localhost:5173`。改端口时同时更新 `.env` 的 `CORS_ORIGINS` 和 `PREVIEW_FRAME_ANCESTORS`，重建 API/preview。
- 管理员用户名和本地随机密码在未跟踪的 `.env` 中。不要把密码、令牌、供应商密钥加入前端仓库、截图或日志。
- 合约：`contracts/openapi.json`、`contracts/api-types.d.ts`。按评测方法区分的 details 类型补充在 `contracts/evaluation-details.ts`。更新后端后运行 `scripts/export-contract.ps1`，不要手工改生成文件。

后台管理页面也属于前端工作。协议备用 HTML 已由后端提供；它是给 Agent 和无 JavaScript 客户端的兼容入口，不能拿它代替产品首页。

## 2. 全站统一约定

请求 camelCase；枚举大写；时间 UTC ISO 8601，由界面转本地时间。分页对象为 `{items,page,size,totalElements,totalPages}`，page 从 0 开始，size 为 1–100。`/me/versions` 和 `/me/submissions` 已改为分页对象，不能继续当数组读取。版本历史、收藏 slug、模型目录、Harness 目录和评测历史仍为数组，以生成契约为准。

启动时读取 `GET /api/v1/catalog`：枚举和能力在这里发现。`codeExecution.enabled=false` 表示当前没有最近在线的 worker，并不表示队列 API 不存在；显示“等待执行节点”，成果可先排队。`controlledModelRuns`、`auxiliaryJudge` 取决于部署密钥是否配置。正式测试集榜单接口已实现，样本不足时 `entries=[]`。

错误结构为 `{code,message,requestId,timestamp,fields}`。400 显示字段错误；401 清除过期会话并登录；403 无权限；404 不存在或内容已下架；409 版本、幂等键或状态冲突；410 配对过期；413 文件太大；429 限流；500 保留 requestId 供排查。不能把错误正文当成功 DTO。

普通读取允许匿名。有令牌的请求若令牌失效仍返回 401，前端应清理它后重试公开读取。未知 JSON 属性会被拒绝，禁止把页面内部状态整包传给 API。

### 身份与安全展示

- `SELF_REPORTED`：上传者自行声明模型和过程。
- `PLATFORM_CONTROLLED`：平台通过所配置的供应商完成单次响应并记录回执；不代表能证明供应商内部模型权重或训练数据。
- `COMMUNITY_ONLY`：社区作品。
- `SUITE_CANDIDATE`：受控测试集候选；必须等待判题、样本量和测试集统计，不能单凭该字段标成“正式第一名”。
- `UNVERIFIED` 是未独立核实；`DECLARED_OUT_OF_RULES` 是声明已超出公开规则。不要翻译为“合规已验证”。
- 分数 null 表示没有可用分数，不能替换为 0。测试集榜单对失败/缺测计零是单独公布的统计政策。
- 用户内容一律按不可信内容处理。Markdown 禁原始 HTML；代码仅展示，不在主站执行；引用 URL 只允许 HTTP(S)。模型反馈、引用核查中的文字也需要转义。

## 3. 页面与接口对照

| 页面/功能 | 读取 | 操作与注意事项 |
|---|---|---|
| 首页/基准探索 | GET `/benchmarks?category=&kind=&tag=&q=&page=&size=` | 同一基准仅展示最近发布版本；tag 精确匹配；kind=HOSTED/EXTERNAL_INDEX/ADAPTED，所有筛选先于分页 |
| 基准详情 | GET `/versions/{id}`；GET `/benchmarks/{slug}/versions` | 默认复制响应 fixedUrl；显示版本号、授权、来源、允许工具与预算 |
| 新建/编辑基准 | GET `/versions/{id}`；GET `/assets/mine` | POST `/benchmarks`；POST `/benchmarks/{slug}/versions`；PUT `/versions/{id}` |
| 我的基准 | GET `/me/versions?page=0` | 展示状态、reviewNote、revision；已发布版本只能派生新版本 |
| 我的作品 | GET `/me/submissions?page=0` | 不把 DRAFT 或 HIDDEN 当公开作品 |
| 收藏 | GET `/me/bookmarks` | PUT/DELETE `/benchmarks/{slug}/bookmark` |
| 专题合集 | GET `/collections`、`/collections/{id}` | POST `/collections` 创建草稿，管理员发布；成员绑定固定 versionId |
| 我的合集 | GET `/me/collections` | 已发布集合不可编辑；修改需新建合集 |
| 作品列表/详情 | GET `/versions/{id}/submissions`、`/submissions/{id}` | 分领域呈现正文、附件、预览和结果 |
| 评分/结果历史 | GET `/submissions/{id}/evaluations` | 使用 method、status、score、details、current、supersedesId、authoredByMe |
| 社区盲评 | POST `/versions/{id}/pairs`，GET `/pairs/{id}` | POST `/pairs/{id}/vote`；左右内容匿名、不能预取真实作品资料 |
| 匿名轮次 | POST `/versions/{id}/comparison-rounds`；GET `/comparison-rounds/{id}` | POST `/{id}/next`、`/{id}/reveal` 位于 `/comparison-rounds` 下；只有 reveal 返回模型与作品标识 |
| 社区票数 | GET `/versions/{id}/statistics` | 作品计数，不是模型 Elo |
| 执行任务 | GET `/me/jobs`、`/jobs/{id}` | POST `/jobs/{id}/cancel`；只允许本人/管理员查看任务详情 |
| 研究证据 | GET `/submissions/{id}/evidence` | POST 同路径封存证据；POST `/submissions/{id}/citation-checks` |
| 评审工作台 | GET `/me/review-assignments` | POST `/submissions/{id}/reviews`；POST `/evaluations/{id}/corrections` |
| 模型/Harness | GET `/models`、`/harnesses` | 真实注册目录可以为空，社区声明字段不强制对应目录 |
| 测试集 | GET `/suites`、`/suites/{id}` | 固定定义和 definitionHash；GET `/suites/{id}/leaderboard` |
| 受控运行 | GET `/me/controlled-runs`、`/controlled-runs/{id}` | 管理员发起；POST `/controlled-runs/{id}/cancel` |
| 内容举报 | GET `/me/reports` | POST `/reports`，targetType=VERSION/SUBMISSION |
| 辅助模型评语 | GET `/submissions/{id}/auxiliary-judgements` | 仅建议文字，不作为正式 score 或已核实引用 |

以上路径统一加 `/api/v1`。`/b/{slug}/versions/{number}` 系列是协议路径，不加 API 前缀。可使用本地客户端读取规范生成的 TypeScript 类型，避免猜测嵌套字段。

## 4. 六个领域怎样呈现

| 领域 | 主内容 | 结果区域 | 空状态/限制 |
|---|---|---|---|
| FRONTEND | 独立 iframe、原始文件下载、同题作品墙 | A/B 盲评或人工量表；可列原始票数 | 不在主站 DOM 运行作品；不把视觉偏好等同于模型总能力 |
| BACKEND | 源码 ZIP、运行环境说明 | HTTP 用例通过数、状态分类、每例 wallMilliseconds | 用例的请求/期望内容是隐藏题库，公开结果不能展示；没有 QPS/内存峰值认证数据 |
| ALGORITHM | 源码下载、固定语言/入口 | 测试组通过数、WRONG_ANSWER/TIME_LIMIT/MEMORY_LIMIT/RUNTIME_ERROR 等 | 当前执行配置支持 Python 3.12 和 Node 22；入口分别 main.py/main.mjs |
| MATH | 原始作答、公式渲染、逐题卡片 | 标量数值或结构化 questions 结果；证明题用人工量表 | 支持 decimal、精确有理数、精确文本与显式单位；不支持任意代数式执行 |
| WRITING | 阅读视图、统一任务与字数要求 | 每个 criterion 的评分与证据；复评历史或文字 A/B | 模型评语应另标“辅助意见”；不能自动冒充专家审核 |
| RESEARCH | 报告正文、结论—来源列表或关系图 | 引用核查、证据摘要、固定材料/联网分轨、人工量表 | 链接存在不等于事实正确；API 不自动抓取任意 URL；核查由获授权的人提交 |

后端未提供专门的 Word/PDF 正文抽取。此类文件作为附件下载；不要用危险的内嵌 HTML 转换代替。BACKEND 的 JSON 响应按结构比较，忽略空格与对象键顺序；ALGORITHM 的 stdout 仅统一 CRLF/LF，其余空白保留。

### 预览 iframe

```html
<iframe src="后端返回的 previewUrl" sandbox="allow-scripts" referrerpolicy="no-referrer"></iframe>
```

不得增加 allow-same-origin、弹窗或顶层导航权限；不得将用户令牌交给 iframe。生产预览使用独立站点。隐藏作品后预览也会返回 404。浏览器 sandbox/CSP 不能作为严格禁止所有外网导航的模型运行证明。

## 5. 关键交互流程

### 登录

`POST /auth/register`、`POST /auth/login` 接收 login/password；返回 accessToken、expiresAt、user。账号 ID 3–64 个 ASCII 字符，大小写输入归一为小写；注册可另填支持中文的 displayName。新密码至少 6 个 Unicode 字符且最多 72 UTF-8 字节；登录不套注册下限。`GET /auth/me` 从服务端确认角色。

Bearer 令牌优先保存在前端内存；如需要持久登录，可由前端工程自己的 BFF 安全管理会话。`POST /auth/logout` 撤销当前令牌，`POST /auth/logout-all` 撤销全部。`POST /auth/change-password` 接收 currentPassword/newPassword，成功后所有会话立即失效，应重新登录。

成功的无正文响应可能是 `200` 或 `204`，不得一律调用 `response.json()`。收到 401 时只清理该请求使用的旧令牌，避免并发旧响应清掉新登录；受保护页面会随会话失效转到登录页。

### 创建、审核、发布

1. 上传 RESOURCE，取得 assetId，填入 spec.resourceIds。
2. POST `/benchmarks`：slug、number、spec。或 POST `/benchmarks/{slug}/versions` 创建新版本。
3. PUT `/versions/{id}` 更新草稿时携带 expectedRevision。编辑会清除之前的答案与 grader；需要重新配置。
4. NUMERIC_EXACT 使用 PUT `/versions/{id}/numeric-key`；MATH_STRUCTURED/HIDDEN_TESTS/HTTP_TESTS 使用 PUT `/versions/{id}/grader`。
5. 私有配置查看：GET `/versions/{id}/numeric-key` 或 `/versions/{id}/grader/private`，只允许作者/管理员。不可把私有配置塞进公开页数据、SSR hydration 或前端埋点。
6. POST `/versions/{id}/request-review`；管理员通过 `/admin/reviews` 查看，并 POST `/admin/versions/{id}/review`，正文 `{approve,note}`。
7. 发布后定义与 grader 冻结；复制 fixedUrl。EXTERNAL_INDEX 的 runnable=false，不开放本地成果提交。

量表权重总和为 100。新题目的私有测试不是必须由 UI 编写复杂编辑器，可以先提供有格式校验的 JSON 编辑界面和公开规则预览。私有配置样例位于 `examples/graders/`，它们是示例数据，不能拿来充当真正隐藏测试。

### 上传作品

1. TEXT：填写 textContent。FILES/STATIC_SITE：POST multipart `/assets`，字段 purpose=SUBMISSION、file；取得 assetId。
2. POST `/versions/{versionId}/submissions`；头部稳定 Idempotency-Key；正文 manifestHash、run、textContent 或 assetId。
3. POST `/submissions/{id}/seal` 后公开。封存操作幂等；数值数学同步判定，代码任务在同一事务入队。
4. run 包含 model/provider/harness/harnessVersion/reasoningEffort/attempts/humanEdited/networkUsed/durationSeconds/totalTokens/notes，都是如实填写的声明。仅 model 必填；reasoningEffort 选填字符串（最多80字符，空白/null/省略均未知）。不要让用户选择 PLATFORM_CONTROLLED。

最多 50 MiB 文件，ZIP 最多 256 项、展开最多 50 MiB，单账户 200 份资产。不接受相对父目录、绝对路径、大小写冲突等。源码放 ZIP，不自动安装依赖。静态站点会识别 HTML 入口；基准要求的其他文件仍须补齐。同一次创建重试必须复用完全相同的正文和幂等键；修改成果则新建提交，不能覆盖已封存内容。

### 数学答案与研究证据

MATH_STRUCTURED 的 textContent 本身是 JSON 字符串，形如：

```json
{"fraction":{"answer":"1/2","unit":""},"distance":{"answer":"1.25","unit":"m"}}
```

字段必须覆盖全部公开 question ID。小数、容差使用字符串，以免 JavaScript 丢失精度。RATIONAL 只接受整数或整数分数，不执行表达式。单位必须精确匹配，不做暗含换算。题目解析失败会得到 INVALID_OUTPUT，而不是运行代码。

研究证据在作品封存后单独提交一次，绑定 submission contentHash。EvidenceInput 包含 track、sources、claims。FIXED_MATERIAL 的 source.resourceId 必须来自该基准固定资源，不能写外部 URL；LIVE_WEB 的 source 需要 URL、accessedAt、quotation。claim.sourceIds 必须引用已声明的来源。证据不能覆盖；修订报告需新作品。引用核查可通过 supersedesId 追加纠错，旧记录保留。

### 评审与纠错

管理员可分配评审给普通用户；获分配的用户可评分及核查引用，不能自评。HUMAN_RUBRIC 要求完整覆盖 criterion IDs，每项 score 0–100 并附 evidence。UNVERIFIABLE 必须 ratings={}，score=null。

`POST /evaluations/{id}/corrections` 由原评审人提交新的 RubricInput。用 current=true 的记录作为最新意见，保留历史面板；不能把所有历史分数重复算平均。citation-checks 同理使用 current 与 supersedesId。

评测视图的 `authoredByMe` 由服务端按本次请求的身份计算，匿名为 false。纠错入口应选择 `current && authoredByMe && method === 'HUMAN_RUBRIC_V1'`，不能取第一个现行评分。该布尔值不公开评审人身份，也不替代服务端授权；不要将带身份响应缓存为所有用户共用的数据。

盲评支持 LEFT/RIGHT/TIE/ABSTAIN。2026-09-26 起投票响应不再返回真实作品 ID：每轮最多五组，只有显式结束并揭晓才显示模型及作品链接。已揭晓、已查看详情和自己的作品按内容摘要排除出该账号匿名池；社区模式仍可评价已知作品但不进入模型排名。具体接口和恢复规则见 ANONYMOUS_ROUNDS.md。公开 HTML 内容本身可能暴露身份，不能宣传为绝对匿名。

### 队列与受控运行

Job 状态 QUEUED → RUNNING → SUCCEEDED/FAILED/CANCELLED。SUCCEEDED 指判题已完成，作品仍可能 0 分。失败码 INFRA_ERROR、LEASE_EXPIRED 是执行基础设施问题，不等同于算法错误。内部重试最多 3 次，每次 attempt 可查看时间与结果。建议活动页面每 3–5 秒轮询，完成后停止；没有 SSE/WebSocket 日志接口。

受控运行由管理员 POST `/admin/controlled-runs`，字段 suiteId/modelId/harnessId，附 Idempotency-Key。当前 Harness 是 `SINGLE_RESPONSE_NO_TOOLS_V1`：一次 Responses 调用，可生成文本、单 HTML 或源码 JSON，不使用浏览器、Shell 或多轮 Agent。题目资源仅支持有界文本输入；需要联网的基准不适配该 Harness。外部 Agent 仍走普通成果提交接口。

预算按输入 token 计数和输出上限先预留。异常、取消或中断可能保留 reservedTokens，不能把未知消耗显示成零；不自动重试有可能已计费的模型请求。COMPLETED 表示生成阶段完成，代码判题/人工评审可能还在等待。供应商凭据只能在服务端部署配置中。

### 固定测试集与榜单

以下仅描述兼容保留的旧 `/suites/{id}/leaderboard` 接口。新三级榜规则以 `RANKING_GUIDE.md` 为准。

suite 绑定固定版本/Manifest、权重、minimumRuns。旧榜单按 modelId+harnessId 分组，包含所有已启动且结束的运行，失败和缺测按公开政策计零；尚未完成判题的运行暂不入统计。隐藏作品也不继续贡献有效分数。每组达到 minimumRuns 后才展示；95% 区间是有界独立运行假设下的 Hoeffding 区间。不要把置信区间重叠的条目渲染成显著优胜。

旧接口不将 HUMAN_PAIRWISE 转换为测试集分数；新 `/rankings/...` 接口支持同来源的 Bradley–Terry 盲评相对分、基准集加权与六领域等权总榜，并固定模型与运行配置的分组。不得混用两个接口的缺测政策或给社区榜伪造置信区间。

## 6. 管理后台接口

| 操作 | API |
|---|---|
| 基准待审/审核/下架 | GET `/admin/reviews`；POST `/admin/versions/{id}/review`、`/withdraw` |
| 合集待审与发布/下架 | GET `/admin/collections`；POST `/admin/collections/{id}/publish`、`/withdraw` |
| 内容举报处理 | GET `/admin/reports`；POST `/admin/reports/{id}/resolve`，status=RESOLVED/DISMISSED、note |
| 隐藏作品 | POST `/admin/submissions/{id}/hide`，note |
| 账户管理 | GET `/admin/users`；POST `/admin/users/{id}/disable`，disabled、note；不能通过此接口禁用管理员 |
| 评审分配 | POST `/admin/review-assignments`，submissionId/reviewerId/dueAt；POST `/admin/review-assignments/{id}/cancel` |
| 人工量表 | POST `/admin/submissions/{id}/rubric-reviews` |
| 注册模型/Harness | POST `/admin/models`、`/admin/harnesses`；注册后配置不可覆盖，变更创建新 revision |
| 测试集管理 | POST `/admin/suites`、`/admin/suites/{id}/publish` |
| 执行节点 | GET/POST `/admin/workers`；DELETE `/admin/workers/{id}` 撤销；token 只在创建响应出现一次 |
| 辅助评语 | POST `/admin/submissions/{id}/auxiliary-judgements`，modelId |
| 审计 | GET `/admin/audit?page=0` |

处理举报与隐藏内容是两项显式操作；resolve 不会自动删除/隐藏被举报内容。禁止把 `/internal/worker/*` 或 `/internal/preview/*` 用作浏览器 API。

## 7. 联调顺序与验收

先搭公共探索/详情/登录；再完成基准编辑和审核、上传封存、六领域详情、盲评与评审；之后接研究证据、合集、举报、测试集和管理后台。每阶段使用实际后端响应。空榜、离线 worker、未配置供应商均必须有可用的空状态。

至少覆盖：匿名访问；草稿只对作者可见；过期登录；409 编辑冲突；公开版本稳定；私有 grader 不泄露；重复提交；跨域 iframe；隐藏后不可预览；数学单位错误；异步任务待执行与取消；评审纠错保留历史；固定材料来源限制；举报反馈；测试集样本不足与区间展示。

本机例子只包含题目与资源，没有伪造模型作品。使用 `scripts/seed_examples.py` 幂等导入；测试成绩位于独立测试库。前端若需要临时演示作品，应明确标记 fixture 并使用隔离测试环境。

## 8. 当前部署边界

- 本地代码 worker 未启用：当前 Docker 没有 runsc。独立 Linux 环境运行 `worker/sandbox_acceptance.py` 通过后再接入。
- 真实供应商调用没有运行：服务端适配与本地 HTTP 协议测试已完成，真实账户密钥/固定模型 ID 需部署配置。
- 代码执行支持上述两个固定语言档位；不支持任意 Dockerfile、安装依赖或任意网络访问。
- 未提供流式执行日志、通用 Agent 多轮适配、PDF/Word 文本抽取或任意符号代数引擎。
- 未完成公网渗透/容量认证；备份、TLS、独立预览域名、执行节点和供应商账单策略须按运维文档配置。

这些部署条件不应阻碍前端实现已有 API，但页面不能显示不存在的实际运行成功记录。

## 9. Agent 接入（2026-09-16）

新增 `/agent`、`/agent/authorize?code=…`、`/me/agents`，复用现有纸色、字体、印章、边框与大字号布局。顶栏和个人中心提供入口；基准详情页复制含固定版本链接的完整执行/上传指令，外部索引类不显示“直接执行”。新建基准页链接到 Agent 创建指令。

接口和协议详见 `docs/AGENT_WORKFLOW.md`，前端封装在 `frontend/src/lib/api/agents.ts`，所有 DTO 来自重新生成的 OpenAPI。授权页仅读取请求，用户核对授权码、勾选确认后才能同意；可取消请求中的权限，不能扩权。请求失效、拒绝、已经领取都有可读状态。授权管理只显示请求名称、权限、时间和状态，永远不显示令牌。

复制的执行指令默认保存私有作品草稿。公开发布需要用户决定和独立的 `submissions:publish` 权限。Agent 创建基准可申请审核，不能自行批准上架。保持 SELF_REPORTED 与 COMMUNITY_ONLY 的现有含义；当前 CLI 并不验证调用的真实模型身份。

## 10. 共享组件与作品对比（2026-09-21）

档案局共享组件位于 `frontend/src/components/bureau/`（统一从 `index.ts` 导出）。本轮新增：BLoadingPlate（加载占位）、BPager（0 基页码翻页签，`page`/`has-more`/`update:page`）、BCopyButton（复制按钮）、BIdCell（短 id + 复制）、BDialog（`role="dialog"` 确认/表单弹窗，ESC 与遮罩关闭、焦点圈定）、BSubmissionPane（作品正文窗格，CompareView 与 ReviewWorkbenchView 共用）。确认类操作一律用 BDialog，不再用 `window.confirm`。

作品对比：路由 `/versions/:id/compare?ids=a,b,…`（2–4 份已发布作品，全部取公开接口，单列失败互不影响，同步滚动按比例联动）。入口为基准详情「已发布作品」签页的勾选 + 「对比所选」操作条；对比篮存 sessionStorage（`src/lib/compare-basket.ts`，键 `obh:compareBasket`），URL 覆盖篮内选择后自动清空。

新增依赖：`lucide-vue-next`（图标）、`@vueuse/core`（组合式工具）。浏览器回归见 `frontend/tests/browser_review.py`。

## 11. Agent 创建基准集（2026-09-24，已应用及联调）

只在现有界面增加以下入口，保留 Kimi 的首页、颜色、字体、纸纹、布局组件与主题：

- SuitesView 增加“让 Agent 创建基准集”，链接 /agent#suite。
- AgentGuideView 增加基准集说明、“复制基准集指令”及“同时上传新的测试”选项。
- agent-instructions.ts 提供 suiteInstruction；默认仅 suites:write，勾选新测试时添加 benchmarks:write。授权页和个人授权列表通过共用 AGENT_SCOPES 显示新权限，不自动勾入用户没有请求的权限。

基准集创建仍经 POST /api/v1/suites，增加可选 Idempotency-Key；普通浏览器请求格式不变。CLI 0.3 的版本与下载内容由 API /agent/client 发现。需要先更新后端再测试复制指令，否则下载到旧 CLI 会缺少 suite 命令。

新题先审核，再创建基准集，最后基准集单独审核。WAITING_FOR_BENCHMARK_REVIEW、BLOCKED_BY_BENCHMARKS 和 READY_TO_CREATE 是 CLI 汇总状态，不要加入后端 SuiteView 原有状态枚举。进度查询不提交数据，授权/审核依旧由真实用户操作。

使用与复验步骤见 AGENT_SUITE_WORKFLOW.md。当前 23 项 CLI 单元测试、56 项 Java/MySQL/S3/协议测试、真实分发包 5 组基准集流程和原 Agent 12 组流程通过。正常 npm run build 与浏览器多尺寸检查通过；契约已从更新后的隔离服务导出，不手工改 contracts 生成文件。

## 12. 后端精修的新接入项（2026-09-24，已接入及联调）

- /me/agents 改接 GET /api/v1/me/agent-grants/page，使用标准 PageResult；支持 ALL/ACTIVE/EXPIRED/REVOKED、分页和刷新。原数组接口保留兼容。
- “撤销全部 Agent 授权”调用 DELETE /api/v1/me/agent-grants，返回 204；复用 BDialog，说明浏览器登录和作品保留。成功后重新读取分页，空页应合理回退。
- client.ts/ApiError 读取 429 Retry-After 整数秒，提示等待；不要自动重发任何写请求。后端已经在 CORS 暴露该响应头。
- 与后端统一最新版本比较：publishedAt 优先，完全相同则取 id 字典序较大者。目录、协议备用 URL 与前端 pickLatest 已同步，并通过并列发布时间的真实 MySQL/浏览器检查。
- 基准集创建可以使用稳定 Idempotency-Key；重试同一请求复用键，编辑正文后不可复用旧键配新内容。
- MVC 参数校验仍用既有 ErrorBody，返回 400；不能依赖把参数错误显示为服务器故障。

新接口契约已从更新后的隔离服务 18082 导出，前端使用 request() 的生成类型。后续继续通过导出更新；禁止用 any 绕过类型错误或手写伪造契约。

## 2026-09-24：账户与模型详情扩展

本轮新增独立模型身份目录、可审核别名/更正/归并、模型详情统计和 CLI 0.4。完整实现规则见 ACCOUNT_MODEL_IMPLEMENTATION.md，前端约定见 KIMI_ACCOUNT_MODEL_BRIEF.md。GET /models 继续是受控执行目录；社区作品统一身份使用 /model-identities，不能混淆两种 ID。接口类型从服务自动生成。

## 2026-09-25：基准审核备注规则

`POST /api/v1/admin/versions/{id}/review` 与现有界面保持一致：`approve=true` 时备注可省略、为 null、空串或纯空白；统一保存为空串，不代填管理员意见。`approve=false` 时必须提供非空理由，否则返回 400 / `REVIEW_NOTE_REQUIRED`，message 为明确的中文提示，待审核状态及审计记录不变。备注保留 2000 字符上限。

生成的 `ReviewInput.note` 为可选、可空字段，说明中明确退回时的条件要求。基准集审核及下架等其他操作的备注规则没有改动。本次修复不改变前端主题、布局或现有“批准可填、退回必填”的交互。

## 2026-09-25：社区匿名对比

文本/网页作品现在可以在既有主评分方式之外参与社区匿名对比，不能再按 `spec.evaluation.mode === HUMAN_PAIRWISE` 隐藏入口。使用 `GET /api/v1/versions/{id}/comparison-status` 展示当前账号是否可参与及原因；版本切换、登录用户变化、返回对比标签页时刷新状态，避免旧请求覆盖新页面。接口只读，不签发配对，带 no-store。

未登录且有可配对作品时显示「登录后参与」，保留登录后的返回地址。已登录时显示「开始匿名对比」，不能自投/作品不足/来源无法配对/已经投完/不支持文件预览时保留入口并清楚显示原因。投票响应的 `rankingEligible` 只表示基本排名计分资格；社区偏好票数不得显示为模型能力分。具体规则与验证见 COMMUNITY_COMPARISON.md。主题、字体、图标保持不变。


## 2026-09-25：审核与作品管理、上传者投票更新

新增 `/admin/submissions`，`AdminContentView` 复用搜索/筛选/分页/私有内容查看与操作记录。`/admin/reviews` 直接查看真实待审草稿，通过可不填备注，退回/下架/隐藏/恢复需填原因。人工评分显示判题“无需配置”。举报与管理首页已连接详情。BDialog 的 wide/busy 为可选属性，保存期间禁用关闭与重复提交，主题不变。

管理员接口与生成契约详见 ADMIN_CONTENT_IMPROVEMENTS.md。上传者现在允许自投；每账号每组一次，自投计社区偏好统计、不计模型排名独立证据。不再返回 OWN_SUBMISSIONS_EXCLUDED，先前本文件“不能自投”的说明为历史行为。

## 2026-09-25：用户上手与操作流程

新建人工基准默认可直接创建并送审，自动判题引导先配置；新版本复制公开内容与推荐版本号。作品“发布”经明确确认后串联原创建/封存接口，“只保存草稿”仍保持私有；失败时复用草稿 ID 和原有幂等机制。个人列表用名称与中文状态解释下一步，常用功能前置；投票快捷键默认关闭且 Escape 永不投票。详情与验证见 USABILITY_IMPROVEMENTS.md。本轮无 API/数据库变化。

## 2026-09-25：超级管理员与任免入口

`SUPER_ADMIN` 继承 `ADMIN`，`auth.isAdmin` 包含两者，新增 `auth.isSuperAdmin` 控制任免入口。用户管理可按账号 ID/显示名搜索，任免弹窗要求原因，展示会话与 Agent 授权失效的影响；普通管理员没有任免按钮，超级管理员账户无禁用/降级按钮。真实权限由服务端强制执行。

`POST /api/v1/admin/users/{id}/role` 使用生成契约的 `RoleInput`，传入目标 `role`、列表中的 `expectedRole` 与 `note`。角色变更后对方须重新登录；遇到 409 应刷新用户列表。审计页新增四种角色操作的中文名称。V10 迁移及权限规则见 SUPER_ADMIN.md。
# 2026-09-26 实时作品偏好榜补充

基准级新增公开 `GET /api/v1/rankings/versions/{id}/preferences?track=COMMUNITY&source=ALL`，返回 `PreferenceBoard`。支持在线对比的基准默认展示该榜，原严格成绩保留为“按基准规则计分”切换；基准集和总榜快照不改。每票立即生效，展示全榜和逐模型去重参评人数、样本不足、未评价以及断开组的组内名次。不能将匿名模式等同于 `rankingEligible`，不能将分组名次显示成跨组名次，也不能对两个模式的人数直接相加。契约与 Kimi 工作范围见 [LIVE_PREFERENCE_RANKING.md](LIVE_PREFERENCE_RANKING.md)。
# 2026-09-26 作品偏好 V2 接口增补

`GET /api/v1/rankings/versions/{id}/preferences` 更新 policy 为 `LIVE_ARTIFACT_PREFERENCE_V2`，其余路由和筛选不变。每行新增 wins/ties/losses（实际场次）、winRate（0–100，平局半胜，无票 null）、opponents（不同对手模型数）、effectiveComparisons（每账户/模型组合先平均后的计分权重数）。`score` 是固定每模型约束的 Bradley–Terry 估计分，不等于 winRate；前端不自行重排服务端名次。

桌面及手机均显示战绩、不同对手、参评人数。1–2 人时将样本警示置于折叠区外；统计详情区解释原始场次与计分权重。继续保留多连通组的组内名次、未知模型、待评价空值、独立错误/重试与旧严格榜。新响应不提供对阵明细，不以排名改动提前揭晓匿名轮次。实际任务/计算规则见 [PREFERENCE_RANKING_V2.md](PREFERENCE_RANKING_V2.md)。

## 2026-09-26 单侧全屏与桌面尺寸预览

`BSubmissionPane` 新增可选的 `fullscreenEnabled`、`sideLabel`，在匿名对比左右侧、揭晓后预览和公开作品对比各列启用。其他调用默认保持原有行为。网页提供自适应、1280×800、1440×900，以及适合窗口/原始大小；文字稿只有全屏入口，纯文件及空内容没有无效控件。完整约束见 [COMPARISON_FULLSCREEN.md](COMPARISON_FULLSCREEN.md)。

展开保留同一 iframe、预览地址和作品状态；Fullscreen API 失败时使用页面覆盖层。固定尺寸指 iframe 内部真实视口，外部等比缩放或局部滚动。不要使用 Teleport、重复 iframe 或重新拉取作品内容来实现放大。匿名标题仅含侧别，不因全屏请求作品详情或揭晓；sandbox 与 no-referrer 保持原样。

共享全屏状态用于暂停父页方向键/S 快捷投票。背景 inert、焦点和滚动锁需要在退出、作品变化及路由卸载时恢复；旧的异步全屏请求不得接管新展开状态。手机控件采用紧凑布局并保留明确退出按钮。具体测试结果及上线状态见 [COMPARISON_FULLSCREEN_VERIFICATION.md](COMPARISON_FULLSCREEN_VERIFICATION.md)。本轮没有 API、生成契约或数据库结构变更。

## 2026-09-27 首页 AI 图标墨迹聚形

本轮用户指定由 Codex 暂时接管前端。`home/AIInkMorph.vue` 接入 `ActSeal.vue`，动态加载 `aiInkEngine.ts`，本地四个SVG及固定来源记录位于 `public/brand/ai/`。不再挂载原 `inkPaper` WebGL背景，`scrollDirector` 的大印章落下动画已移除；原页头品牌及其它首页内容保留。

用户明确要求图标下不放按钮：只有图形区本身可点击/键盘激活，下方是名称和普通文字提示。默认缓慢轮播，点击立即切到下一个图标并重新计时，随后继续自动轮播；不得因手动选择永久暂停。系统减少动态效果时使用静态图形，取消该偏好后重新启动轮播；离屏或后台只临时暂停。不要恢复原计划中的四个选项按钮或播放/暂停栏。实际行为、资源清理与验收见 [HOME_AI_INK_VERIFICATION.md](HOME_AI_INK_VERIFICATION.md) 与 [HOME_AI_INK_AUTOPLAY_FIX.md](HOME_AI_INK_AUTOPLAY_FIX.md)。没有API或数据库变更。

## 2026-10-07 首页快捷匿名对比

首页文案操作区提供 `/compare/quick` 登录入口，对应 `POST /api/v1/comparisons/quick-start`。服务端全局匹配可恢复匿名轮次或新组合，前端一次性传递 RoundView 给既有配对页，避免重复启动。没有候选说明本人作品/已知来源等实际原因，社区模式必须由用户显式点击；模式写入 URL 并在刷新后保留。配对页增加题目与评价要求、揭晓后继续其他基准的入口。保持原设计语言与墨迹聚形。契约由本轮实际运行服务再生；实现、候选及状态规则见 [QUICK_ANONYMOUS_COMPARISON.md](QUICK_ANONYMOUS_COMPARISON.md)。

## 2026-10-07 原产出 ZIP 的根路径预览兼容

预览服务 `static-v3` 对实际存在于当前作品的根路径资源进行响应适配，使默认 Vite `/assets/...` 等路径仍留在公开作品目录或匿名配对同侧目录中。前端继续使用现有 previewUrl、单实例 iframe 和 allow-scripts 沙箱，不要自行拼接全局 assets 路径、添加 allow-same-origin，或为兼容而请求匿名作品身份。原 ZIP 和哈希保持；无需重新打包上传。接口 JSON、页面主题和数据库结构不变，细节见 PREVIEW_COMPATIBILITY_20261007.md。

## 2026-10-08 草稿工作台、模型作品入口与推理强度确认

新增 DraftWorkspace，沿用原主题表单、对话框和 BSubmissionPane。MySubmissions 草稿入口进入实际服务器草稿详情；工作台可申请短时私有预览、试览/保存 HTML 入口、编辑运行信息和正文、替换普通附件或图片集、发布确认及删除。DRAFT 不再展示公开对比或评分入口，保存前禁止发布；父版本不可读取时草稿工作台仍可访问。BSubmissionPane 新增真实 390×844 手机视口。模型页顶部作品入口、基准结果直达/多作品筛选、卡片基准版本/上传者/推理强度/发布时间；不嵌入批量 3D 预览。Vue 类型使用本轮运行服务再生契约。

新增 PUT/DELETE submissions/{id}、POST preview-session，View 新增 revision/previewEntrypoint；模型 artifacts 与 results 新字段见 [DRAFT_WORKFLOW_20261008.md](DRAFT_WORKFLOW_20261008.md)。不要缓存或公开私有能力 URL，不要改变封存作品、原资产入口、allow-same-origin 或匿名来源暴露规则。全站及固定版本 Agent 指南、CLI 0.6.0 增加如实确认推理强度/明确未知；后端字段仍选填。


## 2026-10-25 安全接口与页面

- GET /api/v1/auth/registration/capabilities 返回 enabled 与 challenge.required/siteKey；注册页必须先读状态，暂停/读取失败时不可提交。两个注册请求新增可空 challengeToken；开启挑战时均由后端验证，不允许API绕过。前端使用 action=register，提交后重置一次性token，错误/过期时清空token。
- GET /api/v1/me/security-limits 返回当前账户滚动24小时操作预算；429 ACCOUNT_BUDGET_EXCEEDED 表示业务额度已满，与短时间请求限额区分。
- /admin/security 沿用现有管理布局，使用 GET /api/v1/admin/security/accounts 和 POST /api/v1/admin/security/actions。IP只对管理员开放，未知历史IP不显示推测值；批量操作原因必填，操作上限50个普通账户。恢复登录、恢复选票、恢复作品是独立操作。
- 管理写操作403 ADMIN_REAUTH_REQUIRED 只会在写入前返回；客户端弹出当前密码确认，调用 POST /api/v1/auth/admin/step-up，成功后同一会话仅重试一次。普通403、取消、会话换代、请求已取消时不能重放。密码不进入日志或持久存储。
- 普通上传全局并发2、同账号1。图片集仍为512MiB总量/8MiB分片，前端串行发送分片，遇429有限退避；保持暂停/续传和幂等语义。主题、首页动画和作品沙箱没有改变。
# 1.3.1 基准集统一

当前实现将专题合集并入基准集，统一入口为`/suites`、`/me/suites`和`/admin/suite-reviews`。旧列表和个人/管理地址跳转到统一页面，旧详情通过兼容API中的`suiteId`进入对应详情。旧独立合集表单与测试集管理页面已删除。

生成契约中`SuiteInput`新增可选简介和`rankingEnabled`，默认开启综合排行，关闭后整理题目。`SuiteView.members`为有序摘要，包含`benchmarkId`及可访问状态，编辑器优先使用摘要读取，减少逐题请求。题目说明复用BCopyButton复制完整`spec.prompt`。详见 [RELEASE_1_3_1.md](RELEASE_1_3_1.md)。

2026-11-12已部署1.3.1，当前V28。正式站1024/390px的12组页面检查通过，题目复制使用真实系统剪贴板核对。统一管理入口为`/admin/suite-reviews`。最终回执和验证范围见 [RELEASE_1_3_1.md](RELEASE_1_3_1.md)。

## 1.3.2 模型信息补全与更正

作品响应的modelMetadata提供型号、档位、各字段来源及确认状态、独立revision和canEdit。复用SubmissionMetadataEditor进行单份及批量编辑，提交带原revision，冲突时提示刷新并核对。Agent的待确认预填值需要上传者核对，型号未知无需创建模型档案。作品详情提供填写入口，个人列表提供待确认筛选与当前页选择。公开作品可追加更正，历史展示按访问权限读取。平台受控记录和管理锁定归属由管理端维护。

草稿附件、正文与其他运行信息沿用原工作台，模型和档位放在独立编辑区。预览使用BSubmissionPane反馈文档载入及显式重载，保留单实例iframe、尺寸切换和全屏状态。具体接口、迁移与来源规则见 [RELEASE_1_3_2.md](RELEASE_1_3_2.md)。

批量最多50份，每项带独立revision，提交前展示benchmarkTitle、benchmarkVersion和当前声明。用户显式选择本次修改的字段。普通账号滚动24小时200次、可信账号2000次成功更正，批量按作品计数。管理员调用单份或批量更正时沿用密码再验证，客户端仅在ADMIN_REAUTH_REQUIRED时完成验证后重试一次。新表单关联既有型号档案，支持明确选择未知型号。

契约已从真实MySQL隔离API导出，共191路径、219Schema。前端240项测试通过，隔离真实浏览器检查覆盖作品详情、批量对话框、待确认列表、实际管理员再验证，以及桌面1024px和手机390px布局。

1.3.2已部署到正式站，12组生产桌面/手机页面检查通过。发布目录20261112T154344Z、schema V31。完整上线及数据核验记录见 [RELEASE_1_3_2.md](RELEASE_1_3_2.md)。
