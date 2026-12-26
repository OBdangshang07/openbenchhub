# 部署与运维

## 本地服务

`./scripts/dev.ps1` 初始化本地随机凭据、执行测试、构建并启动服务。已有 `.env` 不会覆盖，管理员启动逻辑不重置密码。API 18080、preview 18081、MySQL 13306 均仅绑定回环。不要对业务卷执行 `docker compose down -v`。

测试使用独立 `test-db`、`test-s3`；业务服务默认使用本地资产卷，MinIO 仅供测试。`docker compose --profile test run --rm verify` 是 Java 验证入口。worker 本地测试为 `python -m unittest discover -s worker -v`。Maven 缓存通过 M2_CACHE_DIR 配置。

`Dockerfile` 是完整源码构建入口；`Dockerfile.local` 从 target 中已经测试的 JAR 构建本地镜像。上线应使用源码构建并锁定镜像摘要，不能把旧 JAR 当新源代码部署。

## 生产 API/数据库/预览

使用 TLS、独立数据库凭据、定期轮换 secret。配置 DB_URL/DB_USER/DB_PASSWORD、PUBLIC_BASE_URL（API）、FRONTEND_BASE_URL（网站及 Agent 授权页）、PREVIEW_BASE_URL、CORS_ORIGINS、PREVIEW_FRAME_ANCESTORS 和 PREVIEW_KEY。非本地 public origins 要求 HTTPS，作品预览必须与 API 和前端使用不同 origin；推荐不同站点域名且不共享 Cookie。Agent 接入与凭据运维见 `docs/AGENT_WORKFLOW.md`。

MySQL 8.4 + InnoDB；账号需要应用读写和迁移权限，可将迁移部署账号与运行账号分开。连接会话使用 UTC。API 使用真实 MySQL 事务与行锁；不要改成 H2 来规避 SQL 差异。限流计数在 MySQL 共享，15 分钟固定窗口；若多层代理需要真实 IP，必须只信任受控反向代理，不能接受任意用户伪造的 X-Forwarded-For。

审计保存发布、举报处理、账户变更、评审和运行请求。日志只记录安全错误码与 requestId，不打印鉴权头、私有测试、供应商密钥或完整模型请求。公开监控默认只开放 health/info；指标和内部路由应由网络层限制访问。

## 独立执行 worker

worker 不部署在 API、数据库或日常开发主机上。需要独立 Linux 主机、Docker、gVisor runsc。不存在 runc 自动回退。该 worker 的 Docker 控制权限只授予可信执行服务；候选容器拿不到 Docker socket 或工作节点凭据。

部署顺序：

1. 按 gVisor 安装说明安装/注册 runsc；确认 `docker info` 的 Runtimes 包含 runsc。
2. 拉取受信任的 Python 3.12 或 Node 22 运行镜像，记录完整 `name@sha256:...`。确保命令 `python` 或 `node` 可用，并核对实际版本。镜像不从基准上传内容构建。
3. 将 worker/ 放到 `/opt/openbenchhub/worker`，建立服务账号和 `/var/lib/openbenchhub-worker` 工作目录。填写 `worker.env.example` 对应配置；真实配置置于 `/etc/openbenchhub/worker.env`，仅服务账号可读。
4. 在该独立主机执行 `python3 worker/sandbox_acceptance.py`。当前验收脚本覆盖 Python 档位的算法、超时、禁外网/凭据隔离、HTTP 黑盒。Node 档位应另以已知 Node 服务/算法样例通过同类验收后开放。
5. 管理员 POST `/api/v1/admin/workers`，提供唯一 name 和 profile；将一次性返回 token 保存进服务配置。配置 OBH_API_URL、OBH_RUNTIME_PROFILE、OBH_RUNTIME_IMAGE、OBH_WORK_ROOT。
6. 安装 `openbenchhub-worker.service`，启动并查看安全状态日志；通过 `/admin/workers` 检查 lastSeenAt。撤销节点使用 DELETE `/admin/workers/{id}`。

候选容器固定网络 none、非 root、只读根与源码、受限 tmpfs、CPU/内存/PID/输出上限。算法每个隐藏输入重启容器；后端有固定两秒启动宽限，测试期间保持同一实例，支持 Content-Type/Idempotency-Key/X-Test 请求头。比较器不把 expected 或未来测试写入候选文件系统。

job lease 60 秒，每 15 秒续约；失联后取消本地执行。API 15 秒扫描到期租约，最多重试三次基础设施尝试。候选程序 TIME_LIMIT/WRONG_ANSWER 是完成判题的结果，不触发重复模型运行。孤儿容器以 obh-job- 为前缀：维护时先核对注册 worker 已停止、任务租约与容器来源，再删除，禁止无差别清理整台 Docker 主机。

当前开发环境没有 runsc，因此生产沙箱验收状态为 NOT_RUN。不要使用“普通 Docker 能运行”替代 gVisor 验收，更不能在 API 宿主机执行上传程序。

## S3 兼容存储

默认 S3_ENABLED=false，使用持久本地资产卷。启用时配置 S3_ENDPOINT、S3_BUCKET、S3_REGION、S3_ACCESS_KEY、S3_SECRET_KEY。应用不创建生产 bucket；预先配置私有 bucket、TLS、服务端加密、版本保留和最小权限策略。读取始终走 API/preview 的权限检查，无公开 ACL；图片分片支持经过鉴权的预签名 PUT 及长度/摘要确认，需主站 Origin 的私有桶 CORS。

对象路径与本地卷一致：`{assetId}/blob` 和 `{assetId}/expanded/{relativePath}`。切换已有部署时先暂停写入、备份数据库和文件，将已有目录完整同步到 bucket，再启用 S3 并用冷缓存节点验证摘要与预览。不能先开启 S3 再把旧本地卷丢弃。

SDK 适配器已在测试专用 MinIO 上验证上传、第二节点读取、摘要检查和清理。其他供应商需验证 TLS、签名、条件写入、对象大小及保留策略。上传文件不可覆盖；当前保留本地镜像，没有自动缓存回收功能。不能因启用 S3 就删除本地资产卷。

## 受控调用与预算

默认 PROVIDER_ENABLED=false。开启需要 PROVIDER_NAME（默认 openai）、PROVIDER_BASE_URL（默认 https://api.openai.com/v1）、PROVIDER_API_KEY。当前采用 Responses 和 `/responses/input_tokens` 两个接口；所谓“兼容网关”必须同时支持这些契约。只支持 HTTPS，协议测试允许 loopback HTTP。不跟随 HTTP 重定向，不自动执行工具，不重试可能计费的生成请求。

先注册固定 modelKey/revision，再注册 Harness 的固定输出 token 上限与全程 token 预算，创建并发布测试集。只允许管理员花费平台预算。当前预算是 token 上限，不是动态美元账单控制；价格及供应商项目限额由部署方设置。需要联网研究/多轮工具时创建新的受控 Harness，不能声称现有单响应档位已执行过这些能力。

生成前输入计数并预留预算；发生异常或响应不完整后停止该运行，其余任务取消，保留预留值。API 进程中断超过五分钟的请求标 INTERRUPTED_UNCERTAIN，不自动再次调用。取消不保证供应商已停下或不收费。运维需按供应商请求 ID/账单核对未知消耗，不能把它改成 0。

核对实现时使用的官方资料：
- https://developers.openai.com/api/reference/resources/responses/methods/create
- https://developers.openai.com/cookbook/articles/per_run_spending_controller_responses_api

## 备份、恢复与升级

本地存储：`scripts/backup.ps1` 停止正在运行的 API/preview/media-worker 写入，导出业务数据库、文件和摘要，再恢复原服务；备份在 `.runtime/backups/`，包含私有数据，禁止提交 Git/源码包。Linux 使用选定生产 Compose/env 的 `scripts/maintenance.py backup`，不是开发栈。大资产摘要流式校验。`scripts/restore-drill.ps1 -BackupDirectory <目录>` 只在新隔离 MySQL 导入并校验，不覆盖业务库。

S3 存储：使用数据库快照与匹配时点的私有 bucket 版本备份；本地缓存不是完整备份，现有本地脚本会拒绝 S3 模式，避免误报成功。恢复必须同时核对 assets 索引、对象字节数/SHA256、预览可读取性与对应的 bucket 版本。对象备份和数据库快照都应加密并控制访问权限。

升级前备份；当前源码包含 Flyway V1–V24，已有发布版本不重写。V3 为评审纠错新增索引，V6 为 Agent 授权/回执，V7 为三级榜与基准集审核，V8 为账号显示名与统一模型身份，V14/V15为图片集、分片和容量锁，V23/V24为公开排行缓存修订元数据。MySQL 不允许删除外键依赖的唯一索引，迁移先建立替代索引。遇到失败迁移应检查每条 SQL 的真实效果再修复，禁止通过删除业务数据来“重跑通过”。

## 2026-10-29 公共读取与本地证据运维

当前标准发布包含request-gate、来源信任校验、速率/并发限制、私有计数和凭据安全日志。备份恢复上游服务后必须等待API健康，再重建入口解析并验证代理路由；不通过恢复旧业务库来修复网关。既有显式来源封锁保持。

公共排名/模型DTO默认5秒缓存，最多64项、8MiB数据预算，每项最多2MiB、最多两项同时计算；不缓存用户私有数据或整个HTTP响应。关闭开关`RANKING_READ_CACHE_ENABLED=false`。正常应用事务更新修订号，修订号与查询共享只读REPEATABLE READ快照；直接SQL维护评分/可见性时必须在同一事务执行`UPDATE ranking_read_revision SET revision=revision+1 WHERE id=1`，否则仅靠短TTL过期。

分钟监控与采集通过`scripts/install_observability.py`安装，保留私有接入配置与备份计划；`monitor.json`记录公/内网、资源检查和通知实际状态，`traffic-latest.json`及有界历史记录CPU、网卡吞吐/PPS、连接跟踪与规范化HTTP摘要。状态位于私有`shared/operations-state/`，不向公网开放指标。监控及采集各128MiB、25% CPU、24任务预算；隔离恢复MySQL限制768MiB、0.75 CPU、128 PID且无网络。

日志扫描有8MiB预算及来源数量上限；覆盖状态不完整时不能推断没有攻击，PUBLIC_PATH_FAILED也不能直接等同DDoS。无外部渠道时NOT_CONFIGURED为预期，服务器自身检查不能保障整机断网通知。详见 [OPERATIONS_INTEGRATIONS.md](OPERATIONS_INTEGRATIONS.md)及 [AUTONOMOUS_HARDENING_2026_10_29.md](AUTONOMOUS_HARDENING_2026_10_29.md)。

## Agent 授权请求维护（2026-09-24 增补）

本节功能已应用并通过真实 MySQL 验证，本机 API 已更新；部署范围与最后检查见 IMPLEMENTATION_STATUS.md。公网与 Linux 部署未执行。

AgentAuthorizationMaintenance 每小时清理到期超过 7 天的 agent_device_authorizations，默认每次最多 500 条，首次在启动 1 小时后运行。配置前缀 app.agent-access，完整字段见 BACKEND_POLISH_REVIEW.md；保留期只接受 1–90 天，批量 1–5000。超过保留期的设备请求查询可能返回找不到/INVALID，此时用户发起新的登录即可。

不清理 agent_grants、audit_events 或 api_write_receipts，不删除业务内容，不失效尚在有效期内的 Agent token。设备请求被清理不影响已经领取的有效授权；身份验证读取 agent_grants。关注过期请求积压和清理异常，再根据实际流量调整批次与间隔。

429 响应新增 Retry-After 秒数。反向代理应保留该头；前端跨域已暴露此头。客户端应保留幂等回执，在等待后重试，不自动重发可能产生费用的模型调用。

## 上线前验证边界

2026-09-24 增加独立的 `compose.production.yml`、前端静态镜像、Caddy 双域名入口、生产配置预检和工作区发布打包。完整步骤与本轮实际结果见 `DEPLOYMENT_READINESS.md`、`deployment-readiness-verification.json`。生产使用 `python3 scripts/maintenance.py --compose-file compose.production.yml --env-file .env.production backup` 选定正确栈；不要沿用默认开发 Compose 命令备份生产。

已有自动化验证不等于公网验收。上线环境还需执行：沙箱验收、供应商实际小预算联通、TLS/预览域名、私有题库访问检查、备份恢复、按预期并发进行容量测试，以及前端真实浏览器端到端联调。当前没有宣称已通过这些外部条件。
