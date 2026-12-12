package campusloop.repository;

import campusloop.domain.Identifiable;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * 已提交状态的只读视图：读取返回独立实体，调用方与查询谓词都不能修改主存储。
 *
 * <p>工作副本仍使用可修改的 {@link InMemoryRepository}，因此业务服务可以在副本上执行领域动作。
 * 本视图不暴露可变仓储实现，也不把主存储实体传给调用方提供的 Predicate。
 */
final class DetachedRepository<T extends Identifiable> implements Repository<T> {

    private final Repository<T> source;
    private final UnaryOperator<T> copy;

    DetachedRepository(Repository<T> source, UnaryOperator<T> copy) {
        this.source = Objects.requireNonNull(source, "来源仓储不能为空");
        this.copy = Objects.requireNonNull(copy, "实体复制方法不能为空");
    }

    @Override
    public Optional<T> findById(String id) {
        return source.findById(id).map(copy);
    }

    @Override
    public List<T> findAll() {
        return source.findAll().stream().map(copy).toList();
    }

    @Override
    public List<T> findAllBy(Predicate<T> predicate) {
        Objects.requireNonNull(predicate, "过滤条件不能为空");
        return source.findAll().stream().map(copy).filter(predicate).toList();
    }

    @Override
    public Optional<T> findFirst(Predicate<T> predicate) {
        Objects.requireNonNull(predicate, "过滤条件不能为空");
        return source.findAll().stream().map(copy).filter(predicate).findFirst();
    }

    @Override
    public boolean existsById(String id) {
        return source.existsById(id);
    }

    @Override
    public int count() {
        return source.count();
    }
}
