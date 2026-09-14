# 本地运维

## 配置与服务

`.env` 由 `scripts/init-env.ps1` 首次生成并被 Git 忽略；不会覆盖已有配置。不要提交或把该文件发给前端 Agent。

```
docker compose ps
docker compose logs --tail 100 api
docker compose stop
docker compose up -d mysql api preview
```

停止不会删除数据。不要使用 `down -v` 清理需要保留的数据库或作品。应用数据位于 `openbenchhub_mysql-data` 和 `openbenchhub_asset-data`，测试数据库使用单独容器与临时文件系统。

测试容器可单独停止：`docker compose --profile test stop test-db`。后续运行 verify 会重新启动它。测试库只用于带有 fixture 标识的测试数据。

## 备份

数据库和文件卷必须一起备份；只备份 MySQL 无法恢复作品。执行 `scripts/backup.ps1` 会短暂停止当前运行的 API/预览写入，导出数据库与文件卷，再恢复原来的运行状态。备份位于 `.runtime/backups/`，可能包含私人草稿与答案，应按敏感数据保管。

`scripts/restore-drill.ps1 -BackupDirectory <backup>` 只把备份导入一个新建、无宿主机端口的临时 MySQL 容器，并核对封存文件摘要。它不会覆盖当前业务数据库。恢复当前业务服务须另行制定切换步骤；不能把演练脚本改指现有库。

## 生产部署前

使用 TLS、随机凭据、独立预览站点；调整公开 URL 和 CORS；关闭无用端口；决定账户验证、审核与滥用处理方案。当前账户限流仅对单 API 实例生效。运行日志可能包含运行错误的内部上下文，不应直接公开下载。

生产运行镜像可用根目录 Dockerfile 从源码构建。当前本地文件卷支持单实例持久化，扩展为多实例前要提供共享对象存储。引入未知代码执行时，需独立评估隔离运行时、网络策略和资源限制；不能将 Docker Socket 挂入公开 API 后直接执行用户项目。

部署环境不存在的能力保持关闭。当前没有启用模型供应商调用、RabbitMQ 作业执行或正式榜单。
