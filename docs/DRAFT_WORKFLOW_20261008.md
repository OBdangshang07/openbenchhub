# 草稿检查、模型作品入口与 Agent 推理强度确认

## 用户流程

Agent 或网页提交后默认保存私有草稿。在“我的作品”点击“预览 / 编辑草稿”，检查服务器上的实际文件，可全屏查看或选择桌面、宽屏、手机视口。多个 HTML 入口可以分别试览；选择并保存后才作为发布入口。编辑推理强度、其他运行信息、正文或附件后，先保存再发布。发布确认展示基准、固定版本、模型、推理强度和入口；发布后不可覆盖。草稿可删除，已发布作品不可通过此接口删除。

图片集沿用分片上传组件，可预览、修改运行信息或替换图片集。普通附件替换后须保存，才能预览这份草稿的新内容。替换前的旧文件如仍被其他作品引用会保留；未引用的旧附件可通过既有资产管理清理。删除草稿会解除该草稿的附件引用，只有无其他作品或基准引用的文件才进入异步清理。

模型页顶部提供“查看作品（N 份）”。各基准结果一份作品直达详情，多份作品进入当前模型的该基准筛选列表。列表显示基准标题、版本、领域、上传者、发布时间、声明模型、推理强度；支持领域、固定基准版本、运行配置筛选与分页。无评分或未达榜单门槛的公开作品仍可见。入口经过正常作品详情，保留来源暴露记录与匿名对比规则。列表不批量加载网页或 3D iframe。

## API 与安全边界

- `PUT /api/v1/submissions/{id}`：完整替换可编辑草稿字段，携带当前 `revision`、`run` 和文本或附件；`previewEntrypoint`、`modelIdentityId` 选填。旧 revision 返回 409。作者或普通管理员可操作；Agent 需要 `submissions:write`。
- `DELETE /api/v1/submissions/{id}`：只删除草稿。保留 DELETED 墓碑和原创建请求摘要，防止旧幂等键复活；个人列表排除墓碑，详情不可读。附件引用同步解除，共享文件保留。
- `POST /api/v1/submissions/{id}/preview-session`：认证后创建 20 分钟私有预览，可传 `entrypoint` 试览候选。返回 `previewUrl`、`expiresAt`、`entrypoint`。网页预览能力 URL 不进入公共详情或模型 API；正文草稿无需请求此接口。
- `/drafts/{256-bit random token}/site/…`：独立预览域名通过部署密钥代理。数据库只存 token 摘要、草稿 ID、revision、入口、到期时间；过期、更新、发布、删除使能力失效。预览 nginx 禁止能力路径访问日志，清除 Cookie/Authorization，不缓存。
- 预览沿用 `sandbox allow-scripts`，不加入 `allow-same-origin`；沿用 static-v3 根路径适配、路径校验和私有目录过滤。短时链接本身授予当前草稿文件的读取能力，因此界面明确提示不要分享。
- 网页入口保存在 `submissions.preview_entrypoint`，不会修改共享资产识别信息或原始上传字节。新封存内容只有显式选择入口时才在内容摘要加入 `previewEntrypoint`；旧 null 入口的封存算法和已封存内容保持。
- 模型 artifacts API 新增 `benchmarkTitle`、`benchmarkSlug`、`benchmarkVersion`、`category`、`uploaderDisplayName`、`sealedAt`、`reasoningEffort`，支持 category 筛选。results 新增 `artifactCount`、`firstArtifactId`；列表使用批量查询和真实公开状态，不以评分资格过滤作品。
- 新字段及接口见再生的 `contracts/openapi.json` / `contracts/api-types.d.ts`；数据库迁移 V18。

## Agent 与 CLI 0.6.0

全站 `/agent.md`、每个固定版本的 `agent.md` 和 CLI 文档要求：上传作品前，如果用户尚未说明真实推理强度，先询问；已说明不重复问，批次逐作品或明确模型组确认，不能按模型名推断 Max/Xhigh。用户可以明确回答“不清楚”。

`obh submit result.json --api <origin> --reasoning-effort <actual setting>` 记录真实档位；明确未知用 `--reasoning-unknown`。非交互式缺少档位和未知确认时，报 `REASONING_CONFIRMATION_REQUIRED` 并在上传文件前退出；交互终端直接询问。回执保存确认，断点重试不重复提问，并展示实际档位或 unknown。默认仍私有草稿，`--publish` 沿用单独发布权限。

后端 `reasoningEffort` 保持选填，旧客户端兼容。此流程约束官方 CLI 和给 Agent 的操作说明，不能证明第三方客户端确实询问过用户，不能证明模型运行来源。

## 验证证据

在真实隔离 MySQL 中验证访问权限、scope、过期、根路径资源、修改/删除/发布失效、旧 revision、候选入口、共享文件、封存不可改、旧摘要兼容和模型作品信息。Python Playwright 通过实际前端、API 和 nginx 检查保存、发布、删除、附件替换、全屏/手机视口及模型作品筛选；CLI 实际非交互式检查缺确认无上传、未知确认和断点重试。所有开发样本均标注“隔离验收”，未写入生产。

私有可复核证据位于 `.runtime/submission-workflow-20261008/`；最终测试与部署状态记入 IMPLEMENTATION_STATUS.md 和 SERVER_DEPLOYMENT.md。
