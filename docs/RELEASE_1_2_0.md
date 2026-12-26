# OpenBenchHub 1.2.0：更新公告与社区热度

## 行为

- 基准、基准集、已发布作品的详情页展示浏览量、点赞；点赞须登录，可取消，上传者可为自己的内容点赞。
- 浏览量在详情页进入时通过专用 POST 记录。目录、排行、API GET、匿名对比中的作品加载不会自动增加浏览量。浏览量从 1.2.0 开始积累，不补造历史数据。
- 同一账号或持有同一匿名浏览器 Cookie 的访客，同一内容每天（UTC）只计一次。不同设备的同一账号合并。未登录访客通过随机签名 HttpOnly Cookie 区分；清理 Cookie 后属于新访客，不能将该计数描述为精确人数。
- 基准按稳定 benchmarkId 统计，不同版本共享；基准集按 slug 统计，公开版本共享；作品按 submissionId 独立统计。仅已发布且可公开访问的内容可以记录或查询热度。草稿、隐藏作品、已下架基准不可用。
- 首页固定请求 `sort=POPULAR`，在当前筛选领域中按 `浏览量 + 点赞数×5 + 收藏数×10` 降序排列；相同热度按最近发布时间、版本 ID 降序。每个基准只显示最近发布版本。
- 原基准库默认 `sort=LATEST`，保留最新浏览习惯；收藏数读取现有真实收藏，不重置。
- 关注度与作品评测、投票、模型归名和排行榜准入完全独立。

## 更新公告

公告在 `src/main/resources/releases/current.json` 定义版本、标题、摘要及修改条目。服务启动在数据库登记当前版本，并向上线时已有的启用账号发送一次站内通知；唯一约束 `(user_id,release_version)` 防止多实例、重复启动、重试重复发送。每五分钟补发符合条件但漏收的通知；新注册用户收到当前最新版本公告。

公开公告接口与 `/updates`、`/updates/1.2.0` 页面可匿名阅读。既有通知页展示未读数，阅读动作仅能修改本人通知。

下一次版本更新必须：

1. 修改公告清单的版本及内容，同步 API Info、前端 package/lockfile 与页脚版本。
2. 发布记录不可覆盖；已发的公告需要更正时使用新版本。
3. 完成真实 MySQL 与前端验收后部署；生产服务激活时才发送公告。
4. 准备环境可使用 `RELEASE_ANNOUNCEMENTS_ENABLED=false` 禁止自动激活与补发。测试 profile 默认关闭，测试显式发布隔离的 Synthetic 公告。

这是站内通知，不依赖邮件服务，不向外部邮箱群发。

## API 契约

| API | 访问 | 用途 |
| --- | --- | --- |
| `GET /api/v1/engagement/{type}/{id}` | 公开 | 读取 views、likes、bookmarks、likedByMe、popularityScore |
| `POST /api/v1/engagement/{type}/{id}/view` | 公开 | 详情页浏览计数；浏览器必须提供可信 Origin 和 X-OBH-Browser: 1 |
| `PUT /api/v1/engagement/{type}/{id}/like` | 登录账号 | 幂等点赞 |
| `DELETE /api/v1/engagement/{type}/{id}/like` | 登录账号 | 幂等取消点赞 |
| `GET /api/v1/benchmarks?sort=POPULAR` | 公开 | 综合热度排序；响应卡片含 viewCount、likeCount、bookmarkCount、popularityScore |
| `GET /api/v1/releases` | 公开 | 分页更新公告 |
| `GET /api/v1/releases/{version}` | 公开 | 固定版本公告 |

type 为 `BENCHMARK`、`SUITE`、`SUBMISSION`；id 分别是 benchmark UUID、基准集版本 UUID、作品 UUID。基准集版本 ID 由后端映射为家族热度，不接受任意 slug 写入。热度响应 `Cache-Control: no-store` 防止个人点赞状态被共享缓存。

Agent 权限仍是显式允许列表，不自动获得点赞能力。浏览收据仅保存带密钥摘要；同源 Cookie 签名使用与预览密钥分离的用途。计数事务串行锁定对应内容，只有插入/删除成功才修改总量。临时浏览收据清理不减少累计浏览量。

## 验证与部署

验收和上线的实际结果记录于 `docs/IMPLEMENTATION_STATUS.md`。数据库迁移 V19 只增加统计、收据、公告表及通知关联，不修改基准定义、作品文件或投票记录。
