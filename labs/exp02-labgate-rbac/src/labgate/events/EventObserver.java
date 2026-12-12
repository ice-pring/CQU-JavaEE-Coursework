package labgate.events;

@FunctionalInterface
public interface EventObserver {
  void onEvent(AppEvent event);
}
