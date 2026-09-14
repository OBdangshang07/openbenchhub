# 给前端 Agent 的接入说明

你负责网站界面与交互；本仓库负责 Spring Boot API、数据库、文件与评测。不要在前端实现第二套持久业务状态，也不要由浏览器声明管理员身份或正式成绩。

## 联调入口

运行 `scripts/dev.ps1` 后 API 为 `http://localhost:18080`，预览为 `http://localhost:18081`。默认允许来自 `http://localhost:3000` 和 `http://localhost:5173` 的 API 请求。其他 origin 修改 `.env` 的 `CORS_ORIGINS`，预览嵌入 origin 还需加入 `PREVIEW_FRAME_ANCESTORS` 并重建相应容器。

先读 `GET /api/v1/catalog`。它包含枚举和实际可用能力。不要为 `enabled=false` 的代码执行、受控模型运行、正式榜单绘制“已成功”状态。算法/后端基准可收录和提交文件，但当前自动执行返回 `UNSUPPORTED_RUNNER`。

规范以 `/v3/api-docs` 为准；仓库 `contracts/openapi.json` 是从运行服务导出的快照，`contracts/api-types.d.ts` 是对应生成的 TypeScript 类型。请求字段采用 camelCase，枚举为大写，时间为 UTC ISO 8601，分页从 0 开始。未知 JSON 字段会被拒绝。

## 登录与权限

- `POST /api/v1/auth/register`：login/password，账户名小写 ASCII 3—64 字符。
- `POST /api/v1/auth/login`：返回 accessToken、expiresAt、user。
- `GET /api/v1/auth/me`：读取服务端角色。
- `POST /api/v1/auth/logout`：撤销当前令牌。

密码至少 12 字符，且不超过 72 UTF-8 字节。使用 Bearer 令牌；服务端无认证 Cookie。前端优先将令牌留在内存；如使用自身 BFF，可以在 BFF 管理安全会话。不得把令牌传给作品 iframe、任务定义或生成的代码。

## 第一条联调流程

1. 登录后 `POST /api/v1/benchmarks` 创建基准和首个草稿版本。
2. 若是数值数学题，`PUT /api/v1/versions/{id}/numeric-key` 配置私有答案。作者和管理员可 GET 同一路径核对。
3. `POST /api/v1/versions/{id}/request-review` 提交审核。
4. 管理员 `GET /api/v1/admin/reviews` 查看待审项；`POST /api/v1/admin/versions/{id}/review` 批准或退回。
5. 公开列表 `GET /api/v1/benchmarks`；版本详情 `GET /api/v1/versions/{id}`。复制后端返回的 fixedUrl，不能手工拼一个会变化的最新版本链接。
6. 需要文件时 `POST /api/v1/assets`，multipart 字段为 `purpose=SUBMISSION` 和 `file`。资源文件则 purpose=RESOURCE，再把返回 ID 放入草稿 resourceIds。
7. `POST /api/v1/versions/{id}/submissions`，头部提供稳定的 `Idempotency-Key`，正文包含 manifestHash、run、textContent 或 assetId。
8. `POST /api/v1/submissions/{id}/seal` 封存并公开。数值答案此时进行真实判定；其他模式准确显示待人评或执行器不支持。

同一次请求重试必须复用 Idempotency-Key 和完全相同的正文。并发首次创建可能返回 409，随后读取或按原请求重试；不要生成新键造成重复作品。基准编辑携带 expectedRevision，409 后重新读取详情。

## 展示约定

- `SELF_REPORTED`：上传者声明，不能显示为平台验证模型来源。
- `COMMUNITY_ONLY`：作品可展示与评价，不进入正式模型榜。
- `DECLARED_OUT_OF_RULES`：上传者声明的信息已超出条件；仍可查看作品。
- `UNVERIFIED`：尚未独立验证执行条件，不能翻译成“符合规则”。
- 评分为 null 必须展示“无法核实/暂无分数”，不能转换为 0。
- 作品状态 HIDDEN 或版本 WITHDRAWN 在公开读取中返回 404；本人和管理员仍可看到相应记录。

文本/数学/写作/研究正文是原始内容。使用安全 Markdown/数学渲染器，禁用原始 HTML，禁止 javascript: 链接和危险嵌入。文件只使用 download 附件链接。暂不提供 Word/PDF 专用正文抽取。

预览 iframe 使用后端 previewUrl，设置 `sandbox="allow-scripts"`、`referrerpolicy="no-referrer"`。禁止追加 allow-same-origin、弹窗、顶层导航权限。不要把网站代码复制到主站 origin 运行。生产需独立预览站点。

## 盲评与评审

- `POST /api/v1/versions/{id}/pairs` 返回受限寿命的 pairId 与匿名左右成果；拿不到配对时展示明确的空状态。
- 投票前不请求普通 submission 详情，也不预取模型或作者信息。
- `POST /api/v1/pairs/{id}/vote`，choice 为 LEFT/RIGHT/TIE/ABSTAIN。投票后才返回真实 submission ID。
- pair 过期返回 410；重复相同投票可重试，改投返回 409。
- `GET /api/v1/versions/{id}/statistics` 仅为原始作品票数，不能冠以 Elo 或模型能力排名。
- `GET /api/v1/submissions/{id}/evaluations` 提供具体评分与依据。
- 管理员可 `POST /api/v1/admin/submissions/{id}/rubric-reviews`，按已发布 criterion ID 提交逐项证据；UNVERIFIABLE 必须 ratings 为空。

## 其他接口

基准收藏：PUT/DELETE `/api/v1/benchmarks/{slug}/bookmark`。个人数据：`/api/v1/me/versions`、`/api/v1/me/submissions`、`/api/v1/me/bookmarks`。管理员审计：`/api/v1/admin/audit?page=0`；下架基准与隐藏作品分别使用 admin 下的 withdraw/hide 接口。

错误结构：`{code,message,requestId,timestamp,fields}`。处理 400/401/403/404/409/410/413/429；500 展示 requestId 供排查。不要把 error body 当成成功 DTO。

## 本次不交付的界面能力

正式排行榜、算法/后端执行日志流、专业研究证据图、复评纠错 UI、专题合集、模型注册目录、S3 直传还没有完整后端。可预留导航设计，但需依据能力状态展示未开放，不应编造模型、运行、票数或测试日志。
