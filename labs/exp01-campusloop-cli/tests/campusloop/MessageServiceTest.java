package campusloop.test;

import campusloop.domain.OrderStatus;
import campusloop.service.AuthorizationException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

/** 站内消息的事务后派发、接收者隔离、重放去重和超时分支。 */
public final class MessageServiceTest {
    private MessageServiceTest() { }

    public static void realLifecycleNotifiesTheOtherParty() {
        TestFixture f = new TestFixture();
        String listing = f.approvedListing("消息链路", "23.50");
        String order = f.app().orderService().createOrder(f.buyer(), listing, true).id();
        Assertions.equals(1L, f.app().messageService().unreadCount(f.seller()), "下单通知卖家");
        Assertions.equals(0L, f.app().messageService().unreadCount(f.buyer()), "不向买家重复通知自己的操作");
        f.app().orderService().accept(f.seller(), order);
        f.app().orderService().markHandover(f.seller(), order);
        f.app().orderService().confirm(f.buyer(), order);
        Assertions.equals(2L, f.app().messageService().unreadCount(f.buyer()), "接单和交付通知买家");
        Assertions.equals(2L, f.app().messageService().unreadCount(f.seller()), "确认通知卖家");
        Assertions.isTrue(f.app().messageService().myMessages(f.seller()).get(0).title().contains("消息链路"), "使用下单时标题");
    }

    public static void failedCommitProducesNoMessage() {
        TestFixture f = new TestFixture();
        String listing = f.approvedListing("失败消息", "11.00");
        f.app().store().setCommitInterceptor(() -> { throw new IllegalStateException("注入故障"); });
        Assertions.throwsException(IllegalStateException.class,
                () -> f.app().orderService().createOrder(f.buyer(), listing, true), "下单提交失败");
        Assertions.equals(0L, f.app().messageService().unreadCount(f.seller()), "没有虚构成功提醒");
        Assertions.equals(0, f.app().orderService().myOrders(f.buyer()).size(), "没有半条订单");
    }

    public static void observerFailureCannotUndoACommittedTrade() {
        TestFixture f = new TestFixture();
        String listing = f.approvedListing("观察者隔离", "31.00");
        AtomicInteger delivered = new AtomicInteger();
        f.app().store().observeCommits(events -> { throw new IllegalStateException("独立观察者失败"); });
        f.app().store().observeCommits(events -> delivered.incrementAndGet());
        String order = f.app().orderService().createOrder(f.buyer(), listing, true).id();
        Assertions.equals(OrderStatus.REQUESTED, f.app().orderService().detail(f.buyer(), order).status(), "业务已经成功提交");
        Assertions.equals(1, delivered.get(), "故障不阻断后续观察者");
        Assertions.equals(1L, f.app().store().observerDeliveryFailures(), "故障可以计数观察");
        Assertions.equals(1L, f.app().messageService().unreadCount(f.seller()), "消息观察者仍然有效");
    }

    public static void replayKeepsReadFlagsAndDoesNotChangeBusiness() {
        TestFixture f = new TestFixture();
        String listing = f.approvedListing("消息幂等", "17.00");
        f.app().orderService().createOrder(f.buyer(), listing, true);
        String id = f.app().messageService().myMessages(f.seller()).get(0).id();
        int events = f.app().store().eventCount();
        f.app().messageService().markRead(f.seller(), id);
        for (int i = 0; i < 4; i++) {
            Assertions.equals(1, f.app().messageService().myMessages(f.seller()).size(), "重放不重复生成");
            Assertions.equals(0L, f.app().messageService().unreadCount(f.seller()), "重放不恢复未读");
        }
        Assertions.equals(events, f.app().store().eventCount(), "已读不修改业务审计");
    }

    public static void messagesRespectOwnershipAndApplicationSessions() {
        TestFixture f = new TestFixture();
        String listing = f.approvedListing("消息权限", "19.00");
        f.app().orderService().createOrder(f.buyer(), listing, true);
        String id = f.app().messageService().myMessages(f.seller()).get(0).id();
        Assertions.equals(0, f.app().messageService().myMessages(f.outsider()).size(), "旁观者不能列出消息");
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().messageService().markRead(f.outsider(), id), "知道编号也不能越权已读");
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().messageService().myMessages(null), "游客不能访问消息");
        TestFixture other = new TestFixture();
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().messageService().myMessages(other.seller()), "同ID的其他应用会话不能越权");
        Assertions.equals(1L, f.app().messageService().unreadCount(f.seller()), "拒绝越权不改变真实接收者的状态");
    }

    public static void expiryNotifiesBothPartiesOnlyOnce() {
        TestFixture f = new TestFixture(TestFixture.CLOCK, Duration.ZERO);
        String listing = f.approvedListing("超时消息", "9.90");
        f.app().orderService().createOrder(f.buyer(), listing, true);
        f.app().orderService().expireOverdueOrders();
        Assertions.equals(1L, f.app().messageService().unreadCount(f.buyer()), "超时提醒买家");
        Assertions.equals(2L, f.app().messageService().unreadCount(f.seller()), "卖家收到下单与超时两次提醒");
        f.app().orderService().expireOverdueOrders();
        Assertions.equals(2, f.app().messageService().myMessages(f.seller()).size(), "再次清理不重复提醒");
    }
}
