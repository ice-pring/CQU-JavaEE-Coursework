package campusloop.repository;

import campusloop.domain.Identifiable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * 统一的内存仓储实现：用 {@link LinkedHashMap} 做 ID 索引，保持插入顺序，便于演示时输出稳定。
 *
 * <p>本类刻意不对外暴露内部 Map：{@link #findAll()} 返回副本，写入只能通过 {@link #put} 与
 * 包内使用的 {@link #putAll(Map)}，避免调用方绕过仓储直接改集合。
 *
 * @param <T> 实体类型，必须具有稳定主键
 */
public final class InMemoryRepository<T extends Identifiable> implements Repository<T> {

    private final Map<String, T> storage = new LinkedHashMap<>();

    /** 写入或覆盖一个实体，按 {@link Identifiable#id()} 作索引。 */
    public void put(T entity) {
        Objects.requireNonNull(entity, "实体不能为空");
        storage.put(entity.id(), entity);
    }

    /** 批量写入（包内使用：工作副本与状态交换）。 */
    public void putAll(Map<String, T> source) {
        Objects.requireNonNull(source, "来源集合不能为空");
        source.values().forEach(this::put);
    }

    /** 返回内部数据的一份浅拷贝（Map 结构独立，实体引用共享），供工作副本与状态交换使用。 */
    public Map<String, T> snapshotMap() {
        return new LinkedHashMap<>(storage);
    }

    @Override
    public Optional<T> findById(String id) {
        return Optional.ofNullable(id).map(storage::get);
    }

    @Override
    public List<T> findAll() {
        return List.copyOf(storage.values());
    }

    @Override
    public List<T> findAllBy(Predicate<T> predicate) {
        Objects.requireNonNull(predicate, "过滤条件不能为空");
        List<T> result = new ArrayList<>();
        for (T entity : storage.values()) {
            if (predicate.test(entity)) {
                result.add(entity);
            }
        }
        return List.copyOf(result);
    }

    @Override
    public Optional<T> findFirst(Predicate<T> predicate) {
        Objects.requireNonNull(predicate, "过滤条件不能为空");
        for (T entity : storage.values()) {
            if (predicate.test(entity)) {
                return Optional.of(entity);
            }
        }
        return Optional.empty();
    }

    @Override
    public boolean existsById(String id) {
        return id != null && storage.containsKey(id);
    }

    @Override
    public int count() {
        return storage.size();
    }
}
