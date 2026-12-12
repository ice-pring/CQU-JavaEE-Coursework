package atm.persistence;

import atm.domain.BankState;
import java.io.IOException;
import java.util.Optional;

/** 仓储接口：一次保存整个聚合，使两个账户与流水一起提交。 */
public interface StateStore extends AutoCloseable {
    Optional<BankState> load() throws IOException;
    void save(BankState state) throws IOException;
    @Override default void close() throws IOException { }
}
