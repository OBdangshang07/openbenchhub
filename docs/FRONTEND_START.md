# 给下一位前端 Agent 的启动指令

当前本机项目根目录是 `G:\projects\openbenchhub`。请直接在该目录开展工作；此前 C 盘目录仅作为兼容入口。开发缓存位于项目的 `.runtime/work/`，本机环境说明见 `docs/LOCAL_ENVIRONMENT.md`。

你要在 OpenBenchHub 项目中实现完整网站前端和管理后台。后端已经在此仓库，技术栈为 Spring Boot + MySQL。请先读取 AGENTS.md、docs/FRONTEND_HANDOFF.md、docs/IMPLEMENTATION_STATUS.md，再读取 contracts/openapi.json 和 contracts/api-types.d.ts；先检查现有前端目录，保留已有工作。

从真实 API 完成界面，不再重新规划或替换后端。前端放在 frontend/，遵守手册中的六领域展示、认证、固定版本、作品 sandbox、公开/私有数据边界及评分来源区分。管理员界面也由你实现。API 默认 http://localhost:18080，作品预览 http://localhost:18081；先检查 /actuator/health 和 /api/v1/catalog。

不要清空数据库，不要在主站执行上传的 HTML，不要把 secret 或 token 放入前端代码，不要伪造模型成绩。离线 worker、未配置供应商和空榜单要有明确空状态。已经有的接口不能用前端 localStorage 或假数据替代。若接口存在真实缺口，先用明确的请求/响应例子记录问题，再做最小必要协同修改并重新导出合约。

完成后运行适当的类型检查、构建和浏览器端到端验证，覆盖公共页、用户流程、六领域成果、研究证据和管理后台。交付实际运行界面、启动方式及仍需部署配置的能力说明。
