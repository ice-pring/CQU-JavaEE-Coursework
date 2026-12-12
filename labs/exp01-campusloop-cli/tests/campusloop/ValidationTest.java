package campusloop.test;

import campusloop.domain.ConditionGrade;
import campusloop.domain.MemberKind;
import campusloop.domain.Texts;
import campusloop.service.ValidationException;

/**
 * T21：表单级输入校验（服务层入口），并确认非法输入不会留下不完整的实体。
 *
 * <p>领域层的价格与文本规则已在 `DomainModelTest` 覆盖，这里验证服务层把这些规则转成了用户可见的错误，
 * 且失败时存储没有任何变化。
 */
public final class ValidationTest {

    private ValidationTest() {
    }

    /** 商品的非法输入一律被拒绝，且不产生商品。 */
    public static void t21InvalidListingInputsAreRejected() {
        TestFixture f = new TestFixture();
        int listingsBefore = f.app().store().listings().count();
        int eventsBefore = f.app().store().events().size();

        Assertions.throwsException(ValidationException.class,
                () -> f.app().listingService().publish(f.seller(), "   ", "教材", "10.00",
                        ConditionGrade.GOOD, false, "", "东门"),
                "空标题应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().listingService().publish(f.seller(), "超".repeat(Texts.TITLE_MAX + 1), "教材", "10.00",
                        ConditionGrade.GOOD, false, "", "东门"),
                "超长标题应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().listingService().publish(f.seller(), "测试商品", "教材", "abc",
                        ConditionGrade.GOOD, false, "", "东门"),
                "非数字价格应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().listingService().publish(f.seller(), "测试商品", "教材", "0",
                        ConditionGrade.GOOD, false, "", "东门"),
                "价格为 0 应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().listingService().publish(f.seller(), "测试商品", "教材", "-1",
                        ConditionGrade.GOOD, false, "", "东门"),
                "负价格应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().listingService().publish(f.seller(), "测试商品", "教材", "100.001",
                        ConditionGrade.GOOD, false, "", "东门"),
                "三位小数应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().listingService().publish(f.seller(), "测试商品", "教材", "100000",
                        ConditionGrade.GOOD, false, "", "东门"),
                "超过价格上限应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().listingService().publish(f.seller(), "测试商品", "教材", "10.00",
                        ConditionGrade.GOOD, true, "   ", "东门"),
                "声明有缺陷但说明为空应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().listingService().publish(f.seller(), "测试商品", "教材", "10.00",
                        ConditionGrade.GOOD, false, "", "  "),
                "空交接地点应被拒绝");

        Assertions.equals(listingsBefore, f.app().store().listings().count(), "非法输入不应保存任何商品");
        Assertions.equals(eventsBefore, f.app().store().events().size(), "被拒绝的请求不应产生事件");
    }

    /** 账号相关的非法输入。 */
    public static void t21InvalidAccountInputsAreRejected() {
        TestFixture f = new TestFixture();
        int usersBefore = f.app().store().users().count();

        Assertions.throwsException(ValidationException.class,
                () -> f.app().userService().register("   ", "密码123456", "无名", MemberKind.STUDENT), "空登录名应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().userService().register("stu999", "12345", "短密码", MemberKind.STUDENT),
                "密码不足 6 位应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().userService().register("stu999", "密码123456", "超".repeat(Texts.DISPLAY_NAME_MAX + 1),
                        MemberKind.STUDENT),
                "超长显示名应被拒绝");
        Assertions.throwsException(campusloop.service.BusinessRuleException.class,
                () -> f.app().userService().register("seller01", "密码123456", "重名", MemberKind.STUDENT),
                "重复登录名应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().userService().login("   ", "密码123456"), "空登录名不能登录");

        Assertions.equals(usersBefore, f.app().store().users().count(), "非法注册不应创建账号");
        Assertions.equals(usersBefore, f.app().store().credentialCount(), "非法注册不应写入口令资料");
    }

    /** 编辑商品时的输入校验同样走服务层入口。 */
    public static void t21InvalidEditInputsAreRejected() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("待改商品", "50.00");
        f.app().listingService().withdraw(f.seller(), listingId);

        Assertions.throwsException(ValidationException.class,
                () -> f.app().listingService().edit(f.seller(), listingId, "  ", "教材", "60.00",
                        ConditionGrade.GOOD, false, "", "东门"),
                "编辑时空标题应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().listingService().edit(f.seller(), listingId, "新标题", "教材", "abc",
                        ConditionGrade.GOOD, false, "", "东门"),
                "编辑时非法价格应被拒绝");

        Assertions.equals("待改商品", f.app().store().listings().findById(listingId).orElseThrow().title(),
                "失败的编辑不应改变商品内容");
        Assertions.equals(1, f.app().store().listings().findById(listingId).orElseThrow().version(),
                "失败的编辑不应增加内容版本");
    }
}
