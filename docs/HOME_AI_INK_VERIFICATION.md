# 首页 AI 图标墨迹聚形实现与验证

日期：2026-09-27。按用户批准的计划实施，并按后续指示移除图标下方的所有按钮，改为点击图形切换。此次由 Codex 直接负责前端。

## 初版交互（轮播策略已被后续修复取代）

2026-09-27后续修复：点击后继续自动轮播，关闭“减少动态效果”后恢复播放。现行行为与最新回执见 [HOME_AI_INK_AUTOPLAY_FIX.md](HOME_AI_INK_AUTOPLAY_FIX.md)。下列初版验收结果保留为历史记录。

首页首屏右侧依次展示 GPT、Claude、Gemini、Grok 的墨粒图形。初次自动缓慢轮播，点击图形切到下一个图标并停止自动轮播；继续点击逐个切换。图形区本身是具有可访问名称的原生按钮，支持键盘 Enter/Space 和焦点样式；图形下只有名称与“点击图形切换”的文字提示。既有页头标识、主题、业务入口与后续首页内容保留。

动画使用 Vue + 原生 Canvas 2D，沿用用户参考工程的流场/吸引/短线拖尾思路，改为本地 SVG alpha 采样。新增引擎动态加载，桌面2400、手机1000粒子，DPR最高1.75；模拟采用固定1/60秒步长及有限追赶，绘制上限桌面60/手机30Hz。速度为实现上限而非实际设备帧率保证。旧首屏WebGL墨滴不再同时运行。透明画布保留本站纸纹，没有异色矩形底。

图标来自 LobeHub `lobe-icons` 的固定版本 `329f378cbd1a88f45b60cd096b9111ce16f3ea39`，源SVG字节未改写；`frontend/public/brand/ai/sources.json` 记录下载地址与SHA256，旁边保留MIT许可。它们是四个品牌/模型家族的图形展示，不表达特定版本排名或合作关系。

手动切换只运行一次成形过程后停止RAF；滚出首屏/后台暂停，返回恢复。减少动态效果或Canvas不可用时使用静态SVG且仍可点击。窗口改变时重排目标，重用图形采样与粒子池；异步加载取消、偏好变化和路由卸载均清理监听、观察器、RAF及图像请求。修复了在静态模式切回动态但保持暂停时，图形采样晚于定位导致随机墨粒不成形的问题。

## 已完成的本地验证

- 前端11个文件共100项测试通过；新增5项覆盖单一图形入口、手动切换、减少动态效果、加载失败及异步卸载/偏好竞态。
- TypeScript类型检查及生产构建通过。新增引擎独立异步块，无新增npm依赖。
- `docker compose --profile test run --rm verify mvn -o -B -Dtest=PublicPageIntegrationTest test`：真实MySQL相关2项通过，0失败/错误/跳过。本次未变更后端和生成契约，无需再次运行上一轮Java全量测试。
- Headless Edge：自动切换、四个轮廓、Enter操作、选择后停止绘制、窗口变化、离屏/后台恢复、动态偏好切换、暂停加载后的墨粒位置、三次SPA进出与Canvas失效后备均通过。没有往已卸载画布继续绘制。
- 布局覆盖1920×1080、1280×960、1024×768、390×844、320×844；无文字/图形重叠和整页横向溢出。WebKit触屏390/320/1024px及静态后备检查通过。零页面脚本错误。
- 本机Headless Edge一组99次绘制间隔的中位数约20.8ms；这是当前机器的观察值，不代表手机真机性能或恒定60fps承诺。
- 实际浏览器录屏 `previews/home-ai-ink-preview.mp4`，未通过另一个动画工程重做预览。图形的朱砂边框仅在键盘焦点时出现，鼠标操作的截图无框。

私有证据目录 `.runtime/home-ai-ink-20260927/`：frontend-tests.log、frontend-build.log、backend-tests.log、browser-verification.json、webkit-verification.json，以及previews截图和实录。测试未向生产提交账号、作品、选票等业务数据。

## 发布

已上线 `release-20260926T222940Z`，服务健康 UP、数据库 V13。本次仅前端及文档变化，原后端、数据库结构与排行政策保留。

- 发布包493个源文件，SHA256 `9b922af715f5aa15b5dc98852c7bd2d8440ce59dd712798e7aa87e566a8df37c`；上线前新备份 `/opt/openbenchhub/shared/runtime/backups/20260926T223420Z-9f84e1`。
- 43条已有版本/作品/文件摘要和70张已有封存票摘要逐条一致；没有创建生产测试票或改写发布内容。
- 公网无登录浏览器验证四份SVG与本地固定资产SHA256一致，四种图形均能点击切换，图形下方无按钮，手动切换后停止轮播。
- 公网1280×960、1024×768、390×844、320×844布局与减少动态效果后备通过。零页面脚本错误、5xx响应及业务写请求。检查过程未使用Computer Use。
- 私有发布证据：`server-prepare.log`、`vote-snapshot.log`、`server-activate.log`、`server-postflight.log`、`live-browser-verification.json`；公网实际截图见 `previews/live-home-1280.png`、`live-home-1024.png`、`live-home-390.png`、`live-graphic-390.png`、`live-graphic-320.png`。

完整发布记录见 [SERVER_DEPLOYMENT.md](SERVER_DEPLOYMENT.md)。此发布回执在激活和公网验证后写入本地文档，已校验的发布包不做原地修改。
