# CampusLoop终端体验

日期：2026-10-17。目标是让课堂演示清晰、日常操作顺手，延续常见命令行工具的文字与编号操作方式。

2026-10-18补充复核：商品详情增加公开卖家评分，已完成订单增加评价回看；隐藏评价不计入公开评分、页面不重现原文。当前93项测试通过，完整录像稿见[demo-script.md](demo-script.md)。下方91项为最初终端优化时的历史验证记录。

2026-10-18兼容性修复：补齐Windows PowerShell 5.1在VT初始关闭时的实际启动验证。此前只在VT已开启的交互环境验证，遗漏了宿主启动Java时恢复旧控制台模式的情况。现先成对通知宿主进入/退出原生应用阶段，再启用VT。Windows颜色支持必须经启动脚本实际确认；能力失败或未确认时，`always`也使用纯文本。

## 视觉约定

| 表达 | 用途 |
| --- | --- |
| 青色 | 品牌、标题、选项编号、输入提示、当前交易阶段 |
| 终端原有前景色 | 正文与交易信息 |
| 灰色 | 次要说明、字段标签、未到达阶段、取消或下架状态 |
| 绿色 | 成功反馈、可售或已完成状态、已到达的历史阶段 |
| 黄色 | 等待处理状态、已知缺陷 |
| 红色 | 操作失败、检查异常 |

采用终端基础调色板，不在程序里指定背景或字体。颜色强化文字含义，纯文本保留相同信息。标题只用短分隔线，内容按阅读顺序纵向排列，保留原有滚动历史与编号操作。

以下预览由本次真实Java进程的ANSI输出渲染，采用常见Windows深色调色板和本机字体，**不是终端截图**。实际颜色与字形由用户终端主题决定。

![首页实际输出渲染](assets/terminal-home.png)

## 两项实用改进

### 匹配结果按决策顺序展示

每件商品分为标题与价格、可核算的得分、缺陷声明三部分。分数仍来自原有算法与一致舍入规则；长标题和缺陷按中文显示列宽折行，保留完整内容。缺陷声明在结果中直接可见。

### 订单详情展示进度与下一步

进度表示已经到达的阶段：下单、接单、交付、确认。当前阶段有括号和颜色双重标记，已到达的前序阶段用绿色。已取消订单单独显示“流程终止”，不推测取消前经过了哪些阶段。

同一订单对不同查看者使用不同说明：卖家完成交接后标记交付，买家验收后确认，管理员得到观察说明。提示来自订单状态与当前查看者，查看不会写入状态或事件；真正的操作仍由原服务层校验权限和状态迁移。

![卖家订单详情实际输出渲染](assets/terminal-order.png)

这些属于展示与操作体验完善。报告的两条核心特色仍为可解释匹配、不可变快照与业务时间线，不把配色单独包装成业务创新或新设计模式。

## 兼容与操作

默认启动方式保持一致：

```powershell
powershell -ExecutionPolicy Bypass -File .\run.ps1 --demo
```

可选参数：

```powershell
# 显式关闭颜色
powershell -ExecutionPolicy Bypass -File .\run.ps1 --demo --no-color

# 在已确认支持的终端开启颜色，覆盖NO_COLOR偏好
powershell -ExecutionPolicy Bypass -File .\run.ps1 --demo --color=always
```

默认只对确认支持颜色的交互终端输出ANSI；重定向、未知主机、`TERM=dumb`、非空`NO_COLOR`自动使用纯文本。Windows脚本先通知PowerShell进入原生应用阶段，再启用VT处理，最后成对通知结束并恢复输出模式。这样避免Windows PowerShell 5.1在调用Java时把刚开启的VT再次关闭。能力探测失败或直接启动Java而未确认支持时，强制颜色也退化为纯文本；不凭WT_SESSION等终端名称推断实际模式。

此做法依据[Microsoft的控制台模式说明](https://learn.microsoft.com/en-us/windows/console/setconsolemode)、[VT序列说明](https://learn.microsoft.com/en-us/windows/console/console-virtual-terminal-sequences)和[PowerShell宿主的应用阶段通知](https://learn.microsoft.com/en-us/dotnet/api/system.management.automation.host.pshost.notifybeginapplication)。自动关闭颜色遵循[NO_COLOR约定](https://no-color.org/)。无需安装颜色库、修改注册表或修改PowerShell配置文件。老师使用`run.ps1`会重新编译，并统一中文输入输出编码。

终端列宽由启动脚本提供。长中文字段按保守显示列宽折行，标题和标签不使用依赖字体的表格边框。复杂组合字形的实际显示仍由终端字体决定。

## 本次验证

- 91项自动测试通过：涵盖原交易回归、自动颜色退化、参数错误、彩色与纯文本内容一致、提示前重置、中文完整折行、取消分支与角色指引、展示只读。
- Windows PowerShell真实交互：默认模式自动着色、中文匹配输入、订单操作、隐藏口令输入均正常。
- 彩色与默认纯文本的真实进程均跑通完整成交、评价、12/12一致性检查及CSV导出。
- 预览基于上述实际输出，已逐张查看；日志位于`build/review-terminal-*-output.txt`。

完整实跑记录见[test-results.md](test-results.md)。
