# 部署与运维

## 本地服务

`./scripts/dev.ps1` 初始化本地随机凭据、执行测试、构建并启动服务。已有 `.env` 不会覆盖，管理员启动逻辑不重置密码。API 18080、preview 18081、MySQL 13306 均仅绑定回环。不要对业务卷执行 `docker compose down -v`。

测试使用独立 `test-db`、`test-s3`；业务服务默认使用本地资产卷，MinIO 仅供测试。`docker compose --profile test run --rm verify` 是 Java 验证入口。worker 本地测试为 `python -m unittest discover -s worker -v`。Maven 缓存通过 M2_CACHE_DIR 配置。

`Dockerfile` 是完整源码构建入口；`Dockerfile.local` 从 target 中已经测试的 JAR 构建本地镜像。上线应使用源码构建并锁定镜像摘要，不能把旧 JAR 当新源代码部署。

## 生产 API/数据库/预览

使用 TLS、独立数据库凭据、定期轮换 secret。配置 DB_URL/DB_USER/DB_PASSWORD、PUBLIC_BASE_URL、PREVIEW_BASE_URL、CORS_ORIGINS、PREVIEW_FRAME_ANCESTORS 和 PREVIEW_KEY。非本地 public origins 要求 HTTPS，API 与作品预览必须不同 origin；推荐不同站点域名且不共享 Cookie。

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

默认 S3_ENABLED=false，使用持久本地资产卷。启用时配置 S3_ENDPOINT、S3_BUCKET、S3_REGION、S3_ACCESS_KEY、S3_SECRET_KEY。应用不创建生产 bucket；预先配置私有 bucket、TLS、服务端加密、版本保留和最小权限策略。浏览器始终走 API/preview 的权限检查，没有公开 ACL 或 S3 直传。

对象路径与本地卷一致：`{assetId}/blob` 和 `{assetId}/expanded/{relativePath}`。切换已有部署时先暂停写入、备份数据库和文件，将已有目录完整同步到 bucket，再启用 S3 并用冷缓存节点验证摘要与预览。不能先开启 S3 再把旧本地卷丢弃。

SDK 适配器已在测试专用 MinIO 上验证上传、第二节点读取、摘要检查和清理。其他供应商需验证 TLS、签名、条件写入、对象大小及保留策略。上传文件不可覆盖；本地缓存可以回收，但只能删除已确认可从 S3 恢复的缓存。

## 受控调用与预算

默认 PROVIDER_ENABLED=false。开启需要 PROVIDER_NAME（默认 openai）、PROVIDER_BASE_URL（默认 https://api.openai.com/v1）、PROVIDER_API_KEY。当前采用 Responses 和 `/responses/input_tokens` 两个接口；所谓“兼容网关”必须同时支持这些契约。只支持 HTTPS，协议测试允许 loopback HTTP。不跟随 HTTP 重定向，不自动执行工具，不重试可能计费的生成请求。

先注册固定 modelKey/revision，再注册 Harness 的固定输出 token 上限与全程 token 预算，创建并发布测试集。只允许管理员花费平台预算。当前预算是 token 上限，不是动态美元账单控制；价格及供应商项目限额由部署方设置。需要联网研究/多轮工具时创建新的受控 Harness，不能声称现有单响应档位已执行过这些能力。

生成前输入计数并预留预算；发生异常或响应不完整后停止该运行，其余任务取消，保留预留值。API 进程中断超过五分钟的请求标 INTERRUPTED_UNCERTAIN，不自动再次调用。取消不保证供应商已停下或不收费。运维需按供应商请求 ID/账单核对未知消耗，不能把它改成 0。

核对实现时使用的官方资料：
- https://developers.openai.com/api/reference/resources/responses/methods/create
- https://developers.openai.com/cookbook/articles/per_run_spending_controller_responses_api

## 备份、恢复与升级

本地存储：`scripts/backup.ps1` 暂停 API/preview 写入，导出业务数据库、文件和摘要，再恢复原服务；备份在 `.runtime/backups/`，包含私有数据，禁止提交 Git/源码包。`scripts/restore-drill.ps1 -BackupDirectory <目录>` 只在新隔离 MySQL 导入并校验，不覆盖业务库。

S3 存储：使用数据库快照与匹配时点的私有 bucket 版本备份；本地缓存不是完整备份，现有本地脚本会拒绝 S3 模式，避免误报成功。恢复必须同时核对 assets 索引、对象字节数/SHA256、预览可读取性与对应的 bucket 版本。对象备份和数据库快照都应加密并控制访问权限。

升级前备份；Flyway 执行 V1–V5，已有发布版本不重写。V3 为评审纠错新增索引；MySQL 不允许删除外键依赖的唯一索引，迁移先建立替代索引。遇到失败迁移应检查每条 SQL 的真实效果再修复，禁止通过删除业务数据来“重跑通过”。

## 上线前验证边界

已有自动化验证不等于公网验收。上线环境还需执行：沙箱验收、供应商实际小预算联通、TLS/预览域名、私有题库访问检查、备份恢复、按预期并发进行容量测试，以及前端真实浏览器端到端联调。当前没有宣称已通过这些外部条件。
