package campusloop.ui;

import campusloop.annotation.MenuAction;
import campusloop.annotation.MenuGroup;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * 菜单注册表：显式读取 {@link MenuAction} 元数据来构建菜单。
 *
 * <p>只做三件事：筛选指定分组的菜单项、按 order 排序、检查同一分组内编号重复。
 * 不做 classpath 扫描，也不把注解当作权限来源。
 */
public final class ConsoleMenu {

    private final Object owner;

    private ConsoleMenu(Object owner) {
        this.owner = owner;
    }

    /**
     * 读取 {@code owner} 上属于指定分组的菜单项。
     *
     * @throws IllegalStateException 菜单方法带参数、同组编号重复或该分组没有任何菜单项
     */
    public static List<MenuEntry> entries(Object owner, MenuGroup group) {
        Objects.requireNonNull(owner, "菜单所属对象不能为空");
        Objects.requireNonNull(group, "菜单分组不能为空");

        ConsoleMenu registry = new ConsoleMenu(owner);
        List<MenuEntry> entries = new ArrayList<>();
        Set<Integer> usedOrders = new TreeSet<>();
        for (Method method : owner.getClass().getDeclaredMethods()) {
            MenuAction action = method.getAnnotation(MenuAction.class);
            if (action == null || action.group() != group) {
                continue;
            }
            if (method.getParameterCount() != 0) {
                throw new IllegalStateException("菜单方法不能带参数：" + method.getName());
            }
            if (!usedOrders.add(action.order())) {
                throw new IllegalStateException("菜单编号重复：" + group + " 分组中已存在 order="
                        + action.order() + "（方法 " + method.getName() + "）");
            }
            method.setAccessible(true);
            entries.add(registry.new MenuEntry(action.order(), action.title(), method));
        }
        entries.sort(Comparator.comparingInt(MenuEntry::order));
        if (entries.isEmpty()) {
            throw new IllegalStateException("分组 " + group + " 没有注册任何菜单项");
        }
        return List.copyOf(entries);
    }

    /**
     * 非静态成员内部类：每项绑定本次注册上下文，调用外部实例保存的owner。
     * 多个菜单对象各有独立上下文，不共享静态操作者或动作目标。
     */
    public final class MenuEntry implements MenuCommand {

        private final int order;
        private final String title;
        private final MenuCommand command;

        private MenuEntry(int order, String title, Method method) {
            this.order = order;
            this.title = title;
            this.command = new AnnotatedMenuCommand(owner, method);
        }

        public int order() {
            return order;
        }

        public String title() {
            return title;
        }

        /**
         * 执行菜单动作。
         *
         * @return {@code false} 表示离开当前菜单；方法返回 void 时视为 {@code true}
         */
        public boolean invoke() {
            return execute();
        }

        @Override
        public boolean execute() {
            return command.execute();
        }
    }
}
