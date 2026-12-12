package labgate.jobs;

/** 为并发验证提供可控的观察位置，生产环境使用空操作实现。 */
public interface JobHooks {
  default void beforePrepare(String id) {}

  default void beforePublish(String id) {}

  default void afterResultRead(String id) {}

  JobHooks NONE = new JobHooks() {};
}
