package atm.persistence;

import atm.domain.BankState;
import java.util.Optional;

/** 演示和测试的内存仓储，同样使用快照副本隔离调用者。 */
public class InMemoryStateStore implements StateStore {
    private BankState state;
    @Override public Optional<BankState> load() {
        return Optional.ofNullable(state == null ? null : state.copy());
    }
    @Override public void save(BankState state) throws java.io.IOException { this.state = state.copy(); }
}
