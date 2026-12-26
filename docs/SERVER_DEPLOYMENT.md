# OpenBenchHub 服务器部署记录

## 2026-11-28 新公网地址与当前SSH入口

站主提供新公网IP152.175.246.30，并确认已经续费。新地址通过原ED25519主机密钥严格校验，既有部署公钥可登录，项目SSH传输脚本默认地址已更新。当前连接命令如下。

```powershell
ssh -F none -o "ProxyCommand=D:/AI_agent_develop/miniconda3/python.exe G:/projects/openbenchhub/scripts/ssh_transport.py" -i C:/Users/OBdangshang07/.ssh/openbenchhub_deploy_ed25519 -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=yes root@152.175.246.30
```

新IP上1.3.2的API、容器、备份及磁盘检查正常。站主完成主站@和preview两条A记录切换，两家公共DNS及服务器自身解析均指向152.175.246.30。21:32（UTC+8）正常域名下HTTPS首页、排行榜、公开接口和真实预览均200，TLS校验通过，公网/内网HTTP、备份和磁盘监控均UP。核验回执shared/runtime/incident-20261128/domain-check.json，详情见 [INCIDENT_2026_11_28.md](INCIDENT_2026_11_28.md)。下文旧公网地址属于对应日期的历史记录。

## 2026-11-12 1.3.2 Agent作品模型信息补全与更正

正式站已上线`20261112T154344Z` / V31，源码722文件，SHA256为`cc7fd6236d7b8071ecf7ccdcc816777c4aaf3a42455566f2aaf2312ef4d99189`。前后端从冻结源包构建，374个运行类及其余资源共412项与本地最终测试构建一致。新API契约191路径、219Schema。功能和全部验收见 [RELEASE_1_3_2.md](RELEASE_1_3_2.md)。

升级前一致备份`shared/runtime/backups/20261112T155152Z-eaee0c`，978条内容摘要、600份封存原始记录、1279张既有票、6份旧公告、3份固定榜单和1份已发布基准集定义核验通过。23:59（UTC+8）发布公告，73个可用账号各收一次站内通知。正式站12组桌面/手机页面检查通过。11月13日00:01公/内网API、备份、磁盘均UP，约7.5GiB可用。

SSH本轮发生间歇性握手超时，使用既有严格主机验证和物理网卡通道重试，并将5个传输文件合并到一次SSH会话，完成原子写入和摘要核验。标准服务器构建通过，生产网桥恢复服务启用。回执`shared/runtime/deployments/20261112T154344Z/receipt.json`，最终检查`shared/runtime/release-1.3.2-20261112/final.json`。上一发布`20261112T104401Z`可供源与镜像核查。版本回退需保留新增有效声明及更正历史，优先修复前进。

## 2026-11-12 1.3.1 基准集统一与题目复制

当前发布`20261112T104401Z` / V28，正式站与公告已上线。712份源码，源包SHA256 `28ba709c1f4f7d29deca66677ebca4cf8efdc2df852c130fa7f886aae8b21849`。前后端重新构建，366个运行类及其余资源共401项与本地构建一致，媒体复用。上一发布`20261029T115429Z`保留。

切换前备份`shared/runtime/backups/20261112T105721Z-d5e8ac`。978条内容摘要、1279张既有票、5份旧公告、3份固定快照及1份已发布基准集定义保持。73个可用账号各收到一次站内通知，缺失与重复均0。正式站1024/390px的12组浏览器页面检查与运行契约核对通过。19:07（UTC+8）公/内网API、备份与磁盘UP，根盘70%、约8.8GiB可用。

当前SSH继续使用156.239.227.38与项目物理网卡传输，严格主机密钥检查。构建前补回已丢失的Docker默认网桥网关，生产既有网桥恢复服务保持启用。回执`shared/runtime/deployments/20261112T104401Z/receipt.json`，完整范围与验收见 [RELEASE_1_3_1.md](RELEASE_1_3_1.md)。

## 2026-11-07 IP迁移后的当前运维入口

当前服务器地址改为`156.239.227.38`，已从站主VNC核验新SSH主机指纹并恢复部署公钥登录。主机保留`20261029T115429Z` / V26，未重新部署。三个Docker网桥网关丢失已修复，生产另安装`openbenchhub-bridge-recovery.service`启动检查。站主已将主站`@`和`preview`的A记录切到新IP，04:49两家公共DNS、正常域名实际HTTPS请求及服务器公/内网监控均恢复。下文旧IP命令属于历史记录；新命令与验证见 [RECOVERY_2026_11_07.md](RECOVERY_2026_11_07.md)。

## 最新部署：2026-10-29 邮箱功能、邮件主题与1.3.0公告

当前`/opt/openbenchhub/releases/20261029T115429Z` / V26。707文件，SHA256 `bc005522c81a832da035a1eaf14fd90b11f17ac60c9713ee5c9a31900b08c851`；363个运行类与测试构建相同。API/前端使用新镜像，媒体复用；上一发布`20261029T091923Z`保留。备份`shared/runtime/backups/20261029T120402Z-cae398`，回执`shared/runtime/deployments/20261029T115429Z/receipt.json`。

邮件/验证码登录、注册/Turnstile及发布通知开关启用，原队列加密密钥保持。先禁用公告激活并完成健康、内容保全、公开功能和实际生产样式邮件发送，再启用公告；20:13（UTC+8）版本1.3.0发布，68个可用账号各收一次站内通知。旧内容、选票、旧公告及历史快照保全。20:22健康UP，磁盘70%、约8.8GiB可用。正文和验证范围见 [MAIL_2026_10_29.md](MAIL_2026_10_29.md)。

## 最新部署：2026-10-29 注册恢复与验证码加载等待修正

当前`/opt/openbenchhub/releases/20261029T091923Z` / V24，源包SHA256 `1ec373111dbc3b97a6bf85e4d21665b8ae3b7b05d9f4153e30885e901041dd6e`，697文件清单通过。注册17:32（UTC+8）恢复，Turnstile启用，邮件关闭，原有注册及新账号业务额度保留。前端只将验证码脚本加载等待12秒改为30秒；后端/契约源码不变，357个运行类与既有208项测试构建相同，229项前端测试及构建通过。

一致备份`shared/runtime/backups/20261029T092720Z-d93aa9`、961条不可变摘要保持，未新增生产合成账号。开放前/后1280及390px共四项浏览器检查通过，真实组件脚本/iframe正常；无效注册三项均400 CHALLENGE_REQUIRED且无会话。真人完整注册待站主实测。17:34公/内网API、备份、磁盘UP，根盘66%、约10GiB可用。临时镜像仓库TLS/DoH解析映射已清理。

旧发布`20261029T045657Z`保留；当前回执`shared/runtime/deployments/20261029T091923Z/receipt.json`，证据`shared/runtime/registration-20261029/`。完整范围与凭据、验收边界见 [REGISTRATION_REOPEN_2026_10_29.md](REGISTRATION_REOPEN_2026_10_29.md)。文档收尾不改封存发布目录和源包。

## 最新部署：2026-10-29 可独立推进的安全与运维加固

当前`/opt/openbenchhub/releases/20261029T045657Z` / V24，健康UP。696文件，源包SHA256 `1814ef2df913520e6c40285b56f2527208053f0adc6ef62eeadccba5f2d6946f`。API357个运行类与最终208项测试的编译输出匹配；前端/媒体源输入及原运行镜像一致，直接复用。上一发布`20261024T233308Z`保留。

新备份`shared/runtime/backups/20261029T050701Z-afe9da`已在独立MySQL恢复、342份资产摘要验证成功，活动库未修改。发布961条不可变摘要保持；非空历史基线的24个版本、595份封存作品、342份资产、1266张选票、110个账户关键字段及公告/固定快照保持。分钟监控/流量采集生效，来源封锁生效，注册/邮件/供应商执行关闭。13:21（UTC+8）内外API、备份、磁盘均UP，根盘61%、可用约12GiB。CDN、站外通知/存储未配置，两条既有上游依赖告警未消除。

回执`shared/runtime/deployments/20261029T045657Z/receipt.json`，最终只读核验在`shared/runtime/autonomous-20261029/`。完整范围、基线/性能证据、恢复与边界见 [AUTONOMOUS_HARDENING_2026_10_29.md](AUTONOMOUS_HARDENING_2026_10_29.md)。记录文档只在本机更新，不改已封存发布清单。回退应评估V22安全语义并保留V24与期间业务数据，不能恢复旧库覆盖新内容。

## 2026-10-29 SSH直连复查（部署前阶段记录）

普通代理路径仍可能在banner阶段超时；当前WLAN接口编号35，通过项目专用桥接成功登录，不改全局代理或服务器密钥：

```powershell
ssh -F none -o "ProxyCommand=D:/AI_agent_develop/miniconda3/python.exe G:/projects/openbenchhub/scripts/ssh_transport.py" -i C:/Users/OBdangshang07/.ssh/openbenchhub_deploy_ed25519 -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=yes root@154.94.237.89
```

上面命令已更新为本轮部署验证通过的自动选物理网卡传输，不再绑定会变化的接口编号。10:52部署前复查时API健康UP、负载约0.39、根盘55%；注册/邮件关闭，入口热修复生效。当时只做只读复查；后续部署结果见本文顶部。复查证据shared/runtime/recovery-20261029/；剩余外部接入见 [SECURITY_NEXT_STEPS_2026_10_29.md](SECURITY_NEXT_STEPS_2026_10_29.md)。

## 2026-10-25 晚间入口热修复：请求洪泛恢复

应用仍是release-20261024T233308Z / V22，API/前端/媒体镜像不变。独立shared/traffic-guard配置增加固定IP172.30.91.3的request-gate，Caddy转发经其限流；API仅新增信任该固定入口，两个来源地址为172.30.91.2/.3。当前obh在旧发布没有该服务时加载compose.override.json，未来标准发布自带服务后自动退出叠加配置；部署脚本已加入入口重建与健康检查，不修改旧发布清单。

16.163.227.11仅网页端口被封锁，obh-web-blocks.service随Docker启动重新应用私有清单，SSH配置保持。20:05健康UP，公网首页/排行榜/API正常，注册和邮件仍关闭，既有数据摘要保全。回退配置与证据在shared/runtime/incident-20261025-traffic/，详情见 [INCIDENT_TRAFFIC_2026_10_25.md](INCIDENT_TRAFFIC_2026_10_25.md)。没有重启服务器或更换数据库。


## 最新部署：2026-10-25 安全第一批

当前 `release-20261024T233308Z` / V22，678文件，源包SHA256 `c7a433d139e1bac52c514917fb608b2e0a88e35ed24870b7ec3979b1e71c9319`，健康UP。备份 `shared/runtime/backups/20261024T233731Z-aff370`，上一有效 `20261024T210940Z` 保留。源码清单与镜像摘要核验，71个运行类与最终测试构建一致；24份定义、594份封存作品、340份资产、1251张选票、110个账户关键字段及公告/历史快照保持。

已激活账户业务额度、管理会话密码确认、独立选票排除、安全管理页、流式上传与并发/请求体预算；注册与邮件继续关闭，Turnstile待站主提供密钥。API1GiB/1.5CPU/160PID、MySQL768MiB/1CPU/128PID生效；SSH密钥登录与fail2ban已核验。201项后端、229项前端、六组公网浏览器与运行契约通过；剩余Spring WebMVC两条不适用当前功能的上游告警没有被隐藏，原零告警OSV步骤仍失败，详见安全报告。

部署回执 `shared/runtime/deployments/20261024T233308Z/receipt.json`，保全及类核验 `shared/runtime/security-controls-20261025/verified.json`。构建缓存清理后约4.6GiB可用；不要为腾空间删除业务或回退副本。V21旧代码不识别独立选票排除，新处置使用后优先修复前进，不能仅回退旧API而假设安全语义保持。


## 2026-10-25 SSH登录方式更新

已确认部署密钥能建立新连接后，关闭SSH口令与键盘交互认证，root保留公钥登录。Windows连接方式：

```powershell
ssh -F none -i C:/Users/OBdangshang07/.ssh/openbenchhub_deploy_ed25519 -o IdentitiesOnly=yes root@154.94.237.89
```

私钥留在本机，不上传、不粘贴到聊天。fail2ban的sshd防护已启用，10分钟6次失败后封禁1小时；未改SSH端口/UFW规则或重启主机。先配置了2分钟自动回退，再从新连接验证密钥登录后取消回退。回执 shared/runtime/host-security-20261025/。

## 最新部署：2026-10-25 注册准入与投票污染处置

当前release-20261024T210940Z，数据库V21、健康UP。源包664文件，SHA-256 `c9a8a42dfa525b8f21ed3f3e043d3d168f70889352f2c4e302c1ba51059413fe`；API镜像 `sha256:06ee52e80bda0367a60311a4903e20eaf23d8ecceef9d1c9c17c5b99e5801204`，11个相关运行类与最终验收构建相同。前端/媒体镜像不变；上一有效发布20261024T150021Z保留，准备过但未激活的20261024T210011Z仅用于相同API源码的构建证明。

切换前备份 `/opt/openbenchhub/shared/runtime/backups/20261024T211201Z-c68984`，958条不可变摘要保持。194项真实MySQL/S3回归、运行OpenAPI一致性、Caddy隐私实测、六组公网浏览器检查通过。本轮41个目标账号停用、357份作品隐藏、13份版本驳回；封存选票不改，当前计分排除禁用者。细分证据等级和保全检查见 [REGISTRATION_ABUSE_2026_10_25.md](REGISTRATION_ABUSE_2026_10_25.md)。

`shared/production.env` 当前明确 `REGISTRATION_ENABLED=false`；不要在维护时无意恢复注册。默认额度配置为 `REGISTRATION_GLOBAL_PER_HOUR=30`、`REGISTRATION_IP_PER_DAY=5`，另共用每IP 3次尝试/15分钟。恢复前建议部署Turnstile；它尚未接入，不能宣称当前具有验证码防护。原临时入口覆盖配置留证，当前容器已恢复本发布标准Caddyfile，暂停由应用执行。

注册来源表仅记录未来成功注册的受信任入口IP，保留30天。Caddy持久卷内 `/data/security/api-writes.json` 保存API写请求元数据，轮转10 MiB×5份历史、最长30天；删除原始URI和请求/响应头。容器重建保留该文件，普通GET和作品预览不记此访问日志。旧日志覆盖不足，不能补出旧注册IP。根盘约81%使用/5.6 GiB可用；私有部署回执 `shared/runtime/deployments/20261024T210940Z/receipt.json`，专项证据 `shared/runtime/registration-review-20261025/`。

## 2026-10-24 上传滥用防护

已上线 `release-20261024T150021Z`，schema仍为V20，健康UP。660个源码文件逐项核验，归档SHA-256 `49cc9e6d09f2383741c5e1a4f8873fa8ecb89edc7d8f6d1fa3b7f8689dccda88`。API在服务器从源包实际构建；前端、契约、媒体源码及入口配置与旧包逐项摘要一致，复用旧前端/媒体镜像，页面主题和行为保持。API镜像 `sha256:23964553cd85014832378414706d05bace38cd6f01dcac02101819ae9f733852`，运行LocalStorage/AssetService类与本地最终测试构建逐字节摘要一致。

切换前完整备份 `/opt/openbenchhub/shared/runtime/backups/20261024T150533Z-4ec54f`，旧版 `20261011T192036Z` 保留。切换时840张封存投票、604条内容摘要、88个账号角色/密码/禁用状态摘要、237份封存作品核心证据保持；异常账号已禁用、会话及Agent授权失效。新ZIP展开比、实际大小/CRC检查及全局空间保护生效，API的/tmp实际为128 MiB tmpfs，存储业务余量1 GiB。

之后将明确无作品/基准引用的53份相同零填充ZIP留证隔离：先验证每份原包及相同展开内容的摘要，保存原始文件、恢复SQL和代表展开内容，核验取证包后才经现有资产清理队列移出活动目录。四份草稿不动、其余551条旧内容摘要及全部投票/账号/封存证据保持。取证包SHA-256 `6fc96e0959fabfe7edc2179fef34122e9eefb67da8c779379b5adb2747b981d1`，远端私有incident目录和本机各存一份；不进入发布包。活动资产约556 MB、根盘约79%使用/6.1 GiB可用，备份空间检查READY。

最终Java21/MySQL8.4/S3全量187项（新增七项）、运行契约一致性、生产Compose静态校验通过。公网首页/基准库/排行榜1280/390px六组检查无脚本错误、5xx或页面溢出；四份探测作品均为草稿，游客访问404、无有效草稿预览会话。该账号没有投过票。生产不创建合成测试账号/作品/选票。

部署回执 `/opt/openbenchhub/shared/runtime/deployments/20261024T150021Z/receipt.json`；切换保全、隔离证明及最终核验位于远端和本机私有 `.runtime/incident-20261024/` 对应目录。详情见 [UPLOAD_ABUSE_HARDENING_2026_10_24.md](UPLOAD_ABUSE_HARDENING_2026_10_24.md)。此节为上线后补录，不改写封存归档或远端发布清单。

## 2026-10-24 运维恢复：磁盘写满与备份保护

现有 `release-20261011T192036Z` / V20恢复健康UP，未切换应用版本、镜像或数据库。满盘导致日常备份暂停后无法重启服务；清理未使用Docker构建缓存并恢复，安装独立备份前空间检查后完成新备份 `/opt/openbenchhub/shared/runtime/backups/20261024T133051Z-eb7594`。最新两份完整备份校验后清理昨夜失败副本，根盘约81%使用、可用5.5 GiB。

840张既有封存票、599条不可变摘要、82个账号摘要、237份封存作品核心证据保持。七项空间保护回归、既有运维检查、生产模拟低空间拒绝且API未重启、正常完整备份及公网首页/基准库/排行榜1280/390px共6组检查通过。SSH失败扫描存在，有限巡查未见陌生成功登录；根因与检查边界见 [INCIDENT_2026_10_24.md](INCIDENT_2026_10_24.md)。证据位于本机 `.runtime/incident-20261024/` 及远端同名私有runtime目录。此项为独立运维保护更新，不改写已封存发布目录或清单；29 GiB容量与增长中的全量备份仍需后续扩容或迁移存储。

## 最新部署：2026-10-12 · 1.2.2 作品自主管理与提交优化

正式站 https://openbenchhub.com 已上线 release-20261011T192036Z / V20，公告 https://openbenchhub.com/updates/1.2.2 。提交者可隐藏、恢复和删除自己的作品；模型名/目录联想合为单框，可不关联；普通文件上限 50 MiB，并修复提交失败空提示。

- 655 个源码文件逐项校验，源包 SHA-256 ce8c276172091bac524664d14cf501919ad957f51422e11b55561a4ed20794f0；服务器构建前后端和媒体镜像，实际运行镜像与准备摘要一致。V20 迁移成功，失败迁移 0，API 健康 UP。
- 当前目录 /opt/openbenchhub/releases/20261011T192036Z，上一版 20261010T101558Z 保留；切换前数据库、私有配置、作品文件完整备份 /opt/openbenchhub/shared/runtime/backups/20261012T050426Z-8e5855。
- 694 张既有选票、356 条不可变摘要、158 份封存作品正文/声明/附件归属证据、46 个账号角色及密码摘要、177 条模型归属、3 份历史快照和 2 份既有公告逐项保持。46 个启用账号各收到一次 1.2.2 公告，遗漏/重复均 0。
- 正式站 8 组只读 API/前端核验与 12 组实际浏览器页面截图通过，覆盖 1440/1024(4:3)/390/360px 公告、提交登录保护及既有作品；零页面脚本错误、异常 HTTP 响应或整页溢出。契约与审批构建一致。运行 JAR 的 multipart/吞咽配置和实际 Caddy 挂载配置核对为单文件 52,428,800 字节、整体请求 53,477,376 字节。
- 隐藏/恢复/删除、模型选择/取消关联及真实上传边界已在隔离 MySQL/HTTP/浏览器验收。正式站不创建测试账号、作品、选票或成绩，并拦截测试浏览计数写请求；既有预览保留独立域和沙箱。项目 SSH 的 WLAN 绑定修正为当前接口编号 32，主机密钥与全局 VPN/SSH 配置未改变。

本机证据 .runtime/release-1.2.2-20261012/deployment/；远端回执 /opt/openbenchhub/shared/runtime/deployments/20261011T192036Z/receipt.json，逐项保全和公告核验 /opt/openbenchhub/shared/runtime/release-1.2.2-20261012/postflight.json。后续回退保留 V20 和新业务数据，优先修复前进，不恢复旧库覆盖用户操作。旧应用缺少新作者控制及不关联意愿的处理，不能仅回退前端。此节为上线后本机补录，不改动封存源包或远端源码清单。

## 最新部署：2026-10-10 · 1.2.1 总榜证据调整

正式站 https://openbenchhub.com 已上线 `release-20261010T101558Z` / V19，公告 https://openbenchhub.com/updates/1.2.1 。

- 652个源码文件逐项核验，较1.2.0共28项变化、无删除、无业务数据打包；包SHA-256 `bdfd22b24c6d098a4de173167b998a2975331223202cfc07dc04e1ea5e8c8331`。前后端及媒体镜像在服务器从源包构建，运行镜像与准备摘要一致，配置校验及API健康UP。
- 当前目录 `/opt/openbenchhub/releases/20261010T101558Z`，上一发布 `20261009T185405Z` 保留。新鲜完整备份 `/opt/openbenchhub/shared/runtime/backups/20261010T101850Z-8dfdb6`；无数据库迁移、仍为V19，未删除现有卷。
- 680张既有选票、321条发布定义/封存作品/附件摘要、41个账号角色/密码摘要、153条模型归属、3份历史快照和既有1.2.0公告逐项保持。41个现有启用账号各收到一份1.2.1公告，遗漏/重复均0。没有生产合成账号、作品、投票、分数或测试浏览写入。
- 实际MySQL全量176项、前端221项、类型与生产构建通过。契约从运行服务重新导出177路径/198 schema，并在第二个隔离实例及正式站核对一致。7组隔离API/浏览器检查、8张截图；公网6组检查、8组榜单组合、12张总榜/模型/公告截图通过，1440/1024(4:3)/390/360px无整页溢出或脚本/非预期HTTP错误。首页墨迹源码保持原摘要。

总榜采用已测表现减去覆盖与独立证据两项扣减；达标基准家族与账户跨题去重，仅统计RANKED分项；受控尝试以次数展示。一项达标仍可上榜，未测不记零，单基准/领域/基准集/历史成绩保持。回退须配套前后端并保留V19及新产生的业务数据，不恢复旧数据库覆盖用户操作。

本机证据 `.runtime/evidence-ranking-20261010/`，生产部署回执 `/opt/openbenchhub/shared/runtime/deployments/20261010T101558Z/receipt.json`，逐项保持及通知核验 `/opt/openbenchhub/shared/runtime/evidence-ranking-20261010/postflight.json`。此节为上线后本机补录，不改写封存源包、远端发布源文件或清单。

## 最新部署：2026-10-10 · 1.2.0 更新公告与社区热度

正式站 https://openbenchhub.com 已上线 `release-20261009T185405Z` / V19，公开更新记录 https://openbenchhub.com/updates/1.2.0 。

- 649个源码文件逐项校验，36项变化，无源码删除、无业务数据打包；包SHA-256 `c47574b9d0a49d92d9921e311e4db988b828433af9aaa8cb31f4a9e731510de3`。前后端与媒体镜像从该源码包在服务器构建，实际运行镜像与准备阶段摘要一致。
- 当前目录 `/opt/openbenchhub/releases/20261009T185405Z`，上一版 `20261008T123506Z` 保留；上线前数据库、私有配置与作品附件完整备份 `/opt/openbenchhub/shared/runtime/backups/20261009T185819Z-097511`。
- API健康UP、Flyway V19；527张既有选票、307条发布定义/封存作品/附件摘要、38个账号角色/密码摘要、145条模型归名逐项保持。没有修改历史成绩或现有作品；最近的Qwen/DeepSeek/GPT归名结果保留。
- 1.2.0公告向38个现有启用账号各发送一次，遗漏0、重复0。新注册欢迎公告及重启去重已在隔离环境验证。
- 正式站8项API/浏览器验收与13张截图通过，公开契约与本地生成契约一致；全部基准卡片统计/综合热度公式、公开作品统计、热门排序与当前版本公告核对通过。1440、1024(4:3)、390、360px无整页溢出或脚本错误。
- 正式站验收只读取业务内容，并阻止浏览计数POST；未创建合成账号/作品、点赞或增加浏览量。首页墨迹组件与资产保持上一版摘要。

本机证据 `.runtime/release-1.2.0-20261010/`，生产部署回执 `/opt/openbenchhub/shared/runtime/deployments/20261009T185405Z/receipt.json`，数据一致性及通知核验 `/opt/openbenchhub/shared/runtime/release-1.2.0-20261010/postflight.json`。回退时保留V19及新产生的浏览、点赞、公告通知和业务数据，不恢复旧数据库覆盖用户操作。后续版本必须更新发布清单，不覆盖已发的公告。

## 最新部署：2026-10-06 自动排行榜与部分覆盖

用户审批本机预览后，正式站 https://openbenchhub.com 已部署 `release-20261006T141715Z`，数据库 V17。主榜自动收录达标基准：模型至少一项达标即可排名，缺失领域不记零分。前端由Opus 5.5 high独立实现，Codex负责后端、真实API联调与部署。

- 当前目录 `/opt/openbenchhub/releases/20261006T141715Z`；上一版 `20261006T120654Z` 保留。
- 622个源码文件逐项校验，发布包SHA-256 `28aaba0c38b15230a81fa81c19500100bc7ce1fb457a7336d3d22b3d10e91b71`；59个文件变化，无源码删除、无业务数据打包。审批后的实现摘要一致，前后端均在服务器从该包构建。
- 发布前完整备份 `/opt/openbenchhub/shared/runtime/backups/20261006T142458Z-8dd2e0`。V17仅增加基准家族排除记录表，迁移成功、失败迁移0；API健康UP，前端、MySQL和媒体服务健康，入口及独立预览运行正常。
- 364张已提交选票逐条保持，173条基准定义/封存作品/资产摘要保持，3个历史快照JSON摘要保持。公开历史榜单数据保持一致，仅解释文字区分历史/实时口径。上线检查未创建账号、基准、作品、投票或管理排除记录。
- 验收时自动收录5项基准，30个正式模型和12个候选，有分数的领域为前端；其他领域继续显示缺失。这是实时验收快照，后续有效投票可自动改变榜单。
- 公网24项只读API/浏览器检查、10张实际截图通过，覆盖1440、1024（4:3）、390px总榜与详情、模型档案、历史页、规则成绩、单基准入口、管理员登录保护和首页历史口径；无脚本错误、5xx或整页横向溢出。生产OpenAPI与审批契约完全一致（170路径/189Schema）。生产暂未发布基准集，基准集交互已在隔离环境验收，未为上线检查创建演示基准集。
- 首次构建遇镜像仓库DNS超时，采用TLS校验的DoH和临时IPv4条目重试；已确认临时hosts条目清理。未改变全局代理或SSH配置。首页墨迹组件及资产摘要保留。

本机发布证据 `.runtime/live-rankings-20261006/deployment/`：prepare-retry.log、activate.log、postflight.log、integrity-after.log、production-verification.json、deployment-receipt.json及previews。服务端实际回执 `/opt/openbenchhub/shared/runtime/deployments/20261006T141715Z/receipt.json`，私有一致性与健康核验记录在 `/opt/openbenchhub/shared/runtime/live-rankings-20261006/`。

回退必须配套前后端，保留V17数据库和新产生的业务数据，不恢复旧数据库覆盖用户操作；旧源码/镜像、备份及切换前私有配置均保留。功能规则与本地验收见 [AUTOMATIC_LEADERBOARDS_VERIFICATION.md](AUTOMATIC_LEADERBOARDS_VERIFICATION.md)。

## 最新部署：2026-10-06 推理强度与总榜收录诊断

正式站 https://openbenchhub.com 已部署 `release-20261006T120654Z`。本轮是经授权的网站后端维护和对应字段/收录说明接入，沿用此前批准的前端设计语言与首页实现。

- 当前目录：`/opt/openbenchhub/releases/20261006T120654Z`；上一版：`/opt/openbenchhub/releases/20261006T071355Z`。
- 包：`G:\projects\openbenchhub\.runtime\releases\openbenchhub-20261006T120654Z.tar.gz`，587文件，无业务数据。
- SHA256：`44c1bd9e9c85aaab692c7a71e7f1f1725b43a6eb0e34c43fca29282b7b64cf4a`。
- 新备份：`/opt/openbenchhub/shared/runtime/backups/20261006T121028Z-8e7499`。
- 准备构建、校验、备份、切换、服务健康UP及schema V16检查通过；173条原内容摘要保持不变。
- 上线前后364张已保存投票逐条比较不变。历史批次9c6ab217-0f35-404d-8209-9d7da0fd451b的社区总榜完整响应不变。
- reasoningEffort仅选填，生产OpenAPI确认maxLength80且未加入required；Agent客户端及下载包均0.5.1，接入说明/result-template已更新。
- 总榜诊断的6项偏好票数/人数与实际偏好榜逐项一致，全站参评人数跨题去重为10；有效偏好票351、作品68。没有给生产模型补填确认或评测分。
- 真实浏览器1440/1024/390px、收录条件展开、跳转实际单基准偏好榜、旧作品推理声明展示共5组检查通过，零溢出/脚本错误，无生产合成写入。

本机证据：`.runtime/reasoning-ranking-20261006` 的release.json、prepare.log、activate.log、production-verification.json及4张截图；服务端发布回执位于`/opt/openbenchhub/shared/runtime/deployments/20261006T120654Z/receipt.json`，投票比较在`/opt/openbenchhub/shared/runtime/reasoning-ranking-20261006`。

## 上轮部署：2026-10-06 Opus 前端重构

用户批准当前候选版后，正式站 https://openbenchhub.com 已部署 `release-20261006T071355Z`。
本机主项目 `G:/projects/openbenchhub` 已接入已审批前端；原前端备份保存在
`.runtime/change-backups/approved-opus-frontend-20261006T071241Z/`。原字体、纸墨主题及九份首页墨迹聚形受保护文件保持不变。

583 个源码文件逐项校验，发布包 SHA-256 `4eb27de481f5bba1aba70032cebe7604992ac93b3f15c263ca6bc160154eea31`。
服务器类型检查、生产构建和 Caddy 配置校验通过；运行镜像与激活阶段校验的镜像一致。
前端改动包含统一导航和工作区、命令搜索、投票天平/盖章/揭晓、签页笔触、排行榜仪表、
表单和基准集权重调节、多模态图片查看器，以及错误/空状态处理。

与上一生产版本相比，非前端/文档的实现文件均无变化。后端和媒体处理镜像的文件系统与运行配置摘要一致；
Docker 重新生成的证明元数据使镜像标识变化，未把标识变化误写成后端代码变化。
数据库仍为 V16，无新增迁移。发布前的 364 张已投选票及 167 条基准/作品/资产摘要逐项保持一致。

切换前备份 `/opt/openbenchhub/shared/runtime/backups/20261006T071826Z-f62bff`；上一版 `/opt/openbenchhub/releases/20261005T105509Z`、旧镜像和切换前私有环境文件均保留。
已核对回滚条件，未实际执行回滚或恢复业务数据库。

公网只读检查：26 项 HTTP 检查，12 个页面 × 1440×1080 / 1024×768 / 390×844 共 36 组浏览器截图，
10 项交互检查。零页面异常、5xx、整页横向溢出或生产测试写入。当前发布入口脚本为
`/assets/index-DQ2mL8LQ.js`，固定版本 Agent JSON/Markdown、CLI 下载和私有接口保护正常。
未使用合成数据替换生产数据，未创建测试账号或选票；真实登录后的上传/审核写操作未在生产复测。

本地此前 20 个测试文件、165 项前端测试通过；补查 19 项键盘/触屏/减弱动效与 21 项隔离图片集检查通过。
作品领域正文和 AdminReviews 主体模板继承新外壳但未整体重构，约 611.72 kB 主包警告仍保留。

部署及线上证据：`.runtime/frontend-rebuild-20261006/`，含源包请求、构建/激活日志、回执、数据保持报告和公网截图。
此节为发布后本机补录，不修改封存源码包、远端发布源文件或清单。


## 历史部署：2026-10-05 上传者显示名与基准讨论

正式站点 https://openbenchhub.com 已上线 `release-20261005T105509Z`，上一版 `20261001T203836Z` 保留。533 个源码文件逐项校验通过，归档 SHA-256 为 `32e77eb32a9228d6ce5663311f3c636c6e812a02efd1360eb36d0eb1e20a4d9c`；API、前端、media-worker 均在服务器从该包实际构建，运行镜像与准备阶段摘要一致。Flyway V16 已成功应用，服务健康 UP。

基准库/详情、作品列表/详情显示上传者当前显示名，不回退账号 ID 或登录名。每个公开基准的“讨论”页签支持游客阅读、登录评论、引用回复、分页和作者/管理员软删除；各版本共用讨论区，可通过 `?tab=discussion` 分享。保持既有纸墨主题，匿名对比不披露上传者身份。

切换前全量备份 `/opt/openbenchhub/shared/runtime/backups/20261005T110258Z-b6c25c`。发布前快照中的 322 张封存投票、162 条版本/作品/资产摘要逐项保持一致；新接口只读巡检确认 18 个公开基准及 63 份公开作品有上传者显示名，各基准讨论接口正常。未创建生产测试账号、评论、作品或选票。

本地 Java21/真实 MySQL8.4/S3 全量 133 项、前端 117 项、类型与生产构建通过；契约从实际运行构建导出并通过独立一致性检查。公网 Chromium 讨论页 1280/390/320px、作品详情 1280/390px 共 5 组专项和 9 页 × 2 宽度的 18 组公共页面检查通过，无页面脚本错误、5xx 或整页横向溢出。讨论响应 `no-store`、未登录会话/管理数据保护、固定版本协议、既有作品预览独立域和沙箱保持。

远端发布回执 `/opt/openbenchhub/shared/runtime/deployments/20261005T105509Z/receipt.json`，数据巡检 `/opt/openbenchhub/shared/runtime/author-discussions-20261005/postflight.json`；本机日志、回执、实际截图及只读浏览器报告位于 `.runtime/author-discussions-20261005/`。功能及本地验证见 [AUTHOR_DISCUSSIONS.md](AUTHOR_DISCUSSIONS.md)、[AUTHOR_DISCUSSIONS_VERIFICATION.md](AUTHOR_DISCUSSIONS_VERIFICATION.md)。本节为发布后补录，不改写封存源码归档或远端发布清单。

## 历史部署：2026-10-02 多模态与大图片集

正式站点 https://openbenchhub.com，发布 `release-20261001T203836Z`，前一版本 `20260928T225415Z` 保留。源码包 SHA-256 `15cf787ec2096b5fc39100843dc2cefc95f76f457e05785bdd4346c1a5aed79f`，522 个文件清单核验通过；API、前端及新增 media-worker 在服务器从该包构建，运行镜像 ID 与准备阶段一致。数据库 V15，服务健康 UP。

切换前备份 `/opt/openbenchhub/shared/runtime/backups/20261001T204604Z-6c9071`。69 条已有版本/作品/资产摘要及 159 张封存票的用户、作品对应、选择、时间与排名资格均保持一致，没有生产合成账号、基准、作品或测试票。

公网能力接口已验证：512 MiB/图片集、25 MiB/单图、500 张、8 MiB 分片、本地存储；私有上传状态对未登录请求返回 401。Agent CLI 0.5.0 的六份下载文件与工作区源码逐份摘要一致。media-worker 实际 UID/GID10001、只读根、768 MiB、CPU1、无公开端口、健康；旧站账户容量明确更新为5 GiB，生产环境文件仍私有。外部S3和多模态供应商未配置。

发布后再次实际执行新备份流程，确认 API/preview/media-worker 均停止和恢复。V15 备份 `/opt/openbenchhub/shared/runtime/backups/20261001T204833Z-a5c434` 在临时、无网络的独立 MySQL 完整恢复，15个迁移和34份资产摘要通过；没有替换业务数据库，API和媒体服务均恢复健康。

公网 Chromium、WebKit 各9页×390/1280px，共36组检查通过，零页面错误、5xx或整页横向溢出。既有基准固定协议、作品预览独立域/沙箱、管理员登录保护、页面分享元数据和 HEAD 通过只读验收。WebKit使用既有G盘浏览器缓存，未向C盘安装新浏览器。

私有远端回执 `/opt/openbenchhub/shared/runtime/deployments/20261001T203836Z/`，本机副本 `.runtime/multimodal-deployment/`；公网能力/CLI `.runtime/multimodal-public-verification.json`，浏览器 `.runtime/multimodal-live-chromium/report.json`、`.runtime/multimodal-live-webkit/report.json`。本地大图/500图/续传/私有答案/匿名/手机验收见 [MULTIMODAL_VERIFICATION.md](MULTIMODAL_VERIFICATION.md)。运行证据和生产备份均不进入源码包；本节为发布后本机补录，不修改封存源码归档。

## 历史部署：2026-09-29 原始产物上传与维港预览修复

当前为 `release-20260928T225415Z`（UTC），目录 `/opt/openbenchhub/releases/20260928T225415Z`，源包 SHA256 `ed91976d411b6786403e6b51711126c297d2d44ec7e367a3f466501613b173dd`，498个源文件已核验。前后端从该源包在服务器构建，健康UP、数据库V13，无新增迁移。此前准备的224922Z未激活，补齐入口文案后以本次完整包部署。

新备份 `/opt/openbenchhub/shared/runtime/backups/20260928T225615Z-b54ad8`。51条既有版本/作品/资产摘要与70张封存票逐条核对一致，未创建生产测试数据，已发布评分规则和LIVE_ARTIFACT_PREFERENCE_V2保留。原始ZIP自动寻找网页、多入口可直接选、中文路径支持；预览支持指定CDN和Blob Workers，保持独立域与sandbox allow-scripts。

公网原有Sonnet、Opus两份维港作品在1280和390px宽度均加载出场景，桌面控件可操作；原包下载摘要一致，零脚本错误、失败请求和业务写请求，未使用浏览器响应覆盖。实际发布的新上传JS含入口选择和新提示。证据 `.runtime/artifact-preview-20260929/server-activate.log`、`server-postflight.log`、`live-verification.json`、`live-frontend.json`及截图；详见 ORIGINAL_ARTIFACT_UPLOAD.md。回执仅追加本地，不改动封存发布包。

## 历史部署：2026-09-29 ZIP拒绝原因提示

当前为 `release-20260928T184902Z`（UTC），目录 `/opt/openbenchhub/releases/20260928T184902Z`，健康 UP、数据库 V13。前端具体ZIP校验原因不再被通用INVALID_REQUEST提示覆盖，服务端规则与API保持原样。

- 发布包496个文件，SHA256 `05aaf1fd70cd5dc15906a7021e60995671690d20ceada5d43ade09a5d8fabf05`。新备份 `/opt/openbenchhub/shared/runtime/backups/20260928T185108Z-0a41fb`；上一版 `20260927T013030Z` 保留。
- 回执 `/opt/openbenchhub/shared/runtime/deployments/20260928T184902Z/receipt.json`。44条已有内容摘要、70张已有封存票摘要一致；无数据库迁移、生产测试账号/上传或排名政策变更。
- 本地前端105项、真实MySQL RegistryIntegrationTest 13项、类型检查和构建通过。公网实际前端读取后，浏览器内拦截模拟400响应，验证具体原因、requestId、重试和320px布局；零页面错误或生产业务写入。用户远端ZIP未取得，未声称其真实上传问题已解决。
- 证据 `.runtime/zip-upload-20260929/`，详情见 [ZIP_UPLOAD_DIAGNOSIS.md](ZIP_UPLOAD_DIAGNOSIS.md)。本节于发布后补录本地文档，不修改已发布归档。

## 历史部署：2026-09-27 首页轮播停住修复

该轮为 `release-20260927T013030Z`，目录 `/opt/openbenchhub/releases/20260927T013030Z`，当时健康 UP、数据库 V13。点击图像立即切换并继续轮播，取消系统减少动态效果后恢复播放；主题和无额外按钮的布局保留。

- 发布包494个文件，SHA256 `a8f419e29840e72763b3025c3e294d876197e4e5c06af1fa9a720d5afc543eec`。新备份 `/opt/openbenchhub/shared/runtime/backups/20260927T013231Z-49ce1d`；上一版 `20260926T222940Z` 保留。
- 回执 `/opt/openbenchhub/shared/runtime/deployments/20260927T013030Z/receipt.json`。43条已有内容摘要和70张已有封存票摘要逐条一致；无后端代码、契约、数据库迁移、生产测试票或排名政策变更。
- 本地前端101项、真实MySQL首页相关2项、类型检查及构建通过。Edge/WebKit及公网连续轮播和恢复检查通过，公网1280/1024/390/320px无横向溢出，零页面脚本错误、5xx或业务写请求。
- 证据 `.runtime/ink-autoplay-fix-20260927/`，详情见 [HOME_AI_INK_AUTOPLAY_FIX.md](HOME_AI_INK_AUTOPLAY_FIX.md)。本节于发布后补录本地文档，不修改已发布归档。

## 历史部署：2026-09-27 首页 AI 图标墨迹聚形

该轮为 `release-20260926T222940Z`（UTC 时间戳），目录 `/opt/openbenchhub/releases/20260926T222940Z`，当时API UP，数据库 V13。首页新增 GPT/Claude/Gemini/Grok 墨粒聚形，初版点击图形切换且停止自动轮播；图形下方没有操作按钮，保留网站主题与业务入口。点击后暂停的交互已在上节修复。

- 发布包493个源文件，SHA256 `9b922af715f5aa15b5dc98852c7bd2d8440ce59dd712798e7aa87e566a8df37c`。服务器构建和配置验证通过后执行新备份并激活；上一版本 `20260925T201847Z` 保留。
- 上线前完整备份 `/opt/openbenchhub/shared/runtime/backups/20260926T223420Z-9f84e1`；部署回执 `/opt/openbenchhub/shared/runtime/deployments/20260926T222940Z/receipt.json`。
- 43条已有版本/作品/文件摘要及70张已有封存票的选择、时间和资格摘要保持一致。无新迁移、账户变更或生产测试票；偏好政策仍为 `LIVE_ARTIFACT_PREFERENCE_V2`，已发布HUMAN_RUBRIC规则保留。
- 本地前端100项、真实MySQL首页相关2项、类型检查及生产构建通过。Edge五种尺寸与WebKit触屏三种尺寸通过；公网1280/1024/390/320px检查四份SVG摘要、切换、布局和静态后备，零页面脚本错误、5xx或业务写请求。
- 私有证据 `.runtime/home-ai-ink-20260927/`，含完整发布日志、公网验收回执、真实截图及浏览器实录。详情见 [HOME_AI_INK_VERIFICATION.md](HOME_AI_INK_VERIFICATION.md)。本节在验收后写入本地文档，不改写已发布归档。

## 历史部署：2026-09-26 单侧全屏与桌面视口

该轮为 `release-20260925T201847Z`（UTC 时间戳），目录 `/opt/openbenchhub/releases/20260925T201847Z`，当时API UP，数据库 V13。匿名对比与公开作品对比支持单侧全屏、固定桌面尺寸、等比缩放和原始大小滚动；沿用主题和匿名/排名规则。

- 发布包 481 个源文件，SHA256 `60faf5f25ae47c2f4fccad052f2395dcb7ac4610339c9ddde03eda2a33d34e2f`。先完成服务器构建和配置验证，再新备份并激活；上一版本 `20260925T190622Z` 保留。
- 上线前完整备份 `/opt/openbenchhub/shared/runtime/backups/20260925T202057Z-8babfc`，部署回执位于 `/opt/openbenchhub/shared/runtime/deployments/20260925T201847Z/receipt.json`。
- 43 条已有版本/作品/文件摘要及 60 张已有封存票的选择、时间和资格摘要保持一致；本轮无迁移、账户变更或生产测试票。发布后的偏好政策仍为 `LIVE_ARTIFACT_PREFERENCE_V2`。
- 本地前端95项、相关真实MySQL后端21项通过；Edge/WebKit实际预览验收通过。公网游客公开对比页1280/390/320px复验通过，精确1280×800内部视口、单侧展开/退出、状态保留及两侧入口正常；零页面脚本错误、业务写请求与整页溢出。
- 私有证据 `.runtime/comparison-fullscreen-20260926/`，含构建、激活、数据保持与公网浏览器回执；真实截图为 `previews/live-fullscreen-1280.png`、`live-fullscreen-390.png`、`live-fullscreen-320.png`。详见 [COMPARISON_FULLSCREEN_VERIFICATION.md](COMPARISON_FULLSCREEN_VERIFICATION.md)。

## 历史部署：2026-09-26 作品偏好 V2

该轮版本为 `release-20260925T190622Z`（时间戳为 UTC），目录 `/opt/openbenchhub/releases/20260925T190622Z`，当时健康 UP，数据库 V13，无新增迁移。此节及下方条目为历史记录。

- 固定每模型约束的估计分、胜平负、对手覆盖、去重人数与统计详情上线；保留主题与匿名轮次，平板/手机布局已复验。
- 源包 `openbenchhub-20260925T190622Z.tar.gz`，476 个文件；SHA256 `91d4038a4378dc9e5cb377cd7191443d08dfc1ddff4d98c1b2c7a7d5fea23ae5`。
- 新备份 `/opt/openbenchhub/shared/runtime/backups/20260925T190829Z-c0fb59`；43 条内容摘要与 56 张已有封存票摘要保持一致。生产未造测试票。
- 后端 118 项、前端 70 项测试通过，契约一致；线上 1280/768/390/320px 检查通过，无脚本错误或业务写请求。详见 [PREFERENCE_V2_VERIFICATION.md](PREFERENCE_V2_VERIFICATION.md)。
- 验收时黑洞榜 2 人、52 场、18 个模型；Claude 8 胜 0 平 0 负、78.19 分暂列第一。此处是发布时快照；之后投票继续实时更新。HUMAN_RUBRIC 主规则、严格成绩、基准集及总榜没有改动。

部署时间：2026-09-25（北京时间）。本记录描述实际服务器状态；此前的本地部署演练见 `DEPLOYMENT_READINESS.md`。

## 访问与数据

- 主站：https://openbenchhub.com
- 管理员登录：https://openbenchhub.com/login
- 作品预览 origin：https://preview.openbenchhub.com 。该域名不是第二个首页；未指定已发布作品时返回 404 属于正常行为。
- 本次按用户选择新建空站。验收时只有 1 个初始管理员、0 个基准、0 个作品、0 个资产，8 次 Flyway 迁移全部成功。没有导入本地业务库或演示数据。
- 管理员账号为 `admin`，初始密码由部署时独立随机生成，保存在本机 `.runtime/server-preflight-20260924/admin-login.txt` 和服务器 `/opt/openbenchhub/shared/admin-login.txt`。这些文件不进 Git 或源代码发布包；本机文件已限制为当前 Windows 用户访问。
- 当前未配置 www 域名；使用上述主站地址。

## 服务器与发布版本

- 服务器 `154.94.237.89`，x86_64，4 vCPU，约 4 GB 内存，约 29 GB 根分区。部署完成时磁盘剩余约 23 GB。
- 已完成 Ubuntu 22.04 当前仓库更新并重启；实测内核为 `5.15.0-194-generic`，OpenSSH 包为 `1:8.9p1-3ubuntu0.17`。
- Docker Engine `29.8.1`，Compose `5.5.1`，Docker 开机启动已启用。
- 运行目录 `/opt/openbenchhub/current`，当前指向 `/opt/openbenchhub/releases/20260924T170749Z`（社区匿名对比）；首次发布为 `20260924T155310Z`。
- 私有配置 `/opt/openbenchhub/shared/production.env`，权限 `0600`；独立生成数据库、管理员和作品预览凭据。
- 当前源码归档 `openbenchhub-20260924T170749Z.tar.gz`，375 个文件逐项验证。
- 当前归档 SHA256：`80ac95fd24cbdc682bf3ec9ec2bc5c05bf5431959982355497c4d316f781f759`。
- 当前 API 镜像 `openbenchhub-api:release-20260924T170749Z`：`sha256:8541688ab6283d2ddcbd5d7f18fda13877e9ccf4048f03538c7241a17a1915d5`。
- 当前前端镜像 `openbenchhub-frontend:release-20260924T170749Z`：`sha256:7bfac80198997e68410ef46f1d672608c06092c09f1125f7b68c126f8b97347a`。
- 在目标服务器上完成首次无依赖缓存的源码构建；Java 编译及 Vue 类型检查/生产构建成功。镜像构建按 Dockerfile 跳过 Java 测试，业务正确性沿用前一轮真实 MySQL/S3 的 73 项测试和 CLI 29 项测试；本轮另做目标机部署验收。

## 网络与 SSH

- 主站和 preview 的 A 记录均指向上述服务器，DNS 由用户在阿里云设置。
- 两个域名都已取得 Let's Encrypt 公信证书，实测 TLS 1.3；初始证书到期日为 2026-12-23。Caddy 管理证书自动续期，尚未实际经历一次续期。
- 联系邮箱改为选填；Caddy 及生产预检均验证空邮箱可用，也验证了有效/无效邮箱分支。
- UFW 启用，只放行 SSH 22/TCP、80/TCP、443/TCP 和 443/UDP。Compose 仅由 Caddy 发布宿主端口；MySQL、API 和静态服务保留容器内访问。
- API 继续仅信任固定 Caddy 地址；没有加 CDN 代理。公开 `/internal/*`、`/actuator/*` 返回 404。
- 原上游 DNS 对 Docker Hub 返回异常地址。已在 `systemd-resolved` 全局及 eth0 上配置带主机名校验的 DNS over TLS，随后成功拉取原定摘要的官方镜像。持久化配置位于 `/etc/systemd/resolved.conf.d/60-openbenchhub-dns.conf` 和 `/etc/systemd/network/10-netplan-eth0.network.d/90-openbenchhub-dns.conf`。
- 专用部署公钥已追加到服务器 `authorized_keys`，带 `restrict` 限制；本机私钥在用户 `.ssh/openbenchhub_deploy_ed25519`，仅通过 SSH 使用，不进入项目。保留了用户原来的密码登录方式。
- 原 SSH 配置及授权文件备份目录 `/root/.ssh/openbenchhub-bootstrap-20260924T153747Z`。
- 连接期间偶发过 SSH 建连关闭或超时，重新连接可恢复；未将其认定为已查明的服务端会话故障。自动化连接设置建连重试和 30 秒保活。

## 日常维护

登录服务器后，可直接使用已安装的 `obh` 包装命令。它固定使用独立生产 Compose、私有环境文件及 `openbenchhub` 项目名。

```bash
obh ps
obh logs --tail=100 api
obh restart api
```

请勿使用开发 Compose 叠加生产配置，也不要执行 `down -v`。

备份命令与计划：

```bash
/usr/local/sbin/openbenchhub-backup
systemctl list-timers openbenchhub-backup.timer
journalctl -u openbenchhub-backup.service --no-pager -n 100
```

每日北京时间 04:30 执行，最多随机延迟 2 分钟。脚本为取得数据库与资产的一致视图，会短暂停止 API/作品预览，备份后自动启动，存在短暂维护窗口。

备份位于 `/opt/openbenchhub/shared/runtime/backups/`。首份备份 `20260924T160706Z-5506c7` 已在独立、无网络 MySQL 容器恢复，验证 8 次迁移成功，正式库未被覆盖；当前空站资产数为 0，不宣称此次验证了真实上传资产。

首份异地副本保存在本机 `.runtime/server-preflight-20260924/initial-backup.tar.gz`，服务器与本机摘要一致：`412e3f747926250afad6f2455e70743cf8bf5cee62e1770f5b3f8d620f03cc28`。

当前定时任务只做服务器本地备份；持续异地自动备份、保留期限及外部告警尚未配置。备份暂不自动删除，应随真实数据增长完善存储与保留策略。

## 实际验收与边界

- 公网通过 7 组检查：HTTPS API、6 个 SPA 入口、私有路径封锁、Agent 说明/CLI 下载与正式域名、独立预览证书/无效作品 404、初始管理员登录/授权/注销、空库与迁移状态。
- 真实 Chromium 在 1280×960 下检查首页、基准库、排行榜、登录页：HTTP 200，0 个脚本错误、0 个 5xx、0 个整页横向溢出。真实截图位于本机 `.runtime/server-preflight-20260924/previews/`。
- 备份后的公网 API、排行榜和 Agent 文本再次返回 200，内部健康检查为 UP。
- 证据文件为同目录 `public-smoke.json`、`browser-smoke.json`、`operations-check.json`。
- 为保持空站，本轮未在生产新增合成基准、作品或排名；正式数据下的完整上传/审核/作品展示验收与容量压测仍可随后进行。
- 自动执行用户代码与付费模型调用继续关闭。没有真实模型调用；未部署 worker/runsc，也未配置 S3/CDN。
- 没有更改产品前端的设计、主题或业务行为。部署配置变更仅为允许证书联系邮箱留空。

## 审核备注修复上线（2026-09-25 北京时间）

首次上线后用户反馈通过审核时出现「提交内容未通过校验」。原因是前端允许不填备注，而后端 `ReviewInput.note` 仍带 `@NotBlank`。现已允许通过审核时省略备注或传 null/空串/纯空白；退回仍必须填写原因，返回 `REVIEW_NOTE_REQUIRED`。没有变更判题能力、基准定义、前端样式或数据库结构。

- 上线前真实 MySQL/S3 完整回归 75 项通过，0 失败/错误/跳过；从隔离运行 API 重新导出 OpenAPI/TypeScript，仅审核输入 schema 变化，前端 `npm run typecheck` 通过。
- 一致性备份：`/opt/openbenchhub/shared/runtime/backups/20260924T162918Z-5ef720`。旧发布和配置备份保留；构建后仅替换 API 容器，预览 Nginx 重载以更新 API 地址。
- 前端镜像沿用原有内容，同时添加 `release-20260924T163915Z` 标签；运行中的前端容器未替换。正式源码差异核对确认无前端实现或基础设施变化。
- 公网通过 5 组验证：公开契约、4 种空备注通过校验、4 种空退回原因被拒、超长备注被拒、主站/API/Agent/预览代理可用。审核接口使用不存在的随机版本 ID，未代用户审核任何真实内容、未插入合成业务数据。
- API 健康状态 UP；更新前后的 9 条已发布定义/封存作品/资产摘要一致。上线后只读快照为 1 个账号、1 个基准及版本、4 个作品和 4 个资产，目标版本为 PUBLISHED；新增作品由用户正常操作产生，未将站点重置为空。
- 本机证据：`.runtime/review-note-fix-20260925/verified-tests.log`、`deployment-receipt.json`、`live-verification.json`。服务器回执位于 `/opt/openbenchhub/shared/review-note-fix-20260925/`。

## 社区匿名对比上线（2026-09-25 北京时间）

本轮前后端均从校验后的源代码构建并替换，版本 `release-20260924T170749Z`。人工评分与社区投票并行，运行信息缺失或同一上传者的作品可供其他用户比较；不满足原计分条件的配对显式排除于模型排名，仍不能自投。详情入口和不可参与原因使用中文，主题未变。具体规则见 COMMUNITY_COMPARISON.md。

- 上线前一致性备份：`/opt/openbenchhub/shared/runtime/backups/20260924T170443Z-c13ef4`。旧发布和私有配置备份保留。375 个发布文件逐项校验，受控范围外的源码差异会中止发布。
- 已应用 V9 迁移，9 次迁移成功；没有改写已发布版本或封存作品。替换前后 9 条已有定义/作品/资产摘要一致。上线后 API 健康 UP，前端内部健康接口成功。
- 本地真实 MySQL/S3 78 项、前端类型检查/生产构建及真实 Chromium 完整投票流程通过。服务器重建镜像时跳过 Java 测试，采用上述同源验证结果。
- 公网 5 组接口验证通过，原有基准对游客返回 `LOGIN_REQUIRED` 和 4 个可用作品；原上传者返回 `OWN_SUBMISSIONS_EXCLUDED`，直接领取配对也被拒绝。原基准保持 PUBLISHED，统计中文说明和榜单 API 正常。
- 真实公网 Chromium 验证主要操作区入口、参与面板、登录返回地址。1280×960、1024×768、390×844 均无整页横向溢出；零脚本错误、零 5xx。截图位于本机 `.runtime/community-comparison-20260925/previews/live-comparison-entry.png`。
- 验收快照为 2 个账号、1 个基准及版本、4 个作品、4 个资产、0 张已提交选票。第二账号来自正常用户操作；本轮未在生产注册测试账号、插入合成内容或提交测试票数。
- 本机证据目录 `.runtime/community-comparison-20260925/`：`backend-tests.log`、`frontend-build-final.log`、`browser-verification.json`、`deployment-receipt.json`、`live-verification.json`、`browser-live.json`。服务器发布与公网接口回执位于 `/opt/openbenchhub/shared/community-comparison-20260925/`。
- 回退边界：新社区投票产生后不能直接回退到不识别 `ranking_eligible` 的旧后端；保留过滤规则再回退或向前修复，不删除用户选票。部署脚本已对自动回退加上检查。

## 超级管理员及两轮功能优化合并上线（2026-09-25 北京时间）

已部署 `release-20260924T192758Z`，生产目录 `/opt/openbenchhub/releases/20260924T192758Z`。本次一起上线超级管理员、管理员任免、审核与作品管理、上传者自投、用户创建/送审/作品发布流程优化。用户界面主题保持不变。前文“上传者不能自投”为旧规则；现允许自投并计入社区偏好，不进入模型排名独立证据。

- 发布包 387 个文件逐项校验，SHA256 `b149861fc2d9e1051110d6cf0a44ccbd555130cdd875ef54d5dbf7549f30ffdb`；前后端均由同一发布目录源码构建，未携带本地业务数据。
- 新备份 `/opt/openbenchhub/shared/runtime/backups/20260924T192450Z-c79aad`。API 健康 UP、前端健康，MySQL/预览/入口服务运行正常。9 条既有基准定义、封存作品、资产摘要保持一致。
- V10 迁移成功，原始 `admin` 为启用的 SUPER_ADMIN，升级审计恰好一条。生产未任免其他账户；所有当前密码摘要均匹配部署前备份，未重置密码。
- 本机真实 MySQL/S3 88 项测试、单独升级演练、前端类型检查/构建及真实 Chromium 任免全流程通过；12 组页面/弹窗尺寸检查无整页溢出和脚本错误。
- 公网 6 组接口/数据库只读检查通过；真实公网 Chromium 验证匿名对比入口、登录返回、排行榜，以及三个管理深链接的访客登录保护，3 个尺寸无整页溢出，零脚本错误/5xx。
- 验证限制：现存部署初始化密码不再能登录，API 和浏览器各一次初始化凭据尝试未成功后未继续尝试，也未改密。生产超级管理员角色通过 SSH 数据库只读确认；登录后的任免操作在隔离数据库和浏览器完成验证，未操作真实用户。用户需用当前密码重新登录管理端检查。
- 发布后快照：2 个账户、1 个基准及版本、4 个作品、4 个资产、6 张用户选票、10 次迁移；未创建生产测试账号、演示内容、测试票或真实模型调用。既有/期间新增用户数据均保留。
- SSH 使用项目专用 WLAN 桥接，避开本机 Mihomo TUN，不改全局代理。服务器 Docker Hub IPv6 连接失败后，对两个经 TLS 验证可达的仓库主机临时指定 IPv4；构建后已清理相关 hosts 行，没有保留临时网络设置。
- V10 后禁止自动回退至不识别 SUPER_ADMIN 的 V9 程序；保留新数据库，必要时向前修复，不能覆盖上线后的用户数据。
- 完整证据位于本机 `.runtime/super-admin-20260925/`，远端 `/opt/openbenchhub/shared/super-admin-20260925/` 保存发布回执、备份信息和上线验证。

## 移动端前端更新（2026-09-25 北京时间）

已上线 `release-20260924T211635Z`。手机四入口底栏、紧凑页头、卡片列表、后台折叠菜单及触屏操作修复生效。Kimi K3 完成主体前端，Codex 完成反馈、整合和验收；主题与桌面布局保留，详见 MOBILE_REWORK.md。

- 发布包 396 个文件校验通过，SHA256 `3bed91a5306eea563eb0ac6cf81c75a0fa0749d9868d986b8502c5ad72258826`。仅重建及替换前端镜像；API 复用原镜像，后端和契约无差异，MySQL 保持 V10。
- 新备份 `/opt/openbenchhub/shared/runtime/backups/20260924T211159Z-37f48a`。9 条原有定义/封存作品/资产摘要保持一致；API、前端健康，5 个正式服务运行正常。
- 首次仓库 DNS 超时发生于构建前，线上仍保留旧版；重试取得经 TLS 验证的 IPv4 后构建成功。临时仓库 hosts 行已清理，没有修改系统 DNS 或本机全局 VPN。
- 本地 Chromium/WebKit 共 696 组尺寸检查、14 组真实触屏流程和 12 组桌面回归通过；生产构建再次在 Linux 完成。
- 公网 Chromium 10 页 × 3 个手机尺寸、WebKit 10 页 × 1 个手机尺寸，共 40 组检查通过：无整页横向溢出、页头重叠、页面脚本错误或 5xx。真实基准详情、模型档案、作品、排行榜、游客我的入口、管理深链接保护和匿名对比登录返回正常。桌面隐藏底栏、保留原导航。
- 生产只读验收，没有测试注册、投票、任免、审核或修改密码。登录后的完整操作在隔离测试库完成；没有真实模型调用。实体手机软键盘/系统安全区未验证。
- 本机证据 `.runtime/mobile-rework-20260925/`：verification.json、deployment-receipt.json、remote-receipts.json、live-chromium/report.json、live-webkit/report.json 及真实截图。远端发布回执位于 `/opt/openbenchhub/shared/mobile-rework-20260925/`。
- 这次只涉及前端，必要时可以将前端镜像及 current 指针退回上一发布；无需回退 V10 数据库，也不应覆盖上线后的用户内容。

## 2026-09-25 完整优化发布（当前）

- 线上：`https://openbenchhub.com`；当前版本 `release-20260925T135113Z`，前后端重新从458个源文件构建，Caddy配置验证通过。V11成功、API UP、实际镜像ID与准备阶段一致，9条原有不可变摘要保留。
- 源码包SHA256：`fb5e4ad54b5c7da04a0c855ea0dd4da53b03555921c6978820301ca643e46d36`。前一版本 `20260924T211635Z` 保留；切换前备份 `20260925T135527Z-0cd710`。回执和私有环境副本：`/opt/openbenchhub/shared/runtime/deployments/20260925T135113Z/`。
- 完整优化内容和本地验收见 COMPREHENSIVE_POLISH_REPORT.md。生产两内核各18组页面尺寸检查通过，零脚本错误/5xx/溢出；分享元数据、HEAD、固定协议、Agent下载、现有预览和私有数据保护正常。没有在生产注册、投票、审核、任免、重置密码或插入演示数据。
- 运维配置 `/opt/openbenchhub/shared/operations.json`，状态 `/opt/openbenchhub/shared/operations-state/`；3个新timer已启用，旧 `openbenchhub-backup.timer` 停用。每天北京时间04:15备份（最多10分钟随机延迟）、每5分钟监测、每月1日05:30隔离恢复。原备份执行器保留。
- 启用时实际生成V11备份 `20260925T135647Z-2818f8`，完成11个迁移和4份资产摘要的隔离恢复，业务库未修改。最终监测http/backup/disk均UP；备份重启期间首次短暂DOWN已在启动完成后复核恢复。
- restic0.18.1经官方SHA256清单核验后安装。用户暂无外部服务，邮件、异地仓库及webhook保持未配置；本地真实SMTP、完整SQL/资产的restic加密/还原、告警变化/重试均已验收，不能称为线上已有邮件送达或异地容灾。
- 应用回退和集成配置步骤见 OPERATIONS_INTEGRATIONS.md。V11数据不因应用回退而恢复为旧备份；回退需一并处理前后端与Caddy、新运维timer。后续运行状态以当前健康接口、systemd和运维回执为准。
# 2026-09-26：匿名轮次已上线

- 发布版本 `release-20260925T171652Z`，正式域名 https://openbenchhub.com；数据库 V13，API/前端健康。
- 发布包校验 466 个文件；SHA-256 `2cfa9c900978d06356bee6b0d50074bd783208eb64315266dcd73cf1e2e87340`。
- 切换前完整备份：`/opt/openbenchhub/shared/runtime/backups/20260925T172519Z-1be7b6`。
- 43 条既有版本、作品、文件摘要保持一致；23 张既有封存选票的选择、时间、作品对应和排名资格逐条核对未变，当前仍为 23 张。生产未创建测试账号、作品或选票。
- 投票 API 不含作品 ID，新的轮次接口正常；未登录读取私有轮次返回 401。公网入口、登录返回、桌面/手机布局通过 Headless Edge 只读检查，零页面脚本错误。
- 正确 Luna 新文件及历史归档预览均与源文件 SHA-256 一致；误传 `Singularity.html` 的详情和预览均为 404，公开作品数 20。
- 构建时 Docker Hub DNS/IPv6 连接失败，使用 TLS 校验的 DoH 查询真实 IPv4，并仅在构建期间添加带标记的 hosts 条目，退出后清理。未修改全局代理、凭据或用户权限。源码、API 和前端构建完成后再切换。
- 私有回执：`.runtime/anonymous-rounds-20260926/server-activate.log`、`server-postflight.log`、`public-verification.json`、`live-browser-verification.json`。完整功能验收见 `ANONYMOUS_ROUNDS_VERIFICATION.md`。
## 2026-09-26：实时作品偏好榜上线

已上线 `release-20260925T181613Z`（目录 `/opt/openbenchhub/releases/20260925T181613Z`），472 个源文件的发布清单全部校验，包摘要 `3b5fb514ffd4b99206b36058e78e2f9b3df1163f7572e5fca0a9488d18626648`。前后端在服务器从该包构建，Caddy 配置验证通过，API 健康 UP。未新增数据库迁移，保留 V13。

部署前新备份 `/opt/openbenchhub/shared/runtime/backups/20260925T181851Z-35b090`。43 条既有不可变内容摘要与 23 张封存选票的摘要均未改变，生产未创建测试账户或测试票，黑洞基准的 HUMAN_RUBRIC 发布规则保持原样。

公网验收时黑洞偏好榜：2 名去重参评者、19 次有效跨模型对比、18 个公开模型身份，其中 15 个有评价、3 个尚未评价；有票模型形成 2 个连通组，仅展示组内名次。历史未记录对比模式的票保守归入社区来源，有明确说明。

Headless Edge 1280×960 与 390×844 实际页面核验通过：实时偏好及人数可见、严格榜入口仍可切换、细则默认折叠、手机卡片正常、无整页溢出、无页面脚本错误、无生产写请求。证据 `.runtime/live-preference-20260926/server-postflight.log`、`live-browser-verification.json` 及 `previews/live-blackhole-*.png`。服务端同名运行目录保留部署前票据摘要和验收 JSON。

## 2026-10-07：首页快捷匿名对比上线

- 生产地址 https://openbenchhub.com；首页“参加匿名对比”进入 /compare/quick，登录后自动匹配可参加基准或恢复可继续投票的轮次。本人作品/已知来源不足时说明原因，社区模式由用户主动选择。保持原主题及墨迹聚形。
- 发布 release-20261007T085455Z（/opt/openbenchhub/releases/20261007T085455Z）；上一发布 /opt/openbenchhub/releases/20261006T141715Z。628 源文件清单逐文件校验，包 SHA-256 10e6f77c02bf1b1a9f0341fc682882c604454913638ba876199ff8528eb00d14。前后端及媒体镜像在服务器从源码构建，Caddy 配置有效、API 健康 UP、运行镜像与构建镜像一致，无数据库迁移，V17 保持。
- 切换前完整备份 /opt/openbenchhub/shared/runtime/backups/20261007T085901Z-1933e5；426 张既有投票、227 条不可变内容摘要、30 个既有账户角色及密码摘要保持。没有测试内容写入生产。旧发布、原环境私有备份及新备份保留；故障处理继续使用向前修复，不自动覆盖业务数据。
- 16 项真实 MySQL 相关测试、213 项前端测试、18 项隔离浏览器检查、9 张布局截图和 Vue 类型/生产构建通过。生产 9 项 HTTP 检查（包含未登录 POST 401）、6 项浏览器交互、1440/1024/390/320 四个宽度的首页截图通过，零脚本和非预期 HTTP 错误。本机正常 API 18080 已同步，契约一致。
- 私有回执：.runtime/quick-comparison-20261007/deployment-receipt.json、postflight.json、public/report.json、delivery.json。服务器保留 /opt/openbenchhub/shared/runtime/deployments/20261007T085455Z/receipt.json 和 /opt/openbenchhub/shared/runtime/quick-comparison-20261007/。记录 UTC 2026-10-07T09:03:04.560987+00:00。

## 2026-10-07：作品预览根路径兼容修复上线

- 发布 `release-20261007T133857Z`；前一发布 `20261007T085455Z` 保留。631 个源文件全部校验、远端从源码构建；包 SHA-256 `255d7d0f3e87f81d9c0d72c8b1192ff38d257d6f77d7516096411e5abd3b3c36`。运行镜像与准备镜像一致，API UP，Caddy 配置通过，数据库保持 V17。
- 切换前完整备份 `/opt/openbenchhub/shared/runtime/backups/20261007T140915Z-a2fd7e`。458 张既有投票、240 条不可变摘要和 35 个账户角色/密码摘要逐项保持。无生产测试账号、作品、配对或投票写入，不自动恢复业务库。
- 修复自然景观六份默认 Vite 构建的根路径资源预览，保持原字节/哈希和沙箱；前端、API 契约未改。全站 97 份网页作品（自然景观 26 份）完成加载/初始化巡查，三份原作 shader 错误单列，见 PREVIEW_COMPATIBILITY_20261007.md。
- 正式站点 10 项 HTTP、6 个实际详情页和 3 个实际对比页通过，策略 static-v3、原文件下载摘要不变、私有端点受保护。本机 API 18080 已同步。
- 本机证据 `.runtime/preview-audit-20261007/`；服务器发布回执 `/opt/openbenchhub/shared/runtime/deployments/20261007T133857Z/receipt.json`，保存校验 `/opt/openbenchhub/shared/runtime/preview-audit-20261007/postflight.json`。记录 UTC 2026-10-07T14:24:05.045252+00:00。

## 2026-10-08：草稿预览/编辑、模型作品入口与Agent确认上线

- 发布 `release-20261008T123506Z`，上一发布 `20261007T133857Z` 保留。636源文件逐文件校验，包SHA-256 `11601d239b9cdb4161aa33ef5b37fa7d0244b5261185056bba4603326c1a7601`；远端从源码构建，运行镜像核对通过，API UP，迁移V18成功。
- 新鲜完整备份 `/opt/openbenchhub/shared/runtime/backups/20261008T123945Z-c6266a`，522张既有投票、281条不可变摘要、38个既有账户角色/密码摘要保持。无生产测试账号、作品或投票写入，不自动恢复业务库。
- 私有草稿工作台、独立作品入口、运行信息/正文/附件修改、删除与发布确认；模型公开作品导航及信息；CLI0.6.0确认真实推理强度或明确未知，后端仍选填。主题和首页墨迹聚形保持。
- 36项相关真实MySQL场景、213项前端测试、44项CLI测试，前后端构建、隔离浏览器完整流程和8组公网检查通过。实际公网模型作品导航、手机布局及排行榜无脚本错误。本机API18080与预览18081同步。
- 本机证据 `.runtime/submission-workflow-20261008/`；服务器回执 `/opt/openbenchhub/shared/runtime/deployments/20261008T123506Z/receipt.json`，数据校验 `/opt/openbenchhub/shared/runtime/submission-workflow-20261008/postflight.json`。记录UTC 2026-10-08T12:47:04.647304+00:00。
