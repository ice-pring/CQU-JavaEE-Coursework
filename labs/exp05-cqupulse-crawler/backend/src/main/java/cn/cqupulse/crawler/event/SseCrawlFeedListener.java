package cn.cqupulse.crawler.event;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 基于 SSE 的实时采集控制台推流观察者（GoF 观察者模式 — ConcreteObserver）。
 * 通过线程安全集合维护活跃 {@link SseEmitter} 并在完成/超时（180s）/推送失败时自动回收，
 * 配合守护线程每 15s 发送 {@code :heartbeat} 注释帧保活，停机时经 {@link AutoCloseable} 释放心跳与全部流。
 */
public final class SseCrawlFeedListener implements CrawlEventListener, AutoCloseable {
  /** 活跃 SSE 订阅者集合（线程安全），随连接结束/超时/异常自动摘除防泄漏 */
  private final Set<SseEmitter> emitters = ConcurrentHashMap.newKeySet();
  /** 守护线程心跳调度器，定期保活防止反向代理因空闲断开长连接 */
  private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
    Thread t = new Thread(r, "cqupulse-sse-heartbeat");
    t.setDaemon(true);
    return t;
  });

  public SseCrawlFeedListener() {
    heartbeat.scheduleWithFixedDelay(this::sendHeartbeat, 15, 15, TimeUnit.SECONDS);
  }

  /** 建立 SSE 订阅连接（超时 180s，重连间隔 2.5s），并立即下发 {@code connected} 握手促使代理刷新流式响应头。 */
  public SseEmitter subscribe() {
    SseEmitter emitter = new SseEmitter(180_000L);
    emitters.add(emitter);
    emitter.onCompletion(() -> emitters.remove(emitter));
    emitter.onTimeout(() -> emitters.remove(emitter));
    emitter.onError(ex -> emitters.remove(emitter));
    try {
      emitter.send(SseEmitter.event().name("connected").data(Map.of("status", "ready")).reconnectTime(2500));
    } catch (IOException ex) {
      emitters.remove(emitter);
    }
    return emitter;
  }

  /** 返回当前在线 SSE 连接数。 */
  public int activeSubscribers() {
    return emitters.size();
  }

  /** 将领域事件封装为 {@code event: crawl} 实时广播给在线控制台（无订阅者时零开销短路）。 */
  @Override
  public void onEvent(CrawlEvent event) {
    if (emitters.isEmpty()) return;
    Map<String, Object> payload = Map.of(
        "jobId", event.jobId() == null ? 0L : event.jobId(),
        "sourceCode", event.sourceCode(),
        "level", event.level(),
        "stage", event.stage(),
        "targetUrl", event.targetUrl() == null ? "" : event.targetUrl(),
        "message", event.message(),
        "timestamp", event.timestamp().toString());
    // 基于快照迭代，推送失败时安全摘除失效订阅者避免并发修改冲突
    for (SseEmitter emitter : List.copyOf(emitters)) {
      try {
        emitter.send(SseEmitter.event().name("crawl").data(payload));
      } catch (IOException | IllegalStateException ex) {
        emitters.remove(emitter);
      }
    }
  }

  /** 发送 SSE 注释行心跳维持代理通道活跃，且不触发前端业务事件回调。 */
  private void sendHeartbeat() {
    if (emitters.isEmpty()) return;
    for (SseEmitter emitter : List.copyOf(emitters)) {
      try {
        emitter.send(SseEmitter.event().comment("heartbeat"));
      } catch (IOException | IllegalStateException ex) {
        emitters.remove(emitter);
      }
    }
  }

  /** 优雅停机：终止心跳线程并结束所有未决 SSE 流，防止容器关闭挂起。 */
  @Override
  public void close() {
    heartbeat.shutdownNow();
    for (SseEmitter emitter : List.copyOf(emitters)) {
      try {
        emitter.complete();
      } catch (Exception ignored) {
      }
    }
    emitters.clear();
  }
}
