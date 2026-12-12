package labgate;

import java.nio.file.Path;
import java.time.Clock;
import labgate.auth.*;
import labgate.db.*;
import labgate.events.*;
import labgate.jobs.*;
import labgate.service.*;

/** 装配根：按应用生命周期创建服务，并显式连接各项依赖。 */
public final class App implements AutoCloseable {
  public final Database database;
  public final AuthorizationEngine engine;
  public final SecurityService security;
  public final LabService lab;
  public final JobService jobs;
  public final NotificationInbox inbox;
  public final EventBus events;

  public App(Path databaseFile, Path exports, boolean demo, Clock clock, JobHooks hooks) {
    database = new Database(databaseFile);
    try {
      Seed.ensure(database, demo);
      engine = new AuthorizationEngine();
      events = new EventBus();
      inbox = new NotificationInbox();
      events.subscribe(inbox);
      Audit audit = new Audit(clock);
      AccessGateway gate = new AccessGateway(database, engine, audit);
      security = new SecurityService(database, gate, engine, clock, audit, events);
      lab = new LabService(gate, engine, clock);
      jobs = new JobService(database, gate, engine, audit, clock, events, exports, hooks);
    } catch (RuntimeException | Error error) {
      try {
        database.close();
      } catch (RuntimeException close) {
        error.addSuppressed(close);
      }
      throw error;
    }
  }

  public App(Path root, boolean demo) {
    this(
        root.resolve("data").resolve(demo ? "demo" : "main").resolve("labgate"),
        root.resolve("exports").resolve(demo ? "demo" : "main"),
        demo,
        Clock.systemUTC(),
        JobHooks.NONE);
  }

  public void close() {
    try {
      jobs.close();
    } finally {
      database.close();
    }
  }
}
