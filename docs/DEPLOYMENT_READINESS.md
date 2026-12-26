# Linux 部署前检查（2026-09-24）

最新进展（2026-09-25 北京时间）：已通过 SSH 在目标服务器完成正式域名的空站部署、HTTPS、公网检查及首次备份恢复。实际运行版本、运维入口与尚未配置项见 `SERVER_DEPLOYMENT.md`。下文保留为此前本地演练的历史记录。

后续更新：同日已完成创建/提交表单精简，详情见 `SIMPLIFIED_AUTHORING.md` 与 `simple-forms-verification.json`。当前业务 API 和 CLI 已更新；本文件的生产镜像演练是此前构建的证据，服务器部署应使用最新源码包重新构建，不能复用旧 deploy-audit 镜像作为最新功能版本。

结论：社区与基准管理功能进入部署准备阶段。服务器、域名与公网验收尚未执行，不能把本地验证写成已上线。自动执行用户代码与平台付费模型运行保持关闭，可在独立验收后再开放。

## 本轮补齐

- `compose.production.yml` 是独立生产配置，不能与开发 `compose.yml` 叠加。只有 Caddy 对外开放 80/443；MySQL、API、前端静态服务和作品预览均无宿主端口。
- `Dockerfile.frontend` 用锁文件在 Linux 中构建 Vue，再由 Nginx 提供静态文件；运行镜像不含 Vite 开发服务或 node_modules。深层路由支持刷新，缺失静态资源返回 404，HTML 不长期缓存、带摘要静态文件长期缓存。
- `infra/Caddyfile` 配置主网站与独立预览站点的 HTTPS。网站同源代理 API；固定版本协议页面、agent.md、benchmark.json、result-template.json 和 CLI ZIP 转给后端；普通模型/排行/基准 UI 路由交给前端。公网阻止 `/internal/*` 与 `/actuator/*`。
- 生产联调发现 Caddy 多段通配路径把固定版本下的 Markdown/JSON 返回为 SPA HTML，已改用明确的正则路由，并验证四类协议响应的 Content-Type 与正文。
- Spring 原生转发处理只信任固定的 Caddy 地址，边缘代理重写客户端 IP。自动分配 IP 的地址池避开固定代理地址，避免启动时抢占 IP。若接入 CDN/另一层代理，必须重新设计并验证信任链，不能直接信任任意 X-Forwarded-For。
- 后端生产 Dockerfile 从源码重新编译，使用 JRE 和非 root 用户运行；支持可信 Maven 依赖缓存加速，缓存中不复用应用 target/JAR。此次源码构建复用了已验证依赖缓存；未把缓慢的首次联网 dependency:go-offline 尝试当成构建成功证据。
- `.dockerignore` 排除前端依赖、构建产物、运行数据和环境文件。MySQL、JRE、Maven、Nginx、Caddy 基础镜像使用本轮核对的摘要；前端 Node 构建基础镜像仍为 Node 22 标签，最终交付记录保存实际构建镜像 ID。
- `scripts/production_check.py` 只读检查域名、预览隔离、随机凭据、BCrypt 上限、固定代理 IP/地址池及 Compose 配置，不打印凭据，不启动部署。
- `scripts/maintenance.py` 支持显式 `--compose-file`、`--env-file`、`--project-name`，可用于 Linux 生产栈。Linux 新备份目录权限为 0700；S3 模式仍拒绝使用仅本地文件的备份流程。
- `scripts/package_release.py` 打包当前工作区中的源代码，包括尚未提交 Git 的前端和后端文件，同时排除 `.runtime`、真实 `.env`、缓存和密钥文件。归档带逐文件摘要清单和外部 SHA256，避免只用 git archive/旧仓库漏掉当前成果。

## 已有验收与本轮证据

前一功能轮：真实 MySQL/S3 69 项全量测试、最终 24 项针对性回归、前端构建、19 项浏览器交互及 21 组尺寸检查通过，详见 `account-model-verification.json`。本轮没有修改 Java 业务逻辑或 API 形状。

本轮证据保存在 `.runtime/deploy-audit-20260924/`，最终汇总见 `deployment-readiness-verification.json`：生产镜像源码构建、Caddy 配置校验、隔离生产路由/预览/IP 限流验证、CLI 25 项与 worker 7 项单元测试、V8 数据恢复。

隔离生产栈的 8 组集成检查已通过，包含 6 位密码注册、中文显示名更新、真实 Chromium 中的排行榜/基准页/作品 iframe、未发布作品不可预览、预览 CSP，以及两个真实容器客户端 IP 的限流计数；伪造 X-Forwarded-For 未改变客户端归属。浏览器脚本错误为 0，模型调用为 0。配置预检通过有效案例，并拒绝 12 类错误配置。

后端源码构建分别通过“显式可信依赖种子”和“标准入口复用构建缓存”两种方式，均重新编译源码；没有完成无缓存的全网络下载演练。运行容器实测 API 使用 UID/GID 10001，前端无 Node/node_modules，只有边缘代理发布宿主端口。上述测试使用 Docker Desktop 的 Linux 容器，目标 Linux 服务器的架构与资源仍需核验。

业务库最新一致性备份：`.runtime/backups/20260924T134146Z-e1b065`。隔离恢复验证了 8 次成功迁移、3 个资产的大小/SHA256，未覆盖业务库。

生产维护参数另在 `obh-deploy-audit` 项目中实测：备份 `.runtime/backups/20260924T141758Z-3bd105` 成功恢复 8 次迁移和 2 个合成测试资产；暂停后恢复 API/preview 服务。业务库指纹再次核对未变，本机业务 API 健康为 UP。

`npm audit --omit=dev` 返回 0 项已知漏洞。完整依赖检查仍有 Vite 高风险和 esbuild 中风险开发工具告警；生产运行镜像只含静态文件，不运行开发服务器。开发服务应维持本机使用，后续单独升级构建工具并回归首页/构建。此结果不代表已完成 JVM/所有容器基础镜像的完整漏洞审计。

## 上服务器前仍需确定

1. 服务器 SSH 入口、Linux 发行版、CPU 架构、可用内存/磁盘、现有服务端口和备份位置。低流量单机可先按 2 核/4 GB 以上规划，实际容量须压测，不能当成已验证容量承诺。
2. 主站域名与独立预览域名；推荐不同站点域名，至少不同 origin。配置 DNS A/AAAA，核对安全组/主机防火墙，只开放必要 SSH 与 80/443。若在中国大陆部署，先确认适用的域名备案条件。
3. 是否将当前本地业务数据迁上去。若迁移，使用一致的数据库与资产备份；演示测试库、运行凭据和缓存不属于业务迁移。生产重新生成数据库、预览、管理员密钥。
4. 固定发布镜像/源代码包及部署时的备份；配置定时备份、异地副本、磁盘空间与服务健康告警。先在目标机完成一次恢复，再开放给用户。
5. 公网验收：证书签发/续期、HTTP→HTTPS、注册/登录/授权、上传→审核→发布→独立预览、三级榜→模型档案、固定 Agent 链接/CLI。并按预计访问量进行容量检查。

这些信息未提供前，本轮不连接 SSH、不更改公网 DNS、不签发实际证书。

当前工作区有大量未提交实现；本轮保留原工作区，不使用 `git archive` 作为交付依据。发布包位于 `.runtime/releases/openbenchhub-<时间>.tar.gz`，同目录的 `.sha256` 与包内 `RELEASE_MANIFEST.json` 用于校验。它是源代码包，不含业务数据库、资产或凭据；业务迁移使用上面的成套备份。

## 首次部署流程

```sh
# 在服务器解压源码包后执行；实际域名/凭据先写入私有环境文件。
cp .env.production.example .env.production
chmod 600 .env.production
# 每个 secret 分别生成：python3 -c 'import secrets; print(secrets.token_hex(32))'
python3 scripts/production_check.py --env-file .env.production
docker compose --env-file .env.production -f compose.production.yml build
docker compose --env-file .env.production -f compose.production.yml up -d
```

先确认 API 启动、Flyway 成功及网站 API 可访问，再运行公网验收。首发若要导入本地数据，必须在正式开放写入前按单独迁移步骤恢复数据库和资产，不能直接覆盖已使用的新库。代理固定地址与动态地址池必须避开服务器现有 Docker/VPN 子网。

后续升级前：

```sh
python3 scripts/maintenance.py --compose-file compose.production.yml --env-file .env.production backup
python3 scripts/maintenance.py restore .runtime/backups/实际备份目录
```

不要执行 `down -v`；不要把数据库迁移回滚等同于替换旧镜像。新迁移不兼容旧应用时需恢复成套数据库/资产备份。生产备份包含私有业务信息，必须限制访问并做异地保留。

## 可后置的功能

- 算法/后端上传代码的自动判题：还需独立 Linux + gVisor runsc worker 主机、固定运行镜像以及 `worker/sandbox_acceptance.py` 实测。当前 7 个 worker 单元测试不代替真实沙箱验收。默认公网内部路由关闭，正式 worker 应通过专门的 VPN/私网入口访问 API，不为了接入 worker 将整个 `/internal` 放开。
- 平台主动调用模型：配置供应商契约、密钥、预算，再进行用户批准的小预算实测；社区上传不依赖这个功能。
- S3、CDN、多实例部署：可在流量需要时推进；首发使用持久资产卷，不能把容器临时层当作存储。

## 名称建议

建议继续使用 **OpenBenchHub**，界面采用这个大小写。它能直接表达 Open + Benchmark + Hub；小写路由或仓库名的两个 h 是词边界，具有明确来源。**OpenBenchub** 更短，但隐藏了 Hub 的词边界，也更像漏写一个 h。可在域名可用且用户喜欢时把短拼写作为跳转别名，不自动重命名已有项目、协议 schema、CLI 和数据库。
