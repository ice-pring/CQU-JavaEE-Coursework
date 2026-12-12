package campusloop.api;

import campusloop.application.BusinessException;
import campusloop.persistence.ConversationStore;
import campusloop.persistence.Database;
import campusloop.persistence.OrderRepository;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Component
final class MemberFeed {
  private record Subscription(long account, String session, SseEmitter stream) {}

  private final Database database;
  private final Set<Subscription> subscribers = new LinkedHashSet<>();
  private final ThreadPoolExecutor sender = new ThreadPoolExecutor(
      2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(128),
      task -> daemon(task, "campusloop-stream"));
  private final ScheduledExecutorService keepalive =
      Executors.newSingleThreadScheduledExecutor(task -> daemon(task, "campusloop-stream-pulse"));

  MemberFeed(Database database) {
    this.database = database;
    keepalive.scheduleWithFixedDelay(
        () -> enqueue(() -> snapshot().forEach(sub -> dispatch(sub, SseEmitter.event().comment("heartbeat")))),
        15, 15, TimeUnit.SECONDS);
  }

  synchronized SseEmitter open(long account, String session) {
    if (subscribers.size() >= 128 ||
        subscribers.stream().filter(sub -> sub.session().equals(session)).count() >= 4)
      throw new BusinessException(503, "实时连接较多，页面会改用定时刷新。");
    var stream = new SseEmitter(180_000L);
    var sub = new Subscription(account, session, stream);
    subscribers.add(sub);
    stream.onCompletion(() -> remove(sub));
    stream.onTimeout(() -> remove(sub));
    stream.onError(error -> remove(sub));
    dispatch(sub, SseEmitter.event().comment("ready").reconnectTime(2000));
    return stream;
  }

  // 退出或会话失效时只关闭此会话对应的事件连接。
  void closeSession(String session) {
    // 同一个账号可在多个设备登录，退出时只断开本次会话的连接。
    for (var sub : snapshot()) {
      if (sub.session().equals(session) && remove(sub)) sub.stream().complete();
    }
  }

  // 写操作提交后投递简短变更信号；消息原文和订单资料仍由原接口按权限读取。
  void changed(String kind, long id) {
    if (snapshot().isEmpty()) return;
    enqueue(() -> {
      var accounts = database.read(connection -> {
        if ("conversation".equals(kind)) {
          var thread = ConversationStore.get(connection, id, false);
          return Set.of(thread.buyer(), thread.seller());
        }
        var order = OrderRepository.get(connection, id, false);
        return Set.of(order.buyerId(), order.sellerId());
      });
      for (var sub : snapshot())
        if (accounts.contains(sub.account()))
          dispatch(sub, SseEmitter.event().data(kind));
    });
  }

  // 未读通知只向有对应账号的连接发出变更信号。
  void inboxChanged(long account) {
    enqueue(() -> snapshot().stream().filter(sub -> sub.account() == account)
        .forEach(sub -> dispatch(sub, SseEmitter.event().data("inbox"))));
  }

  // 复制订阅列表后再发送，慢连接等待写入时仍允许其他标签页订阅或退出。
  private synchronized List<Subscription> snapshot() { return List.copyOf(subscribers); }

  private synchronized boolean remove(Subscription sub) { return subscribers.remove(sub); }

  private void dispatch(Subscription sub, SseEmitter.SseEventBuilder event) {
    try {
      sub.stream().send(event);
    } catch (IOException | IllegalStateException disconnected) {
      remove(sub);
    }
  }

  private void enqueue(Runnable task) {
    try {
      sender.execute(() -> {
        try {
          task.run();
        } catch (RuntimeException unavailable) {
          System.getLogger(MemberFeed.class.getName())
              .log(System.Logger.Level.DEBUG, "实时通知暂不可用，客户端将定时校准", unavailable);
        }
      });
    } catch (RejectedExecutionException busy) {
      // 实时通道只传变更提示，超过队列容量时由定时校准读取已提交的数据。
    }
  }

  private static Thread daemon(Runnable task, String name) {
    var thread = new Thread(task, name);
    thread.setDaemon(true);
    return thread;
  }

  @PreDestroy
  void stop() {
    keepalive.shutdownNow();
    sender.shutdownNow();
    for (var sub : snapshot())
      if (remove(sub)) sub.stream().complete();
  }
}
