package campusloop.web;

import campusloop.application.AccountService;
import campusloop.application.AppContext;
import campusloop.application.FeedbackService;
import campusloop.application.ListingService;
import campusloop.application.OrderService;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.FeedbackRepository;
import campusloop.persistence.MemberRepository;
import campusloop.persistence.OrderRepository;
import campusloop.persistence.SeedData;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;

// 容器启动时建立资源，停止时关闭连接池，运行数据保存在WAR目录之外。
public final class AppBootstrapListener implements ServletContextListener {
  @Override
  public void contextInitialized(ServletContextEvent event) {
    Database database = null;
    campusloop.jobs.JobService jobs = null;
    campusloop.reliability.RuntimeMaintenance runtime = null;
    try {
      Path data =
          Path.of(System.getProperty("campusloop.data", "./campusloop-data"))
              .toAbsolutePath()
              .normalize();
      boolean demo = Boolean.parseBoolean(System.getProperty("campusloop.demo", "false"));
      Files.createDirectories(data.resolve("uploads"));
      database = new Database(data.resolve("campusloop"));
      Clock clock = Clock.systemDefaultZone();
      SeedData.initialize(database, clock, demo);
      var notifications = new campusloop.reliability.NotificationEvents(database, clock);
      runtime = new campusloop.reliability.RuntimeMaintenance(database, clock, notifications);
      jobs = new campusloop.jobs.JobService(database, clock, data.resolve("exports"));
      AppContext app =
          new AppContext(
              database,
              new CatalogRepository(database),
              new OrderRepository(database),
              new OrderService(database, clock, notifications),
              new ListingService(database, clock, notifications),
              new MemberRepository(database),
              new FeedbackService(database, clock, notifications),
              new FeedbackRepository(database),
              new AccountService(database),
              new campusloop.authorization.AccessControl(database, clock),
              new campusloop.authorization.GovernanceService(database, clock),
              notifications,
              runtime,
              new campusloop.reliability.ConsistencyService(database, clock, jobs.files()),
              new campusloop.persistence.OperationsRepository(database, clock, runtime),
              jobs,
              new campusloop.jobs.JobViews(database, jobs),
              new campusloop.application.ConversationService(database, clock),
              new campusloop.persistence.ConversationRepository(database),
              new campusloop.application.CampusAccounts(database, clock),
              new campusloop.application.AddressBook(database),
              new campusloop.application.ListingPreferences(database, clock),
              clock,
              data.resolve("uploads"),
              demo);
      // 数据库、迁移和服务装配完成后再启动后台维护；容器停止时按依赖逆序释放资源。
      runtime.start();
      jobs.start();
      event.getServletContext().setAttribute("app", app);
      event.getServletContext().setAttribute("demoMode", demo);
      event.getServletContext().log("CampusLoop Web已启动，数据目录：" + data);
    } catch (Exception error) {
      if (jobs != null) jobs.close();
      if (runtime != null) runtime.close();
      if (database != null) database.close();
      throw new IllegalStateException("CampusLoop初始化失败", error);
    }
  }

  @Override
  public void contextDestroyed(ServletContextEvent event) {
    Object value = event.getServletContext().getAttribute("app");
    if (value instanceof AppContext app) {
      app.jobs().close();
      app.runtime().close();
      app.database().close();
    }
  }
}
