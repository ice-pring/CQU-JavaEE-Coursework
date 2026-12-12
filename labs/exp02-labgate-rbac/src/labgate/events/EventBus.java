package labgate.events;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.*;

/** 观察者模式：分发业务提交后的通知，并单独记录订阅者处理异常。 */
public final class EventBus {
  private final CopyOnWriteArrayList<EventObserver> observers = new CopyOnWriteArrayList<>();

  public void subscribe(EventObserver observer) {
    observers.add(observer);
  }

  public void publish(AppEvent event) {
    for (EventObserver observer : observers)
      try {
        observer.onEvent(event);
      } catch (RuntimeException e) {
        labgate.core.AppLog.LOGGER.log(Level.WARNING, "Notification failed", e);
      }
  }
}
