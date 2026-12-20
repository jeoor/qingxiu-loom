# 样式 token 速查

本文件是 [设计规范](design.md) 的短附录，不另立一套视觉规范。Token 值以 `assets/css/tokens.css` 和 `app.css` 为准；冲突时先改实现、再同步本表。

## 语义 token

| Token | 当前值 | 用途 |
| --- | --- | --- |
| `--ui-space-1…8` | 4/8/12/16/24/32/48/64px | 间距阶梯 |
| `--layout-gutter` | `clamp(22px,4vw,56px)` | 页面左右留白 |
| `--content-inset` | `clamp(16px,2.5vw,32px)` | 容器内缩 |
| `--control-height` | 44px | 最小触控高度 |
| `--control-pad-x` / `--control-pad-y` | 16px / 12px | 控件内边距 |
| `--surface-pad` | 16px | 卡片/普通面板 |
| `--surface-pad-lg` | 24px | 大面板/弹窗分栏 |
| `--field-pad` | 8px 12px | 输入框/文本域 |
| `--dialog-pad` | 24px；移动端 16px | 弹窗内容区 |
| `--tag-pad` | 4px 12px | 标签/状态 |
| `--mobile-text-body` | 16px | 移动正文 |
| `--mobile-tap` | 44px | 移动端命中区 |
| `--chat-textarea-pad` | 8px；桌面文本域实际使用 10px 14px 6px，移动 12px 14px | 输入框内边距；不得降为 4px |
| `--chat-composer-pad` | 桌面 24px 32px 16px；≤800px 16px 16px 12px | 发送区外内边距 |
| `--radius-xs/sm/md/pill` | 2/4/8/999px | 档案硬角、控件、胶囊 |

## 不可破坏的规则

- 含文字的表面禁止 `padding: 0`；输入框左右至少 12px，移动至少 14px。
- 主要按钮至少 44px；移动触控热区 44×44；相邻目标间距至少 8px。
- 胶囊只用于筛选、状态、短操作；不用于卡片、账号条或大容器。
- 引用回复使用评论底部圆形图标 + `aria-label`，不额外放“引用”长按钮。
- 弹窗内容区使用 `--dialog-pad`；移动端 16px，分栏改单列。
- 新样式提升 CSS/JS `?v=` 版本；不要在局部重复造第二套间距体系。
- 图片失败、空数据、无权限都要有明确状态，不伪造内容。

## 验收

1. 1440 与 390 宽度无横向溢出，文字不贴边
2. Computed Style：含文字容器 padding 非 0；输入框 padding 左右 ≥12px
3. 键盘可操作，`:focus-visible` 可见
4. 关闭弹窗/抽屉/菜单后焦点返回、滚动恢复
5. 页面无控制台错误；动效不阻塞导航
6. 图片/Logo/favicon 通过图床加载；规则带正确前导 `/`

完整架构、组件、AI、动效和内容真实性规则见 [design.md](design.md)。
