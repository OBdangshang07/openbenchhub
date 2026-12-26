# Kimi K3 前端完整优化 — 交付说明

对应任务书 `docs/KIMI_COMPREHENSIVE_BRIEF.md`。范围：`frontend/**` 与本文件；未改 Java / contracts / infra / 部署，未做任何生产写操作。工作树中用户既有改动均未覆盖或回滚（前端目录整体未被 Git 跟踪，本次全部为增量编辑/新增）。主题（宣纸/墨色/朱红/衬线、几何 logo、首页叙事、桌面风格、移动底部导航）全部保留；表单仍为最低必填。

## 签收修正（KIMI_COMPREHENSIVE_SIGNOFF，前端冻结前最后三项）

1. **/me 手机顺序**：拆出独立身份块（摘要+退出），`.me-id` / `.me-set-name` / `.me-set-pw` 为 `.me-settings` 下平级兄弟（修正签收轮表单仍嵌套在身份块内、order 不生效的问题），移动端顺序为 身份 → 常用功能入口 → 低频账号设置（显示名/修改密码）；手机卡片视觉顺序优先 作品/基准/基准集/通知（CSS order，桌面 DOM 顺序不变）；桌面 >900px 显式 grid 落位维持原两栏布局不变。
   **实测**（隔离 5186/18086，真实 Chromium）：390×844 下 me-id.bottom ≤ me-drawer.top、me-drawer.bottom ≤ me-set-name.top、显示名在修改密码之上；卡片视觉顺序 [基准集, 基准, 作品, 通知, …]；桌面 1280×900 下显示名在身份正下方同列、修改密码在右栏顶部对齐（报告与截图 `.runtime/comprehensive-polish-20260925/me-order/report.json` / `me-mobile.png` / `me-desktop.png`）。
2. **启动加载占位**：移除被否决的「衡」字图标，改用既有 favicon.svg 几何标记 + OpenBenchHub 字样，宣纸底色不变。
3. **恢复重试代次竞态**：`auth.restore()` 请求开始记下 sessionEpoch，200/401/其他错误三个分支仅在代次未变时写 user/clearSession/restoreError；retryRestore 后用户在登录页完成新登录时，旧 session 请求的迟到 200 不覆盖新账号、迟到 401 不误清新会话、迟到网络错误不留提示。store 级真实竞态测试 4 例（deferred Promise 控制在途请求）。

## 最终阻塞修复（KIMI_COMPREHENSIVE_FINAL_CHECK）

1. **手机管理长弹窗确认按钮不可达**：根因是 `.admin-dialog-overlay` 为 grid 且行轨 auto，小屏规则 `max-height:100%` 按不定尺寸解析被忽略（实测弹窗 1327px 溢出 844 视口）。修复 `BDialog`：小屏改用视口单位上限 `calc(100dvh - 24px - safe-area)`，弹窗 `min-height:0`，body `flex:1 1 auto; min-height:0; overflow-y:auto` 既有；标题/关闭/确认按钮均在视口内可达，不遮挡安全区/底栏。桌面规则未动。
   **实测**：`OBH_FIXTURE_PROFILE=polish python scripts/polish_admin_queue_check.py`（隔离 5186/18086，390×844 Chromium）原因该 bug 失败，现全绿：`{"queueDeepLink":true,"approveAndNextItem":true,"ownerNotification":true,"pageErrors":[]}`——工作台深链→弹窗审核→正常点击确认（非 force）→下一项→作者通知。
2. **初始会话恢复有界等待**：`auth.restore()` 给 `GET /auth/browser/session` 加 8 秒 AbortController 超时（实际取消请求，abort 后 fetch 以 AbortError 拒绝，无迟到覆盖）；`index.html` 增加宣纸/墨色主题静态加载提示（Vue 挂载即替换）；超时进入公共页面并显示可重试连接提示（App.vue「重试」按钮走 `retryRestore()`），不当成注销、不清 cookie、不重放写请求。cookie 恢复成功与登录守卫行为不变（单测覆盖）。
3. 复查新页面手机可达性：确认弹窗 foot 按钮、`/me`、`/me/notifications`、`/me/storage`、邮箱/找回页可见按钮在 `pointer:coarse` 下 min-height 44px（≥40px 达标）；新增表格均走既有卡片化，无横向溢出。

## 一、浏览器持久登录

- 新 API 走 `src/lib/api/pending.ts`（手工 DTO，**待契约核对**）：`POST /api/v1/auth/browser/login|register`、`GET /session`、`POST /logout`，返回 `{user, expiresAt}`；不保存 token 到 localStorage。
- `src/lib/client.ts`：所有请求 `credentials:'include'`；所有非 GET 请求自动带 `X-OBH-Browser:1`；无 Authorization 时由 HttpOnly cookie 鉴权。**会话代次（epoch）**：每次登录/清除递增，请求开始时快照，401 仅当代次未变才清除——在途旧请求的 401 不会误清刚登录的新 cookie 会话（XHR 上传同语义）。匿名重试使用 `credentials:'omit'` 真正匿名，不依赖服务端清 cookie。
- 退出可靠性：`logout/logoutAll` 仅在服务端确认（成功或确认 401）后才清本地状态并广播；网络故障抛错给调用方提示重试（App.vue/MeView 文案「退出未确认，请检查网络后重试，本机仍保持登录」），不伪称退出。
- `src/stores/auth.ts` 重写：`restore()` 启动恢复会话；`main.ts` 在 `app.use(router)` 前先完成恢复，路由守卫同时 `await auth.restore()`，刷新后不再误跳登录；401 清状态，**网络故障不伪称注销**（`restoreError` 提示条，App.vue 可关闭）；跨标签注销经 `BroadcastChannel('obh-auth')`，改密/找回重置成功亦广播。
- 旧 Bearer API（`src/lib/api/auth.ts`）原样保留供 CLI/Agent。
- 旧文案修正：`LoginView`「刷新页面后需要重新登录」→「此浏览器保持登录，退出后失效。」（不展示 HttpOnly cookie 等实现术语）；`MeView`、`AdminHomeView` 同步。
- 重定向保护：路由守卫写入 login query 前校验仅站内相对路径（拒绝 `//`、`\`）；`LoginView`/`RegisterView` 原有 `target()` 校验保留。
- token 不进跳转 query：`EmailConfirmView` 未登录时 redirect 为固定无 token 路径 `/account/email-confirm`，token 只存模块内存（SPA 登录往返有效，刷新即失并提示重新打开邮件链接）；绝不编码进 `query.redirect`（访问日志泄露风险），绝不写 localStorage/sessionStorage。

## 一之二、契约迁移（已生成契约核对完成）

`contracts/openapi.json` / `api-types.d.ts` 生成后，`src/lib/api/pending.ts` 已全部迁移到生成类型（保留文件名与导出签名，调用方零改动；`requestRaw` 保留备用但不再有消费方）。逐端点核对：browser login/register/session/logout、email/bind/confirm/DELETE、recovery capabilities/request/reset、assets/usage|manage|DELETE {id}、notifications 三端点、admin/workbench——字段与契约一致（含可选字段的类型修正：工作台 item.href/kind、Notice.id、Usage.usedBytes 等）。后台「统一待办接口尚未上线」假降级文案已移除，改为正常错误重试板。

## 一之三、邮箱 token 模块化（反馈 1）

`src/lib/email-token.ts`：模块级限时（30 分钟）内存保管，取用即清；EmailConfirmView 的 `<script setup>` 实例变量已移除（原实现离开登录页即丢）。SPA 往返有真实测试覆盖（见测试节）。

## 二、自动草稿（本地暂存）

- `src/lib/drafts.ts`：`useFormDraft(scope, snapshot, sources, {enabled})`；键 `obh:draft:{userId}:{scope}` 按用户+路由/实体隔离；600ms 防抖、内容未变不写、`savedAt` 时间戳、7 天过期（读取清理 + 每会话全量清扫）；`pagehide`/组件卸载前把防抖窗口内的最后输入落盘（事件监听随卸载移除）；写失败 toast 提醒一次、不阻塞编辑；快照 JSON 化，不存 File/密码/令牌，上传只存 assetId + 服务端文件名。
- 账号隔离：监听 `auth.user` 切换，取消旧账号未执行的防抖写入；且**调度时快照存储键**，账号/scope 在防抖窗口内变化则作废本次写入（异步监听竞态由键比对兜底，有单测覆盖）。
- 恢复未决不覆盖：pending 提示条未处理前暂停写入，新建页初始化不会覆盖旧缓存；`takePending` 只标记取出、保留磁盘条目，恢复内容经防抖重新落盘前刷新不丢；`clear()`（提交成功）后未决写入与卸载落盘均被抑制，直到再次编辑。
- 过期草稿硬阻断（Version/Suite）：服务端 `revision` 已前进的暂存**禁止直接恢复**，只能「查看旧内容」（只读 JSON 弹窗供人工迁移）或丢弃；新建页无服务端版本，不受此限。
- 接入四个表单，成功后清理：
  - `BenchmarkCreateView`（scope `new-benchmark` / `derive:{slug}`；快照 slug/number/spec）
  - `SubmitView`（`submit:{versionId}`；快照作答/run/题目答案/模型关联，**不含** idemKey 与 pendingBody，幂等重试流原样保留）
  - `VersionEditView`（`version-edit:{id}`）
  - `SuiteEditView`（`suite-edit:{id}` / `suite-new`；成员只存 `{versionId,weight}`，恢复时重新解析）
- 不覆盖较新服务端状态：VersionView/SuiteView 契约无更新时间字段，草稿记录服务端 `revision` 比对；已过期者禁止恢复（见上）。

## 三、上传

- `src/lib/upload.ts`：XMLHttpRequest 真实字节进度；100% 后状态机进入 `processing`，界面显示「服务器处理中…」；`cancel()` 取消按钮（`UploadCancelledError`，取消≠成功，仅 info 提示）；**反馈 9**：SubmitView 表单 fieldset 锁定不再包含上传中状态，上传期间取消按钮真实可点击，取消后文件输入框恢复可重选（真实 DOM 测试覆盖）；413 统一超限说明（≤20 MiB；ZIP ≤256 项、展开 ≤50 MiB）；429 读 Retry-After 秒数；网络错误 ApiError(0,'NETWORK')；失败保留表单；展示文件名以后端 `asset.filename` 为准。
- 上传附加保障：已中止的 `AbortSignal` 立即拒绝、绝不发送；`xhr.timeout` 5 分钟；结束时移除 signal 监听；401 走会话代次失效处理（不误清刚登录的新会话）；取消文案明示「服务器可能已收到部分或全部内容」，不承诺未收到。

## 四、存储管理

- API（pending.ts，待契约核对）：`GET /api/v1/assets/usage`、`GET /assets/manage?page&size`、`DELETE /assets/{id}`。
- 新视图 `src/views/me/StorageView.vue`（路由 `/me/storage`，需登录、noindex）：用量条（字节/份数双额度，≥90% 朱红警示）；分页表格含文件名/大小/占用/用途/时间/状态；`referenced` 显示「已引用」不给删除按钮；`deletable=false` 显示「暂不可删」；逐条 BDialog 确认删除，无批量默删；删除后刷新列表与用量。
- `MeView` 常用功能新增入口卡（通知/存储管理/邮箱设置）。

## 五、通知

- API（pending.ts）：`GET /api/v1/notifications`、`/unread-count`、`POST /{id}/read`、`/read-all`。
- `src/stores/notifications.ts`：仅登录后请求；未读角标 60 秒轮询且仅页面可见时（visibilitychange 恢复即刷新）；401 由 client 清会话，404/405（端点未上线）静默降级。
- App.vue 页头铃铛入口（朱红未读角标，99+ 截断）；新视图 `src/views/me/NotificationsView.vue`：分页列表、未读高亮、点击先标记已读再按站内 href 跳转（校验仅站内路径）、「全部已读」。

## 六、管理工作台

- API（pending.ts）：`GET /api/v1/admin/workbench`。
- `AdminHomeView`：顶部新增统一待办区——四个计数（待审版本/待审基准集/待审模型/未结举报）+ 最早 20 项待办（kind 中文标签、标题 RouterLink 至 href、时间）；404 时低调提示「接口尚未上线」，原有桌面导航完全保留。
- `src/views/admin/workbench-next.ts`（新）：`nextWorkbenchTodo(excludeId)` 操作完成后重读待办（服务端为准，不跳已处理），按 id 排除刚处理项。
- 下一项流程：`AdminContentView`（批准/驳回/撤回/隐藏/恢复后，页顶与详情弹窗内均出现「处理下一项：{title}」内联条，弹窗不关可连审）、`AdminSuiteReviewsView`（审核后）、`AdminReportsView`（仅 resolve 后——hide 不结案故不提供）；无剩余时显示「待办已清空」；均不自动跳转。`AdminReviewsView` 复用 AdminContentView 自动继承。权限控制与旧功能未动。

## 七、邮箱与找回

- API（pending.ts）：`GET /recovery/capabilities`（公开）、`GET /auth/email`、`POST /email/bind`、`POST /email/confirm`、`DELETE /email`、`POST /recovery/request`、`POST /recovery/reset`。
- 新视图：
  - `ResetPasswordView`（`/reset-password`）：无 token 为找回表单——capabilities `enabled:false` 时只显示未配置提示、**不提供假可用发送按钮**；提交永远显示通用成功消息；有 token（`#token=…`）为重置表单，校验 6 位/72 字节，成功后 `onPasswordReset()` 清会话并广播，跳登录。
  - `EmailConfirmView`（`/account/email-confirm`）：未登录给出去登录链接（`redirect=route.fullPath` 携带 hash，登录往返后 token 不丢）。
  - `me/EmailSettingsView`（`/me/email`，需登录）：显示/绑定/换绑/解绑（解绑需当前密码 + 危险确认）；未配置邮件服务时禁用绑定提交；说明「邮箱仅用于找回密码；注册不需要邮箱」。
- token 纪律：两个公开页均在挂载时从 hash 读 token 并立即 `history.replaceState` 抹掉 fragment，token 只存组件内存，绝不写持久存储。
- 注册流程未改（仍无需邮箱、密码 6 位）。

## 八、移动 Rankings 与详情优先级

- `RankingsView`（反馈 3）：移动端首屏紧凑化——长介绍折叠为「计分口径说明」`<details>`（桌面恒展开且隐藏开关，外观不变）；三个操作按钮合并紧凑一排；两个筛选两列网格；390×844 首屏可见首个模型卡片与综合分。
- `RankingBoard`：计分说明/样本单位移动端折叠（同一 details 模式，桌面不变）；卡片列表优先 名称/综合分/覆盖率/样本数，配置与分项折叠。
- `ModelDetailView`：六大区块包 `display:contents` 容器（桌面零变化），移动端按 头部→成绩→各基准成绩→作品→技术注记 重排；`BenchmarkDetailView`：scoped 移动样式重排证书内 操作区优先、MANIFEST/URL 注记殿后；**已发布作品列表（反馈 4）**：移动端每条只保留 对比勾选/模型（显式链接）/评测状态，作品 ID、来源（模型格已含）、分数占位、发布时间收起，详情页仍可查看，对比选择与桌面不受影响。
- `/me`（反馈 5）：移动端身份与退出操作优先显示，常用功能卡片紧凑两列殿后；桌面布局零变化（display:contents 包裹）。
- 触控与安全区：`pointer:coarse` 下 `summary` 44px；未新增 fixed 元素，沿用既有 `env(safe-area-inset-bottom)` 方案；桌面无回归（全部为媒体查询/`display:contents` 作用域内变更）。

## 九、SEO（客户端）

- `src/lib/seo.ts`：导航后更新 `document.title`（原规则保留）、`meta[name=description]`（路由 meta.description，缺省用站点默认）、`link[rel=canonical]`（origin+path，不含 query/hash）、私有页（requiresAuth/requiresAdmin/显式 noindex）写 `robots=noindex,nofollow`，公共页移除。`index.html` 增加默认 description。
- **详情页实际名称（反馈 7）**：`setDetailHead(title, description?)`——基准、模型、作品、基准集四个公共详情页在异步数据到达后用实际名称更新标题/描述；下一次导航由 `router.afterEach` 按路由 meta 重置，不留上一页元数据；router 守卫的通用标题只在数据到达前短暂生效，不会永久覆盖具体名称。
- 公共分享页服务端 head 由后端负责，前端不另做冲突方案；未伪造任何 OG/评分标记。

## 九之二、移动端通知入口（反馈 6、8）

- 底部主导航「我的」项增加朱红未读角标（99+ 截断、aria-label 可读）；桌面页头铃铛保留。
- 通知文案如实化：覆盖审核结果、人工评分与作品处理、账户与密码/角色变化；不承诺未实现的自动运行进度推送（`/me` 入口卡与通知页 lede 已同步）。

## 十、依赖检查

- `npm audit` 原报 esbuild ≤0.24.2（GHSA-67mh-4wv8-2f99，dev server）+ vite ≤6.4.2，1 high 1 moderate。
- 升级 `vite ^5.4.11 → ^6.4.3`、`@vitejs/plugin-vue ^5.2.1 → ^5.2.4`（peer 兼容 Vite 5/6，未动 Vue/主题）。
- 新增 dev 依赖 `vitest ^4.1.11`（3.x/4.1.10 及以下含 @vitest/mocker GHSA-82fw-gwwq-j7x9，故选已修复版本）与 `@vue/test-utils ^2` + `jsdom ^26`（组件 DOM 测试）；npm 10.9.3 arborist 对 vitest 4 peer 集有已知 bug，安装用 `--legacy-peer-deps` 完成；package-lock.json 已重新生成并提交。
- 验收：`npm audit` → **found 0 vulnerabilities**；`vue-tsc` / `vite build` / `vitest run` 均通过。

## 十一、边界测试（Vitest，可重复）

`npm test`（vitest run），`frontend/tests/unit/` 共 **34 例全绿**：
- `drafts.spec.ts`（10 例）：防抖落盘、flush 立即落盘、账号切换取消旧写入（含调度键快照竞态兜底）、账号隔离读取、过期清理、pending 未决不覆盖、takePending 后刷新不丢、discard、clear 抑制重写且再次编辑恢复、未登录不持久化。
- `client.spec.ts`（6 例）：非 GET 带 X-OBH-Browser、GET 不带、credentials:include；401 清会话且匿名重试 credentials:'omit'；代次竞态（旧请求 401 不误清新会话）；写请求不重试；无会话 401 不清。
- `upload.spec.ts`（7 例）：已中止 signal 不发送、cancel 取消语义、进度 100% 转 processing、401 代次未变清会话、代次已变不误清、413 统一超限文案、signal 监听结束后移除。
- `submit-upload.dom.spec.ts`（1 例，jsdom 真实 DOM）：SubmitView 上传中取消按钮不被禁用、点击取消后输入框恢复且可再次选择文件重试。
- `email-confirm.dom.spec.ts`（2 例，jsdom SPA 往返）：email-token 取用即清/过期失效；未登录 redirect 为固定无 token 路径、登录返回后自动用内存 token 完成确认。
- `auth-restore.spec.ts`（8 例）：恢复成功/401 清状态、8s 超时中止且保留既有状态不伪称注销（验证 AbortSignal 实际传入）、retryRestore 重试成功；代次竞态 4 例——在途恢复期间完成新登录时，旧 200 不覆盖新账号、旧 401 不清新会话、旧网络错误不留提示、代次未变的正常 401 仍清状态。

## 实际验证

- `npx vue-tsc --noEmit -p tsconfig.json`：**通过，0 错误**。
- `npx vite build`：**通过**（15.9s，产物正常分包）。
- `npm test`（vitest）：**34/34 通过**（6 个文件，含 jsdom 真实 DOM 组件测试、有界恢复与代次竞态测试）。
- `npm audit`：**0 漏洞**。
- 真实浏览器复现脚本 `polish_admin_queue_check.py`（隔离环境）：**通过**（见上节）。
- **隔离测试后端联调**（http://localhost:18086，Origin http://localhost:5186，curl 实测）：
  - `POST /auth/browser/register`、`/login` → 200，返回 `{user, expiresAt}` 并 `Set-Cookie: obh_session=…; HttpOnly; SameSite=Lax; Max-Age=604800`；
  - `GET /auth/browser/session` 带 cookie → 200 同结构；logout → 204，此后 session → 401；
  - 非 GET 无 `X-OBH-Browser` 头 → 403（CSRF 标记生效）；无 Origin/非法 Origin → BROWSER_ORIGIN_DENIED / CORS 拒绝；
  - `GET /assets/usage` → `{usedBytes,limitBytes,assetCount,limitCount}`；`/assets/manage` 与 `/notifications` → Page 结构；`/notifications/unread-count` → `{count}`；`/auth/email` → `{email:null}`；`/recovery/capabilities` → `{enabled:false}`（未配置邮件，前端据此禁用发送按钮）——**手工 DTO 与后端实际字段逐一相符**；
  - Vite dev（5186，`OBH_API_TARGET=http://localhost:18086`）代理 `/api` 实测可达。
- 未运行：`frontend/tests/browser_review.py` 浏览器回归；admin workbench 需 ADMIN 账号，仅验证了匿名 403 边界，未验证 200 载荷。

## 限制与待办（不伪造已测/已上线）

1. `src/lib/api/pending.ts` 已迁移到生成契约类型，与后端实测字段一致；后续契约再演进时直接随生成文件更新。
2. 草稿「不恢复覆盖较新服务器草稿」以服务端 `revision` 比较实现（契约无更新时间字段）；若契约补充 updatedAt 可改为时间比较。
3. 工作台 kind 中文标签按 VERSION/SUITE/MODEL/REPORT 约定，未知 kind 原样展示；`pendingModels` 深链同时兼容 `/admin/model-identities` 与 `/admin/models` 两种落点。
4. Codex整体验收已使用隔离管理员完成工作台200、深链、审核、下一项及作者通知；见 COMPREHENSIVE_POLISH_REPORT.md，替代前文早期未联调记录。
5. 移动端视觉改动（反馈 3/4/5）经 typecheck/build 验证与既有移动 CSS 约定实现；真机/Chromium 回归由 Codex 全站回归覆盖。
