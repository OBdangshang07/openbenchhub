# Kimi K3 前端完整优化任务

直接实施，不停留计划。仅拥有 frontend/** 与 docs/KIMI_COMPREHENSIVE_DELIVERY.md；不要改 Java、contracts、infra 或部署，也不要使用生产写操作。当前工作树含大量用户既有改动，不得覆盖或回滚。

保持宣纸/墨色/朱红/衬线主题、几何 logo、首页叙事、桌面风格、移动底部导航。所有表单继续最低必填。Codex 并行实现后端并生成契约，生成前新增 API 可集中写手工 DTO 模块并注明待契约核对，不可改生成文件。全部实现并运行 typecheck/build，交付说明实际测试与限制。

## 需要完成的全部功能

- 浏览器持久登录：不保存 token 到 localStorage。新 API POST /api/v1/auth/browser/login {login,password}、register {login,password,displayName?} 返回 {user:Actor,expiresAt:string}；GET /session 同结构；POST /logout 清 cookie。credentials:include，所有非 GET 请求 X-OBH-Browser:1；无 Authorization 时使用 HttpOnly cookie。启动时恢复会话，在 router guards 前等待恢复完成；401 清状态，网络故障不伪称注销。旧 Bearer API 保留供 CLI；修正刷新失效的旧文案。保护重定向目标。跨标签注销可 BroadcastChannel。
- 自动草稿：新建基准、提交作品、编辑版本、编辑基准集，按 userId+路由/实体隔离；防抖、时间戳、过期清理、明确恢复/丢弃，设备暂存不能声称服务端保存；上传只存 assetId，不存 File/密码/令牌；已成功提交/发布后清理，不恢复覆盖较新服务器草稿。存储失败可见但不阻止编辑。
- uploads: 中文展示文件名通过后端；XMLHttpRequest 实际字节进度（100% 后显示服务器处理）、取消按钮、失败保留表单、413/429/网络错误说明。凭据和 X-OBH-Browser 同 fetch。避免误把取消当上传成功。覆盖所有上传入口。
- 存储管理：GET /api/v1/assets/usage -> {usedBytes,limitBytes,assetCount,limitCount}；GET /api/v1/assets/manage?page=0&size=20 -> Page<{id,filename,sizeBytes,storageBytes,purpose,createdAt,referenced,deletable}>；DELETE /api/v1/assets/{id} 204，仅当前用户未引用且超过1小时的资产可删。显示已引用不能删，确认删除，不批量默删。
- 通知：GET /api/v1/notifications?page&size -> Page<{id,title,message,href,createdAt,readAt:string|null}>；GET /unread-count -> {count:number}；POST /{id}/read 与 /read-all；只登录后请求，入口+未读数+列表+跳转。无需高频轮询（可60秒且可见时）。
- 管理工作台 GET /api/v1/admin/workbench -> {pendingVersions,pendingSuites,pendingModels,openReports,items:[{id,kind,title,href,createdAt}]}；items 最早20项。统一待办导航，在内容审核页操作完成后可下一项（重读待办，不跳已处理）。保留权限控制与旧功能。
- 邮箱和找回：GET /api/v1/auth/recovery/capabilities -> {enabled:boolean} 公开。GET /api/v1/auth/email -> {email:string|null}；POST /email/bind {email,currentPassword}；POST /email/confirm {token}；DELETE /email {currentPassword}；POST /recovery/request {login} 公开始终通用成功消息；POST /recovery/reset {token,newPassword} 公开。验证/重置 token 来自 /account/email-confirm#token=... 和 /reset-password#token=...，尽早移除 fragment，绝不写持久存储。未配置时不提供假可用发送按钮。注册仍无需邮箱、密码6位。成功重置清会话。
- 移动 Rankings：每个模型优先名称、分数、覆盖率、样本数，配置等展开，桌面表格保留；模型详情与基准详情任务/运行/提交优先，技术摘要折叠，触控与安全区。
- 页面 title/description/canonical 客户端导航更新，私有页 noindex。后端会提供服务端公开分享 head（不要另做与服务端冲突方案）；不伪造 OG 评分。
- 依赖检查：npm audit，评估并升级兼容的 Vite/plugin-vue 以消除已知旧版漏洞，不强制大改 Vue/主题；提交锁文件与实际验收。

后端如需变更约定会补充本文件。整个范围要完成，可分多步。写最终交付与遗漏，不要伪造已测或已上线。
