# 集成审查反馈

完成实现前请核对以下事项；Codex 将在你退出后统一集成，不并发编辑 frontend。

- EmailConfirmView 不能把含有 token 的 route.fullPath 编码进登录页 query.redirect：刷新会将其发送到访问日志。仅组件/模块内存保存 token，登录返回固定无 token 路径后读取内存；或明确登录后重新打开邮件链接。不要 localStorage/sessionStorage 保存密钥。
- 设备草稿 debounce 应在 pagehide/beforeunload 刷新前保存最近输入；若使用 onUnmounted，注意提交成功清理后不重新写入。恢复时核对服务器 revision，已有较新服务器版本不得被旧草稿覆盖。
- 管理工作台 href query：version、suite、model、report；目标列表应定位该项，下一项必须刷新队列。
- 所有新增后端 DTO 已按 brief 实现；真实契约即将生成。不要将手工 pending 类型作为最终契约。
- 隔离测试后端计划18086，前端5186（OBH_API_TARGET=http://localhost:18086）。不使用生产写入。

第二次审查补充（请全部处理）：
- Version/Suite 过期草稿目前只是警告却能恢复并用当前 revision 保存，仍会覆盖较新服务端草稿。禁用过期草稿直接恢复；可提供导出/查看旧内容供人工迁移，保留丢弃。
- AdminContentView 实际选择 query.id；后端 workbench 使用 query.version。请兼容 brief 的四种 query，确保点击实际打开对应详情。
- useFormDraft watch auth.user.id，取消旧账号未执行的定时保存；处理刷新前最后600ms输入，移除事件监听。新建页初始化不能在用户选择恢复前覆盖旧缓存。takePending 清掉磁盘后恢复值须可靠再保存，不能刷新丢失。
- client 以 sentToken=null 判断 cookie 请求竞态无效：旧请求401会清除刚登录的新cookie会话。增加会话代次或用户状态快照，对当前代次才清理。真正匿名重试用 credentials:'omit'，无需让服务器清 HttpOnly cookie。
- logout/logoutAll 失败时不要 finally 清会话并伪称退出；网络故障提示重试，成功或确认401后才清理/广播。
- upload.ts：已 aborted 的 signal 应立即 reject 并 return，不能继续 send；结束时移除监听；设置合理 timeout；401调用共用会话失效处理但不能误清刚建立的新会话；取消可能已传到服务器，不能承诺服务器没收到。
- 登录页不要展示 HttpOnly cookie 这种实现术语；显示“此浏览器保持登录，退出后失效”即可。
- 增加可重复 frontend Node/Vitest 等必要测试（仅对以上草稿与上传/会话边界，避免为样式写测试）。若新增测试依赖需重新 audit。

后端全套测试在跑；请先解决反馈，契约随后由 Codex 生成核对。不要修改 Java/contracts/infra。
