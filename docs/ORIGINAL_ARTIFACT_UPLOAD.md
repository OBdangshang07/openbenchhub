# 原始产物上传与静态预览兼容性

2026-09-29。本轮由 Codex 维护前后端，保留主题。下面覆盖 ZIP_UPLOAD_DIAGNOSIS.md 中的旧限制描述。

## 上传体验

- HTML/HTM 单文件和原始 ZIP 可以直接上传。ZIP 保留原始字节、目录、源码、README、启动脚本等，不因附带非网页文件拒绝整包。
- 识别共同外层目录，优先寻找 dist/build/docs/out/public 的 index.html（或 htm），其次项目根入口、唯一嵌套入口、唯一其他 HTML。
- 多个同优先级入口返回 CHOOSE_ENTRY，网页提供入口选择；选择后复用用户已选的原始 File 发起新上传，不要求用户解压重打包。旧资产和已封存作品不会被修改。
- 支持中文和普通空格路径。继续拒绝路径穿越、绝对路径、控制/特殊路径字符、保留名称、大小写或 Unicode 规范化冲突。仍限单文件 50 MiB、ZIP 256 项、展开 50 MiB，以及账号存储额度。
- 预览 URL 自动跳转到原目录内的入口，保留相对资源路径。STATIC_SITE 的默认 index.html 要求映射为所选入口，其他 requiredFiles 相对于入口所在目录校验。

## API 与存储

`POST /api/v1/assets` multipart 新增可选 `entrypoint`。AssetView 新增：

```json
{"preview":{"status":"READY","entrypoint":"project/docs/index.html","message":"已识别网页入口，原始文件完整保留。","candidates":["project/docs/index.html"]}}
```

状态为 READY / CHOOSE_ENTRY / NEEDS_BUILD / NO_ENTRY，entrypoint 可空。省略入口时保留旧幂等请求摘要；显式选择入口参与幂等校验。选择不同入口应换幂等键。只有 READY 可作为 STATIC_SITE 提交；FILES 类型仍可提交原始源码。

识别结果保存在资产目录的 preview-v1.json，和原始 blob、expanded 分开，随 S3 镜像恢复。旧资产继续使用其原 index.html 入口，不回写已封存内容。契约从新运行服务重新生成，无数据库迁移。

## 预览运行范围

保持独立预览域、iframe 与 CSP 的 sandbox allow-scripts，未加入 allow-same-origin。预览代理继续清除 Cookie/Authorization，隐藏 Set-Cookie。

允许 Blob Web Worker；公共库脚本/样式来源限 cdnjs.cloudflare.com、cdn.jsdelivr.net、unpkg.com；字体允许 fonts.googleapis.com / fonts.gstatic.com。fetch/XHR 的 connect-src 限当前作品公开预览路径，以支持作品自身的 JSON 等数据。frame/object/form/base 继续禁止。策略标头为 X-OBH-Preview-Policy: static-v2。CDN 依赖仍受访问者网络可达性影响。

预览只提供允许的网页资源类型；.ps1、隐藏目录/文件和 node_modules 不通过预览路由提供。原始 ZIP 下载继续完整保留所有文件。服务端只做文件检查，不安装依赖或执行上传的脚本。

这不是任意框架源码的自动构建服务。没有 HTML 或直接引用需编译的 TS/TSX/JSX 等源码时，显示需要提供构建后的网页；检测是入口识别，不承诺静态分析能发现每一种运行依赖。运行所需文件缺失、根绝对路径、其他 CDN、外部 API、服务器端应用或 unsupported 浏览器功能仍需作者提供兼容网页产物。

## 已确认问题与验证

- 已上传的 Sonnet 维港依赖 5 个 Blob Workers，旧 worker-src 'none' 导致停在 Building terrain 0/25。
- 已上传的 Opus 维港依赖 cdnjs Three.js r128，旧 script-src 拦截库导致 THREE is not defined。
- 未修改两份作品代码、原始包、成绩或投票；修复预览服务策略。
- 真实 MySQL 注册/存储回归 17 项、S3 1 项通过；S3 测试补充跨节点入口元数据恢复后单独重跑通过。前端 107 项通过，后续上传状态修正的 4 项定向测试通过，类型检查和生产构建通过。
- 使用 Opus 源目录全部 8 个文件（包括 serve.ps1）打包，以及用户原始 Sonnet ZIP，隔离 API 实际上传、发布和摘要核验成功。Sonnet 自动选中原项目 docs/index.html。
- 使用生产 Nginx 模板与新后端的实际响应（无浏览器头覆盖），Edge 1280×900 / 390×844 验证两份场景渲染、加载遮罩消失和控件可操作，零作品脚本错误。中文目录/JSON、Blob Worker、Cookie/父页面隔离、CSP 阻断主站/外部 POST、私有文件 404 均验证通过。
- 所有新增测试数据仅在 openbenchhub_polish_20260925 隔离数据库，未向生产创建基准、作品或票。
- 真实浏览器上传表单完成原始 Sonnet 自动识别及中文多入口 ZIP 选择，使用实际接口响应，手机布局无整页溢出；upload-browser.json 和 upload-*.png 留存证据。新建基准与提交页的“必须包含根目录 index.html”相关文案同步改为自动入口说明。

私有证据：`.runtime/artifact-preview-20260929/` 的 backend-tests.log、package.log、frontend-tests.log、frontend-build.log、original-api.json、original-browser.json 及 original-*.png。生产上线回执在发布后追加，不能用诊断头覆盖截图冒充线上已修复。

## 已上线与公网验收

已上线 `release-20260928T225415Z`，源包 SHA256 `ed91976d411b6786403e6b51711126c297d2d44ec7e367a3f466501613b173dd`，498 个清单文件核验通过。新备份 `/opt/openbenchhub/shared/runtime/backups/20260928T225615Z-b54ad8`；服务健康 UP，数据库保持 V13。51 条既有不可变摘要及70张既有封存票逐条一致，排名政策未变。

公网使用服务器真实响应、无浏览器 CSP 覆盖，实际打开用户已有 Sonnet `169918d1-f689-4ae5-9690-e9388698f36a` 和 Opus `384ee88c-baec-4364-a4d4-7bf3128bd1b5`：两份作品在1280×900、390×844均能加载场景，加载遮罩消失，桌面控件可操作，零页面脚本错误、失败请求或生产写请求。两份生产原包重新下载并核对摘要一致。线上新上传组件实际发布的JS已核对含原始ZIP说明和入口选择。无需重新上传旧作品。

私有回执：server-activate.log、server-postflight.log、live-verification.json、live-frontend.json、live-sonnet/opus-desktop/mobile.png。公网脚本初次用可见统计文本判断手机就绪，因作品自身在窄屏隐藏该统计区而误判；修正为检查实际加载层关闭与已有场景统计后重跑全部4组通过，没有放宽服务端策略或修改作品。回执发布后追加于本地文档，不原地修改发布归档。
