# 本机开发目录

2026-09-14，项目从 C 盘迁移到 `G:\projects\openbenchhub`。该路径是后续后端与前端开发的工作目录。

- Git 历史、源码、合约、交接文档、`.env`、构建产物和历史备份均保留。
- 原工作文件、Maven 缓存和 Python CLI 环境位于 `.runtime/work/`；本机 `.env` 的 `M2_CACHE_DIR` 指向 `G:/projects/openbenchhub/.runtime/work/build-cache`。
- C 盘旧的 `outputs/openbenchhub` 和 `work` 入口使用 NTFS 目录联接指向 G 盘，不保存第二份项目和缓存。原交付 ZIP 体积不足 1 MB，仍保留在原 `outputs/`。
- 在新根目录运行 `docker compose up -d mysql api preview`。服务端口保持 API `18080`、预览 `18081`、数据库 `13306`。
- Compose 项目名仍为 `openbenchhub`，沿用原 `openbenchhub_mysql-data` 和 `openbenchhub_asset-data` 数据卷；禁止通过删除卷来处理迁移问题。
- Docker Desktop 的共享虚拟磁盘不属于项目目录。迁移项目文件不会自动改变其物理位置；如需迁移 Docker 存储，应单独迁移整个共享磁盘并验证其他项目。

本次迁移使用逐文件 SHA-256 验证，重新创建服务使其配置路径和预览挂载指向 G 盘，并验证健康接口、分类、OpenAPI、Swagger、预览入口、数据库计数及备份摘要。具体机器记录在忽略目录 `.runtime/migration/`。此次未修改业务代码，也不替代 `docs/IMPLEMENTATION_STATUS.md` 中尚未完成的生产沙箱和真实供应商验收。
