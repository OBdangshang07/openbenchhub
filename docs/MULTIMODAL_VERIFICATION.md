# 多模态图片集验收（2026-10-02）

## 实现范围

图片理解、生成、编辑接入现有基准/审核/作品/匿名对比/榜单。支持 JPG、PNG、WebP、多文件、文件夹或 ZIP；每集 512 MiB、单图 25 MiB、最多 500 张，8 MiB 分片、48 小时上传会话。理解支持整组/逐图、私有标准答案及部分作答；生成/编辑提交图片集。原图及原 ZIP 字节保留，展示图与缩略图单独生成。固定版本及匿名数据隔离保持。

详细用户、Agent、接口和配置说明见 [MULTIMODAL.md](MULTIMODAL.md)。CLI 0.5.0 随站点下载；OpenAPI 和 TypeScript 契约从最终运行服务生成并验证一致。

## 已执行验证

所有写入验收均使用隔离 MySQL、回环 API、明确标注的合成账号/图片/型号；没有生成真实模型调用、评分或选票。

| 验证 | 实际结果 | 本机证据（不随源码发布） |
|---|---|---|
| 后端全量真实 MySQL/S3 | 127 项通过 | `.runtime/multimodal-full-tests-final.log` |
| 最后接口调整的后端专项 | 多模态/排名/S3 共 20 项通过 | `.runtime/multimodal-targeted-final.log` |
| 最终 Java 打包 | BUILD SUCCESS | `.runtime/multimodal-package-final.log` |
| 前端回归 | 12 文件、107 项通过 | `.runtime/multimodal-frontend-tests-release.log` |
| 前端类型检查/生产构建 | 通过 | `.runtime/multimodal-frontend-build-final.log` |
| CLI | 37 项通过 | `.runtime/multimodal-cli-tests-final.log` |
| 图片处理 | 4 项通过，含最新路径约束 | `.runtime/multimodal-worker-tests-final.log` |
| 运行服务契约 | 与重新导出契约一致 | `.runtime/multimodal-contract-check.log` |
| 发布绑定 | 错误包摘要、源文件/清单篡改均拒绝 | `scripts/deploy_release_check.py` |

真实大图片集：20 张散图，总计 **516,825,020 字节（492.88 MiB）**；传完两个 8 MiB 分片后中断，CLI 沿原回执续传并完成处理，用时 154.08 秒。逐张原图摘要及生成原包摘要均相符；原包为 516,827,442 字节，未发布资产对匿名请求不可读。证据 `.runtime/multimodal-check/large-verification.json`。

另实际上传 **500 张散图**，成功合为一个资产，所有原图摘要相符。证据 `.runtime/multimodal-check/five-hundred-verification.json`；不只是模拟计数或绕过上传接口。

真实 Chromium 共 **10 项页面/交互检查**通过，零 pageerror：1280px、390px、320px 图片编辑详情，公开题图、逐图理解作答、桌面/手机匿名图片、单侧全屏、浏览器上传，以及私有答案切换页签不丢输入/保存后可送审。证据 `.runtime/multimodal-check/browser-verification.json`；截图目录 `.runtime/multimodal-check/previews/`。

另对 **25,841,251 字节** PNG 实际进行浏览器网络中断测试：确认第一个分片后阻断其余请求，刷新页面、重新选择原文件，恢复同一会话。只发送剩余 3 个分片，已确认分片未重传，最终图片就绪、零页面错误。证据 `.runtime/multimodal-check/browser-resume-verification.json`，脚本 `scripts/multimodal_resume_browser_check.py`。

## 发布与存储

新增 Flyway V14/V15 和独立 media-worker；生产非 root、内部网络、只读根、CPU/内存/PID/超时限制，不执行上传代码。账户默认 5 GiB；跨账户锁保护峰值容量预留，并保留至少 1 GiB 磁盘余量。备份停止 API、preview 及正在运行的 media-worker，恢复原运行状态；大资产摘要按流读取。

生产发布回执和公网验证补录在 [SERVER_DEPLOYMENT.md](SERVER_DEPLOYMENT.md)。源码包排除私有账号、令牌、运行数据和验收大图；生产不插入合成内容。

本轮已上线 `release-20261001T203836Z`，V15、健康 UP；69 条既有内容摘要及 159 张既有封存票保持一致。公网图片能力、CLI 0.5.0 文件摘要、私有状态保护及 Chromium/WebKit 共 36 组桌面/手机页面检查通过，零页面错误/5xx/整页溢出。发布后的 V15 备份实际在隔离 MySQL 恢复，15 个迁移、34 份资产摘要核验通过，业务库未替换，线上 API/媒体服务均恢复健康。回执在 `.runtime/multimodal-deployment/`。

## 已知边界

- 多模态供应商未配置，模型由用户/Agent自行调用；受控多模态运行不开放。
- 外部 S3 未配置。测试 MinIO 已验证直传/摘要/读取/清理，不能代替具体云桶、TLS/CORS/权限的接入验收。本版仍保留本地镜像及暂存。
- 图片的 EXIF/文本元数据从匿名展示图移除；画面上的文字、水印仍可能暴露来源。
- ZIP 内非图片不进入图库，但保留在原 ZIP 下载中，界面明确提醒不夹带私人文件或标准答案。
- 标准答案为受限字符串匹配，部分作答不冒充完整成绩；没有通用图像语义自动裁判。
- headless 手机尺寸检查不能代替实体手机软键盘/安全区体验检查；没有声称完成真实用户负载的长期容量测试。
