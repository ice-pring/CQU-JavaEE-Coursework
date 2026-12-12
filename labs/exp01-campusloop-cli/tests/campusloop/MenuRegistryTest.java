package campusloop.test;

import campusloop.annotation.MenuAction;
import campusloop.annotation.MenuGroup;
import campusloop.ui.ConsoleApp;
import campusloop.ui.ConsoleIO;
import campusloop.ui.ConsoleMenu;

import java.io.BufferedReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 菜单注解测试：确认 {@code @MenuAction} 元数据被**真实读取**、按 order 排序、重复编号被拒绝，
 * 并且真实菜单项的数量与标题符合预期（防止菜单被误删或改动）。
 */
public final class MenuRegistryTest {

    private MenuRegistryTest() {
    }

    private static ConsoleIO quietIo() {
        return new ConsoleIO(new BufferedReader(new StringReader("")),
                new PrintStream(OutputStream.nullOutputStream(), true, StandardCharsets.UTF_8));
    }

    /** 读取到的菜单项应按 order 升序，并且菜单方法被真正调用。 */
    public static void menuAnnotationIsReadAndOrdered() {
        SampleMenu sample = new SampleMenu();
        List<ConsoleMenu.MenuEntry> entries = ConsoleMenu.entries(sample, MenuGroup.GUEST);
        Assertions.equals(2, entries.size(), "游客分组应读取到 2 个菜单项");
        Assertions.equals("第一项", entries.get(0).title(), "应按 order 升序排列");
        Assertions.equals(1, entries.get(0).order(), "第一项 order 为 1");
        Assertions.equals("第二项", entries.get(1).title(), "应按 order 升序排列");

        Assertions.isFalse(entries.get(0).invoke(), "返回 false 的菜单项表示离开当前菜单");
        Assertions.isTrue(entries.get(1).invoke(), "返回 true 的菜单项表示继续留在菜单");
        Assertions.isTrue(sample.secondInvoked, "菜单方法应被真正调用");

        List<ConsoleMenu.MenuEntry> memberEntries = ConsoleMenu.entries(sample, MenuGroup.MEMBER);
        Assertions.equals(1, memberEntries.size(), "只应取到该分组的菜单项");
        Assertions.isTrue(memberEntries.get(0).invoke(), "返回 void 的菜单项默认留在当前菜单");

        SampleMenu secondOwner = new SampleMenu();
        List<ConsoleMenu.MenuEntry> secondEntries = ConsoleMenu.entries(secondOwner, MenuGroup.GUEST);
        sample.secondInvoked = false;
        secondEntries.get(1).invoke();
        Assertions.isTrue(secondOwner.secondInvoked, "内部类动作绑定第二个菜单所属对象");
        Assertions.isFalse(sample.secondInvoked, "不同注册上下文不能串用动作目标");
        entries.get(1).invoke();
        Assertions.isTrue(sample.secondInvoked, "早先的菜单项仍绑定原对象");
    }

    /** 同一分组内菜单编号重复必须被拒绝，避免菜单编号错乱。 */
    public static void duplicateMenuOrderIsRejected() {
        Assertions.throwsException(IllegalStateException.class,
                () -> ConsoleMenu.entries(new DuplicateMenu(), MenuGroup.ADMIN),
                "同一分组内 order 重复必须抛出异常");
    }

    /** 真实菜单项的数量与标题。 */
    public static void realMenusAreRegistered() {
        TestFixture f = new TestFixture();
        ConsoleApp app = new ConsoleApp(f.app(), quietIo(), false);

        List<ConsoleMenu.MenuEntry> guest = ConsoleMenu.entries(app, MenuGroup.GUEST);
        List<ConsoleMenu.MenuEntry> member = ConsoleMenu.entries(app, MenuGroup.MEMBER);
        List<ConsoleMenu.MenuEntry> admin = ConsoleMenu.entries(app, MenuGroup.ADMIN);

        Assertions.equals(5, guest.size(), "游客菜单应有 5 项");
        Assertions.equals(6, member.size(), "校园用户菜单应有 6 项");
        Assertions.equals(9, admin.size(), "管理员菜单应有 9 项");
        Assertions.equals("注册新账号（只能创建校园用户）", guest.get(0).title(), "游客菜单首项应为注册");
        Assertions.equals("匹配并下单（可切换排序策略）", member.get(0).title(), "校园用户菜单首项应为匹配");
        Assertions.equals("导出我的订单 CSV", member.get(4).title(), "校园用户菜单第 5 项仍为导出");
        Assertions.equals("审核商品（通过 / 拒绝）", admin.get(0).title(), "管理员菜单首项应为审核");
        Assertions.equals("一致性检查与平台统计", admin.get(6).title(), "管理员菜单第 7 项应为一致性检查");
        Assertions.equals("导出订单 CSV（全部）", admin.get(7).title(), "管理员菜单第 8 项仍为导出");
    }

    /** 供测试使用的样例菜单。 */
    private static final class SampleMenu {

        private boolean secondInvoked;

        @MenuAction(group = MenuGroup.GUEST, order = 2, title = "第二项")
        boolean second() {
            secondInvoked = true;
            return true;
        }

        @MenuAction(group = MenuGroup.GUEST, order = 1, title = "第一项")
        boolean first() {
            return false;
        }

        @MenuAction(group = MenuGroup.MEMBER, order = 1, title = "会员项")
        void memberOnly() {
        }
    }

    /** 故意把两个菜单项的 order 设成一样。 */
    private static final class DuplicateMenu {

        @MenuAction(group = MenuGroup.ADMIN, order = 1, title = "重复项A")
        void duplicateA() {
        }

        @MenuAction(group = MenuGroup.ADMIN, order = 1, title = "重复项B")
        void duplicateB() {
        }
    }
}
