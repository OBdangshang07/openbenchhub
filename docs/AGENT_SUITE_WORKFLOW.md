# Agent 快速创建基准集

本功能基于现有用户基准集、版本审核和三级排行榜，不改变评分规则。CLI 0.3 增加套件创建流程；本轮实际应用和验证状态见 IMPLEMENTATION_STATUS.md。网站入口为“基准集”页的“让 Agent 创建基准集”，跳转到 `/agent#suite`。

## 两种用法

**组合已发布的测试。** 用户提供固定版本链接或版本 ID，Agent 生成 suite.json，完成校验、创建、送审。仅需 suites:write 授权。

**同时创建新测试。** 用户提供多项题目、资源和评分要求，Agent 先生成各题 authoring.json，再由 suite.json 统一引用。需 suites:write 和 benchmarks:write。CLI 提交各题，等待它们全部通过管理员审核，随后重新执行原命令继续创建和送审基准集。可以在同一包中混合已发布测试和新测试。

两个审核阶段分别完成：批准所有成员不会自动批准基准集。CLI 不会自动轮询等待管理员，也没有审核权限。基准集上架不自动加入全站总榜基准池；全站入池仍由管理员维护。

## 最小示例

```sh
obh login --api http://localhost:18080 --scope suites:write
obh suite init my-suite
# 编辑 my-suite/suite.json
obh suite validate my-suite/suite.json
obh suite submit my-suite/suite.json --api http://localhost:18080 --request-review
obh suite status my-suite/suite.json --api http://localhost:18080
```

首次或新增权限时由用户在浏览器核对授权码并确认。授权过期后，同一账户重新登录即可继续；原授权不会自动扩展到 suites:write。

```json
{
  "schema": "openbenchhub/suite-authoring/v1",
  "slug": "web-and-reasoning",
  "number": "1.0.0",
  "title": "网页与推理能力测试",
  "minimumRuns": 3,
  "members": [
    {"url": "http://localhost:5175/b/example/v/1.0.0", "weight": 1},
    {"authoringFile": "benchmarks/new-math/authoring.json", "weight": 2}
  ]
}
```

这是混合包格式示例，不是可直接提交的真实题目。先把 example 链接换成本站已发布版本，再执行 `obh benchmark init my-suite/benchmarks/new-math` 并完善子包；登录命令同时添加 `--scope benchmarks:write`。

| 字段 | 约束 |
|---|---|
| schema | 固定为 openbenchhub/suite-authoring/v1 |
| slug | 小写英文、数字与单个连字符分段，1–80 字符；后端检查名称归属 |
| number | 三段非负整数版本，如 1.0.0；CLI 不接受前导零；最多 40 字符 |
| title | 1–160 字符，不得全空白 |
| minimumRuns | 整数 3–100，对应新排行榜每个测试的最低样本要求 |
| members | 1–100 项；同一基准不能重复加入，包括不同版本或不同引用方式 |
| weight | 每项权重，整数 1–100 |
| versionId | 已发布的站内版本 UUID，小写形式 |
| url | 同站前端 `/b/{slug}/v/{number}` 或 API `/b/{slug}/versions/{number}`；可带 /benchmark.json，不能带查询或片段 |
| authoringFile | suite.json 所在目录内的 authoring.json 相对路径，只用正斜线 |
| newVersion | 仅用于 authoringFile 成员；显式 true 表示为已有基准新增版本 |

每个成员必须且只能填写 versionId、url、authoringFile 之一。固定链接限定在当前 API 或其声明的前端 origin；CLI 通过当前 API 查找版本，不会向引用的外部域名转发凭据。只收录链接的 EXTERNAL_INDEX 不能作为可执行成员。

## 上传、审核与恢复

validate 先检查整个包，包括每个子测试、文件边界、公开资源和配置文件；它不联网，不能代替服务端审核。submit 在任何上传前完成本地预检、授权 scope 检查和已有成员解析。子测试按顺序上传，中途失败保留已创建草稿与回执，不做跨多题事务回滚。

| 输出 status | 含义与下一步 |
|---|---|
| WAITING_FOR_BENCHMARK_REVIEW | 成员有草稿、未上传完成或待审核项；查看 members 的状态与 editUrl。省略 --request-review 的草稿需要另行送审 |
| BLOCKED_BY_BENCHMARKS | 已上传的本地子测试被驳回或撤回；先处理对应项，CLI 不自动反复重送 |
| READY_TO_CREATE | status 查询发现成员全部发布，但服务端尚无基准集；重新执行 submit |
| DRAFT | 基准集草稿已创建；加 --request-review 再执行 submit 即可送审 |
| IN_REVIEW | 基准集等待管理员审核 |
| REJECTED | 基准集被驳回；查看 reviewNote，到网站修改后送审 |
| PUBLISHED | 基准集已发布，返回真实详情地址；是否有榜单成绩取决于有效作品和评分样本 |

versionId/url 引用的测试如已撤回或并非已发布，命令直接报错并停止。表中的 BLOCKED_BY_BENCHMARKS 用于本地 authoringFile 子测试。访问被禁用资源、令牌过期或限流也可能直接返回对应错误，不能把这些错误解释成“仍在审核”。

status 只向服务器发送 GET，不会上传、创建、审批或送审。它要求已有本地回执，且仍需 suites:write Agent 授权；读取待审核子题无须重新发起写操作。普通网页登录令牌不能替代此命令的 Agent 授权。OBH_TOKEN 如已设置会优先于本地凭据，必须是本 API 的相应 Agent 令牌。

所有测试发布后，重新运行相同的 submit 命令；带 --request-review 会创建基准集并送审。失联后直接重试也可以，幂等创建不会生成另一份基准集。CLI 不后台重试限流请求；遇到 429 等待服务端允许后再继续。

## 回执与修改

本地保留：

- `suite.suite-receipt.json`：API、账户、包摘要、稳定幂等键、各题版本 ID、基准集 ID 和最近状态。
- 每个子包的 `authoring.authoring-receipt.json`：已有资源与基准版本的回执。
- `suite.suite-lock`：操作系统文件锁；进程退出自动释放，保留空闲锁文件不影响继续。

这些文件不含授权令牌；初始化的 .gitignore 排除回执、锁和 private 目录。凭据由原 CLI 独立保存。包摘要覆盖成员顺序、权重、题目及文件内容；更换账户、API 或内容不能继续使用旧回执。

子测试被驳回时可在 editUrl 修改草稿、重新送审，待发布后继续原基准集包；此时基准集引用的是经审核的服务端版本，不会用旧本地内容覆盖它。若要替换成员或改变本地题目包，保留旧工作目录，并准备新的基准集包；已创建且正确的测试可按固定版本重新引用。

基准集在网站上被单独修改后，CLI 发现其 definition 与本地预期不符会停止送审，请在网站继续处理，避免覆盖用户编辑。已发布的基准集不能修改；同作者用新版本号和新包创建下一版本。当前 CLI 没有“覆盖更新旧包”或批量批准命令。

公开资源会与所有本地子题配置的私有答案做逐字节摘要比对，包括 ZIP 直接文件项；这不是语义泄题检测，作者和管理员仍需检查题面与资源。

## 后端与前端接入

- 新独立 scope：suites:write；普通浏览器用户原流程不变。
- 允许 Agent 创建自己的基准集、更新可编辑草稿、送审、读取自己的列表和版本历史；原 benchmarks:write 不增加基准集写权限。
- POST /api/v1/suites 接受可选 Idempotency-Key。相同账户、操作、键、内容复用原 ID；同键不同内容返回 409。创建失败事务回滚，不留下占用该键的半成品。
- 更新仍使用原有 definition 与 revision 校验；作者边界、管理员审核、已发布不可修改规则继续执行。
- 下载 /agent/client.zip 包含 obh_suite.py，版本 0.3.0。GET /agent.md 返回可发现的命令与包字段。
- 网站 /agent#suite 提供复制指令与“同时上传新的测试”选项。授权页和授权记录复用已有组件显示第四种权限；不变更全局主题。

## 本地验收清单

2026-09-24 已实际应用并在隔离服务验收：56 项 Java 测试、23 项 CLI 单元测试、真实分发包 5 组基准集工作流和原 Agent 流程 12 组通过。证据见 agent-suite-live-verification.json、polish-agent-workflow-verification.json；前端最终收尾见最新 IMPLEMENTATION_STATUS.md。以下保留为复验步骤。测试数据只进入 openbenchhub_test，先核实 smoke 服务标记与数据库，不在业务库造测试题。

1. 运行 `docker compose --profile test run --rm verify`；新 Java 用例覆盖权限分离、所有权、幂等回放/冲突、事务回滚、成员审核、发布冻结、四权限明确授权与分发文件。
2. 从更新后的服务生成 contracts/openapi.json 和 contracts/api-types.d.ts：`scripts/export-contract.ps1 -ApiBaseUrl http://localhost:18082`。确认导出对象是更新后的隔离服务。
3. 从该服务真实下载 client.zip，在隔离工具目录安装；先运行原 Agent smoke 检查以确认作品/单题流程不回归。
4. 在 /agent#suite 切换新题选项并复制，核对两种命令的 scope。用仅 suites:write 的授权组合两项已发布测试并送审；重跑命令不新增实例，status 不改变状态。
5. 用双权限上传两个新测试，首次返回等待且没有基准集 ID。批准一项后仍等待；全部批准后 status 返回 READY_TO_CREATE，submit 创建并送审基准集。
6. 驳回子题，检查 CLI 显示阻塞且不再次送审；网站修正、批准后恢复。单独驳回基准集，再在网站修正并完成审核。
7. 验证断网/失联后重跑与同账户重新授权；公开读取不暴露草稿或私有审核意见。授权失败不产生新资源。
8. 前端类型检查、正常生产构建；1280×960、1024×768 与 390×844 检查新增区块、复制提示和权限文本。检查排行榜仍使用真实空状态，不造模型成绩。

本机检查完成并经用户体验验收后，再根据用户提供的 SSH 信息进行 Linux 部署；当前功能包不执行远程部署。
