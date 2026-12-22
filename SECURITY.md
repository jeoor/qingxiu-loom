# 安全策略

## 支持范围

本项目是课程/研究型 Web 应用，当前仅维护 `main` 分支的最新版本；生产部署地址与运维配置由部署者自行管理，不写入仓库。开源仓库不包含生产密钥、数据库口令、SSH 私钥、内部 token 或真实用户数据。

## 报告安全问题

请优先使用 GitHub 仓库的 **Security → Report a vulnerability**（私密安全公告）提交，或联系仓库维护者私信。请不要在公开 issue 中发布：

- API key、数据库口令、`AGENT_INTERNAL_TOKEN`、`CHAT_ENCRYPTION_KEY`、SMTP 口令、SSH key；
- 可直接利用的 SQL 注入/越权/会话固定/CSRF 复现步骤与真实用户数据；
- 未修复漏洞的详细利用代码。

报告时请附：受影响版本/提交、环境（本地/生产）、最小复现步骤、影响范围、建议修复（如有）。我们会在确认后尽快修复并在合适时公开致谢。

## 安全边界（部署前请核对）

- **机密只走环境或被忽略的本地配置**：`config/local.properties`、部署环境变量/`deploy/deploy.env` 不入库；截图、日志、文档、提交记录不得出现真实密钥或用户数据。
- **AI 权限**：模型只调用白名单只读工具与站点动作；`SiteCommandPlan` 由 Java 校验归属/公开性/参数，浏览器不能执行任意 URL/DOM/JS/SQL/Shell；写操作确认、删除需二次勾选；CSRF/会话/权限由 `SecurityFilter` 与业务服务执行。
- **生产**：HTTPS、反向代理 + 外部 Tomcat、独立 systemd AI 服务（仅回环监听）；数据库应用账号最小权限，迁移使用独立管理员账号；备份后再部署。
- **文件上传**：只接收 JPEG/PNG/WebP，校验类型/大小/解码；头像存放在 webroot 之外；不按用户提供的 URL 拉取远程图片。
- **设备权限**：全站 `Permissions-Policy` 固定 `camera=(), microphone=(), geolocation=()`；仅 `/recognize` 同源页面放开 `camera=(self)`（其余仍禁用）。相机画面只在浏览器内通过 `getUserMedia` 预览并裁切，不录制、不上传视频或原图；上传的只是 384px JPEG 缩略图。系统相机入口需用户明确点击“使用系统相机”后才会触发 `<input capture>`。
- **密码与会话**：BCrypt cost 12 存储新密码（旧 PBKDF2 登录成功后升级）；Session Cookie HttpOnly/Secure（HTTPS）；写请求 CSRF；退出使会话失效。AI 登录会话内容使用 AES-GCM（`CHAT_ENCRYPTION_KEY`，32 字节随机数 Base64）；密钥缺失时拒绝落库。
- **依赖**：优先使用锁定版本，升级前检查变更与许可；不要为“跑起来”临时放宽 CSP/关闭 CSRF/把密钥写进前端。

## 已知非目标

- 纹样识别是自研两阶段算法（多描述子召回 + ORB-lite/相似 RANSAC + 轻量逻辑回归）；视觉理解不另设独立多模态模型，直接复用全局 DeepSeek（`DEEPSEEK_API_KEY` / `DEEPSEEK_MODEL=deepseek-flash`，走现有 Agent 服务）做带图提问与识图页 AI 视觉复核；AI 结果不能替代馆藏来源或文化断代依据。
- `python -S scripts/check_project.py` 的 Java/JSP 占比门禁（当前约 47.03%）是项目内部质量目标，不是安全边界；不要为通过它牺牲实现质量。

更多实现边界见 [docs/ai-architecture.md](docs/ai-architecture.md)、[docs/architecture.md](docs/architecture.md)、[docs/heritage-sources.md](docs/heritage-sources.md)。
