# Agent 创作循环设计

> 状态：目标设计。当前实现只覆盖“检索 → 单次提案 → 用户应用”，还没有完成“渲染沙箱 → 视觉复核 → 自动修正 → 再复核”的闭环。本文不把未实现能力写成已完成。

## 1. 设计原则

1. **Agent 不直接写数据库、不直接改已保存作品。**
2. **先观察，再提案；先预览，再应用。**
3. **视觉复核是循环的一部分，不是回答后的装饰。**
4. **用户明确确认后才提交**，提交必须可撤销。
5. **只展示真实工具调用和状态**，不展示模型隐含思维链。
6. 每轮有硬预算，失败保留原稿。

## 2. 闭环状态机

```mermaid
stateDiagram-v2
  [*] --> INTAKE
  INTAKE --> OBSERVE
  OBSERVE --> CLARIFY: 任务不明确
  CLARIFY --> PLAN: 用户补充
  OBSERVE --> PLAN: 任务明确
  PLAN --> RETRIEVE
  RETRIEVE --> PROPOSE
  PROPOSE --> VALIDATE
  VALIDATE --> PROPOSE: 硬校验失败
  VALIDATE --> SANDBOX_RENDER: 通过
  SANDBOX_RENDER --> REVIEW
  REVIEW --> REVISE: 需要修正且预算未用尽
  REVISE --> PROPOSE
  REVIEW --> AWAIT_USER: 通过 / 预算用尽
  AWAIT_USER --> APPLIED: 用户确认
  AWAIT_USER --> DISCARDED: 用户放弃
  APPLIED --> [*]
  DISCARDED --> [*]
```

### 状态说明

| 状态 | 服务端/客户端 | 产出 | 终止条件 |
| --- | --- | --- | --- |
| `INTAKE` | Java 校验用户、作品、revision、CSRF | 一次受限 run | 越权/过期立即拒绝 |
| `OBSERVE` | 浏览器取当前 design + canvas + 版面复核；服务端取作品归属 | 观察快照 | 无作品则空态 |
| `CLARIFY` | Agent 只问一个关键问题 | 澄清文本 | 不反复追问 |
| `PLAN` | Agent 说明本轮目标，不写隐含推理 | `plan` 摘要 | 计划必须受控 |
| `RETRIEVE` | 只读工具：来源、素材、DNA、当前画布 | 真实 sourceId/assetId | 工具预算用尽即停 |
| `PROPOSE` | 只生成 `ADD_MOTIF` / `TRANSFORM_MOTIF` / `SET_BACKGROUND` / `REORDER` 等白名单操作 | `proposalId + baseRevision + actions` | 每轮最多 3 个提案 |
| `VALIDATE` | Java 校验素材、坐标、对象数、revision、归属；浏览器再校验 schema | `ValidationReport` | 硬错误不允许渲染 |
| `SANDBOX_RENDER` | 浏览器把 proposal 应用到**克隆 design**，不碰当前画布 | 预览图 + 对象 diff | 渲染失败即回退 |
| `REVIEW` | 几何审查必选；视觉模型可选 | `ReviewReport` | 见第 5 节 |
| `REVISE` | 把复核结果作为**受控工具结果**交给 Agent | 新 proposal | 最多 2 次修正 |
| `AWAIT_USER` | 显示 diff、来源、警告和“应用/放弃” | 用户决定 | 超时自动放弃 |
| `APPLIED` | 单事务写入版本，记录 undo | 新 revision | 只执行一次 |

## 3. 一次运行的输入与输出

### 输入

```json
{
  "task": "把当前画面整理成方形中心构图，保留已有图案",
  "workId": "3",
  "baseRevision": 7,
  "design": {
    "canvas": { "width": 600, "height": 600, "background": "#182E43" },
    "objects": [
      { "id": "m1", "asset": "minhe-apron-peony-medallion", "left": 300, "top": 300, "width": 360, "angle": 0 }
    ]
  },
  "review": {
    "score": 82,
    "issues": ["1 组图案重叠较多"],
    "summary": "画布 600×600，2 枚图案，覆盖约 34%，越界 0 枚，明显重叠 1 组，重心居中。"
  }
}
```

### 提案

```json
{
  "proposalId": "p_01",
  "baseRevision": 7,
  "summary": "把主团花置于中心，保留原有枝叶，降低左上密度。",
  "actions": [
    { "type": "ADD_MOTIF", "assetId": "minhe-apron-peony-medallion", "left": 300, "top": 300, "width": 360 },
    { "type": "SET_BACKGROUND", "color": "#182E43" }
  ],
  "evidence": ["H05"],
  "warnings": ["不使用未核验素材"]
}
```

### 复核

```json
{
  "proposalId": "p_01",
  "mode": "GEOMETRY",
  "hardFailures": [],
  "warnings": ["右下留白较大"],
  "metrics": {
    "objects": 2,
    "coveredPercent": 34,
    "outside": 0,
    "overlapPairs": 1,
    "centered": true
  },
  "suggestedFix": "将第二枚图案向中心移动约 40px，或缩小到 300px。"
}
```

## 4. 工具循环

```text
观察
  ├─ read_current_design（Java/浏览器，只读）
  ├─ audit_layout（浏览器，确定性）
  └─ render_thumbnail（可选，不上传原图）
检索
  ├─ search_heritage_sources
  ├─ search_motif_assets
  └─ get_pattern_dna
提案
  └─ propose_design_edit（只提案，不写库）
复核
  ├─ validate_design_patch（Java，硬校验）
  ├─ render_design_preview（浏览器沙箱）
  └─ review_layout（几何；可选视觉提供者）
```

- 模型不能调用 SQL、Shell、任意 URL、文件系统或权限工具。
- `propose_design_edit` 每轮只能使用**本轮检索到的 assetId**。
- 服务端以 `baseRevision` 防止覆盖用户在新标签页的修改。
- 复核结果以工具结果返回模型，不让模型自己声称“看过了”。

## 5. 视觉复核的两层

### 5.1 必选：确定性版面审查

在真实浏览器画布上计算：

- 对象是否越界或被裁切
- 包围盒重叠比例
- 画面覆盖率和空白比例
- 视觉重心是否偏离
- 对象数量/尺寸是否超出上限
- 素材是否通过核验

这些是硬约束，不能由 LLM 自评替代。

### 5.2 可选：视觉模型审查

只有配置了多模态提供者时才启用：

- 只上传**缩略图**，不上传原图或用户身份信息。
- 返回结构化问题，不给百分比置信度。
- 没有视觉提供者时，界面明确写“当前仅做版面复核”，不能称“AI 看懂针脚”。
- 视觉建议作为软问题，不直接覆盖用户决定。

## 6. 修正规则

- 每次复核后最多修正 **2 次**；总共最多 **3 个提案**。
- 修正必须引用上一轮的具体 `ReviewReport`，不能重新抽取无关素材。
- 修正只允许改本轮提案涉及的对象；不能借机删除用户未要求的图案。
- 修正后重新走 `VALIDATE → SANDBOX_RENDER → REVIEW`。
- 超过预算仍存在软问题时，返回**最佳提案 + 明确警告**，由用户决定是否应用。

## 7. 用户确认与事务

1. 用户看到：操作列表、来源、复核分数、警告、预览。
2. 用户点“应用提案”后，Java 重新检查：登录、作品归属、`baseRevision`、素材许可、对象上限。
3. 事务内写入新 `design_json`、版本快照和 `proposalId` 审计记录。
4. 返回新 revision；浏览器只保留一次可撤销操作。
5. 用户不确认则丢弃沙箱，不改当前画布。

## 8. 过程展示

- 小浮窗只展示真实事件：`检索素材`、`读取 DNA`、`生成提案`、`版面复核`、`修正 1/2`、`等待确认`。
- 不展示隐藏推理、模型内心独白或伪置信度。
- 浮窗默认约 240px 宽，可收起为一条状态；不占用画布主区域。
- 失败时保留最后一步和错误码，不伪造成功。

## 9. 预算与鲁棒性

- 单次运行：最多 8 个模型回合、12 次工具调用、60 秒。
- 单次修正：最多 2 轮复核。
- 提案最多 20 个对象；坐标/尺寸/角度有硬范围。
- 超时、取消、模型失败、素材失效：保留原稿，返回可重试错误。
- 运行状态可持久化以便刷新恢复；在未完成前按“不保证跨进程恢复”处理。
- AI 服务不可用时，工坊仍可手动编辑、保存和导出。

## 10. 当前实现与差距

| 能力 | 当前 | 目标 |
| --- | --- | --- |
| 只读资料工具 | 已实现 | 保持 |
| 单次构图提案 | 已实现 | 保持 |
| 用户确认应用 + 撤销 | 已实现 | 保持 |
| 浏览器版面复核 | 已实现基础几何审查 | 接入循环 |
| 修正后重新提案 | 未实现 | 最多 2 次 |
| 视觉模型审查 | 未实现 | 可选提供者 |
| 小浮窗过程 | 已接工具事件 | 展示完整状态机 |
| 服务端 proposal 持久化/审计 | 未实现 | 事务审计 |

## 11. 验收场景

1. “把团花移到中心”：提案只移动目标对象，不新增素材。
2. 提案把对象放到画布外：硬校验失败，不进入预览。
3. 重叠严重：复核标记，Agent 修正一次后通过。
4. 使用未检索素材：服务端拒绝。
5. 用户取消：原画布不变。
6. 应用后撤销：对象和背景回到应用前。
7. AI 超时：当前草稿保留，可重试。
8. 视觉提供者未配置：界面只写“版面复核”，不冒充视觉理解。
