# 首页墨迹图标轮播停住修复

日期：2026-09-27。用户反馈图形偶尔不再自动切换，只能点击，点击后再次停住。

## 原因与改动

初版把每次点击同时解释为“下一张”和“永久关闭自动轮播”。组件和引擎都置 `playing=false`，单次成形完成便结束RAF；页面没有恢复播放按钮，用户会认为动画卡死。实际浏览器复现：点击Claude后等待9秒，仍是Claude，`data-playing=false`。另外，系统减少动态效果由开启改回关闭后，组件仍继承暂停状态，不能自动恢复。

现在点击只切换目标并重置当前图标的周期，保留自动轮播状态；动画成形后继续缓慢轮播四种图形。系统减少动态效果时维持静态且仍可点击，关闭该偏好后从当前图标重新启动动态轮播。离屏/隐藏仍暂停以减少消耗，返回继续；路由卸载清理原有资源。主题、布局、图标、粒子数量和点击区样式未变，没有增加按钮。

## 验证与发布

本地前端101项、真实MySQL首页相关2项通过，类型检查及生产构建通过。Headless Edge与WebKit触屏均验证点击后至少五次连续自动切换、快速连点、离屏返回、visibility事件暂停恢复、动态偏好恢复、SPA卸载再进入；桌面1280/1024px与手机390/320px无整页横向溢出，没有新增按钮，零页面错误或业务写请求。没有使用Computer Use。

私有证据目录 `.runtime/ink-autoplay-fix-20260927/`：`reproduction.json`、`frontend-tests.log`、`frontend-build.log`、`backend-tests.log`、`local-edge.json`、`local-webkit.json`。本次无后端、契约或数据库修改。

已发布 `release-20260927T013030Z`，健康 UP、数据库 V13。发布包494个文件，SHA256 `a8f419e29840e72763b3025c3e294d876197e4e5c06af1fa9a720d5afc543eec`。上线前完整备份 `/opt/openbenchhub/shared/runtime/backups/20260927T013231Z-49ce1d`，保留上一版 `20260926T222940Z`。

43条已有内容摘要、70张已有封存票摘要逐条一致；未创建生产测试数据，排名与发布规则保留。公网Edge复验点击后的五次连续自动切换、快速连点、离屏与visibility恢复、动态偏好恢复、SPA返回以及1280/1024/390/320px布局全部通过，零页面脚本错误、5xx或业务写请求。证据为 `live-edge.json`、`server-activate.log`、`server-postflight.log`；实际截图在 `previews/live-edge-*.png`。发布回执在上线后补录本地文档，不原地修改已校验的归档。
