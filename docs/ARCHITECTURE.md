# 架构与协议

多模态扩展见 [MULTIMODAL.md](MULTIMODAL.md)：V14/V15保存持久分片及容量锁；API流式收片，隔离media-worker解码/生成预览，原图和原包保留摘要。媒体服务仅内部网络、共享惰性资产卷，不运行上传程序。可选S3分片直传/私有对象镜像，本地仍有处理峰值和镜像占用。

OpenBenchHub 采用 Spring Boot 模块化单体 API + MySQL 8.4 + 私有资产存储 + 独立预览代理 + 独立 Linux 执行 worker。网站前端是另一个工程，通过 OpenAPI 集成。

## 模块

- auth：账户、不透明令牌、数据库共享限流。令牌只保存 SHA256；密码 BCrypt；改密码/禁用账户撤销已有令牌。
- benchmark/community：不可变版本、审核、目录、标签、合集与举报。公开最新版本和固定历史版本分别读取。
- storage/submission：资产校验、S3/本地存储、提交幂等、封存、声明来源。单账户上传用行锁维护数量配额。
- review：数值/量表/盲评、评审分配、研究证据、追加纠错。旧评审不可覆盖，current 表示是否被后续记录取代。
- execution：私有 grader、持久任务队列、worker 准入、租约与判题回传。
- controlled：固定模型/Harness/测试集、单响应供应商适配、预算预留、辅助意见与测试集统计。

JPA 用于原始业务实体；JdbcTemplate 用于队列锁、追加记录和关联查询。两者使用同一数据源和 Spring 事务管理，Hibernate 不生成数据库结构，Flyway 执行增量迁移。

## 事务与执行边界

作品封存和 execution_jobs 入队在同一数据库事务提交。MySQL 队列直接承担持久消息存储，避免引入一个需要额外协调的 broker。worker 通过独立 token 认领匹配档位的任务；SKIP LOCKED 避免多节点重复认领。

租约 60 秒；worker 每 15 秒续约；过期回收最多三次。每次尝试有独立随机 leaseToken；回传按租约 fencing 和结果摘要去重。过期回传、被取消任务、隐藏作品和已撤回版本不能写入成绩。基础设施失败保留 null 分数，不混成错误答案；测试完成但错误答案可以为 0 分。

API 不执行上传代码。worker 必须在独立 Linux 主机使用 runsc，候选容器无 Docker socket、无 API token、无供应商密钥；只读源码挂载、非 root、禁网络、限制 CPU/内存/PID/输出。算法每例新进程；后端在无网络命名空间的本地 8080 服务上发 HTTP 请求，预期答案只留在可信 worker 的比较器里。

判题任务基础设施重试与模型生成尝试是不同事实。受控模型单次请求在发出前登记运行并预留 token；异常与中断不自动重试，以免隐性重复计费。供应商调用只处理数据；不自动执行模型返回的工具。

## 固定协议与来源

公开路径：`/b/{slug}/versions/{number}`、`benchmark.json`、`agent.md`、`result-template.json`。Manifest 在发布时按 RFC8785 生成固定字节，SHA256 位于详情/ETag，正文不自引用其摘要。资源 URL、SHA256 和字节数冻结。公开 grader 只含规则/题目 ID/资源限制及摘要承诺，私有期望值和随机 nonce 不公开。

EXTERNAL_INDEX 为纯收录，runnable=false。ADAPTED 需要固定来源版本；URL 仅保存，不由 API 自动抓取。任务声明的允许工具不等于实际进程权限，执行者仍需落实隔离。

普通上传固定 SELF_REPORTED/COMMUNITY_ONLY。只有受控运行服务在接收供应商回执后可以写 PLATFORM_CONTROLLED/SUITE_CANDIDATE；用户 JSON 没有这两个可写属性。作品正确性不升级模型来源可信度。

## 评分与统计

数学支持有界 decimal（容差）、有理数标准化、精确字符串和显式单位。输入不进入 eval/脚本解释器。所有高精度 decimal 配置以字符串传输。证明题使用人工量表。

人工量表固定权重，逐项证据完整后计算分数；无法核实为 null。纠错指向旧记录，一个旧记录最多一个后继；统计只使用当前记录。研究来源以固定资源或带访问时间的外部 URL 表述，人类核查与模型辅助意见分开保存。

盲评统计是同题作品票数。测试集榜单绑定固定版本与权重，以 modelId+harnessId 分组，包含所有已启动的终态运行，失败和缺测计零；未完成判题的运行不提前填分。达最低样本量后报告均分、覆盖率与 Hoeffding 95% 区间。区间依赖独立运行假设，不反映所有数据污染、供应商变化或人为评审偏差。

## 存储、预览与运营

本地卷为默认存储。启用 S3 后上传原始 blob 和已校验的展开文件到私有 bucket；本地目录作为可重建缓存，第二节点可以从对象存储恢复内容。不得在已有本地资产尚未迁移时直接切换存储模式。资产和 bucket 均不通过公开对象 ACL 暴露。

预览 Nginx 使用独立 origin 和部署密钥，剥离用户凭据，每次请求复核作品状态。浏览器 CSP/sandbox 不启用 allow-same-origin；不得作为通用代码运行环境或严格网络隔离证明。

公开大列表有分页，模型/Harness 与少量历史记录使用数组。当前盲评候选匹配和部分统计实时聚合；大规模公开流量需要依据实测再做索引、汇总和缓存优化。部署策略与实际验证边界见 OPERATIONS.md、VERIFICATION.md。
