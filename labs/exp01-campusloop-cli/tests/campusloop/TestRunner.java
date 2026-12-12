package campusloop.test;

import java.util.List;

/**
 * 测试入口：逐个运行具名测试并统计结果。
 *
 * <p>只要有测试失败就以退出码 1 结束（见 PLAN 8），不输出「测试通过」代替断言。
 * 用例编号对应 PLAN 第 8 节的验收场景，尚未实现的部分不会写进这张表。
 */
public final class TestRunner {

    private static final List<TestCase> CASES = List.of(
            new TestCase("图片启动·能力与像素尺寸必须实测", campusloop.ui.SixelStartupTest::graphicsRequiresVerifiedCapabilityAndPixelDimensions),
            new TestCase("图片启动·资源完整且IO失败安全降级", campusloop.ui.SixelStartupTest::resourcesAreCompleteAndFailuresFallBackBeforeRendering),
            new TestCase("图片启动·按实测字号预留空间与布局", campusloop.ui.SixelStartupTest::imageSpaceAndNativeLabelsRespectActualCellSize),
            // 领域模型（P0A）
            new TestCase("领域·商品生命周期与非法迁移", DomainModelTest::listingLifecycleAndIllegalTransitions),
            new TestCase("领域·预订商品的释放/下架/售出分支", DomainModelTest::reservedListingCanBeReleasedOrWithdrawnButNotSoldTwice),
            new TestCase("领域·内容编辑限制与版本递增", DomainModelTest::contentEditRequiresWithdrawnAndBumpsVersion),
            new TestCase("领域·价格校验与精度", DomainModelTest::priceValidation),
            new TestCase("领域·缺陷声明与文本校验", DomainModelTest::defectDeclarationRules),
            new TestCase("领域·订单生命周期与状态前驱", DomainModelTest::orderLifecycleAndStatePreconditions),
            new TestCase("领域·取消原因与操作者一致性", DomainModelTest::cancelReasonMustMatchActor),
            new TestCase("领域·订单快照不可变", DomainModelTest::orderSnapshotIsImmutable),
            new TestCase("领域·账号能力与冻结规则", DomainModelTest::userCapabilitiesAndFreezeRules),
            new TestCase("领域·评价评分边界与隐藏", DomainModelTest::reviewRatingBoundsAndHide),
            // 服务层（P0B）：T01-T18
            new TestCase("T01 完整闭环：注册登录到成交评价", ServiceLayerTest::t01FullDealClosedLoop),
            new TestCase("T02 越权与伪造操作者全部被拒", ServiceLayerTest::t02PermissionsCannotBeBypassed),
            new TestCase("T03 不能购买自己的商品", ServiceLayerTest::t03CannotBuyOwnListing),
            new TestCase("T04 第二买家不能购买已预订商品", ServiceLayerTest::t04SecondBuyerCannotTakeReservedListing),
            new TestCase("T05 非本单卖家不能接单或交付", ServiceLayerTest::t05NonOwnerSellerCannotAcceptOrHandover),
            new TestCase("T06 非本单买家不能确认", ServiceLayerTest::t06NonBuyerCannotConfirm),
            new TestCase("T07 不能跳过接单或交付", ServiceLayerTest::t07CannotSkipPreconditions),
            new TestCase("T08 取消原因与预订绑定释放", ServiceLayerTest::t08CancelReasonsAndReservationRelease),
            new TestCase("T09 取消后可以重新下单", ServiceLayerTest::t09ReorderAfterCancel),
            new TestCase("T10 冻结卖家仍可履约，取消后下架", ServiceLayerTest::t10FrozenSellerStillFulfilsAndCancelGoesWithdrawn),
            new TestCase("T11 冻结买家只能处理既有订单", ServiceLayerTest::t11FrozenBuyerKeepsExistingOrdersOnly),
            new TestCase("T12 解冻不自动重新上架", ServiceLayerTest::t12UnfreezeDoesNotRelist),
            new TestCase("T13 交付后不能取消、已预订商品不能下架", ServiceLayerTest::t13NoCancelAfterHandoverAndNoDelistOfReserved),
            new TestCase("T14 重复动作被拒且不产生新事件", ServiceLayerTest::t14RepeatedActionsRejectedWithoutExtraEvents),
            new TestCase("T15 评价限制与评分边界", ServiceLayerTest::t15ReviewRestrictions),
            new TestCase("T16 管理员隐藏评价并重算统计", ServiceLayerTest::t16AdminHidesReviewAndRecomputesSummary),
            new TestCase("T17 取消改价后新旧快照各自稳定", ServiceLayerTest::t17SnapshotStableAfterPriceChange),
            new TestCase("T18 待审核/已下架/未重新审核不能下单", ServiceLayerTest::t18PendingAndRejectedListingsCannotBeOrdered),
            // 联动提交（T22）
            new TestCase("T22 下单联动提交失败无部分变更", CommitAtomicityTest::t22OrderCommitFailureLeavesNothingBehind),
            new TestCase("T22 冻结联动提交失败无部分变更", CommitAtomicityTest::t22FreezeCommitFailureLeavesUserAndListingsIntact),
            new TestCase("仓储·主状态查询实体与集合不泄漏可变引用", RepositoryIsolationTest::r01ReadEntitiesAreDetached),
            new TestCase("仓储·查询谓词不能修改主状态", RepositoryIsolationTest::r02QueryPredicatesCannotChangeState),
            new TestCase("仓储·提交后的工作对象不能污染主状态", RepositoryIsolationTest::r03CommittedWorkCopyCannotChangeState),
            new TestCase("仓储·工作变更仅在成功提交后生效", RepositoryIsolationTest::r04WorkCopyMutationsCommitOnlyOnSuccess),
            new TestCase("仓储·生成用户ID跳过现有管理员", RepositoryIsolationTest::r05GeneratedUserIdSkipsExistingAccounts),
            // 匹配（P1A）：T19-T20
            new TestCase("T19 切换策略改变排序", MatchTest::t19PolicySwitchChangesOrder),
            new TestCase("T19 分项贡献求和等于总分", MatchTest::t19ContributionSumEqualsTotal),
            new TestCase("T19 PLAN 示例总分与分项格式", MatchTest::t19PlanExampleTotals),
            new TestCase("T19 缺省偏好重新归一化", MatchTest::t19DefaultsRenormalize),
            new TestCase("T19 硬过滤排除不合格商品", MatchTest::t19FiltersExcludeIneligible),
            new TestCase("T20 预算边界与同分稳定排序", MatchTest::t20BudgetBoundaryAndStableOrdering),
            new TestCase("T20 价格分与地点分边界", MatchTest::t20PriceAndLocationScoreBoundaries),
            new TestCase("T20 显示分项与总分严格相加一致", MatchTest::t20DisplayedContributionsSumToDisplayedTotal),
            // 一致性与菜单（P1B）
            new TestCase("T23 正常数据一致性检查全部通过", ConsistencyTest::t23ConsistencyCheckPassesOnNormalData),
            new TestCase("T23 一致性检查需要管理员权限", ConsistencyTest::t23ConsistencyRequiresAdmin),
            new TestCase("T23 故意异常能被定位且不改历史", ConsistencyTest::t23ConsistencyCheckFindsDeliberateAnomalies),
            new TestCase("T23 商品所属卖家外键缺失被定位", ConsistencyTest::t23DetectsOrphanListingSeller),
            new TestCase("T23 成交商品双向约束与重复成交被定位", ConsistencyTest::t23DetectsCompletedOrdersOnUnsoldAndDuplicatedListings),
            new TestCase("T23 审计引用版本和序号异常被定位", ConsistencyTest::t23DetectsInvalidAuditReferencesVersionsAndSequence),
            new TestCase("菜单·注解元数据被真实读取并排序", MenuRegistryTest::menuAnnotationIsReadAndOrdered),
            new TestCase("菜单·同一分组编号重复被拒绝", MenuRegistryTest::duplicateMenuOrderIsRejected),
            new TestCase("菜单·真实菜单项数量与标题", MenuRegistryTest::realMenusAreRegistered),
            // 表单校验（T21）与命令行自动化（T24 / 完整 CLI 流程）
            new TestCase("T21 商品表单非法输入被拒且不落库", ValidationTest::t21InvalidListingInputsAreRejected),
            new TestCase("T21 账号非法输入被拒且不落库", ValidationTest::t21InvalidAccountInputsAreRejected),
            new TestCase("T21 编辑商品非法输入被拒", ValidationTest::t21InvalidEditInputsAreRejected),
            new TestCase("T24 输入结束正常退出", ConsoleBehaviorTest::t24EndOfInputExitsGracefully),
            new TestCase("T24 非法编号给提示并继续", ConsoleBehaviorTest::t24InvalidChoiceIsReportedAndSessionContinues),
            new TestCase("T24 未知账号给短信息无堆栈", ConsoleBehaviorTest::t24UnknownIdsAreReportedWithoutStackTrace),
            new TestCase("T24 长列表分页浏览", ConsoleBehaviorTest::t24LongListsArePaged),
            new TestCase("T24 中文与详情字段可读", ConsoleBehaviorTest::t24ChineseLabelsAndDetailFieldsAreReadable),
            new TestCase("T24 取消表单EOF不提交取消", ConsoleBehaviorTest::eofDuringCancelDoesNotChangeOrder),
            new TestCase("T24 编辑表单EOF不保存部分内容", ConsoleBehaviorTest::eofDuringEditDoesNotSavePartialForm),
            new TestCase("T01 完整命令行流程（登录到评价）", ConsoleBehaviorTest::t01CommandLineFlowFromLoginToReview),
            // P2 预约超时
            new TestCase("超时·到点后清理一次并释放商品", OrderTimeoutTest::expiredRequestIsReleasedOnceAtNextEntry),
            new TestCase("超时·已接单订单不受时限约束", OrderTimeoutTest::acceptedOrdersAreNotExpired),
            new TestCase("超时·跨过截止后接单失败且无请求残留", OrderTimeoutTest::acceptingAtOrAfterDeadlineIsRejectedWithoutResiduals),
            new TestCase("超时·批量清理与失败提交均原子生效", OrderTimeoutTest::batchExpiryIsAtomicAndSkipsFutureAndAcceptedOrders),
            new TestCase("超时·冻结卖家释放为下架", OrderTimeoutTest::frozenSellerExpiryMovesListingToWithdrawn),
            new TestCase("超时·系统释放与用户取消区分", OrderTimeoutTest::systemExpiryIsDistinctFromUserCancel),
            new TestCase("超时·时限与截止时间校验", OrderTimeoutTest::timeoutConfigurationIsValidated),
            new TestCase("超时·菜单入口自动释放（命令行）", ConsoleBehaviorTest::expiredOrdersAreCleanedAtMenuEntry),
            // P2 CSV 导出
            new TestCase("导出·管理员导出全部订单", ExportTest::administratorExportsAllOrders),
            new TestCase("导出·校园用户只导出本人订单", ExportTest::memberOnlyExportsOwnOrders),
            new TestCase("导出·逗号与引号正确转义", ExportTest::specialCharactersAreEscaped),
            new TestCase("导出·需要登录且不改动数据", ExportTest::exportRequiresLoginAndChangesNothing),
            new TestCase("导出·换行及最大长度字段往返结构正确", ExportTest::multilineFieldsRoundTripWithoutExtraRows),
            new TestCase("导出·同秒不覆盖且每文件只有一个BOM", ExportTest::repeatedExportsKeepSeparateFilesAndSingleBom),
            new TestCase("导出·疑似公式字段作为文本且快照不变", ExportTest::formulaLikeFieldsAreExportedAsText),
            new TestCase("导出·确定性IO失败给错误且数据不变", ExportTest::failedExportReportsIoErrorAndChangesNothing),
            new TestCase("启动·普通模式可完成审核交易与评价", StartupTest::normalApplicationCompletesTradeWithoutDemo),
            new TestCase("启动·普通服务拒绝演示登录与数据装载", StartupTest::normalModeRejectsDemoLoginAndSeeding),
            new TestCase("启动·会话不能跨应用实例越权", StartupTest::sessionsCannotCrossApplicationInstances),
            new TestCase("启动·非法参数返回非0且不启动业务", StartupTest::invalidArgumentsReturnFailure),
            new TestCase("启动·帮助和初始化取消正常退出", StartupTest::helpAndBootstrapCancellationExitCleanly),
            new TestCase("启动·管理员口令确认与校验可重试", StartupTest::bootstrapRetriesAndPasswordIsNotPrinted),
            new TestCase("终端·自动颜色尊重能力探测与用户偏好", TerminalPresentationTest::automaticColorsRespectTerminalAndUserPreference),
            new TestCase("终端·颜色参数错误不启动业务", TerminalPresentationTest::colorArgumentsValidateBeforeStartingBusiness),
            new TestCase("终端·颜色与纯文本内容一致且提示前重置", TerminalPresentationTest::coloredAndPlainOutputPreserveTheSameContent),
            new TestCase("终端·启动画面适配窄窗口且捕获流不执行动画", TerminalPresentationTest::startupFitsNarrowWindowsAndCapturedStreamsNeverAnimate),
            new TestCase("启动图·两片矩形盖板沿相对边打开", campusloop.ui.StartupArtworkTest::oppositeRectangularFlapsMeetWhenClosedAndMoveOutward),
            new TestCase("启动图·三面等分且最低处是单一角点", campusloop.ui.StartupArtworkTest::threeVisibleFacesHaveEqualAreaAndOneLowestVertex),
            new TestCase("启动图·两种字符网格守住列宽与颜色退化边界", campusloop.ui.StartupArtworkTest::bothCharacterGridsKeepTheirBoundsAndSamePlainContent),
            new TestCase("终端·长中文字段完整折行且不执行控制字符", TerminalPresentationTest::chineseFieldsWrapWithoutTruncationOrControlExecution),
            new TestCase("终端·订单指引匹配角色且区分取消分支", TerminalPresentationTest::orderGuidanceMatchesViewerAndCancellationBranch),
            new TestCase("终端·详情与匹配展示只读并保留交易信息", TerminalPresentationTest::orderHintsAndMatchDetailsAreReadOnly),
            new TestCase("评价展示·商品详情只统计公开评价", TerminalPresentationTest::listingDetailsShowOnlyVisibleSellerRating),
            new TestCase("评价展示·订单评价可回看且隐藏原文不重现", TerminalPresentationTest::orderReviewsCanBeReadBackWithoutRedisplayingHiddenContent),
            new TestCase("架构·策略工厂目录稳定且拒绝非法策略", ArchitectureUpgradeTest::factoryKeepsStablePolicies),
            new TestCase("架构·建造者隔离且不能绕过业务校验", ArchitectureUpgradeTest::builderProducesIndependentQueries),
            new TestCase("架构·原型复制保留具体类型与状态隔离", ArchitectureUpgradeTest::prototypePreservesSubtypeAndIsolation),
            new TestCase("架构·五种状态与五种动作的完整矩阵", ArchitectureUpgradeTest::stateObjectsFollowIndependentBusinessMatrix),
            new TestCase("架构·非法领域参数不提前改变状态", ArchitectureUpgradeTest::invalidDomainArgumentsDoNotPartiallyAdvanceState),
            new TestCase("架构·嵌套检查组合有序且保留失败项", ArchitectureUpgradeTest::compositeRunsNestedRulesOnceInOrder),
            new TestCase("架构·模板各阶段失败均无部分提交", ArchitectureUpgradeTest::templateDoesNotCommitAnyFailedStage),
            new TestCase("架构·命令执行保留返回值并隔离业务错误", ArchitectureUpgradeTest::invokerRunsCommandAndReportsErrorsWithoutStack),
            new TestCase("消息·真实交易流程通知正确的另一方", MessageServiceTest::realLifecycleNotifiesTheOtherParty),
            new TestCase("消息·提交失败不产生虚假成功消息", MessageServiceTest::failedCommitProducesNoMessage),
            new TestCase("消息·观察者故障不倒置已提交交易结果", MessageServiceTest::observerFailureCannotUndoACommittedTrade),
            new TestCase("消息·重放去重保持已读且不改业务历史", MessageServiceTest::replayKeepsReadFlagsAndDoesNotChangeBusiness),
            new TestCase("消息·越权与跨应用会话被拒绝", MessageServiceTest::messagesRespectOwnershipAndApplicationSessions),
            new TestCase("消息·超时通知双方且重复清理不重复提醒", MessageServiceTest::expiryNotifiesBothPartiesOnlyOnce),
            new TestCase("表格·中文混排对齐与长内容完整折行", TableLayoutTest::tableWrapsChineseAndRetainsLongFields),
            new TestCase("表格·窄终端自动改用纵向字段", TableLayoutTest::narrowTerminalFallsBackToReadableFields),
            new TestCase("界面·快速浏览使用真实数据且只读", TableLayoutTest::quickBrowseUsesActualServicesAndIsReadOnly),
            new TestCase("界面·消息列表与平台概览只读", TableLayoutTest::dashboardAndMessageMenusAreReadOnlyUntilExplicitRead),
            new TestCase("导览·三笔真实交易与四屏展示后返回菜单", TableLayoutTest::guidedTourUsesThreeRealTradesAndReturnsToMenus),
            new TestCase("导览·无效参数组合不初始化业务", TableLayoutTest::guidedTourRejectsInvalidStartupCombination),
            new TestCase("交互·分页可直接选择且支持往返", InteractionWorkflowTest::paginationSelectsImmediatelyAndSupportsGoingBack),
            new TestCase("交互·筛选全默认值与ID选择", InteractionWorkflowTest::allDefaultMatchingInputsAndIdSelectionWork),
            new TestCase("交互·非法价格仅重试当前字段", InteractionWorkflowTest::invalidPriceRetriesOnlyTheCurrentField),
            new TestCase("交互·空结果直接修改筛选条件", InteractionWorkflowTest::emptyResultsCanEditCriteriaWithoutLeavingBrowse),
            new TestCase("交互·编辑全留空不生成虚假新版本", InteractionWorkflowTest::unchangedEditDoesNotCreateANewVersion),
            new TestCase("交互·返回放弃全部未提交输入", InteractionWorkflowTest::backCancelsTheWholeUnsavedForm),
            new TestCase("交互·不可逆订单动作回车默认不提交", InteractionWorkflowTest::irreversibleOrderActionsDefaultToNo),
            new TestCase("交互·消息直达本人关联订单", InteractionWorkflowTest::messageCanOpenItsAuthorizedOrder),
            new TestCase("交互·取消策略选择保留浏览上下文", InteractionWorkflowTest::cancellingPolicySelectionReturnsToTheSameResults),
            new TestCase("交互·编辑前检查状态避免无效表单", InteractionWorkflowTest::availableListingDoesNotCollectAnImpossibleEditForm));

    private TestRunner() {
    }

    public static void main(String[] args) {
        System.out.println("CampusLoop 测试");
        System.out.println("JDK: " + System.getProperty("java.version"));
        System.out.println("------------------------------------------------------------");

        int passed = 0;
        int failed = 0;
        long startedAt = System.nanoTime();
        for (TestCase testCase : CASES) {
            try {
                testCase.body().run();
                passed++;
                System.out.println("PASS  " + testCase.name());
            } catch (Throwable error) {
                failed++;
                System.out.println("FAIL  " + testCase.name());
                System.out.println("      " + error.getClass().getSimpleName() + "：" + error.getMessage());
            }
        }
        long elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000L;

        System.out.println("------------------------------------------------------------");
        System.out.println("通过 " + passed + " 项，失败 " + failed + " 项，合计 " + CASES.size()
                + " 项，用时 " + elapsedMillis + " 毫秒");
        if (failed > 0) {
            System.out.println("结果：存在失败项");
            System.exit(1);
        }
        System.out.println("结果：全部通过");
    }
}
