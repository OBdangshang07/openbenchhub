# 上传者显示名与基准讨论（2026-10-05）

本轮主源码已同步到 `G:/projects/openbenchhub`，已完成真实 Java 21/MySQL、契约、前端与浏览器验收。最初的可写副本和改动包仅是权限恢复前的工作快照，后续维护以 G 盘项目为准。生产发布状态及回执以 `SERVER_DEPLOYMENT.md` 为准。

## 页面行为

- 基准库卡片、基准详情显示基准创建者的当前显示名；作品列表、作品详情显示作品上传者的当前显示名。名称为空时显示“用户”，不使用账号 ID 或登录名作为后备。
- 基准详情增加“讨论”页签，分享地址为 `/b/{slug}?tab=discussion`；固定版本也支持 `/b/{slug}/v/{number}?tab=discussion`。浏览器返回详情及版本切换保留所选页签，小屏自动把当前页签移到可见区域，不改变页面的垂直位置。
- 同一基准各发布版本共用讨论区。评论可标记发布时对应的版本；作者标记“基准上传者”。游客可阅读，登录后可发表评论或回复，登录成功返回讨论页。
- 评论为 1–2000 个 UTF-16 字符的纯文本，支持换行与普通 emoji。前端以文本插值显示，不解释 HTML。列表最新优先，每页 20 条；页签切换保留尚未发送的输入。
- 发帖失败保留正文；相同内容重试复用幂等键，避免网络超时造成重复评论。切换基准或账号会丢弃旧请求的迟到结果。
- 作者及管理员可删除评论，需确认。删除为软删除：公开响应和回复引用不返回删除的正文，列表保留“此评论已删除”占位及已有回复。记录数包含删除占位。
- 当前仍有已发布版本且未下架的基准才可读取和发帖；没有任何已发布版本的草稿、已全部撤回或整体下架的基准不公开讨论。新讨论接口不扩展 Agent 授权范围。

显示名是当前账号的公开署名，不是模型身份核验或作品原作者证明。基准的上传者取基准创建者，不替换任务定义里的版权署名字段。

## API 与数据库

`BenchmarkService.VersionView`、`BenchmarkService.Card`、`SubmissionService.View` 新增 `uploaderDisplayName: string`。不把该字段写进发布 Manifest、封存作品或匿名对比对象，用户改显示名不会改变这些冻结数据的摘要。

| API | 行为 |
| --- | --- |
| `GET /api/v1/benchmarks/{slug}/discussions?page=0&size=20` | 游客可读。返回分页，大小 1–100、页码 0–10000；`Cache-Control: no-store` 避免缓存个人删除权限及旧正文。 |
| `POST /api/v1/benchmarks/{slug}/discussions` | 普通已登录会话，必传 `Idempotency-Key`。输入 `body`，可选 `versionId`、`replyToId`。对应版本和回复必须属于同一基准，回复目标必须可见。返回 201。 |
| `DELETE /api/v1/discussions/{id}` | 作者或管理员删除，返回 204。重复删除不产生额外操作。 |

评论公开字段：`id, authorDisplayName, benchmarkUploader, body?, status, createdAt, versionNumber?, reply?, canDelete`。不返回作者账号 ID、登录名、管理备注。回复引用提供显示名和最多 160 个 Unicode 码点的正文摘要；被删除时只保留删除标记。

每个用户每个 15 分钟窗口最多发帖 20 次、删除 60 次。事务内幂等回放不重复计数或写入审计；同键不同内容返回 409。评论发布和删除分别记录 `DISCUSSION_POSTED` 与 `DISCUSSION_DELETED`。

Flyway `V16__benchmark_discussions.sql` 新增 `benchmark_comments`，使用独立表、外键、状态约束和分页索引，不修改既有作品、版本或选票。删除正文仍保留于数据库中供审计；不在公开列表或引用中返回。

## 实际验证

| 检查 | 结果 |
| --- | --- |
| 前端 Vue/TypeScript 类型检查 | PASS |
| 前端全量 Vitest（含新增讨论区与详情路由回归 10 项） | 117/117 PASS |
| Vite 生产构建 | PASS |
| 后端 Java 21 编译、打包 | PASS；Docker 中使用 Java 21。 |
| 真实 MySQL/S3 全量验收 | 133/133 PASS，含新增讨论 6 项；独立 MySQL 8.4 已应用 V16。 |
| 运行服务导出 OpenAPI 并独立核对一致性 | PASS；`ci_contract_check.py`。 |
| 实际浏览器 | 1280/390/320px 评论、回复、删除、文本安全、显示名、返回链接及匿名保护通过；零页面错误。 |
| 原项目同步 | 完成，替换前源码已备份。 |
| 生产部署 | 见 SERVER_DEPLOYMENT.md 发布回执。 |

前端与浏览器使用既有依赖和浏览器缓存。真实写入只发生在独立 test-db 的合成账户、基准、作品和评论中；没有向生产发布合成数据。

`contracts/openapi.json` 已从本轮 Java 21 构建、运行于隔离 MySQL 的服务导出，`api-types.d.ts` 使用 `openapi-typescript 7.13.0` 生成。随后独立启动同一构建，通过 `scripts/ci_contract_check.py` 验证契约一致；不再使用临时手工增量作为验收契约。

详情页面只监听实际的 slug/版本参数变化。切页签仅更新查询参数，保持讨论组件和未发送正文；同一账号显示名刷新也不当成账号切换。真实详情页面的这条行为已补单测及实际浏览器验证。

## 验证与运维记录

验证说明见 [AUTHOR_DISCUSSIONS_VERIFICATION.md](AUTHOR_DISCUSSIONS_VERIFICATION.md)。完整日志及隔离环境截图位于 `.runtime/author-discussions-20261005/`，不进入源码归档。

已按现有源码包摘要绑定、服务器构建、全量备份、切换与健康检查流程上线 `release-20261005T105509Z`；新增评论表通过 Flyway V16 创建。322 张已有封存投票及 162 条内容摘要保持一致，18 个公开基准、63 份作品的显示名和讨论接口巡检通过。公网讨论/作品5组专项和公共页面18组只读检查通过，没有生产测试写入。部署详情见 [SERVER_DEPLOYMENT.md](SERVER_DEPLOYMENT.md)。

Playground、草稿私有预览、主题重设计均不属于本轮改动。
