package campusloop.domain;

/**
 * 具有稳定业务主键的领域对象统一契约。
 *
 * <p>ID 在对象创建后不可变，仓储与订单、评价、审计事件都通过它建立关联。
 */
public interface Identifiable {

    /** 返回该对象的业务主键，永不为 null。 */
    String id();
}
