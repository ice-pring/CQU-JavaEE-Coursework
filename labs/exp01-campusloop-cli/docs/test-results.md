# 测试记录

记录实际运行的命令、环境、通过/失败数量与修复情况。**只写真实运行过的结果**，不写未运行的结论。

## 环境

| 项 | 值 |
| --- | --- |
| 操作系统 | Windows（win32），shell 为 Git Bash；构建脚本为 Windows PowerShell 5.1 |
| JDK | 17.0.12（`D:\Program Files\Java\jdk-17`），`java.version=17.0.12` |
| 编译参数 | `javac -encoding UTF-8 --release 17 -d <输出目录> <源文件列表>` |
| 运行参数 | `java '-Dfile.encoding=UTF-8' -cp <类目录> <主类>`（引号必需，见 D011） |
| 第三方依赖 | 无 |

## 运行 1：首次执行（发现缺陷）

命令：

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
powershell -ExecutionPolicy Bypass -File .\test.ps1
```

结果：`build.ps1` 编译成功（22 个源文件）；`test.ps1` **通过 9 项，失败 1 项，退出码 1**。

失败项：

| 测试 | 现象 | 定位 |
| --- | --- | --- |
| 商品生命周期与非法迁移 | 期望抛 `IllegalStateException`（已预订商品不能再次批准），实际未抛异常 | `Listing.approve()` 只依赖迁移表，而 `RESERVED → AVAILABLE` 在表中合法（供「取消后释放」使用） |

修复：新增私有方法 `Listing.requireStatus(expected, actionLabel)`；`approve()` 要求前驱为 `PENDING_REVIEW`，
`releaseReservation()` 要求前驱为 `RESERVED`。同时说明一个设计结论：**迁移合法性与动作前置条件是两层检查，缺一不可**（见 decisions.md D007）。

附带修复的环境问题：脚本中 `-Dfile.encoding=UTF-8` 未加引号时被 PowerShell 拆分，java 报「找不到或无法加载主类 .encoding=UTF-8」。

## 运行 2：修复后回归

命令：同上（全量重新编译 + 运行测试）。

结果：

```text
PASS  商品生命周期与非法迁移
PASS  预订商品的释放/下架/售出分支
PASS  内容编辑限制与版本递增
PASS  价格校验与精度
PASS  缺陷声明与文本校验
PASS  订单生命周期与状态前驱
PASS  取消原因与操作者一致性
PASS  订单快照不可变
PASS  账号能力与冻结规则
PASS  评价评分边界与隐藏
通过 10 项，失败 0 项，合计 10 项
结果：全部通过
```

退出码 0。

## 运行 3：从干净目录构建（P0A 最终确认）

命令：删除 `build\` 后执行 `build.ps1` 与 `test.ps1`。

结果：编译 22 个源文件成功；测试 10 项通过 / 0 项失败；`test.ps1` 退出码 0。`campusloop.Main` 正常运行，退出码 0。

---

# P0B（仓储、服务层、交易闭环、评价、演示数据与菜单）

## 运行 4：P0B 首次执行

命令：

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
powershell -ExecutionPolicy Bypass -File .\test.ps1
```

结果：编译 **52 个源文件**成功（一次编译错误：`InMemoryRepository` 中把 `put(T)` 的方法引用直接传给
`Map.forEach`，参数不匹配；改为 `source.values().forEach(this::put)` 后通过）。

测试结果：**通过 30 项，失败 0 项，合计 30 项，用时 5146 毫秒**，退出码 0。服务层 T01–T18 与 T22 首轮即全部通过。

## 运行 5：干净重建（最终确认）

命令：删除 `build\classes` 与 `build\test-classes` 后执行 `build.ps1` 与 `test.ps1`。

结果：编译 52 个源文件成功；**通过 30 项，失败 0 项，用时 4039 毫秒**；`test.ps1` 退出码 0。

## 运行 6：演示模式命令行闭环（脚本化输入）

命令：

```bash
java -Dfile.encoding=UTF-8 -cp build/classes campusloop.Main --demo < build/cli-demo-input.txt
```

脚本执行的动作序列：管理员登录 → 审核通过一件待审核商品 → 买家（陈默）按类别与关键字筛选后下单 →
查看订单与商品状态 → 卖家（张小北）接单 → 标记交付 → 买家确认完成 → 提交 5 星评价 → 管理员查看订单与时间线 → 退出。

结果：退出码 0，输出 317 行，全程没有出现任何 `[失败]` 提示。时间线实际输出：

```text
#35 2026-10-13 20:48:53  创建订单｜操作者 U004｜状态 — -> 等待卖家接单｜买家确认下单摘要后创建订单；商品由「可售」转为「已预订」并绑定订单 O001
#36 2026-10-13 20:48:53  卖家接单｜操作者 U001｜状态 等待卖家接单 -> 等待交付｜卖家接单，等待线下交付
#37 2026-10-13 20:48:53  标记交付｜操作者 U001｜状态 等待交付 -> 等待买家确认｜卖家标记已交付，等待买家确认
#38 2026-10-13 20:48:53  买家确认完成｜操作者 U004｜状态 等待买家确认 -> 已完成｜买家确认完成；商品由「已预订」转为「已售」
#39 2026-10-13 20:48:53  提交评价｜操作者 U004｜状态 — -> 可见｜买家给出 5 星评价
```

## 运行 7：界面边界（T24 的已覆盖部分）

命令（各一次，均通过管道输入）：

| 场景 | 输入 | 实际结果 |
| --- | --- | --- |
| 输入流结束 | 空输入 | 正常打印退出说明并结束，退出码 0，无异常栈 |
| 不存在的演示账号 | `U999` | `[失败] 演示账号 U999 不存在`，无堆栈，可继续操作 |
| 非数字编号 | `abc` | `「abc」不是有效编号，请输入数字。`，重新询问 |
| 预算填 0 | `0` | `[失败] 价格必须大于 0`（预算 0 被拒绝） |
| 游客浏览 | 无筛选 | 列出 13 件可售商品（2 件待审核商品未混入） |
| 分页 | 结果超过 8 条 | 显示「本页 8 条，剩余 N 条」并等待回车继续 |
| 购买自己的商品 | 以 L014 的卖家身份下单 | `[提示] 这是你自己发布的商品，不能购买。` |

## 覆盖范围对照（服务层）

| 编号 | 测试方法 | 覆盖的需求点 |
| --- | --- | --- |
| T01 | `ServiceLayerTest.t01FullDealClosedLoop` | 注册登录 → 发布 → 审核 → 下单 → 接单 → 交付 → 确认 → 评价全链路，四类实体关联正确 |
| T02 | `ServiceLayerTest.t02PermissionsCannotBeBypassed` | 普通用户审核/下架/冻结/查用户被拒，管理员不参与交易，未登录被拒，注册只能建校园用户 |
| T03 | `ServiceLayerTest.t03CannotBuyOwnListing` | 购买自己的商品被拒，商品不被占用，无订单产生 |
| T04 | `ServiceLayerTest.t04SecondBuyerCannotTakeReservedListing` | 第二买家购买已预订商品被拒，仍只有一个未终结订单 |
| T05 | `ServiceLayerTest.t05NonOwnerSellerCannotAcceptOrHandover` | 非本单卖家与买家都不能接单/交付，状态、时间与事件均不变 |
| T06 | `ServiceLayerTest.t06NonBuyerCannotConfirm` | 非本单买家与卖家都不能确认，商品仍属原订单预订 |
| T07 | `ServiceLayerTest.t07CannotSkipPreconditions` | 跳过接单/跳过错交被拒，无半次更新 |
| T08 | `ServiceLayerTest.t08CancelReasonsAndReservationRelease` | 买家取消 / 卖家拒绝 / 卖家取消三种原因，预订绑定正确清除 |
| T09 | `ServiceLayerTest.t09ReorderAfterCancel` | 取消后商品不再被占用，新订单获得预订，旧订单保留 |
| T10 | `ServiceLayerTest.t10FrozenSellerStillFulfilsAndCancelGoesWithdrawn` | 冻结时下架可售与待审核商品；冻结卖家可履约；取消后转为下架而非可售 |
| T11 | `ServiceLayerTest.t11FrozenBuyerKeepsExistingOrdersOnly` | 冻结买家可确认既有订单并评价，不能新下单 |
| T12 | `ServiceLayerTest.t12UnfreezeDoesNotRelist` | 解冻不自动上架，必须重新提交审核后才能再次出售 |
| T13 | `ServiceLayerTest.t13NoCancelAfterHandoverAndNoDelistOfReserved` | 交付后不能取消；已预订商品不能下架/编辑/平台下架 |
| T14 | `ServiceLayerTest.t14RepeatedActionsRejectedWithoutExtraEvents` | 重复接单/交付/确认/取消/评价被拒且不增加事件 |
| T15 | `ServiceLayerTest.t15ReviewRestrictions` | 未完成订单、他人、卖家自评、评分越界、重复评价全部拒绝 |
| T16 | `ServiceLayerTest.t16AdminHidesReviewAndRecomputesSummary` | 隐藏只改可见性、原文保留、可见评价统计重算、原因可定位 |
| T17 | `ServiceLayerTest.t17SnapshotStableAfterPriceChange` | 取消改价后旧快照不变，新订单使用新版本与新价格 |
| T18 | `ServiceLayerTest.t18PendingAndRejectedListingsCannotBeOrdered` | 待审核/已下架/编辑后未重新审核都不能下单 |
| T22 | `CommitAtomicityTest.t22OrderCommitFailureLeavesNothingBehind` | 下单联动提交失败：商品、订单、事件、统计均无部分变更 |
| T22 | `CommitAtomicityTest.t22FreezeCommitFailureLeavesUserAndListingsIntact` | 冻结联动提交失败：账号与商品均保持原样 |

（P0B 阶段当时的「尚未运行」说明已由本文档末尾的最新一节取代。）

---

# P1A / P1B（可解释匹配、一致性检查、注解菜单）

## 运行 8：加入匹配与一致性检查后的全量测试

命令：

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
powershell -ExecutionPolicy Bypass -File .\test.ps1
```

结果：编译 **70 个源文件**成功；测试 **通过 43 项，失败 0 项**，退出码 0。

本轮测试过程中出现过一次失败，值得记录：`T23 故意异常能被定位且不改历史` 断言「订单数应为 3」而实际为 2。
核对后确认是**断言写错**（工作副本里只写入了测试新建的两条订单），实现没有问题，已把期望值改为 2 后通过。
另外一次编译错误来自 `Selection` record 的访问器与同名静态工厂冲突，改名后解决。

## 运行 9：演示模式完整闭环 + 一致性检查

命令：

```bash
java -Dfile.encoding=UTF-8 -cp build/classes campusloop.Main --demo < build/cli-demo-input.txt
```

脚本动作序列：管理员审核一件待审核商品 → 买家（陈默）以「生活用品 + 偏好地点 东区宿舍门口 + 预算优先」匹配，
并对比三种策略 → 选择第 1 名下单 → 卖家（张小北）接单 → 标记交付 → 买家确认完成 → 提交 5 星评价 →
管理员查看全部订单与时间线 → 执行一致性检查 → 退出。

结果：退出码 0，无任何 `[失败]`／`[错误]` 提示。关键片段：

```text
策略：预算优先（有效权重 40/100，未输入的分项不参与）｜符合条件的商品 3 件（按总分降序）
  1) L013 总分87.5 = 成色50.0 + 地点37.5
  2) L010 总分87.5 = 成色50.0 + 地点37.5
  3) L004 总分75.0 = 成色37.5 + 地点37.5
  4. 切换排序策略重看
  5. 对比三种策略的前 3 名
  0. 返回
【成色优先】 L013 总分84.0 = 成色64.0 + 地点20.0 …
【地点优先】 L013 总分95.0 = 成色20.0 + 地点75.0 …

订单详情：O001
   状态：已完成｜创建时间：2026-10-13 20:48:53
   商品：L013｜商品当前状态：已售（内容版本 v1）
   下单时快照：折叠小书桌｜15.00 元｜成色 良好｜交接 东区宿舍门口｜卖家声明无已知缺陷｜内容版本 v1

检查项 11 个：通过 11，失败 0（全部通过）
平台统计：
   用户：5（其中冻结 0）
   商品：15（待审核 1，可售 13，已预订 0，已售 1，已下架 0）
   订单：1（已完成 1，已取消 0）
   成交金额：15.00 元（按完成订单的快照价格求和）
   评价：1（可见 1）
   业务记录：本次运行共 39 条
```

## 覆盖范围对照（P1A / P1B）

| 编号 | 测试方法 | 覆盖的需求点 |
| --- | --- | --- |
| T19 | `MatchTest.t19PolicySwitchChangesOrder` | 同一数据切换三种策略得到三种不同排序 |
| T19 | `MatchTest.t19ContributionSumEqualsTotal` | 分项贡献求和等于总分、有效权重正确 |
| T19 | `MatchTest.t19PlanExampleTotals` | PLAN 6.1 示例：总分 65.0 = 价格30.0 + 成色20.0 + 地点15.0 |
| T19 | `MatchTest.t19DefaultsRenormalize` | 缺省偏好被去掉并按有效权重重新归一化 |
| T19 | `MatchTest.t19FiltersExcludeIneligible` | 下架/待审核/已预订/本人商品/冻结卖家商品不混入结果 |
| T20 | `MatchTest.t20BudgetBoundaryAndStableOrdering` | 预算 0/负数/非数字拒绝、恰好等于预算可入选（价格贡献 0）、超预算 0.01 排除、同分按价格与 ID 升序 |
| T20 | `MatchTest.t20PriceAndLocationScoreBoundaries` | 价格分与地点分边界，打分不改变商品 |
| T23 | `ConsistencyTest.t23ConsistencyCheckPassesOnNormalData` | 正常数据 11 项检查全部通过，统计与操作一致 |
| T23 | `ConsistencyTest.t23ConsistencyRequiresAdmin` | 普通用户与未登录不能执行检查 |
| T23 | `ConsistencyTest.t23ConsistencyCheckFindsDeliberateAnomalies` | 三处故意异常被分别定位到具体 ID，且检查不修改历史 |
| — | `MenuRegistryTest.menuAnnotationIsReadAndOrdered` | `@MenuAction` 元数据被真实读取、按 order 排序、真实调用 |
| — | `MenuRegistryTest.duplicateMenuOrderIsRejected` | 同一分组内编号重复被拒绝 |
| — | `MenuRegistryTest.realMenusAreRegistered` | 真实菜单项数量与标题（游客 4 / 校园用户 4 / 管理员 7） |

## 附：覆盖范围对照（P0A 领域模型，10 项）

| 用例 | 测试方法 | 覆盖的需求点 |
| --- | --- | --- |
| 商品生命周期与非法迁移 | `DomainModelTest.listingLifecycleAndIllegalTransitions` | 商品状态机、预订绑定、非法迁移拒绝 |
| 预订商品的释放/下架/售出分支 | `DomainModelTest.reservedListingCanBeReleasedOrWithdrawnButNotSoldTwice` | 取消释放、冻结下架、重新提交审核 |
| 内容编辑限制与版本递增 | `DomainModelTest.contentEditRequiresWithdrawnAndBumpsVersion` | 仅下架可编辑、version 只表示内容版本 |
| 价格校验与精度 | `DomainModelTest.priceValidation` | 价格范围、两位小数、非数字拒绝 |
| 缺陷声明与文本校验 | `DomainModelTest.defectDeclarationRules` | 有缺陷必填说明、无缺陷固定声明、空标题拒绝 |
| 订单生命周期与状态前驱 | `DomainModelTest.orderLifecycleAndStatePreconditions` | 订单状态机、跳过前置状态拒绝、交付后不可取消、重复动作拒绝 |
| 取消原因与操作者一致性 | `DomainModelTest.cancelReasonMustMatchActor` | 取消原因与角色绑定、保存原因/操作者/说明 |
| 订单快照不可变 | `DomainModelTest.orderSnapshotIsImmutable` | 快照固定价格/标题/成色/缺陷声明与内容版本 |
| 账号能力与冻结规则 | `DomainModelTest.userCapabilitiesAndFreezeRules` | 能力多态、冻结/解冻幂等、管理员不可冻结 |
| 评价评分边界与隐藏 | `DomainModelTest.reviewRatingBoundsAndHide` | 评分 1–5、内容去空白与限长、隐藏不删原文 |

---

## 覆盖范围对照（T21 / T24 / 命令行 / P2，本轮新增）

| 编号 | 测试方法 | 覆盖的需求点 |
| --- | --- | --- |
| T21 | `ValidationTest.t21InvalidListingInputsAreRejected` | 空标题、超长标题、非数字/0/负数/三位小数/超上限价格、缺陷说明为空、空交接地点被拒且不落库 |
| T21 | `ValidationTest.t21InvalidAccountInputsAreRejected` | 空登录名、短密码、超长显示名、重复登录名被拒且不写入口令资料 |
| T21 | `ValidationTest.t21InvalidEditInputsAreRejected` | 编辑时的非法输入被拒，商品内容与内容版本不变 |
| T24 | `ConsoleBehaviorTest.t24EndOfInputExitsGracefully` | 输入结束（EOF）正常退出、无堆栈 |
| T24 | `ConsoleBehaviorTest.t24InvalidChoiceIsReportedAndSessionContinues` | 非数字与越界编号给提示并继续 |
| T24 | `ConsoleBehaviorTest.t24UnknownIdsAreReportedWithoutStackTrace` | 未知演示账号/无订单给短信息、无堆栈 |
| T24 | `ConsoleBehaviorTest.t24LongListsArePaged` | 超过一页时分页显示并可继续浏览 |
| T24 | `ConsoleBehaviorTest.t24ChineseLabelsAndDetailFieldsAreReadable` | 中文与商品详情字段行可读 |
| T01 | `ConsoleBehaviorTest.t01CommandLineFlowFromLoginToReview` | **自动化**的完整命令行流程：登录→审核→匹配下单→接单→交付→确认→评价，并断言最终订单完成、商品已售 |
| 超时 | `OrderTimeoutTest.expiredRequestIsReleasedOnceAtNextEntry` | 未到点不清理；到点清理一次并释放商品；重复清理不产生事件；超时后不能接单或重复取消；商品可被重新下单 |
| 超时 | `OrderTimeoutTest.acceptedOrdersAreNotExpired` | 卖家已接单的订单不受预约时限约束 |
| 超时 | `OrderTimeoutTest.frozenSellerExpiryMovesListingToWithdrawn` | 冻结卖家超时释放转为下架（与普通取消规则一致） |
| 超时 | `OrderTimeoutTest.systemExpiryIsDistinctFromUserCancel` | 系统超时与用户取消是不同原因与不同事件；交易方不能主动发起预约超时 |
| 超时 | `OrderTimeoutTest.timeoutConfigurationIsValidated` | 时限不能为负；截止时间不能早于创建时间 |
| 超时 | `ConsoleBehaviorTest.expiredOrdersAreCleanedAtMenuEntry` | 命令入口自动释放并提示（`--timeout 0`） |
| 导出 | `ExportTest.administratorExportsAllOrders` | 管理员导出全部订单，含表头、BOM、快照内容 |
| 导出 | `ExportTest.memberOnlyExportsOwnOrders` | 校园用户只导出本人参与的订单 |
| 导出 | `ExportTest.specialCharactersAreEscaped` | 逗号与引号按 CSV 规则转义 |
| 导出 | `ExportTest.exportRequiresLoginAndChangesNothing` | 未登录不能导出；导出为只读操作，不产生事件 |

## 尚未运行 / 未覆盖（最新，明确标注）

- PLAN 8 的 T01–T24 已全部有对应测试或命令行实跑记录：T01–T20、T22、T23 为自动化用例，T21、T24 本轮补齐。
- 一致性检查、预约超时与导出的**并发场景**没有测试，也不作为目标：本实现不提供并发保证（见 README 边界声明）。
- 本记录不含任何截图或未执行的结果；所有数字都来自本机实际运行。

---

# 补齐测试缺口与 P2（预约超时、CSV 导出）

## 运行 10：全量测试（62 项）

命令：

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
powershell -ExecutionPolicy Bypass -File .\test.ps1
```

结果：编译 **73 个源文件**成功；测试 **通过 62 项，失败 0 项**，退出码 0。

本轮新增用例过程中出现过三次失败，全部是**测试本身写错**，记录如下以便复核：

| 失败用例 | 现象 | 真实原因与修正 |
| --- | --- | --- |
| T21 商品表单非法输入被拒 | 断言「事件数应为 0」，实际 3 | 夹具自身在注册 3 个校园用户时已写入 3 条注册事件；改为记录前置事件数并断言不变 |
| T24 长列表分页浏览 | 断言看不到第 12 项 | 一是列表编号格式为 `%3d`（只有一个前导空格），二是匹配结果行**当时不含标题**；后者是真实缺陷，已把标题与缺陷声明加入结果行 |
| 编译期 | `Order.create` 参数不足 | 预约超时为订单增加 `expireAt`，已更新领域测试与一致性测试中的构造调用 |

## 运行 11：命令行验证（闭环 + 一致性检查 + 导出）

### A. 完整闭环

```bash
java -Dfile.encoding=UTF-8 -cp build/classes campusloop.Main --demo < build/cli-demo-input.txt
```

管理员审核 → 买家匹配并对比策略 → 下单 → 卖家接单 → 标记交付 → 买家确认 → 5 星评价 →
管理员查看订单与时间线 → 一致性检查 → 导出订单 CSV。退出码 0，无失败提示。关键片段：

```text
检查项 11 个：通过 11，失败 0（全部通过）
   成交金额：15.00 元（按完成订单的快照价格求和）
[完成] 已导出 1 行（全部订单）到 D:\Project\Java\EXP\CampusLoop\build\export\orders-20261013-213301.csv
```

导出文件实测内容（首行表头、第二行数据；字节头确认为 `EF BB BF`）：

```text
订单ID,状态,买家ID,买家,卖家ID,卖家,商品ID,商品标题,快照价格,快照成色,缺陷声明,交接地点,内容版本,创建时间,预约截止,取消原因,取消说明
O001,已完成,U004,陈默,U001,张小北,L013,折叠小书桌,15.00,良好,卖家声明无已知缺陷,东区宿舍门口,1,2026-10-13 21:33:01,2026-10-13 21:43:01,—,
```

### B. 预约超时

```bash
java -Dfile.encoding=UTF-8 -cp build/classes campusloop.Main --demo --timeout 0 < build/cli-timeout-input.txt
```

```text
确认下单吗？(y/n)：[完成] 订单 O001 已创建，状态：等待卖家接单。
输入编号查看详情，或选择上面的操作：[提示] 已自动释放 1 笔超时未接单的预约：O001（商品已按卖家账号状态释放）
```

退出码 0。注意提示出现在**下一次进入菜单**时，印证了「清理在命令入口、不是实时」的设计说明。

## Codex复查运行记录

本轮shell为PowerShell，JDK仍为17.0.12。原交接62项复跑：62通过、0失败、8542毫秒。修复并新增23项后，首轮84通过/1失败：新增StartupTest误把帮助里的“初始化管理员”当成实际启动；修正断言后最终 **85通过、0失败、5613毫秒、退出码0**。

`build.ps1`实际编译74个源文件成功；另以 `javac -encoding UTF-8 --release 17 -Xlint:all -Werror` 编译相同源码，无警告，退出码0。

普通启动设置管理员口令并登录、一致性12/12、演示完整成交与CSV导出、零分钟超时释放均以真实Java进程执行，退出码0且无失败/错误提示。非法参数缺少值、非数字、负数和未知参数均真实退出码2。用Windows PowerShell从父目录启动run.ps1并导出，退出码0，文件仍写入本项目build/export。

新检查、测试方法及各问题证据见 `docs/codex-review.md`。CLI输出保存在 `build/review-cli-*-output.txt` 及 `build/review-launch-from-parent-output.txt`；85项测试数量来自真实TestRunner，不是根据源文件数量估算。

演示匹配已核对：第1段发布并审核260元、良好成色、教学楼A座的L016显示器后，U004以预算300、地点教学楼A座、类别不限查询，预算/成色/地点三个策略首选分别为L013（77.0）、L003（76.7）、L016（78.7）。独立Java探针退出码0。整份录像脚本尚未录制验证。

## 2026-10-17 交互终端中文编码修复

- 修复前：使用带终端的Windows PowerShell进程执行用户原命令 `powershell -ExecutionPolicy Bypass -File .\run.ps1 --demo`，实际复现Java标题和菜单乱码；编译提示正常。此前注入流与重定向验证未覆盖这一交互终端差异。
- 修复：三个PowerShell脚本在JDK启动前同步设置控制台输入、输出及管道为UTF-8；脚本UTF-8 BOM保留。原因与依据见D037。
- 修复后：同一启动命令显示完整中文标题、菜单和提示；交互输入“生活用品”和“书桌”得到1件商品 `L013 折叠小书桌`，退出码0。
- Windows PowerShell交互执行 `test.ps1`：**85通过、0失败、5814毫秒、退出码0**，测试名称及结果中文均正常。
- PowerShell 7交互执行 `run.ps1 --help`：74个源文件编译成功，中文帮助正常，退出码0。
- Windows PowerShell重定向启动：输入UTF-8中文查询并退出，严格UTF-8解码成功、匹配L013、无替换字符、stderr为空、退出码0。输出留存于 `build/review-encoding-redirected-output.txt`。

本次没有新增业务用例，85项数量保持不变；交互终端回归作为额外的运行环境验证记录。

## 2026-10-17 终端体验优化

新增6项终端边界回归，当前77个Java源文件、18个测试文件、**91项测试**。最终Windows PowerShell执行 `test.ps1`：**91通过、0失败、5915毫秒、退出码0**；原85项交易、权限、快照、超时、仓储与导出用例均保留并通过。日志为 `build/review-terminal-tests-output.txt`，按原始UTF-8字节保存。

| 验证 | 实际结果 |
| --- | --- |
| 构建 | build.ps1编译77个源文件成功 |
| 严格编译 | 77个源文件，`--release 17 -Xlint:all -Werror`，退出码0，无警告 |
| Windows PowerShell默认交互配色 | 在支持VT、未禁用颜色的终端自动着色；无显式always参数 |
| Windows交互输入 | 中文类别与关键字查询到L013；实际订单页显示进度与对应角色指引 |
| 原生隐藏口令 | 分步输入admin及演示口令，登录成功，口令未回显，提示前样式重置 |
| PowerShell 7 | run.ps1 --help真实终端运行，颜色、中文、参数帮助正常，退出码0 |
| 彩色与纯文本成交闭环 | 两种真实Java进程均完成审核、下单、接单、交付、确认、评价、检查12/12及CSV导出，退出码0、stderr为空，无失败或错误提示 |
| 启动脚本重定向 | 默认纯文本，无ESC或替换字符；UTF-8中文查询成功，退出码0，stderr为空 |
| 启动参数转发 | `--color never --help`、`--no-color --help`退出码0且无颜色；`--color=always --help`退出码0且实际含颜色码；`--color=rainbow`退出码2 |
| 脚本解析 | 三个脚本UTF-8 BOM仍保留，Windows PowerShell 5.1可解析 |
| 视觉检查 | 实际ANSI输出渲染的首页、卖家订单页逐张查看，中文完整、层次与状态明确 |

新增自动回归检查：终端能力与NO_COLOR/TERM退化、显式开关及参数错误、去色前后内容一致、输入前样式重置、长中文字段与代理对完整折行、用户文字不执行控制字符、按角色生成下一步、取消分支独立、展示不改订单或事件、价格/分项/缺陷仍可见。没有用颜色快照代替业务断言。

完整流程日志为 `build/review-terminal-plain-output.txt`、`build/review-terminal-color-output.txt`，脚本重定向日志为 `build/review-terminal-launcher-plain-output.txt`。首页与订单PNG位于 `docs/assets/`，由真实输出渲染，**不是原生终端截图**。预览说明见[terminal-style.md](terminal-style.md)。

## 2026-10-18 原题核查与完整录像排练

重新提取原始DOCX要求，按题目二和通用要求核对。补齐卖家公开评分、本单评价回看；MenuEntry改为真正绑定注册上下文的非静态成员内部类。新增2项评价展示回归，在既有菜单测试内增加不同所属对象互不串用的检查。

最终实跑：**93通过、0失败、6156毫秒、退出码0**。77个Java源文件、18个测试文件。原91项全部保留；不是按文件数量估计用例数。`build/review-compliance-tests-output.txt`保存真实测试输出，`build/compliance-verification.json`保存结果汇总。

| 验证 | 实际结果 |
| --- | --- |
| 最新构建 | build.ps1编译77个Java源文件成功 |
| 严格编译 | 对77个源文件使用`-encoding UTF-8 --release 17 -Xlint:all -Werror`；退出码0、无警告 |
| Java依赖 | 对严格编译产物运行JDK jdeps，只有java.base |
| 非静态成员内部类 | javap显示ConsoleMenu$MenuEntry含外部实例字段ConsoleMenu this$0；不同owner的动作隔离断言通过 |
| 注释/脚本 | 77/77源文件有注释；三个PowerShell脚本UTF-8 BOM保留 |
| 独立目录启动 | 将src/tests/docs及脚本复制到`build/submission-check/校园交易 源码验证-20261018-131244`，不复制build类文件；在该含中文、空格的目录重新编译77个文件并启动demo后退出，退出码0、stderr为空、中文无替换字符、关闭颜色时无ANSI |
| 录像主线 | 真实Java进程逐提示检查并输入164次；注册登录、发布审核、13件结果翻页、三策略对比、成交评价、已售保护、取消改价重审、新旧快照、检查和导出全部通过 |
| 独立超时演示 | 另开真实Java进程，timeout=0逐提示检查并输入19次；释放1笔预约、取消原因和系统时间线可见，退出码0 |
| 录像最终统计 | 6用户、16商品、3订单（1完成、2取消）、成交260.00元、1条可见评价、一致性12/12 |
| 导出字段 | 3行逐字段核对订单ID/商品ID/快照价格/版本/状态：O001/L016/260.00/1/已完成，O002/L007/60.00/1/已取消，O003/L007/65.00/2/已取消 |
| 人可读稿一致性 | 183行操作与scenario.json、两份纯输入清单逐项一致，所有空回车保留 |
| 外层PowerShell命令 | 用Windows PowerShell 5.1解析录屏稿全部5个PowerShell代码块，无语法错误；实际执行CSV展示命令，三行价格/版本/状态正确 |

录像排练两进程均退出码0、stderr为空，未出现非预期的`[失败]`/`[错误]`。开始故意输入x得到非法编号提示后正常继续，已售商品操作保护也按预期生效。三种策略首选为L013（77.0）、L007（80.0）、L016（78.7），与最新录像稿的预算300元、偏好图书馆北门、新注册U005相对应；不要与10月13日U004方案的数据混用。

实际排练输出和按键对应记录为`build/recording-main-output.txt`、`build/recording-main-transcript.txt`、`build/recording-timeout-transcript.txt`、`build/recording-rehearsal.json`。干净目录验证为`build/submission-clean-check.json`及`build/submission-clean-launch-output.txt`。排练日志不是MP4，也不加进93项测试数量。

完整从头到尾操作稿见[demo-script.md](demo-script.md)，原题逐项结论见[compliance-review.md](compliance-review.md)。最终DOCX、提交ZIP、MP4仍未制作或完成提交核验；未声称实际录屏时长、视频大小或QQ浏览器播放已验证。图表源码的11项旧数字已修正为12项，源图的最终渲染与报告布局仍待制作报告时检查。

## 2026-10-18 Windows颜色控制码兼容性修复

用户提供`powershell -ExecutionPolicy Bypass -File .\run.ps1 --demo --timeout 30 --color=always`显示裸色码的输出，要求交给老师也能正常显示。此前VT已经开启的交互验证未覆盖此故障；本次明确从VT关闭的控制台开始复现。

原生子程序读取GetConsoleMode：旧时序先启用VT再由Windows PowerShell 5.1直接启动子程序，读到模式3（无VT）；先调用Host.NotifyBeginApplication再启用VT，子程序读到模式7（含VT）。run.ps1据此修复，并在finally成对通知结束、恢复原模式和临时环境变量。直接运行脚本时JavaHome误接走首个程序参数的问题也已修复。

最终Java测试**93通过、0失败、6022毫秒、退出码0**。在原终端测试内增强Windows能力失败、未知主机、仅有终端名称与强制颜色的检查，以及输出被捕获时不能泄漏控制码的断言；没有把手工环境验证算成新增Java用例。77个源文件经`--release 17 -Xlint:all -Werror`严格编译通过，run.ps1的UTF-8 BOM保留。

| 场景 | 实际结果 |
| --- | --- |
| Windows PowerShell 5.1、初始VT关闭 | 用户原命令正常着色；中文输入“书桌”及地点，准确匹配L013折叠小书桌，总分92.0；退出码0 |
| PowerShell 7、初始VT关闭 | 正常着色；stu001使用隐藏口令登录成功，口令不回显；正常退出0 |
| CMD入口与干净副本 | 不复制原build，在含中文和空格的`build/teacher-compatibility/校园交易 项目验证-20261018-154411`重新编译77文件，由CMD启动powershell/run.ps1；always和auto均正常着色，中文菜单和退出正常；最终副本的启动脚本、两处Java源码及增强测试与项目原文件SHA-256一致 |
| 模拟GetConsoleMode失败 | 在隔离子进程注入失败探测；--demo参数正常转发，--color=always仍为纯文本，正常退出0 |
| 模拟SetConsoleMode失败 | 已进入应用阶段但启用VT失败；主菜单仍为纯文本，正常退出0；不要求安装颜色库或修改系统配置 |
| 标准流重定向，两种PowerShell | --demo --timeout 30 --color=always的中文查询完整往返、UTF-8严格解码成功，无ANSI及替换字符，退出0 |
| PowerShell自身捕获输出 | 在真实交互控制台把脚本输出捕获到变量；即使脚本曾探测到VT，Java输出被捕获后也不用ANSI，完整保留演示菜单与退出文字 |
| 两种PowerShell直接调用脚本 | `.\run.ps1 --demo --timeout 30 --color=always`全部参数保留，进入演示模式并完成中文查询，退出0 |
| Java绕过启动脚本 | Windows能力明确失败或未确认、仅有WT_SESSION名称时，always仍无ANSI；退出0 |
| 无效参数 | 两种PowerShell下--color=rainbow返回2，不初始化业务；输出无ANSI，stderr为空 |
| 最终启动脚本全流程 | 真实powershell/run.ps1进程重新排练主线164次及超时19次输入，两进程退出0、stderr为空；一致性12/12，三行CSV快照字段全部吻合 |

复现记录为`build/probe-without-notification.json`与`build/probe-with-notification.json`。启动模式采样和聚合结果为`build/color-launch-*.json`、`build/color-fix-verification.json`；PowerShell捕获文本为`build/color-powershell-capture-output.txt`。最终脚本排练记录为`build/recording-launcher-rehearsal.json`及`build/recording-launcher-*-transcript.txt`。这些为本机验证证据，未声称访问或实测老师的电脑；旧系统不支持VT的情形通过失败探测模拟验证。

