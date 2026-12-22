# 贡献指南

感谢你关注 **青绣知作 · Qingxiu Loom**。这是一个以青海民间刺绣资料为起点、强调「来源可核验、编辑可恢复、AI 受控操作」的 Java Web 数字博物馆与纹样共创项目。提交前请先读 [README](README.md)、[docs/README.md](docs/README.md) 与 [AGENTS.md](AGENTS.md)。

## 开发环境

1. 安装 JDK 17、Python 3；AI 服务需要 Node.js 22.19+；MySQL 8.0.16+（生产/完整数据模式）。Windows 使用 PowerShell 7。
2. 运行环境检查：`deploy/check-env.ps1`（Windows）或 `bash deploy/check-env.sh --local`（Unix/macOS/Linux）。
3. 复制 `config/application.example.properties` 为 `config/local.properties`，按需填写本地配置；**不要提交真实密钥、数据库口令或内部 token**。
4. 启动：Windows `.\start.ps1`；Unix/macOS `./start.sh`（详见 [docs/deployment.md](docs/deployment.md)）。首次启动会把锁定依赖下载到 `.tools/`。

## 修改原则

- **Java/JSP 是业务主体**：页面由 `PageServlet` + JSP 服务端渲染，`assets/js/site.js` 只做分页面增强；不要用前端隐藏按钮代替服务端权限校验。
- **数据与事务**：作品以版本化 `design_json` 为真相；写作品必须校验 owner + revision，快照与工作副本在同一事务；参数使用 `PreparedStatement`。
- **AI 是受限协作者**：模型只负责选择动作/填参/说明；不得生成任意 URL、DOM 选择器、JS、SQL、Shell；读/说/做分别走只读工具、`submit_answer`（含 `suggestions` 选项）、`submit_site_plan`。业务权限、归属、CSRF、revision 始终由 Java/API 校验。协议见 [docs/ai-architecture.md](docs/ai-architecture.md) §15–§16。
- **素材与来源红线**：活动素材必须有逐张可核验的原件、来源与许可；AI 提取重绘不是新的传统原件；50 枚活动素材与 5 组隔离图口径不要随意改。见 [docs/heritage-sources.md](docs/heritage-sources.md)。
- **视觉**：靛青、纸白、绣线金、少量朱红；不默认引入前端框架/外链 CDN；新交互需覆盖加载、空、错误、禁用、键盘焦点与移动端。设计规范见 [docs/design.md](docs/design.md)。
- **文档归属**：架构/API/数据库/部署/设计/状态各有唯一所有者，见 [docs/README.md](docs/README.md)。状态变更回到 `TASKS.md`，不要把设计写成已实现。

## 提交前检查

```bash
# 编译与依赖（首次会下载到 .tools/）
python3 -S scripts/bootstrap.py

# JS 语法与纯前端契约
find src/main/webapp/assets/js -name '*.js' -not -path '*/vendor/*' -print0 | xargs -0 -n1 node --check
node --test tests/editor-contract.test.mjs tests/work-store.test.mjs tests/site-command-contract.test.mjs tests/studio-papercraft-contract.test.mjs tests/studio-ai-clear-contract.test.mjs tests/studio-ai-full-contract.test.mjs tests/admin-role-contract.test.mjs tests/recognition-contract.test.mjs tests/ai-image-vision-contract.test.mjs tests/adaptive-ai-trigger-contract.test.mjs tests/recognize-page-contract.test.mjs tests/motion-contract.test.mjs

# AI 服务语法（需 Node 22.19+）
cd ai-service && npm ci && npm run check && cd ..

# 文档/契约检查（已知：Java/JSP 占比 47.17% 低于内部 50% 目标，当前会失败；不要用它冒充通过）
python3 -S scripts/check_project.py

# 本地服务启动后（需要 MySQL/演示数据）
python3 -S tests/http_smoke.py
```

- 部署相关脚本与检查见 [deploy/README.md](deploy/README.md)、[docs/deployment.md](docs/deployment.md)。
- 提交/PR 请说明：改了什么、为什么、如何验证、未验证项、是否触及数据/权限/AI 协议/素材口径。
- 不提交 `.runtime/`、`.tools/`、`target/`、`dist/`、`node_modules/`、`config/local.properties`、`deploy/deploy.env`、密钥与部署日志。

## 安全与素材问题

- 安全漏洞请按 [SECURITY.md](SECURITY.md) 私下报告，不要公开 issue 中贴出密钥或可利用细节。
- 发现素材来源/许可问题请停止继续传播该素材，并在 issue 中说明文件路径与证据；不要用未核验图片补位。
