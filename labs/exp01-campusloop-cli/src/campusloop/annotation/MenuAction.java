package campusloop.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 菜单项元数据：保存菜单标题与显示顺序。
 *
 * <p>界面层在显式注册菜单时通过反射**真实读取**本注解：按 {@code order} 排序，
 * 并在同一分组内检查编号重复。本注解只管理展示元数据，**不是权限控制手段**——
 * 权限始终由服务层校验。
 *
 * <p>被标注的方法必须无参数；返回 {@code boolean} 时，{@code false} 表示执行后离开当前菜单
 * （例如退出登录），返回 {@code void} 视为继续留在当前菜单。
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface MenuAction {

    /** 所属菜单分组。 */
    MenuGroup group();

    /** 显示顺序，即菜单编号；同一分组内不允许重复。 */
    int order();

    /** 菜单标题。 */
    String title();
}
