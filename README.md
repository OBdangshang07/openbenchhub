# OpenBenchHub

Spring Boot + MySQL 实现的开放 AI 基准与评测社区后端。网站界面由独立前端工程负责。

当前交付：**可联调的后端主要模块、独立 worker、对象存储、受控运行与固定测试集，以及前端交接包**。生产 runsc 和真实供应商仍需部署验收；具体范围见 [实施状态](docs/IMPLEMENTATION_STATUS.md)。

## 本地启动

需要 Docker Desktop（Linux containers）和 PowerShell。无需改动本机已有 Java 或 MySQL。

```powershell
.\scripts\dev.ps1
```

脚本生成随机本地凭据、启动独立测试数据库、运行测试、构建 API 镜像，再启动本地服务。首次下载 Maven 依赖可能需要数分钟。

- API：`http://localhost:18080`
- Swagger UI：`http://localhost:18080/docs`
- OpenAPI JSON：`http://localhost:18080/v3/api-docs`
- 健康检查：`http://localhost:18080/actuator/health`
- 独立作品预览：`http://localhost:18081`
- 开发 MySQL：`127.0.0.1:13306`，数据库 `openbenchhub`

管理员登录名及随机密码在未纳入 Git 的 `.env`。登录 `POST /api/v1/auth/login`，后续请求携带 `Authorization: Bearer <accessToken>`。管理员初始化只创建不存在的账户，不会在重启时重置已有密码。

所有宿主机端口仅绑定环回地址。Docker Compose 使用自身数据库与数据卷，不连接宿主机现有 MySQL。

可选：`py -3.11 scripts/seed_examples.py` 导入覆盖六领域的示例基准（含资源与结构化数学；算法/后端发布新版保留旧版）。脚本不创建模型运行、作品分数或投票，并保留已经存在的同名定义。

## 前端交接

将 [FRONTEND_START.md](docs/FRONTEND_START.md) 发给下一位 Agent，并阅读 [FRONTEND_HANDOFF.md](docs/FRONTEND_HANDOFF.md)。接口以运行中 `/v3/api-docs` 为准，导出的规范和 TypeScript 类型位于 `contracts/`。前端不要直接操作数据库，也不要把上传的 HTML 或未经处理的 Markdown 插入主站 DOM。

## Agent 参考客户端

```powershell
py -3.11 -m pip install -e .\tools\obh-cli
obh fetch http://localhost:18080/b/your-benchmark/versions/1.0.0 .\task-workspace
```

客户端下载并校验规范与资源，生成 `result.json` 模板；它**不运行模型、不执行任务脚本，也不提供沙箱**。填写真实模型、Harness、尝试次数与成果后：

```powershell
# 从登录响应取得令牌；令牌不得写入任务资源或 result.json。
$env:OBH_TOKEN = '<your-access-token>'
obh submit .\task-workspace\result.json --api http://localhost:18080
# 上一步创建私有草稿；确认要公开后封存：
obh submit .\task-workspace\result.json --api http://localhost:18080 --seal
```

文件成果使用相对 `artifactPath`；文本成果使用 `textContent`。客户端保存不含令牌的提交回执，用于重试恢复。更改成果时使用新的结果文件，不复用旧回执。

## 验证

```powershell
docker compose --profile test run --rm verify
```

集成测试只连接 `openbenchhub_test` 测试库，验证真实 MySQL/Flyway、S3 兼容存储、权限/不可变性、队列租约、六领域数据、评审纠错、受控调用协议和测试集统计。示例与测试元数据明确标为 fixture；没有真实供应商调用；受控运行测试使用明确标记的本地协议服务器。

浏览器与 CLI smoke 测试使用 `scripts/smoke-stack.ps1` 启动的独立服务（18082/18083），运行环境需要安装参考 CLI 和 Playwright。`scripts/smoke_test.py` 默认仅连接该测试服务；使用 `scripts/smoke-stack.ps1 -Stop` 清理测试服务。查看 [验证报告](docs/VERIFICATION.md) 的实际验证范围。

## 运维与后续

- [架构与协议](docs/ARCHITECTURE.md)
- [前端接入](docs/FRONTEND_HANDOFF.md)
- [实施状态与后续任务](docs/IMPLEMENTATION_STATUS.md)
- [本地运维](docs/OPERATIONS.md)

生产部署应使用 `Dockerfile` 构建运行镜像，并配置 TLS、独立预览站点、生产凭据及备份。`Dockerfile.local` 为本地快速联调使用已经验证的 JAR。
