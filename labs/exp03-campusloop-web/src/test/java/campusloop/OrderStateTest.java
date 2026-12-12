package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.domain.OrderStatus;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

// 独立动作受理矩阵覆盖六阶段、四动作和买家／卖家／旁观者，共72个组合。
final class OrderStateTest {
  @ParameterizedTest
  @EnumSource(OrderStatus.class)
  void actionMatrixMatchesBusinessContract(OrderStatus state) {
    Map<String, OrderStatus> contract =
        Map.of(
            "REQUESTED:seller:accept", OrderStatus.WAITING_HANDOVER,
            "REQUESTED:buyer:cancel", OrderStatus.CANCELLED,
            "REQUESTED:seller:cancel", OrderStatus.CANCELLED,
            "WAITING_HANDOVER:seller:handover", OrderStatus.WAITING_CONFIRMATION,
            "WAITING_HANDOVER:buyer:cancel", OrderStatus.CANCELLED,
            "WAITING_HANDOVER:seller:cancel", OrderStatus.CANCELLED,
            "WAITING_CONFIRMATION:buyer:confirm", OrderStatus.COMPLETED);
    for (String actor : new String[] {"buyer", "seller", "observer"})
      for (String action : new String[] {"accept", "handover", "confirm", "cancel"}) {
        String entry = state + ":" + actor + ":" + action;
        assertEquals(
            contract.get(entry),
            state.next(action, "buyer".equals(actor), "seller".equals(actor)),
            entry);
      }
    assertNull(state.next("unknown", true, true));
  }
}
