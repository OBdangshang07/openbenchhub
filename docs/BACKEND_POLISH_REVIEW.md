# 后端精修审查与进度（2026-09-24）

本轮目标是按用户确认的计划完成后端修整与功能补齐，并由 Kimi Code 的 Kimi K3 精修全站前端，最后完成整合验收。源码已按摘要检查合并到 G:/projects/openbenchhub，原有未提交工作保留。Java 21 + MySQL 8.4 验证、契约生成和隔离环境联调已通过；全站前端由实际 Kimi K3 会话继续精修，本机业务服务更新状态见 IMPLEMENTATION_STATUS.md。

## 有证据的发现与源码修复

| 编号 | 发现与影响 | 已应用处理 | 验证状态 |
|---|---|---|---|
| B01 | 执行节点下载作品只校验租约；作品隐藏或题目撤回后，现有租约仍能下载。队列没有完整检查基准 active 状态 | ExecutionService 在领取、下载、心跳、收结果和取消清理时统一检查有效公开状态 | 新增 2 项真实 MySQL 场景通过 |
| B02 | 带参数约束的 MVC 方法可能抛 HandlerMethodValidationException，通用异常处理把它归为 500 | 参数校验错误归为 400；返回值校验错误仍作为服务端异常处理 | 真实 MySQL 集成用例通过 |
| B03 | 429 仅提示 15 分钟窗口，客户端无法得知具体等待时间 | 返回基于 MySQL 当前窗口计算的 Retry-After，CORS 暴露该头；CLI 显示等待秒数，不自动重发写请求 | 3 项 CLI 测试与 HTTP/MySQL 用例通过；浏览器验证等待 42 秒且不自动重发写入 |
| B04 | Agent 授权列表只返回最近 100 条，更早的有效授权不能从列表找到 | 保留旧数组接口，新增分页与 ALL/ACTIVE/EXPIRED/REVOKED 筛选；同时间记录按 ID 稳定排序 | 真实 MySQL 用例通过；105 条授权浏览器翻页/筛选通过 |
| B05 | 缺少只撤销全部 Agent 的入口；退出所有设备还会结束浏览器会话 | 新增撤销全部 Agent 授权，连同已批准未领取的设备请求一起失效；保留浏览器会话、其他用户及已上传内容 | 真实 MySQL 用例与浏览器撤销场景通过 |
| B06 | 匿名发起的过期设备授权请求一直保留 | 每小时清理到期超过 7 天的请求，每批最多 500 条；保留 grants、审计、幂等回执 | 保留期、批量上限和保留数据真实 MySQL 场景通过 |
| B07 | 同一基准两版本 publishedAt 完全相同时，目录可返回两张“最新”卡片；列表仅按时间排序不稳定 | 目录和协议备用链接采用 publishedAt、ID 比较；作品/个人版本/资产分页增加 ID 次序；作品分页统一上限 | 并列发布时间、链接一致性与不重复分页 MySQL 场景通过；Kimi 已同步前端 pickLatest |
| B08 | Agent 基准集快速上传需补齐分题审核、恢复与真实联调 | 已应用 CLI 0.3、独立 suites:write、幂等创建、分题审核恢复、复制指令和交接说明 | 23 项 CLI 单元测试、Java 用例、真实分发包 5 组基准集联调通过 |

本轮新增 8 项 Java 测试（BackendPolishIntegrationTest 5 项、BackendExtensionIntegrationTest 3 项），另包含上一轮 Agent 基准集 3 项新增测试。本轮实际运行完整验证，56 项测试通过，0 失败、错误、跳过；日志位于 .runtime/polish-20260924/java-verify.log。

## 接口增补

### GET /api/v1/me/agent-grants/page

普通浏览器 Bearer 会话；Agent 凭据不能调用。

- query：status=ALL（默认）/ACTIVE/EXPIRED/REVOKED，page=0（默认），size=20（默认）。
- page 0–10000，size 1–100；非法枚举或边界返回 400。
- 返回 PageResult<GrantView>：items、page、size、totalElements、totalPages。
- GrantView 保持 id、clientName、scopes、createdAt、expiresAt、status；不暴露 tokenHash 或明文令牌。
- 按 createdAt DESC、id DESC 排序，计数和列表使用同一事务快照。状态筛选与 DTO 判定采用同一时间点。
- 原 GET /api/v1/me/agent-grants 继续返回最近 100 条数组，供旧客户端兼容。

### DELETE /api/v1/me/agent-grants

普通浏览器会话；成功 204，无请求体。撤销当前账户的 Agent 凭据，并将已批准未领取的设备授权请求置为 DENIED；不结束浏览器会话，不作用于其他账户，不删除作品。再次调用可成功。写入 AGENT_ALL_REVOKED 审计记录；每账户每 15 分钟最多 10 次。

前端使用危险操作确认框，明确只结束 Agent 访问。单条 DELETE /api/v1/me/agent-grants/{id} 保持原行为。

### 错误与重试

响应正文仍为现有 ErrorBody。429 增加 Retry-After 整数秒，前端应显示可理解的等待提示，不能自动重新发布、送审或触发收费运行。CLI 读取正整数秒提示，并关闭 HTTPError 响应资源。

### 授权请求清理

Spring 配置位于 app.agent-access：

| 配置 | 默认 | 约束 |
|---|---|---|
| device-retention-days | 7 | 1–90 天，从设备请求过期时间开始计算 |
| cleanup-batch-size | 500 | 1–5000 条 |
| cleanup-delay-ms | 3600000 | 每次运行完成后间隔 1 小时 |
| cleanup-initial-delay-ms | 3600000 | 启动后 1 小时首次运行 |

使用现有 device_expiry 索引，单条有上限的删除语句。超过吞吐量的积压分多批处理，不启动无界循环。不新增 Flyway 迁移，不清理发布内容、成绩、授权记录或幂等回执。

## 复查范围与保留边界

- 已阅读身份过滤器、Agent 授权/撤销与允许列表、基准审核/冻结、基准集所有权/修订、上传资产可见性、作品封存、执行队列与租约、受控调用取消/预算，以及三级排行榜计算和快照失效逻辑。
- 保留数值与盲评计分口径、社区与平台来源分离、最低样本、全站入池规则和历史快照语义。本轮未改分数算法。
- 现有榜单按请求读取成绩，仍有规模增长后的查询成本。没有为了减查询加入可能使撤回或评分更正失效的跨请求缓存；容量测试和必要索引评估待真实 MySQL 环境。
- 已发布内容不被本轮源码变更改写。测试中修改发布时间/启用状态只用于隔离测试库构造边界。
- 独立 runsc 节点、真实供应商调用和公网部署不因本轮修复而视为已验收。SSH 部署仍待用户检查本地功能后安排。

## 实际验证与环境

- 23 项 Python CLI 测试通过，覆盖基准集文件/权限/回执恢复与 Retry-After，不替代联机验收。
- `docker compose --profile test run --rm verify`：Java 21、MySQL 8.4、真实 S3 兼容存储与协议测试共 56 项，0 失败、错误、跳过。
- 隔离 API `http://localhost:18082` 与预览 18083 正常，写入仅进入 `openbenchhub_test`；未进行真实模型调用。
- 从更新后的 18082 导出 `contracts/openapi.json` 与 `contracts/api-types.d.ts`，未手改生成文件。
- `scripts/agent_suite_smoke.py`：从实际服务下载 CLI 0.3 包，5 组通过，覆盖已有/新题组集、分题审核与驳回修正、丢回执恢复、独立审核、撤销及同账户再授权。
- `scripts/agent_workflow_smoke.py`：原作品/单题 Agent 流程 12 组与 6 个布局检查通过。
- 浏览器补充覆盖 105 条授权分页/筛选、全部撤销、旧响应乱序、基准集保存防重入、断网提交回放、真实 409 冲突和未保存切换保护。前端最终结果以 `FRONTEND_POLISH_REVIEW.md` 和 `polish-verification.json` 为准。
- Kimi Code 1.49.0 已实际调用 `kimi-code/k3`（provider model `k3`），会话 `8c93ca43-cb72-4989-837d-1d274c644c5e`；不是任务书代替实施。

## 本机发布与边界

业务数据库与资产已备份到 `.runtime/backups/20260924T102630Z-d4f7bf`。更新业务服务前后对照 8 张业务表数量；测试内容不混入业务库。前端主入口保留 5175，隔离验收入口为 5176。本机发布最终状态见 IMPLEMENTATION_STATUS.md。

独立 runsc、真实供应商调用、公网容量与 SSH 部署仍未验收；用户已要求本地检查后再安排 Linux 部署。品牌杆秤草案被用户否决，已撤回；新标志探索不改变页面主题。
