package campusloop.ui;

import campusloop.demo.DemoData;
import campusloop.demo.DemoScenario;
import campusloop.policy.RankingPolicy;
import campusloop.service.AuthenticatedSession;
import campusloop.service.CampusLoopApp;
import campusloop.service.dto.MatchQuery;

/** 四屏可交互导览：呈现真实服务与生产界面，结束后回到正常菜单继续操作。 */
final class DemoTour {
    private DemoTour() { }

    static AuthenticatedSession show(CampusLoopApp app, ConsoleIO io, ConsoleViews views) {
        io.heading("界面导览");
        io.paragraph("依次体验商品表格、成交订单、站内消息和平台概览。");
        io.paragraph("导览会通过真实交易流程准备三笔演示订单；所有数据仅在本次运行有效。");
        if (!next(io, "回车开始导览，输入 0 直接自由体验：")) { return null; }
        var scenario = DemoScenario.create(app);

        io.newScreen();
        io.heading("01 / 商品匹配");
        io.paragraph("预算 300 元 · 偏好东区宿舍门口 · 预算优先 · 显示前 4 件商品");
        var query = MatchQuery.builder().budget("300").preferredPickupPoint("东区宿舍门口").build();
        var matches = app.matchService().match(null, query, RankingPolicy.byId("BUDGET_FIRST"));
        views.showMatchPage(matches.subList(0, Math.min(4, matches.size())), 0);
        io.paragraph("匹配分只表示当前偏好；已知缺陷单独提示，完整声明在商品详情中保留。");
        if (!next(io, "回车查看成交订单，输入 0 结束导览：")) { return null; }

        io.newScreen();
        views.printOrderDetail(app.orderService().detail(scenario.buyer(), scenario.completedOrder()),
                scenario.buyer(), "02 / 成交订单与快照 · " + scenario.completedOrder());
        if (!next(io, "回车查看站内消息，输入 0 结束导览：")) { return null; }

        io.newScreen();
        io.heading("03 / 站内消息");
        io.paragraph(scenario.buyer().displayName() + "的交易进展 · 仅展示本人的消息");
        var messages = app.messageService().myMessages(scenario.buyer());
        views.showMessagePage(messages, 0);
        io.paragraph("列出消息不会自动标为已读；交易失败不会生成成功提醒。");
        if (!next(io, "回车查看平台概览，输入 0 结束导览：")) { return null; }

        io.newScreen();
        var admin = app.userService().demoLoginAs(DemoData.ADMIN_ID);
        var report = app.consistencyService().check(admin);
        views.platformSummary(report.summary(), "04 / 平台概览");
        io.info(report.headline() + "；检查只读取数据。");
        if (!next(io, "回车进入自由体验，输入 0 返回游客菜单：")) { return null; }
        io.newScreen();
        io.success("导览结束，已登录演示账号 " + scenario.buyer().displayName() + "。可继续查看订单、消息或退出登录切换账号。");
        return scenario.buyer();
    }

    private static boolean next(ConsoleIO io, String prompt) {
        String value = io.readRaw(prompt);
        return value != null && !value.equals("0");
    }
}
