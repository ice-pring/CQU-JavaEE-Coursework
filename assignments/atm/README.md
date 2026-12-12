# ATM 继承与多态课程项目

项目按课堂 ATM 案例开发，提供控制台与 Swing 界面、完整软件工程报告和 13 份 UML 图。

## 先看哪里

- `submission/`：按现有提交文件名保存代码 ZIP 和 DOCX。封面的个人信息由提交者填写。
- `docs/ATM软件工程报告.md`：可维护的报告正文。
- `docs/diagrams/`：用例、架构、类、活动、时序与状态图，含 PUML 图源、PNG 和 SVG。
- `PLAN.md`：范围、路线和完成条件。

## 运行

安装 JDK 17 或更高，确认 `java`、`javac`、`jar` 在 PATH 中。在项目根目录执行：

```powershell
# 图形界面，默认数据保存到 data/
powershell -ExecutionPolicy Bypass -File .\run.ps1

# 控制台，每次从演示数据重新开始
powershell -ExecutionPolicy Bypass -File .\run.ps1 -Mode cli -Memory

# 文件模式控制台，退出重启保留数据
powershell -ExecutionPolicy Bypass -File .\run.ps1 -Mode cli

# 客户程序关闭后，审核同一 data/ 中的存款
powershell -ExecutionPolicy Bypass -File .\run.ps1 -Mode maintenance
```

也可以双击 `run.bat`，或在 IntelliJ IDEA 中将项目 SDK 设为 JDK 17，运行 `src/Main.java`。首次启动创建演示快照，后续启动不覆盖数据。需要独立数据时传 `-DataDirectory demo-data`，不必删除已有记录。

| 账号 | 教学 PIN | 可用余额 | 总余额 |
| --- | --- | --- | --- |
| 12345 | 54321 | 1000.00 | 1200.00 |
| 67890 | 98765 | 2000.00 | 2000.00 |

后台教学 PIN 为 `24680`。初始待审核记录为 `DEMO-PENDING-001`，金额 200 元。后台输入列表显示的完整编号即可审核。内存模式不能跨进程保留款项。

## 业务规则

取款使用 100 元钞票，提供 100、200、500、1000、2000 元选项和取消，每日上限 5000 元。存款、转账单笔上限 20000 元，0 元取消。信封存款先增加总余额，独立后台审核后增加可用余额。系统内转账同时提交双方和流水。错误 PIN 连续三次锁定五分钟，会话空闲五分钟结束。

GUI 处理中禁用重复提交，处理完成后可关闭。终端有 `System.console` 时 PIN 不回显；IDE 或重定向输入可能回显，演示请使用教学数据。

## 设计模式与代码定位

| 内容 | 位置 |
| --- | --- |
| 命令模式与继承 | `src/atm/transaction/Transaction.java` 和六个子类 |
| 简单工厂 | `src/atm/transaction/TransactionFactory.java` |
| 策略模式 | `src/atm/service/WithdrawalPolicy.java`、`src/atm/security/PinHasher.java` |
| 仓储接口 | `src/atm/persistence/StateStore.java` |
| 会话控制与多态入口 | `src/atm/ATM.java` |
| 业务提交边界 | `src/atm/service/BankDatabase.java` 的 `update` |

简单工厂不等于 GoF 工厂方法，抽象 `execute()` 不等于模板方法。报告逐项分析采用理由、收益、成本和改进方向。

## 构建与验证

`build.ps1` 以 `--release 17 -Xlint:all -Werror` 编译并生成 `build/atm.jar`。可直接运行：

```powershell
java '-Dfile.encoding=UTF-8' -jar build/atm.jar --cli --memory
powershell -ExecutionPolicy Bypass -File .\test.ps1
```

验证记录保存在 `docs/test-results.md` 和 `docs/ui-test-results.md`。业务代码没有第三方依赖，测试使用 Java 自定义断言。

## 文档和图的维护

DOCX 可直接阅读，报告参照所提供的2019年论文格式说明组织为七章，采用小四宋体、Times New Roman、黑体标题、固定20磅行距、三线表和分章图表编号。修改报告源后可使用 `tools/build_report.py` 生成 DOCX，该脚本需要 python-docx、Pillow 和 lxml。输出文件名和字体规则保存在 `docs/report-format.json`。

目录和图表清单使用经检查的页码及内部链接，正文大幅增删后应更新页码；字体包检查可运行 `tools/audit_report.py`。仅保留 DOCX 提交文档，不提供 PDF。

图源由 `tools/generate_diagrams.py` 管理，需要本机提供 PlantUML JAR，通过 `--jar 路径` 指定。UML 使用宋体，保留 PUML、PNG 与 SVG。此依赖只用于维护图，运行 ATM 不需要安装。

## 当前边界

这是单机教学模拟。模拟出钞只改工作副本，真实现金交付需要预约、回执和对账。快照摘要检查损坏，不是防篡改签名；本地数据未加密。当前实现没有跨行服务、真实设备、幂等恢复或完整安全审计。详细取舍见报告。
