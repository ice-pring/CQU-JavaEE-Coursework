package campusloop.repository;

import campusloop.domain.Identifiable;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * 通用只读仓储接口。
 *
 * <p>泛型上界 {@code T extends Identifiable} 让所有实体共用同一套按 ID 检索的逻辑。
 * 这是架构层面的存储抽象（Repository 方法），不是 GoF 模式，报告里不要写成「仓储模式（GoF）」。
 */
public interface Repository<T extends Identifiable> {

    Optional<T> findById(String id);

    /** 返回全部元素的只读副本，调用方无法借此修改内部集合。 */
    List<T> findAll();

    /** 按条件过滤，条件用 Lambda 表达式给出。 */
    List<T> findAllBy(Predicate<T> predicate);

    Optional<T> findFirst(Predicate<T> predicate);

    boolean existsById(String id);

    int count();
}
