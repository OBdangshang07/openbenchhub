# 验证报告

验证日期：2026-09-14。对应本次扩展后端；不代表生产 runsc、真实模型调用或网站 UI 已通过验收。

| 检查 | 实际结果 |
|---|---|
| Java 编译/打包 | Java 21、Spring Boot 3.5.16，Maven verify 成功 |
| MySQL 集成 | 24 个场景通过；真实 MySQL 8.4 独立测试库，覆盖旧流程、合集/举报、共享限流、账户撤销、多题数学、私有 grader、队列租约/取消/幂等、研究证据与复评、固定测试集和受控运行 |
| 对象存储 | 1 个真实 MinIO S3 场景通过：私有上传、冷缓存第二节点、完整性复核、预览资源与清理 |
| 协议单元 | 2 个场景通过：RFC8785 与路径边界 |
| Java 合计 | 27 项，0 失败、0 错误、0 跳过 |
| worker 本地测试 | 7 项通过：路径/大小写冲突、解压上限、输出上限、超时、取消、沙箱参数、镜像固定、HTTP JSON 比较 |
| 供应商协议 | 测试专用真实 HTTP 服务器验证请求/响应、预算、故障保留、受控来源、最低样本、失败计零；外部供应商调用为 0 |
| 本地服务升级 | 业务库由 V1 迁移到 V5，原始发布版本保留；运行 JAR 摘要与已测试产物一致 |
| CLI smoke | 实际获取 Manifest/资源并校验，上传、封存、重复提交使用同一成果，数学分数记录不重复 |
| Chromium smoke | CSS/模块脚本可运行；父 DOM/localStorage/API fetch 被隔离；作品隐藏后 preview 返回 404 |
| 备份恢复 | 升级后的业务库在新隔离 MySQL 中恢复成功；5 个迁移、1 个资源 SHA256/字节数核对通过；没有覆盖当前业务库 |
| 前端契约 | 从当前运行服务导出 OpenAPI，生成 TypeScript；补充 versioned evaluation details 类型和中文逐页交接 |

机器记录：`build-verification.json`、`smoke-verification.json`、`restore-verification.json`。原始 Java XML 报告保存在未跟踪的 target/surefire-reports。所有包含成绩的自动化 fixture 仅在测试库。

当前业务库：8 个基准，10 个发布版本，1 个资源，0 个作品、0 票、0 次受控运行。算法/后端示例是新 1.1.0 版本，旧 1.0.0 内容没有覆盖。源代码交付不含 `.env`、数据库备份、资产卷、Maven 缓存或 target。

本轮验证中修正了 MySQL 外键索引迁移顺序、跨平台 ZIP 名称检查和共享限流测试迁移；修正后重跑通过。Flyway 对 MySQL 8.4 的版本支持提示仍存在，迁移及恢复在此版本已实测。

尚未运行：独立 Linux runsc 的真实隔离验收、Node 执行档位实际运行、真实供应商账户请求、生产容量/渗透测试、前端产品端到端验收。worker 缺少 runsc 会拒绝启动。不要把本地 worker 单元测试或协议 fixture 当成上述外部能力已验证的证据。
