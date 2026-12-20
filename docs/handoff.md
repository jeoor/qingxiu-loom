# Agent 交接与协作协议

本文件只规定接手流程和模块边界；进度、阻塞与下一项工作唯一维护在 [TASKS.md](../TASKS.md)。不复制另一份状态表。

## 接手顺序

1. 读根目录 [AGENTS.md](../AGENTS.md)，保留用户最新指令优先级。
2. 读 [TASKS.md](../TASKS.md) 的当前任务与验证证据；先核对文件/服务实际状态，不把文档目标当成已实现功能。
3. 按任务选择 [定位](product-positioning.md)、[架构](architecture.md)、[Agent 工具](ai-architecture.md)、[文化来源](heritage-sources.md)、[设计](design.md)、[API](api.md)、[数据库](database.md)。页面工作先读架构 2.1：Java/JSP 为主体；业务页面由 `PageServlet` + JSP 服务端渲染，`assets/js` 只做增强。旧 hash/JS 整页模板已归档，不能据旧文档误判当前入口。文档地图与维护规则见 [docs/README.md](README.md)。
4. 只有用户或适用指令授权才真正启动多 Agent；本协议本身不授权委派。

## 文件所有者与协作边界

| 模块 | 修改范围 | 交接必须说明 |
| --- | --- | --- |
| 视觉 | CSS、页面模板、生成概念和素材 | 参考图、实际截图、视口、可读性、来源和许可 |
| 编辑器 | 对象模型、变换、导出、撤销/版本 | JSON 版本、对象 ID、坐标/角度/层级、旧稿迁移与回归 |
| Agent | Pi 服务适配器、工具和 proposal | 工具输入/输出、权限、预算、确认与失败语义；mock/真实分开 |
| 资料 | 来源清单、样例/真实素材 manifest | 可支持主张、未知字段、图像许可、来源类型 |
| Java/数据 | Servlet/Service/DAO、SQL | 接口、事务、鉴权、迁移与实际测试库 |

多人工作时在 TASKS 的相应任务登记负责人/涉及文件。避免同时修改入口 `app.js` 和共享 tokens；由一个集成人协调接口。不要覆盖他人改动或擅自大规模重构。

每次交接给出：完成文件、契约变化、已执行检查与结果、未验证项、下一可执行项。截图和浏览器“看起来可用”不能替代业务鉴权与事务测试；编译通过也不能代替视觉验收。

## 持久记录

### 当前可用浏览器通道

本机直接 Playwright launch 曾因命名管道权限失败，REA 的受控浏览器通道已实际可用。工具发现后使用 `capture_browser_scenario`；典型参数如下，增加明确的 click/fill/press 等动作来验证交互。不要打印截图的 base64；解析结果后输出图片或保存为临时 PNG 再用 view_image 查看。

```json
{
  "browser": {"mode": "launch", "executable_path": "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe"},
  "start_url": {"url": "http://localhost:8080/studio"},
  "actions": [{"step_id": "ready", "action": "wait_for", "locator": {"kind": "css", "selector": "#studio-canvas"}, "state": "visible", "timeout_ms": 10000}],
  "environment": {"viewport": {"width": 1440, "height": 1000}, "locale": "zh-CN"},
  "capture": {"at_end": ["screenshot", "dom"], "events": ["console", "page-errors"]}
}
```

工具返回 `normalized_result.steps` 中的 artifact 与事件；必须检查每一步状态，不能只因调用成功就说测试通过。窄屏用 390×844；真实触摸设备仍需独立验收。

规则在 AGENTS，任务在 TASKS，模块地图与重大决策在 architecture；文化事实在 heritage-sources，生成图与提示词在 concepts。不要重新创建用户已删除的 `AGENT.md`，不要在聊天里保留唯一一份重要接口或状态。
