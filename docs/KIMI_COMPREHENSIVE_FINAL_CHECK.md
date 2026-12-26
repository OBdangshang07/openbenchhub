# 最后浏览器阻塞修复

前九项完成后继续本文件，范围仅frontend与交付文档。Codex已通过6条边界流程，包含上传取消/重试、失败退出保留登录、过期草稿禁止覆盖、确认邮箱token登录SPA往返，仅内存保存。

## 必修：手机管理员长详情弹窗无法滚动到确认按钮

实际390×844手机 Chromium，在工作台点击待审核版本 → 弹窗“通过审核” → 出现确认表单后，“确认通过审核”在viewport之外，Playwright正常点击无法到达，用户也无法滚动到达。

- 截图 `.runtime/comprehensive-polish-20260925/admin-modal-failure.png`。
- DOM实测 `.runtime/comprehensive-polish-20260925/admin-modal-failure.json`：overlay fixed高844，但admin-dialog高1327px（max-height:100%未生效），admin-dialog-body高1147px且overflow:auto，body锁定overflow:hidden；确认按钮top1079px。
- 修复BDialog/移动CSS的高度约束和flex/grid收缩，确保长内容在弹窗body内滚动，标题/关闭/确认均可达，不把手机安全区/底栏盖住。可能需要明确viewport最大高度和min-height:0，不仅100%。不能通过测试force点击掩盖。
- 独立脚本 `OBH_FIXTURE_PROFILE=polish PYTHONUTF8=1 python scripts/polish_admin_queue_check.py` 可复现真实审核 → 下一项 → 作者通知（仅隔离API5186/18086），本脚本暂因该bug失败。

另请检查确认弹窗/个人页/通知/存储新增页面的手机可见按钮高度≥40px、横向无溢出。最终运行build/test/audit并记录实际结果，完成后停止修改前端，Codex会做最终路由巡检和上线。

## 初始会话请求不能令全站无限白屏

审查发现main.ts在 `auth.restore()` 完成后才mount，而当前browserSession使用的fetch没有超时，index.html的app为空。请给启动恢复加有界等待（如8秒，AbortController实际取消请求，不留下可迟到覆盖状态的promise），等待期间有符合原主题的简短加载提示。超时进入可访问公共页面和可重试的连接提示；不能把超时当确定注销、删除cookie或重放写请求。保持现有cookie恢复成功与登录守卫行为。只改必要初始化/会话GET路径，勿为了此项重构所有接口。

## 最终实图：个人中心常用入口仍被账户设置挤到下面

最新 `.runtime/comprehensive-polish-20260925/final-routes-webkit/me.png` 中，身份与退出已前置，但紧接着是完整“显示名”“修改密码”表单，常用的我的作品/基准/通知被这些低频设置挤到后面。请手机顺序明确为：身份摘要（含退出）→常用功能（作品/基准/基准集/通知等）→低频设置（显示名/密码可以折叠或排后）。不能把“身份信息”与整个账户设置表单当同一个优先块。保留桌面顺序/外观。
