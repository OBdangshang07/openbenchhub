# 最终三项整合，完成后冻结前端

目前Codex已通过 Chromium/WebKit 各63页×6尺寸（756组）：无溢出/裁切/页头重叠/过小可见按钮/JS错误；桌面6页×2尺寸主题/页头对照通过。上传取消、邮箱SPA往返、草稿保护6项也通过。不要重做已通过部分。

1. **手机个人中心顺序仍不符合要求**：`.runtime/comprehensive-polish-20260925/final-routes-webkit/me.png` 中身份和退出下面就是完整显示名/修改密码表单，常用入口仍被挤下去。手机顺序请改为身份摘要+退出 → 常用功能入口（作品/基准/基准集/通知等） → 低频账号设置（显示名/密码）。只排版，桌面原样。不要把整个账户设置都放进高优先级身份块。
2. **启动加载提示不要重新引入被用户否决的“衡”字图标**：index.html新加载占位请使用已有favicon.svg几何标记或仅OpenBenchHub字样，继续原品牌。无需imagegen或新设计。
3. **恢复重试的迟到响应竞态**：auth.restore() 在请求开始记下sessionEpoch，成功/401/其他错误分支只有代次未变化时才写user/clearSession/restoreError。现在retryRestore后用户可在登录页完成新登录，旧session请求的401虽然client不清状态，但store catch仍会无条件clearSession，或者旧200会覆盖新账号。请修复并加入store级真实竞态测试，保持8秒真实abort与失败可重试。

完成build/test/audit，更新交付文档后停止修改，Codex将只做针对复测与发布。已有iframe/主题/路由大范围巡检无需你再重跑。
