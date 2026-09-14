# 架构与协议

## 依据与边界

依据引用对话中的最终计划及后续确认：项目名 OpenBenchHub；Spring Boot + MySQL；网站前端交给另一 Agent；保留六领域及 R1—R3 路线。原开工包 `FINAL_PLAN.md/TASKS.md` 的附件未传入本任务，因此没有声称逐项实现原来的 68 项任务。

当前采用 Java 21、Spring Boot 3.5.16、Spring Data JPA、MySQL 8.4、Flyway、Spring Security、Springdoc。数据库模式由迁移控制，Hibernate 仅验证。SQL 外键、唯一键、悲观锁及版本字段共同维护关键约束。

模块：`auth`（账户/不透明令牌）、`benchmark`（基准/版本/审核/协议）、`storage`（文件封存/受限预览）、`submission`（提交/幂等/来源）、`review`（盲评/人工量表/数值判定）、`common`（摘要/错误/审计）。

当前没有需要运行不可信代码的异步作业，因此尚未引入 RabbitMQ/Redis。后续执行服务进入时再建立事务发件箱、持久队列、租约、心跳、幂等结果回传。API 进程从不执行上传代码。

## 数据状态

- 基准版本：`DRAFT → IN_REVIEW → PUBLISHED`；退回后为 `REJECTED`，作者编辑后回到 `DRAFT`。发布内容不可修改。管理员可 `WITHDRAWN`；旧正文与审计仍保留，公开入口关闭。
- 提交：`DRAFT → SEALED`，管理员可隐藏为 `HIDDEN`。提交草稿内容创建后固定，需修改时创建新提交。封存后不能替换文件或文本。
- 所有用户上传：`provenance=SELF_REPORTED`、`leaderboardEligibility=COMMUNITY_ONLY`。数据库约束也禁止当前接口写入正式资格。以后引入受控运行需显式迁移和新服务路径。
- 评测记录独立存储；作品评测通过不会提升来源可信度。

## 固定协议

`/b/{slug}` 302 到最近发布的版本；默认复制固定地址：

```
/b/{slug}/versions/{version}
/b/{slug}/versions/{version}/benchmark.json
/b/{slug}/versions/{version}/agent.md
/b/{slug}/versions/{version}/result-template.json
```

HTML 是无 JavaScript 的协议备用页，后续前端可提供完整界面。协议发布时从同一份版本定义生成并封存。`benchmark.json` 是 RFC 8785 规范化的 UTF-8 JSON；SHA-256 位于 ETag、版本详情和结果模板中，不放入被散列的正文形成自引用。

资源清单绑定文件 ID、名称、字节数、SHA-256 和下载 URL。下载端始终作为附件传输。原站索引 `runnable=false`，不开放本地提交；适配基准必须注明固定来源版本。源 URL 仅存储，不由 API 自动访问。

权限字段是执行要求，不是操作系统权限控制；运行者需要单独落实隔离。当前预览由浏览器 sandbox/CSP 限制，不能作为严格禁止联网的模型运行证据。

## 精度与评价

数值评测仅支持有界的纯十进制标量。接受条件为：

```
abs(actual - expected) <= max(absoluteTolerance, relativeTolerance * abs(expected))
```

私有答案及公开容差在规范化协议中用十进制字符串保存，避免 JSON 的 IEEE 754 规范化损失高精度。私有答案摘要加入不公开的随机 nonce，防止对简单答案空间枚举摘要。管理员审核可通过受保护接口查看答案；任何已发布版本都不能修改答案。编辑草稿会清除原答案配置，要求重新确认。

量表权重总和为 100，最多两位小数。管理员逐项给 0—100 分并提供证据，按已发布权重加权。无法核实的评价必须 `UNVERIFIABLE`，分数为 null。当前同一管理员对同一作品/量表只允许一条不可覆盖记录；带有纠错继承关系的复评属于后续任务。

盲评只在同一版本内匹配，排除投票人自己的作品、不同声明尝试次数及明确超出规则的作品；左右随机，支持平局/弃权。每个用户对同一作品对只记录一次。当前统计是作品原始票数，不拟合模型实力、不提供跨题总分。

## 存储与预览

当前提供本地私有文件卷适配器；对象存储/S3 是后续替换点。上传最大 20 MiB、ZIP 最大 256 项、展开最多 50 MiB、每账户最多 200 个文件。拒绝目录穿越、绝对路径、重复与大小写冲突路径。静态网站要求根目录 index.html 和受支持资源类型；源代码 ZIP 仅作为附件，不安装依赖、不执行构建。

独立 Nginx 预览服务通过部署密钥请求 API 内部文件路由。主 API 的普通请求无法取得可执行预览。预览代理丢弃 Cookie、Authorization、Set-Cookie；浏览器使用无 allow-same-origin 的 CSP sandbox，限制资源、连接、表单、worker 和嵌套框架。静态资源允许无凭据 CORS 以支持模块脚本。撤回或隐藏后每次访问都会重新检查公开状态。

生产必须配置与主站不同的独立站点；不要共享登录 Cookie 的作用域。API 会拒绝与预览相同 origin 的配置。浏览器 sandbox 不能单独保证所有导航都不访问外网，预览页面也不得承载用户凭据。

## 已知规模边界

当前限流是单实例内存计数，盲评匹配/票数统计会读取该版本的候选集，个人列表未分页。公网大规模部署前应迁移到共享限流、分页与增量统计，补充账户验证、内容举报、持久任务队列与运营审核机制。当前尚未进行渗透测试或负载容量认证。
