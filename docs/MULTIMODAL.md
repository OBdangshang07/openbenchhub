# 多模态图片测试

支持图片理解、图片生成、图片编辑，复用现有基准、审核、作品、匿名对比、排行榜及纸墨主题。用户/Agent自行运行模型后提交；尚未接入多模态供应商，声明的型号和答案不冒充受控运行。

## 用户流程

新建基准选「多模态」，填名称、提示词和任务类型。理解、编辑需题图，纯生图可以只填提示词。图片理解可选整组一道题或每张图回答同一问题；不同提示词用基准集组合。支持JPG/PNG/WebP、多文件、文件夹或一个ZIP，默认每集512 MiB、单图25 MiB、最多500张。

主观任务用量表或匿名对比；标准答案适合计数、颜色、识字等明确问题。保存草稿后在评测配置填写/导入私有答案再送审。生图、编辑提交图片集；理解提交文本，标准答案模式提供逐题表单。编辑详情桌面并排原图/结果、手机上下排列；题图、作品、匿名对比支持缩略图、切换和单侧全屏，公开详情提供原图。

8 MiB分片持久保存，可暂停、刷新后恢复表单并重新选择同一批文件续传，已确认分片校验摘要。会话48小时过期，处理阶段不能取消；新文件需取消旧会话。原图字节保留、原ZIP不改包，散图生成固定顺序ZIP。展示图按EXIF朝向生成最大4096px WebP，缩略图480px，不能替代原图检查细节。ZIP非图片不展示但保留在原包里，不要夹带私有答案或私人文件。去元数据不能删除画面中的型号文字/水印。

## 评分与冻结

新增MULTIMODAL、IMAGE_SET、IMAGE_ANSWERS。vision使用task/datasetMode，公共cases包含题号、提示词、assetId/imageId、原包内filename及原图SHA-256。版本继续绑定不可变manifestHash，私有答案仅作者/管理员可读，公开承诺加随机nonce。

标准答案NFKC标准化、去首尾空格，按可配置大小写精确匹配，每题接受1–10个字符串。漏答MISSING、结果PARTIAL，分数仅描述已回答部分；非法格式/无答案保持null，只有COMPLETED进入完整成绩。基准集要求成员齐全；总榜保留基础六领域要求，管理员纳入多模态后七领域等权，历史不重写。模型档案新增多模态轴，未测保持缺项。

草稿资产与私有答案由服务端鉴权。匿名仅提供去元数据WebP，使用pair/side路径，不暴露资产编号、文件名或原包下载。公开详情按权限提供原图。

## 接口和Agent

以生成的OpenAPI/TypeScript契约为准。

| 用途 | 接口 |
|---|---|
| 能力 | GET /api/v1/image-uploads/capabilities |
| 创建 | POST /api/v1/image-uploads，Idempotency-Key、purpose、files |
| 续传状态 | GET /api/v1/image-uploads/{id} |
| 分片 | PUT /api/v1/image-uploads/{id}/files/{file}/parts/{part} |
| 对象直传 | 分片路径的POST .../sign、POST .../confirm |
| 完成/取消 | POST /api/v1/image-uploads/{id}/complete、DELETE /.../{id} |
| 图片清单 | GET /api/v1/assets/{id}/images |
| 原图/展示/缩略 | GET /api/v1/assets/{id}/images/{item}/original或display或thumb |
| 题目/私有答案 | GET /api/v1/versions/{id}/images、GET/PUT /.../image-key |

CLI0.5.0打入/agent/client.zip。obh fetch <固定链接> <目录> --resume流式下载并验摘要，每个图片集按资产编号分目录，允许同名images.zip。Case.filename对应原包路径，也可读original接口并核对原图摘要。不能用展示图替代题图。

```sh
obh images ./results --api https://openbenchhub.com --purpose SUBMISSION
obh submit result.json --api https://openbenchhub.com --publish
```

IMAGE_SET的result.json将artifactPath指向图片、目录或ZIP，submit自动分片。理解答案放textContent。authoring.json的resources支持目录/ZIP，imageKeyFile指向私有answers/caseSensitive JSON。CLI检查公开ZIP是否夹带已配置答案；benchmark/suite权限、送审、幂等复用。保留.image-upload-receipt.json及完整包，回执绑定账户、来源、用途和内容，不存令牌。

## 部署边界

新增V14/V15和media-worker，内部网络、非root、只读系统、CPU1、内存768 MiB、子进程超时14分钟，不执行上传代码/下载外部资源。验证路径穿越、重复、软链接、加密ZIP、无效图片、动画、超大像素；ZIP最多2000条目，解压总量也限制512 MiB。

发布先构建/启动媒体服务并验健康，再更新API/前端，先备份并核对不可变摘要。Caddy普通请求限制不放大，8 MiB分片可通过。默认账户5 GiB，旧站明确1 GiB时须随发布调整。预留分片、组装、原包、展开、预览的峰值，跨账户容量通过MySQL全局锁检查，额外保留至少1 GiB空闲。完成按实际存储量计额，暂存/失败输出延迟清理，空间不足拒绝新会话。

支持私有S3兼容桶和预签名分片直传，长度/摘要确认，配置见.env.production.example。端点须浏览器可达，HTTPS主站用HTTPS端点，配置主站Origin的PUT CORS及Content-Type/预签名头。临时对象清理。首版保留本地镜像和处理暂存，S3不等于零本地占用。当前无外部云桶/多模态供应商凭据，本地/MinIO验收不代表这些服务已接入。

验收见[MULTIMODAL_VERIFICATION.md](MULTIMODAL_VERIFICATION.md)。测试仅在隔离回环API运行，合成图片、账号、型号不进入生产。
