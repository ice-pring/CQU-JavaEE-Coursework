package campusloop;

import campusloop.demo.DemoData;
import campusloop.service.CampusLoopApp;
import campusloop.service.OrderService;
import campusloop.service.PasswordHasher;
import campusloop.service.ValidationException;
import campusloop.ui.ConsoleApp;
import campusloop.ui.ConsoleIO;

import java.time.Duration;
import java.util.Optional;

/**
 * 命令行程式入口。
 *
 * <pre>
 * 用法：java -cp build\classes campusloop.Main [--demo] [--timeout 分钟]
 *   （推荐使用 run.ps1，它会先编译再运行）
 *   --demo             装载演示数据（1 个管理员、4 个校园用户、15 件商品）并允许演示账号快捷登录
 *   --timeout &lt;分钟&gt;   预约时限，等待接单超过该时长的订单会在下次进入菜单时自动释放（默认 10 分钟）
 *   --help             显示本说明
 *   --color &lt;模式&gt;   颜色：auto（默认）、always、never；--no-color 等同 never
 * </pre>
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        int exitCode = run(args, new ConsoleIO());
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    /** 可注入控制台的程序入口，便于验证真实启动流程；参数错误返回2，正常退出返回0。 */
    public static int run(String[] args, ConsoleIO io) {
        boolean demoMode = false;
        boolean guidedTour = false;
        Duration orderTimeout = OrderService.DEFAULT_ORDER_TIMEOUT;
        for (int index = 0; index < args.length; index++) {
            String argument = args[index];
            switch (argument) {
                case "--demo" -> demoMode = true;
                case "--tour" -> guidedTour = true;
                case "--no-color" -> io.setColorMode("never");
                case "--no-animation" -> io.setAnimationEnabled(false);
                case "--color" -> {
                    if (index + 1 >= args.length) {
                        io.failure("--color 后面需要 auto、always 或 never");
                        return 2;
                    }
                    if (!configureColor(io, args[++index])) {
                        return 2;
                    }
                }
                case "--timeout" -> {
                    if (index + 1 >= args.length) {
                        io.failure("--timeout 后面需要跟一个分钟数，例如 --timeout 30");
                        return 2;
                    }
                    String text = args[++index];
                    try {
                        int minutes = Integer.parseInt(text.trim());
                        if (minutes < 0) {
                            throw new NumberFormatException(text);
                        }
                        orderTimeout = Duration.ofMinutes(minutes);
                    } catch (NumberFormatException error) {
                        io.failure("--timeout 的取值必须是非负整数分钟数，实际是：" + text);
                        return 2;
                    }
                }
                case "--help", "-h" -> {
                    printUsage(io);
                    return 0;
                }
                default -> {
                    if (argument.startsWith("--color=")) {
                        if (!configureColor(io, argument.substring("--color=".length()))) {
                            return 2;
                        }
                        continue;
                    }
                    io.failure("未知参数：" + argument);
                    printUsage(io);
                    return 2;
                }
            }
        }

        if (guidedTour && (!demoMode || orderTimeout.isZero())) {
            io.failure("--tour 需要同时使用 --demo，并设置大于0分钟的预约时限。");
            return 2;
        }

        CampusLoopApp app;
        if (demoMode) {
            app = CampusLoopApp.createDemo(CampusLoopApp.defaultClock(), orderTimeout);
            DemoData.seed(app);
        } else {
            String password = readAdministratorPassword(io);
            if (password == null) {
                io.info("已取消启动，未初始化管理员。");
                return 0;
            }
            app = CampusLoopApp.createInitialized(CampusLoopApp.defaultClock(), orderTimeout, password);
            io.success("管理员已初始化，可使用登录名 admin 和刚设置的口令登录。");
        }
        new ConsoleApp(app, io, demoMode).run(guidedTour);
        return 0;
    }

    private static String readAdministratorPassword(ConsoleIO io) {
        io.heading("初始化管理员");
        io.info("普通模式先设置本次运行的管理员口令，用于商品审核；登录名固定为 admin。");
        io.info("口令长度6至64位，空输入取消启动。退出后所有内存数据重置，下次启动重新设置。");
        while (!io.isInputClosed()) {
            Optional<String> password = io.readPassword("管理员口令：");
            if (password.isEmpty()) {
                return null;
            }
            try {
                PasswordHasher.requireAcceptable(password.get());
            } catch (ValidationException error) {
                io.failure(error.getMessage());
                continue;
            }
            Optional<String> confirmation = io.readPassword("再次输入口令：");
            if (confirmation.isEmpty()) {
                return null;
            }
            if (!password.get().equals(confirmation.get())) {
                io.failure("两次口令不一致，请重新设置。");
                continue;
            }
            return password.get();
        }
        return null;
    }

    private static void printUsage(ConsoleIO io) {
        io.println(io.accent("CampusLoop") + " —— 基于命令行的校园二手商品交易管理系统");
        io.println("用法：java -cp build\\classes campusloop.Main [程序参数]");
        io.println("  普通模式          先初始化管理员口令，再开放校园用户注册和登录");
        io.println("  --demo            装载演示数据并允许演示账号快捷登录");
        io.println("  --tour            配合 --demo，逐屏体验表格、订单、消息与平台概览，再进入自由操作");
        io.println("  --timeout <分钟>  预约时限，超时未接单的订单会在下次进入菜单时自动释放");
        io.println("  --help            显示本说明");
        io.println("  --color <模式>    auto 自动（默认） / always 开启 / never 关闭");
        io.println("                    Windows颜色支持未确认时使用纯文本，请通过 run.ps1 启动");
        io.println("  --no-color        关闭颜色，等同 --color never");
        io.println("  --no-animation    关闭短启动动效；重定向与不支持颜色的终端自动使用静态画面");
    }

    private static boolean configureColor(ConsoleIO io, String value) {
        try {
            io.setColorMode(value);
            return true;
        } catch (IllegalArgumentException error) {
            io.failure(error.getMessage());
            return false;
        }
    }
}
