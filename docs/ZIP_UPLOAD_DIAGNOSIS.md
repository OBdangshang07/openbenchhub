# ZIP 上传拒绝提示修复

日期：2026-09-29。用户截图显示 INVALID_REQUEST 的笼统提示，requestId 为 `d2114ff3-462b-478f-b179-7d7c6d3ef9dc`。压缩包位于用户的远程桌面，未取得实际文件，因此不能断言此次命中了哪条校验。

> 2026-09-29 后续：本次诊断之后已实现原始 ZIP 自动入口识别与预览兼容性修复；最新行为见 [ORIGINAL_ARTIFACT_UPLOAD.md](ORIGINAL_ARTIFACT_UPLOAD.md)。下文的根目录、扩展名和 ASCII 限制属于旧版本记录。

## 后续：已取得源目录并复现拒绝原因

用户随后提供源文件夹，实际路径为 `D:/AI_project/Opus5.5/vh`。目录含8个文件：index.html、6份被该页面引用的JS，以及仅用于本地启动HTTP预览的serve.ps1。将该目录内容放入ZIP根目录，实际隔离API返回400，message为 `Static sites may contain only HTML, CSS, JavaScript and supported local assets`；触发项是静态站点不允许的.ps1扩展名。

已另生成 `D:/AI_project/Opus5.5/vh-openbenchhub.zip`，仅省略serve.ps1，7份网页文件逐字节保留，index.html在根目录，全部本地引用齐全。压缩后41,578字节，展开118,242字节，SHA256 `25a36cef32692103ff9f2161e38dc91c053cb6662ee3b844c7920152256f073a`。没有修改源目录。

同一隔离API上传修正版返回201、staticSite=true，返回摘要与归档一致。验证仅存储/校验文件，没有执行上传代码或向生产提交作品。证据 `.runtime/zip-upload-20260929/vh-package.json`、`vh-api-verification.json`。这里证明的是从提供的源目录重建的根目录ZIP；未取得原远程ZIP字节。下文保留此前排查和提示修复过程。

## 已确认

后续第二个包 `C:/Users/OBdangshang07/Downloads/sonnet5.5-claude-happy-lamport-m0ljlj.zip` 已直接检查：470,116字节、69项、展开1,557,713字节，无路径/数量/大小超限。最外层为项目名目录，构建入口位于该目录下 `docs/index.html`，另有 `src/index.html`，ZIP根目录没有入口。隔离API实际上传原包返回201但staticSite=false；因此它可作普通文件存储，提交到STATIC_SITE基准时会被根目录入口检查拒绝，不应将此问题误报为.ps1或ZIP大小限制。

已从原包提取docs内3份构建产物原字节，重打包为 `C:/Users/OBdangshang07/Downloads/sonnet5.5-openbenchhub.zip`（app.js、hk-victoria-harbour.html、index.html均置于根目录）。压缩368,019字节，SHA256 `48c15af89c2b9e402f75aa48a7229c519746e6ad9fa998d206cab8a116b3fab2`。真实隔离API返回201且staticSite=true。未执行build.mjs、安装依赖、修改源码或发布生产作品；原ZIP保留。证据为sonnet-package.json、sonnet-api-verification.json。本次未重新发布站点代码。

服务端支持 ZIP。单文件上限20 MiB，ZIP 最多256项（含目录）、展开最多50 MiB；拒绝路径越界、重复或大小写冲突路径、损坏ZIP。目前包内路径限ASCII字符集，中文、空格等会触发400；压缩包自身文件名支持中文，这与包内路径不同。含根目录index.html的ZIP还需满足静态资源扩展名列表，.ts/.vue/.md等不在列表中。

此前 `describeError` 只根据 INVALID_REQUEST 错误码选择固定提示，覆盖了服务端已有的具体message，故不同拒绝原因看起来完全相同。请求ID未在当前服务器API和代理日志中找到；当前ApiErrors仅为意外500记录日志，普通400仅在响应中返回ID与message，不能据此恢复该次历史响应。

## 改动范围

前端保留具体校验消息，把常见ZIP拒绝原因翻译为可操作中文；真正的请求解析错误及内部错误仍使用原来的通用提示。requestId继续单独展示，失败后文件输入恢复可用。没有放宽服务端路径、大小、文件类型或权限检查，没有改动后端、契约或数据库，也没有上传用户远端文件或创建生产测试数据。

本地前端105项通过，生产构建与类型检查通过；真实MySQL的RegistryIntegrationTest共13项通过，包含有效ZIP/静态预览、路径越界、冲突、无效ZIP、文件数量和展开大小检查。实际Edge浏览器通过拦截模拟400响应验证上传表单显示具体原因与requestId、失败后能重新选择文件、320px无横向溢出。该浏览器检查使用模拟账号/响应，不代表检查了用户远端ZIP，也没有提交生产数据。

证据目录 `.runtime/zip-upload-20260929/`，包含diagnose.log、frontend-tests.log、frontend-build.log、backend-tests.log、local-browser.json及标明fixture的截图。

已上线 `release-20260928T184902Z`（UTC），健康 UP、数据库 V13。源包496个文件，SHA256 `05aaf1fd70cd5dc15906a7021e60995671690d20ceada5d43ade09a5d8fabf05`；上线前完整备份 `/opt/openbenchhub/shared/runtime/backups/20260928T185108Z-0a41fb`。44条已有内容摘要及70张已有封存票摘要逐条一致。公网Edge读取实际发布前端，并在浏览器内拦截模拟400响应，核实具体原因、requestId、320px布局及失败后重选文件；零页面错误、生产账号或上传写入。证据为server-activate.log、server-postflight.log、live-browser.json与previews/live-zip-*-fixture*.png。此回执于发布后写入本地文档，不原地修改发布归档。

后续源目录核验与修正版ZIP的本地真实接口验收见本文首节；用户可使用该修正版重新提交。没有替用户发布生产作品。
