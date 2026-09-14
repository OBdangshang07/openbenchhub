# OpenBenchHub 前端交接文档

交付对象：负责网站 UI 的下一位 Agent。本文对应当前仓库的真实后端；先读取 `AGENTS.md` 和 `contracts/openapi.json`。原先引用对话中的附件没有传入仓库，不能把本次交付称为对那 68 项任务的逐项验收。

## 1. 启动与工作分工

- 后端：Java 21、Spring Boot 3.5.16、MySQL 8.4、Flyway；不需要改成本机 Java 版本。
- 前端建议独立放在 `frontend/`，框架由你根据用户要求选择；通过 API 集成，不直连 MySQL。
- `scripts/dev.ps1` 完整构建、测试、启动。已有服务时先检查健康，不要清空数据库或重置 `.env`。
- API `http://localhost:18080`；Swagger `http://localhost:18080/docs`；协议 `http://localhost:18080/v3/api-docs`。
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
| 首页/基准探索 | GET `/benchmarks?category=&tag=&q=&page=&size=` | 同一基准仅展示最近发布版本；tag 精确匹配 |
| 基准详情 | GET `/versions/{id}`；GET `/benchmarks/{slug}/versions` | 默认复制响应 fixedUrl；显示版本号、授权、来源、允许工具与预算 |
| 新建/编辑基准 | GET `/versions/{id}`；GET `/assets/mine` | POST `/benchmarks`；POST `/benchmarks/{slug}/versions`；PUT `/versions/{id}` |
| 我的基准 | GET `/me/versions?page=0` | 展示状态、reviewNote、revision；已发布版本只能派生新版本 |
| 我的作品 | GET `/me/submissions?page=0` | 不把 DRAFT 或 HIDDEN 当公开作品 |
| 收藏 | GET `/me/bookmarks` | PUT/DELETE `/benchmarks/{slug}/bookmark` |
| 专题合集 | GET `/collections`、`/collections/{id}` | POST `/collections` 创建草稿，管理员发布；成员绑定固定 versionId |
| 我的合集 | GET `/me/collections` | 已发布集合不可编辑；修改需新建合集 |
| 作品列表/详情 | GET `/versions/{id}/submissions`、`/submissions/{id}` | 分领域呈现正文、附件、预览和结果 |
| 评分/结果历史 | GET `/submissions/{id}/evaluations` | 使用 method、status、score、details、current、supersedesId |
| 社区盲评 | POST `/versions/{id}/pairs`，GET `/pairs/{id}` | POST `/pairs/{id}/vote`；左右内容匿名、不能预取真实作品资料 |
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

`POST /auth/register`、`POST /auth/login` 接收 login/password；返回 accessToken、expiresAt、user。账户名 3–64 个小写 ASCII 字符。密码至少 12 字符且最多 72 UTF-8 字节。`GET /auth/me` 从服务端确认角色。

Bearer 令牌优先保存在前端内存；如需要持久登录，可由前端工程自己的 BFF 安全管理会话。`POST /auth/logout` 撤销当前令牌，`POST /auth/logout-all` 撤销全部。`POST /auth/change-password` 接收 currentPassword/newPassword，成功后所有会话立即失效，应重新登录。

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
4. run 包含 model/provider/harness/harnessVersion/attempts/humanEdited/networkUsed/durationSeconds/totalTokens/notes，都是如实填写的声明。不要让用户选择 PLATFORM_CONTROLLED。

最多 20 MiB 文件，ZIP 最多 256 项、展开最多 50 MiB，单账户 200 份资产。不接受相对父目录、绝对路径、大小写冲突等。源码放 ZIP，不自动安装依赖。静态站点根目录必须有 index.html。同一次创建重试必须复用完全相同的正文和幂等键；修改成果则新建提交，不能覆盖已封存内容。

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

盲评支持 LEFT/RIGHT/TIE/ABSTAIN，投票后才能显示作品真实 ID。INSUFFICIENT_COMPARABLE_SUBMISSIONS、NO_NEW_PAIRS 均显示空状态；不编造候选作品。公开 HTML 内容本身可能暴露身份，界面不能宣传为绝对匿名。

### 队列与受控运行

Job 状态 QUEUED → RUNNING → SUCCEEDED/FAILED/CANCELLED。SUCCEEDED 指判题已完成，作品仍可能 0 分。失败码 INFRA_ERROR、LEASE_EXPIRED 是执行基础设施问题，不等同于算法错误。内部重试最多 3 次，每次 attempt 可查看时间与结果。建议活动页面每 3–5 秒轮询，完成后停止；没有 SSE/WebSocket 日志接口。

受控运行由管理员 POST `/admin/controlled-runs`，字段 suiteId/modelId/harnessId，附 Idempotency-Key。当前 Harness 是 `SINGLE_RESPONSE_NO_TOOLS_V1`：一次 Responses 调用，可生成文本、单 HTML 或源码 JSON，不使用浏览器、Shell 或多轮 Agent。题目资源仅支持有界文本输入；需要联网的基准不适配该 Harness。外部 Agent 仍走普通成果提交接口。

预算按输入 token 计数和输出上限先预留。异常、取消或中断可能保留 reservedTokens，不能把未知消耗显示成零；不自动重试有可能已计费的模型请求。COMPLETED 表示生成阶段完成，代码判题/人工评审可能还在等待。供应商凭据只能在服务端部署配置中。

### 固定测试集与榜单

suite 绑定固定版本/Manifest、权重、minimumRuns。榜单按 modelId+harnessId 分组，包含所有已启动且结束的运行，失败和缺测按公开政策计零；尚未完成判题的运行暂不入统计。隐藏作品也不继续贡献有效分数。每组达到 minimumRuns 后才展示；95% 区间是有界独立运行假设下的 Hoeffding 区间。不要把置信区间重叠的条目渲染成显著优胜。

HUMAN_PAIRWISE 保留社区偏好计数，当前不会转换为测试集分数。要形成主观领域的测试集分数，应使用 HUMAN_RUBRIC 并完成评审。不要跨测试集定义或 Harness 混成一个“模型总分”。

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
