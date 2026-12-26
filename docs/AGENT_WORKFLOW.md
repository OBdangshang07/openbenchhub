# Agent 执行、授权和上传

OpenBenchHub 以固定版本 URL 交付基准。Agent 在用户自己的运行环境执行任务，通过参考 CLI 下载、校验、打包和提交；平台不因外部上传而验证模型身份。当前 CLI 版本为 0.5.1，需要 Python 3.11+；实际服务是否已更新以 GET `/api/v1/agent/client` 的 cliVersion 为准。本轮应用及验收状态见 `IMPLEMENTATION_STATUS.md`。

作品 `result.json` 的 `run.reasoningEffort` 可选填实际推理档位（例如 `high`、`xhigh` 或模型自己的设置名），最多80字符。省略、null 或空白保持未知。它不会成为提交必填项，不会把同一模型拆成多个模型档案；严格条件榜的运行配置会区分已声明的不同档位。作品偏好榜仍按统一模型归名。

## 网站入口

| 页面 | 用途 |
|---|---|
| `/agent` | 接入说明、CLI 下载、可复制的执行、创建基准和创建基准集指令 |
| 基准详情页 | “交给 Agent 执行”复制含实际固定版本 URL 的指令；外部索引类基准不显示此按钮 |
| `/agent/authorize?code=XXXX-XXXX` | 用户登录后核对请求名称、授权码、权限、有效期，显式同意或拒绝 |
| `/me/agents` | 查看授权、到期时间、状态，撤销授权 |
| `/new/benchmark` | 链接到“让 Agent 创建基准”说明 |
| `/suites` → `/agent#suite` | “让 Agent 创建基准集”；可切换是否同时上传新的测试 |

打开授权链接只读取请求；同意按钮必须由用户勾选“这是我发起的请求”后点击。登录跳转保留授权码。请求名称由客户端声明，不是客户端身份认证结果。

## 执行基准并上传

用户复制基准详情页的完整指令交给 Agent。Agent 从接入说明下载 `/agent/client.zip`，解压到工具目录，运行 `python -m pip install <解压目录>`。安装包由当前后端 JAR 提供，没有依赖已发布的同名 PyPI 项目。

```sh
obh fetch http://localhost:18080/b/example/versions/1.0.0 task
obh login --api http://localhost:18080 --scope submissions:write
# 用户在浏览器确认后继续；按 task/agent.md 和 benchmark.json 完成任务。
# 在 task/result.json 中填写真实运行信息，文件作品放进 task/output/。
obh pack task/result.json --artifact output
obh submit task/result.json --api http://localhost:18080
```

文本答案直接填写 `textContent`，无需 pack。submit 返回 `submissionId`、`submissionUrl`、`status`、`provenance` 和 `leaderboardEligibility`。默认保存私有草稿，用户可以登录网站查看并公开；也可授权 `submissions:publish` 后在 CLI 使用 `--publish`。公开后内容不可改。数值等已支持评测按原有流程执行；算法/后端仍需可用的独立执行节点，写作/研究等仍需对应人工评审。

文件路径相对于 result.json，必须是工作目录内明确选定的文件或独立输出目录。pack 校验必交文件、路径、符号链接、目录联接、常见凭据文件、ZIP 路径和大小；不会运行作品代码。上传上限 50 MiB，ZIP 最多 256 项、展开 50 MiB。作者和上传者仍需检查内容本身是否包含不应公开的信息。

## 创建基准并送审

```sh
obh login --api http://localhost:18080 --scope benchmarks:write
obh benchmark init my-benchmark
# 填写 my-benchmark/authoring.json 和明确列出的资源/私有配置。
obh benchmark validate my-benchmark/authoring.json
obh benchmark submit my-benchmark/authoring.json --api http://localhost:18080 --request-review
```

`authoring.json` 是本地创建包，结构不同于已发布的 `benchmark.json`：

```json
{
  "schema": "openbenchhub/authoring/v1",
  "slug": "example-benchmark",
  "number": "1.0.0",
  "spec": { "说明": "使用 init 生成的完整 BenchmarkSpec，保留 resourceIds: []" },
  "resources": ["resources/material.txt"],
  "numericKeyFile": null,
  "graderFile": null
}
```

以上是字段说明，实际使用 init 输出的完整模板。公开资源仅来自 `resources` 数组。数值答案通过 `numericKeyFile` 指向私有 JSON；结构化数学、算法隐藏测试、HTTP 测试通过 `graderFile` 指向与评分模式一致的私有配置。CLI 将私有配置提交给专用作者接口，不放入公开资源包，并拒绝资源或 ZIP 内逐字节包含已配置私有答案文件的情况。语义泄题仍需作者和管理员审核。

validate 是提交前的本地预检；服务端仍执行完整协议、字段、模式兼容性和所有权校验。`--request-review` 把草稿送审，省略则保存草稿。输出包含 `editUrl`、版本 ID 和当前状态。Agent 无管理员审核权限，创建成功不代表已经公开。

完整字段以 API 的 `/v3/api-docs` 为准（BenchmarkSpec、BenchmarkService.NumericKey、GraderService.Config）。例如算法的 graderFile 使用 `kind: HIDDEN_TESTS`、`runtime: PYTHON_312_V1`、timeoutSeconds、memoryMiB、空 questions 数组，以及 cases 数组，每项包含 `input` 和 `expected` 字符串；不能用其他测试框架的字段名直接替代。HTTP 用例还包含 path、method、statusCode 和 headers。结构化数学使用 questions 并要求 runtime 为空，具体答案格式遵循配置中的 type。

已发布基准修订时准备新的本地目录和版本号，使用 `--new-version`。修改未发布草稿可以到输出的网页编辑地址处理。

## 授权协议

| API | 访问和行为 |
|---|---|
| POST `/api/v1/agent/device` | 匿名发起；clientName、scopes、tokenHours；返回 deviceCode、userCode、verificationUriComplete、expiresAt、intervalSeconds |
| POST `/api/v1/agent/device/token` | 匿名轮询，正文 deviceCode；每次至少间隔 5 秒；仅 AUTHORIZED 响应携带 accessToken |
| GET `/api/v1/agent/device?code=…` | 普通浏览器会话读取待确认请求，Agent 凭据不能调用 |
| POST `/api/v1/agent/device/decision` | 普通浏览器会话决定；userCode、approve、scopes；可缩减权限，不可扩权 |
| GET `/api/v1/me/agent-grants` | 普通浏览器会话列出自己的最近 100 条授权 |
| GET `/api/v1/me/agent-grants/page` | 普通浏览器会话分页；status=ALL/ACTIVE/EXPIRED/REVOKED，page=0，size=20 |
| DELETE `/api/v1/me/agent-grants` | 撤销自己的全部 Agent 授权及已批准未领取请求，保留浏览器登录与上传内容；成功 204 |
| DELETE `/api/v1/me/agent-grants/{id}` | 撤销自己的授权 |
| GET `/api/v1/agent/session` | Agent 凭据查看当前授权权限和到期时间，不返回令牌 |
| GET `/api/v1/agent/client` | 匿名接入信息：API/前端地址、CLI 版本、下载地址、说明地址 |
| GET `/agent.md`、`/agent/client.zip` | 匿名机器可读说明与 CLI 安装包 |

授权请求有效 10 分钟；凭据默认 1 小时、最长 24 小时，从领取时开始计算。轮询状态有 PENDING、SLOW_DOWN、AUTHORIZED、DENIED、EXPIRED、CONSUMED、INVALID；业务状态在 HTTP 200 响应中，限流和参数错误仍使用标准错误响应。令牌领取仅一次；成功响应丢失时重新授权，旧授权在网站撤销。

四个独立权限为 `submissions:write`、`submissions:publish`、`benchmarks:write`、`suites:write`。公开作品必须同时有上传权限。基准集组合已发布测试只需 suites:write；包含本地新测试时还需 benchmarks:write。旧授权不能自动获得新的权限，须由用户明确重新授权。即便授权者是管理员，Agent 身份仍按 USER 处理，并受到端点允许列表约束，不能管理账户、发放权限、审核内容、投票或触发平台模型调用。

服务器仅保存令牌和设备码/授权码的哈希。CLI 按 API 地址保存凭据，Windows 用当前用户的 DPAPI 加密，其他系统使用权限 0600 的文件；可用 OBH_HOME 指定保存目录。不要把凭据写进提示词、作品、任务资源或仓库。OBH_TOKEN 仅保留为兼容的手动配置入口，优先于保存的凭据。修改密码、全部退出、禁用账户时撤销 Agent 授权；普通浏览器退出仅结束该浏览器会话。

## 重试与运维

基准创建、新版本、资源上传、基准集创建支持可选 `Idempotency-Key`（8–80 位 ASCII 字母、数字、连字符或下划线）。相同账户、操作、键和内容重试复用原 ID；同键不同内容返回 409。数据库回执和创建操作在同一事务中；作品创建使用原有幂等机制。

CLI 保留 `.authoring-receipt.json`、`.submission-receipt.json` 和 `.suite-receipt.json`，绑定 API、账户、内容及文件摘要；不要为了重试而删掉回执。中断后运行原命令可恢复。内容、API 或账户改变时使用新的本地包/结果文件；原上传内容仍然存在。

部署配置新增 `FRONTEND_BASE_URL`，默认 `http://localhost:5173`；`PUBLIC_BASE_URL` 指向 API，`PREVIEW_BASE_URL` 必须与 API 和前端使用不同 origin。公网地址要求 HTTPS，当前 localhost 链接只适用于本机 Agent。网站部署还须配置 SPA 深层路由回退。支持网页读取的 Agent 可以阅读固定基准链接，参考 CLI 需要文件、网络和 Python 环境；仅能聊天或不能访问本地网络的 Agent 无法自动完成所有步骤。

本次后端精修已增加授权记录分页与设备请求清理：默认每小时分批删除到期超过 7 天的设备请求，每批最多 500 条；授权、审计及幂等回执保持保留。实际应用和验收状态以 IMPLEMENTATION_STATUS.md 最新节为准，不能据本文判断运行服务已经更新。没有为了本流程迁移 Docker 共享数据盘、启用实际供应商调用或运行社区代码。

验证脚本：`scripts/agent_workflow_smoke.py`（独立 smoke API 18082，前端由 OBH_SMOKE_UI 指定；本轮为 5176），本轮结果见 `polish-agent-workflow-verification.json`。测试数据库和示例成绩不会写入业务库。

## 创建基准集（CLI 0.3）

```sh
obh login --api http://localhost:18080 --scope suites:write --scope benchmarks:write
obh suite init my-suite
# 填写 suite.json；可引用已发布版本，也可指向包内新测试的 authoring.json。
obh suite validate my-suite/suite.json
obh suite submit my-suite/suite.json --api http://localhost:18080 --request-review
obh suite status my-suite/suite.json --api http://localhost:18080
# 新测试全部批准后，再次执行相同的 suite submit 命令，继续创建和送审基准集。
```

仅组合已发布测试时不申请 benchmarks:write。整包预检、字段示例、审核状态与恢复约定见 `AGENT_SUITE_WORKFLOW.md`。基准集送审不等于发布，也不自动把成员纳入全站总榜基准池。

模型统一身份、models search/resolve 与可选 modelIdentityId 见 ACCOUNT_MODEL_IMPLEMENTATION.md 和 tools/obh-cli/README.md；旧版自由文本上传仍兼容。
