# OpenBenchHub CLI

CLI 0.6.0，Python 3.11+。解压后执行 `python -m pip install .`，或在仓库根执行 `python -m pip install ./tools/obh-cli`。

多模态支持512 MiB图片集（图片/目录/ZIP）与断点续传，详见[多模态指南](../../docs/MULTIMODAL.md)。`obh images <路径> --api <地址> --purpose RESOURCE|SUBMISSION`可单独上传。IMAGE_SET的result.json直接填写artifactPath，submit自动分片，不使用普通50 MiB的pack限制。`obh fetch <固定链接> <目录> --resume`恢复流式资源下载。authoring.json可设vision、目录/ZIP资源及imageKeyFile，基准集可组合多模态任务。保留image-upload-receipt回执，同一账户/来源/原文件可续传。原图和原包摘要校验，模型运行信息保持真实声明。

最小基准包只需 `schema: openbenchhub/authoring/v1` 和 `spec` 内的 `title`、`category`、`prompt`。链接标识留空由服务端生成，初始版本默认 1.0.0；资源、简介、来源、授权、预算与评分设置均可选。默认人工量表，不擅自授予 CC0 等许可。自动判题模式仍需对应的私有判题配置。

作品的 `run` 可以是空对象，模型名称与推理强度均可省略或填 null。Agent 上传后，网站显示待确认状态。将回执的 editUrl 交给用户，由用户填写实际型号和档位、检查预览后发布。未知耗时、Token、联网及尝试次数保持未知。模型归属确认后参与模型排行榜，档位可明确选择不清楚或工具未提供。

CLI 负责下载、校验、打包与上传，不运行模型或任务代码。

## 浏览器授权

```sh
obh login --api https://your-api.example --scope submissions:write
obh auth-status --api https://your-api.example
obh logout --api https://your-api.example
```

CLI 显示授权码，用户在浏览器登录后核对该码并确认权限。默认有效期 1 小时，`--hours` 最多 24 小时；发布作品另外添加 `--scope submissions:publish`，创建基准使用 `--scope benchmarks:write`，创建基准集使用 `--scope suites:write`。旧授权不会自动增加权限。`--no-browser` 只显示地址，由用户自行打开。CLI 不索取账户密码，不输出令牌。

凭据按 API 地址隔离保存：Windows 使用当前 OS 用户的 DPAPI 加密；其他系统使用 0600 文件。`OBH_HOME` 可指定保存目录。保留 `OBH_TOKEN` 环境变量兼容入口；凭据、令牌和授权设备码不可写入作品、任务资源或 Git。授权响应丢失时重新运行 login，旧授权可在个人中心撤销。

## 执行基准与上传作品

```sh
obh fetch https://your-api.example/b/example/versions/1.0.0 task
# 读取 task/agent.md 与 benchmark.json，由 Agent 按规则执行；如实填写 result.json 的 run。
obh pack task/result.json --artifact output
obh submit task/result.json --api https://your-api.example
# 用户要求公开且已授予发布权限时：
obh submit task/result.json --api https://your-api.example --publish
```

文本作品直接填写 `textContent`，无需 pack。文件作品的 `--artifact` 路径相对于 result.json；目录自动打成 ZIP，校验必交文件、大小与路径。不能把整个任务目录、凭据文件或私有判题配置混入作品。最多 50 MiB 上传，ZIP 最多 256 项、展开最多 50 MiB。所有尝试、模型信息、人工修改和用量均为上传者声明；不确定的元数据需要说明，不得编造测量值。

submit 默认创建私有草稿，`--publish`（兼容 `--seal`）公开后不可修改。输出返回作品链接。保存 `.submission-receipt.json` 用于中断恢复；更换内容或账户时使用新结果文件。

## 创建基准与送审

```sh
obh login --api https://your-api.example --scope benchmarks:write
obh benchmark init my-benchmark
# 填写 my-benchmark/authoring.json；它与发布后的 benchmark.json 是不同格式。
obh benchmark validate my-benchmark/authoring.json
obh benchmark submit my-benchmark/authoring.json --api https://your-api.example --request-review
```

authoring.json 包含 `schema: openbenchhub/authoring/v1`、slug、number、spec、resources（公开资源相对文件路径）、numericKeyFile 或 graderFile（私有配置相对路径）。spec 对应站点 OpenAPI 的 BenchmarkSpec；保留 `resourceIds: []`，上传时由 CLI 填入资源 ID。模板的空字段必须自行填写。

数值判题需要 numericKeyFile，包含字符串 expected、absoluteTolerance、relativeTolerance；结构化数学、隐藏算法用例与 HTTP 判题使用对应 graderFile。私有配置直接提交给作者专用接口，不作为公开资源上传。校验器会拒绝直接或在 ZIP 中重复包含已配置私有文件的公开资源；作者仍需检查题目和资源本身是否泄露答案。

`--request-review` 创建后送管理员审核，省略则保留草稿。已有基准的新版本需要显式 `--new-version`；已发布版本不可覆盖。保留 `.authoring-receipt.json`，资源和基准创建重试使用稳定幂等键。修改内容时准备新版本包，不删除回执来重放旧请求。服务端仍执行完整校验和所有权检查。

## 创建基准集与继续送审

```sh
obh login --api https://your-api.example --scope suites:write
obh suite init my-suite
# 填写 my-suite/suite.json；以下示例中的链接必须换成站内已发布的真实固定版本。
obh suite validate my-suite/suite.json
obh suite submit my-suite/suite.json --api https://your-api.example --request-review
obh suite status my-suite/suite.json --api https://your-api.example
```

```json
{
  "schema": "openbenchhub/suite-authoring/v1",
  "slug": "my-suite",
  "number": "1.0.0",
  "title": "我的基准集",
  "minimumRuns": 3,
  "members": [
    {"url": "https://your-api.example/b/example/versions/1.0.0", "weight": 1}
  ]
}
```

每个成员填写 weight（1–100）和 versionId、url、authoringFile 三者之一。url 只接受本站前端或 API 的固定版本链接；不能用最新版本页面。1–100 项测试，同一基准只能选一个版本；minimumRuns 为 3–100，外部索引不能加入。

如需同时创建新测试，登录时同时申请 `--scope suites:write --scope benchmarks:write`。用 `obh benchmark init my-suite/benchmarks/new-task` 创建子包，完善题目及私有判题配置，然后在 members 加入：

```json
{"authoringFile": "benchmarks/new-task/authoring.json", "weight": 2}
```

为已有基准创建新版本时该成员额外填 `"newVersion": true`。每项的资源相对于其 authoring.json；authoringFile 相对于 suite.json，均须留在本地包内。

submit 先校验整包，再上传本地新测试。指定 `--request-review` 会送审；新测试未全部发布时返回 WAITING_FOR_BENCHMARK_REVIEW，此时尚未创建服务端基准集。全部获批后重新运行同一 submit 命令继续创建并送审基准集；基准集还需管理员单独批准。省略参数则保留草稿。status 只读取远端状态，不会创建或送审。

保留 `suite.suite-receipt.json`、各题的 `authoring.authoring-receipt.json` 以及完整文件包；回执绑定内容、API 和账户。断网或授权过期后，由同一账户重新授权并执行原命令即可继续。suite 命令需要 Agent 授权；若使用 OBH_TOKEN，它也必须是带相应 scope 的 Agent 令牌，不能使用普通登录令牌。

被驳回或撤回的测试返回 BLOCKED_BY_BENCHMARKS，CLI 不会自动反复送审未修改内容。按编辑地址处理草稿并重新送审；若要更换成员或本地文件，保留旧包并准备新的基准集包，引用已修正的固定版本。不要删除回执重放旧请求。已发布的基准集修改时使用新包和新版本号；CLI 不覆盖网站上单独编辑过的基准集定义。

本地默认 API 为 `http://localhost:18080`，仅本机 Agent 能访问；其他设备使用实际部署的 HTTPS 地址。下载入口 `/agent/client.zip`，完整说明 `/agent.md`。

## 统一模型名称

`obh models search "Deepseek V4.1 Flash" --api <API源>` 查询型号；`obh models resolve "Deepseekv4.1flash" --provider <调用来源> --api <API源>` 只读解析原始声明。以上型号仅为命令格式示例，不保证站内已收录。

解析可能为 RESOLVED、UNKNOWN、AMBIGUOUS 或 CONFLICT。确认后可把返回模型的 id 填入 result.json 顶层 modelIdentityId，run.model 继续保留真实原始名称。不填 ID 仍可上传；未知型号进入待确认，歧义不能靠模糊匹配自动决定。统一归名不等于平台核验调用来源。

## Website metadata confirmation (0.7.0)

Model names and reasoning settings are optional. An empty `run` object is valid. Uploads proceed without interactive questions. Known settings can be supplied with `--reasoning-effort`; `--reasoning-unknown` remains supported.

The receipt includes `submissionUrl`, `editUrl`, `published`, `metadataPending` and the latest `modelMetadata`. Share these links with the uploader. The website supports confirming or correcting model information for drafts and published self-reported works, including bulk updates. A correction appends a revision. Retries retain the same submission and read the latest website information.

Agent-supplied settings are pending until the uploader confirms them on the website. User confirmation records a declaration. Platform-controlled runs retain their platform records.
