# 邮件、备份和告警接入

2026-10-29：Resend发信域名已验证、正式SMTP测试获用户收信确认，MAIL_ENABLED与MAIL_LOGIN_ENABLED已启用。新公告1.3.0及68份站内通知已发布。原始默认模板仍关闭邮件；异地仓库与外部Webhook尚未设置，两者继续NOT_CONFIGURED，不能把发信接入当成异地备份或站外故障告警。完整回执见 [MAIL_2026_10_29.md](MAIL_2026_10_29.md)。

验证码签名使用独立32字节Base64的MAIL_LOGIN_CODE_KEY，不能复用或随部署替换MAIL_OUTBOX_KEY。所有邮件入队受MAIL_MAX_PER_DAY约束，默认100封/UTC日，限制逻辑邮件预留量；码的请求另有邮箱/IP/全局频率限制。队列每5秒取最多5项，发送前校验过期，失败有界重试。HTML/纯文本同时发送，无外部图片字体或脚本，动态文本转义，操作按钮仅链接主站允许的验证/找回路径。

## 2026-10-24 备份空间保护

`install_operations.py` 现在将 `backup_capacity_check.py` 安装到私有 `shared/maintenance/`，在现有备份执行器取得锁、暂停服务之前调用；保留原执行器副本，不改动已封存发布目录。该检查只读取资产卷挂载、文件实际/表观占用、MySQL 表大小及目标盘可用空间。需求预算包括全部资产与展开预览的 125%、数据库估计的两倍、64 MiB 固定余量及至少 1 GiB 业务保留空间。

测量失败或余量不足时返回 75，拒绝启动备份，保留正在运行的服务。状态写到 `shared/operations-state/backup-capacity.json`；磁盘已满导致状态无法落盘时仍拒绝备份。此保护不会删除备份、扩大磁盘或提供异地告警，仍需按照真实作品增长配置备份容量。既有备份暂停写入和失败后的启动逻辑保持。

本轮已在生产安装该独立运维保护，实际完成一次新备份，且模拟超大保留空间要求时返回75、API启动时间未改变。七项独立回归及既有运维检查通过；CI增加该回归入口。故障与恢复范围见 [INCIDENT_2026_10_24.md](INCIDENT_2026_10_24.md)。

## 邮件

2026-10-25 已准备 Resend SMTP 配置，服务器到 `smtp.resend.com:465` 的证书校验及认证成功。`mail.openbenchhub.com` 仍待 DNS 验证；向站主授权邮箱使用Resend测试发件地址的一次连接测试在DATA阶段被550拒绝，没有成功投递。因此生产 `MAIL_ENABLED=false`，注册仍关闭，未重建服务。三条公开验证记录与准备回执在本机 `.runtime/mail-setup-20261025/`。域名验证通过并完成投递验收后，再启用并重建API；不能将本次连接/认证成功视为邮件已送达。

在服务器私有 `/opt/openbenchhub/shared/production.env` 配置 `MAIL_ENABLED=true`、`MAIL_HOST`、`MAIL_PORT`、`MAIL_USERNAME`、`MAIL_PASSWORD`、`MAIL_FROM`。587 使用 `MAIL_STARTTLS=true`；465 设置 `MAIL_SSL=true`、`MAIL_STARTTLS=false`。TLS 校验证书。供应商域名验证、SPF/DKIM/DMARC 按服务商说明配置。

生成独立的32字节密钥并以 Base64 填入 `MAIL_OUTBOX_KEY`。不能复用登录、预览或数据库密钥。队列使用 AES-GCM 加密邮件正文，成功后清空正文；失败最多重试6次；链接1小时过期。保留此密钥用于恢复未发送队列，轮换前应排空队列。密钥与环境文件不进 Git，不复制进聊天或截图。

接入后先用授权的测试收件箱验证完整绑定和找回流程，再开放邮箱入口。注册不要求邮箱。只有验证后的邮箱能找回密码，找回成功撤销所有普通会话及 Agent 授权。返回通用申请结果，不暴露账号是否存在。

## 加密异地备份与保留

复制 `infra/operations.example.json` 到私有 `/opt/openbenchhub/shared/operations.json`。初始不含外部服务密钥，可正常执行本地备份、保留和监控。

安装 restic，独立创建仓库。私有 JSON 文件内容是 restic 环境变量，例如 `RESTIC_REPOSITORY`、`RESTIC_PASSWORD_FILE` 与服务商需要的 `AWS_ACCESS_KEY_ID`、`AWS_SECRET_ACCESS_KEY`。主配置的 `resticEnvFile` 指向它；文件权限600。仓库须在其他机器或对象存储，放在本站服务器的另一个目录不能称为异地备份。

仓库密码、生产环境配置与邮件队列密钥应另外保存在安全的凭据存储中；本备份包只包含数据库与资产，不自动把这些密钥放进数据副本。恢复前准备对应凭据。

`python3 scripts/operations.py --config /opt/openbenchhub/shared/operations.json backup` 调用现有一致性备份，然后 restic 加密上传、仓库检查与保留。每个仓库使用专用 `backupTag` 和 `backupHost`；只修剪该主机和标签的快照，保留7日、4周、6月。本地保留最近7份，至少2份；上传失败不会继续删除本地旧备份。不要让多个部署共用同一主机和标签。

`check-offsite` 读取校验10%远端数据。定期从异地恢复到独立目录，再使用 `scripts/maintenance.py restore <目录>` 验证 SQL 与全部资产摘要。服务器上的月度自动演练只验证本地完整副本，并使用无网络的临时 MySQL，绝不覆盖业务库。

## 告警与计划任务

私有 webhook JSON 为 `{ "url": "https://…", "headers": { "Authorization": "…" } }`；主配置的 `webhookFile` 指向它。接收端须接受 JSON `text/status/checks`；服务商需要其他格式时在其接收网关转换。服务对初始健康状态和未变化状态保持静默；只发送故障变化与恢复，失败下一轮重试。

`monitor` 检查公开API、内部API、备份时效与磁盘余量。`infra/openbenchhub-*.service/.timer` 自2026-10-29提供每分钟监测/证据采集、每天备份及每月本地恢复演练；连续两次失败/恢复后改变通知状态，投递失败冷却120秒再重试。启用新备份 timer 时停用旧 `openbenchhub-backup.timer`，保留原备份执行器。备份和演练使用同一 flock，防止重叠。服务器自身的定时器不能保证整机断网或关机时通知；如需此类告警，在另一台常开机器/外部监控运行`infra/external-monitor.example.json`的独立配置。当前尚无站外运行环境或接收渠道，NOT_CONFIGURED/alertingConfigured=false是实际状态。

已配置异地仓库时，监测还检查最近成功的异地回执，不能用一次本地备份冒充远端成功。每日备份为北京时间04:15（随机延迟最多10分钟），月度演练为每月1日北京时间05:30。发布后执行 `python3 scripts/install_operations.py`：保留私有配置，先实际完成一次新备份、隔离恢复和监测，再启用新timer并停用旧timer。

仅升级分钟本地监控/采集时执行`python3 scripts/install_observability.py`，不重新配置备份timer或外部目的地。监控历史约8MiB、流量历史约32MiB，文件权限600；采集只轮转自己拥有的文件。入口私有loopback计数不对公网开放，HTTP摘要剥离查询串、原始对象ID、草稿能力和凭据。2026-10-29新备份已隔离恢复并校验342份资产；这仍是本地恢复验收，不代表异地副本存在。

## 部署与回退

V11 为新增表和可空列，已发布基准/作品摘要不重写。发布前保留数据库和资产一致副本。旧 V10 API 能读取新增列所在表，但回退后持久会话、通知、存储配额、邮件功能不可用；回退必须同时切换旧前端与 Caddy 配置，不能只切API。不得把业务数据库回滚成旧备份来替代应用回退。恢复已有数据必须单独评估期间新增业务内容。

`scripts/deploy_release.py --archive … --sha256 … --prepare-only` 验证包内完整清单并构建镜像，仍保留现网。验收通过后用同一参数加 `--prepared-release /opt/openbenchhub/releases/<版本>` 激活；准备目录的清单必须与已验证归档逐字节一致。激活前创建新备份；回执在私有 `shared/runtime/deployments/<版本>/`，含前一个发布路径、环境文件副本、备份、健康与不可变摘要核验。失败保留证据并停止，不自动恢复业务库。

应用回退时先核对该回执和失败原因，暂停此轮运维timer，把 `production.env.before` 恢复为私有环境文件并将 `current` 原子切回 `previousRelease`；用 `obh up -d --no-deps --no-build --pull never api frontend preview` 重建，再强制重建edge并验证API/预览。保留V11数据库及新数据；确认旧版本不支持的新功能入口已随旧前端撤下。保留原备份执行器，可恢复旧 `openbenchhub-backup.timer`。若涉及数据问题或已发送邮件，不把应用回退视为撤销外部效果。
