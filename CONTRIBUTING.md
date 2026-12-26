# 贡献指南

本项目是 **Java 17 + Tomcat 10.1 + JSP + MySQL** 的数字博物馆与纹样共创项目。提交前请阅读 [README](README.md) 与 [docs/README.md](docs/README.md)。

## 开发环境

1. 安装 JDK 17、Python 3；AI 服务需要 Node.js 22.19+；完整数据模式需要 MySQL 8.0.16+。
2. 复制 `config/application.example.properties` 为被忽略的 `config/local.properties`，按需填写配置；不要提交真实密钥、数据库口令或内部 token。
3. 启动：Windows `.\start.ps1`；Unix/macOS `./start.sh`。首次启动会用 `scripts/bootstrap.py` 下载锁定依赖并编译 Java，无需 Maven。

## 修改原则

- **Java/JSP 是业务主体**：页面由 `PageServlet` + JSP 服务端渲染，`assets/js/site.js` 只做分页面增强；不要用前端隐藏按钮代替服务端权限校验。
- **数据与事务**：作品以版本化 `design_json` 为真相；写作品必须校验 owner + revision，快照与工作副本在同一事务；参数使用 `PreparedStatement`。
- **AI 是受限协作者**：模型只负责选择动作、填参和说明；不得生成任意 URL、DOM 选择器、JS、SQL、Shell；权限、归属、CSRF、revision 始终由 Java/API 校验。协议见 [docs/ai-architecture.md](docs/ai-architecture.md)。
- **素材与来源红线**：活动素材必须有逐张可核验的原件、来源与许可；AI 提取重绘不是新的传统原件。见 [docs/heritage-sources.md](docs/heritage-sources.md)。
- **视觉**：靛青、纸白、绣线金、少量朱红；不默认引入前端框架或外链 CDN；新交互需覆盖加载、空、错误、禁用、键盘焦点与移动端。见 [docs/design.md](docs/design.md)。
- **文档归属**：架构、API、数据库、部署、设计各有唯一所有者，见 [docs/README.md](docs/README.md)。

## 提交要求

- 说明改了什么、为什么、如何验证、未验证项，以及是否触及数据、权限、AI 协议或素材口径。
- 不提交 `.runtime/`、`.tools/`、`target/`、`dist/`、`node_modules/`、`config/local.properties`、`deploy/deploy.env`、密钥与部署日志。
- 安全漏洞请按 [SECURITY.md](SECURITY.md) 私下报告，不要公开贴出密钥或可利用细节。
