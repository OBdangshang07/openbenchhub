# 2026-10-09 模型归名执行记录

站点所有者先审阅归名清单，再明确批准以下范围：现有名称包含 `qwen3.8-flash` 的条目统一归入 `Qwen3.8-Flash`；本轮 `deepseek-flash` 作品归入 `DeepSeek V4.1 Flash`；`Qwen3.8 27B` 独立于 Flash。

## 已在线生效的归属

- 7 个现有 Qwen Flash 派生写法合并至 `2d5ba554-ca5f-46ca-abbf-c148747cf4bc`，覆盖 Next、RSQ/GSQ、量化后缀及包含 Flash 的 Swift 前缀。原始型号、量化、渠道、运行器和推理强度声明保留。该归名组是所有者指定的站内展示口径，不声称技术规格或模型调用已由平台验证。
- 2026-10-09 15:12 UTC 复核时，该组有 12 份公开作品、3 份草稿，跨 6 个已发布基准。执行期间，上传者自行编辑并发布了新作品；该变化有操作结束后的作者审计记录，不属于归名写入。
- 1 份本轮未注明版本的 DeepSeek 草稿追加管理归属更正至 V4.1 Flash。沿用此前确认要求，不将 `deepseek-flash` 设置为 V4.1 永久别名；未来未注明版本的提交仍待确认。
- 27B 的 4 份公开作品保持独立。未注明 Flash/27B 的 Swift-RSQ、泛称 Qwen、GPT-6 未注明变体、Space Bunny、Step 同名条目及 LongCat 等未获本轮明确归名确认的条目保持原状。

## 保留与验证

使用应用现有 ModelIdentityService，通过可信 SSH 临时维护进程执行；没有增加管理 API、签发令牌、修改权限或更新运行版本。先完整 MySQL 备份，再事务演练回滚，再正式事务提交。登记 revision 从 269 至 285；第一轮演练发现新增登记后停止，刷新影响范围后重试通过。

操作前后事务内核对作品原文/原始运行配置/状态/摘要、文件摘要、基准定义、投票、历史快照及账户角色保持。144 份作品记录和 3 个历史快照保留。未删除票据、补造分数、发布他人草稿或执行上传代码。

54 项公网接口复核通过，覆盖旧身份链接、获批别名自动解析、模型作品和基准结果、逐基准偏好榜与自动总榜、27B 独立归属、草稿未进入公开清单及未来 DeepSeek 无版本名称仍不解析到固定版本。当前有效身份 52 个、公开目录 48 个；榜单按现有 canonicalId 自动读取合并结果。前端、数据库 schema 和代码发布版本不变。

生产备份位于 `/opt/openbenchhub/shared/runtime/model-naming-20261009/before-20261009T150559Z.sql.gz`。操作 ID `c5fba937-268b-507b-a641-995779387437`；私有可复核证据在 `.runtime/model-naming-20261009/` 的 approved-plan、事务回执、after-audit、business-activity、public-api-checks 和 verification 文件。
