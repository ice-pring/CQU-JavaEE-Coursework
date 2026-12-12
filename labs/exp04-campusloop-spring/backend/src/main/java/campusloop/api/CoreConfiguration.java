package campusloop.api;

import campusloop.application.AddressBook;
import campusloop.application.AccountService;
import campusloop.application.FeedbackService;
import campusloop.application.ListingPreferences;
import campusloop.application.CampusAccounts;
import campusloop.application.ConversationService;
import campusloop.application.ListingService;
import campusloop.application.OrderService;
import campusloop.application.PickupCodes;
import campusloop.application.PickupMeetings;
import campusloop.authorization.AccessControl;
import campusloop.authorization.GovernanceService;
import campusloop.jobs.JobService;
import campusloop.jobs.JobViews;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.ConversationRepository;
import campusloop.persistence.Database;
import campusloop.persistence.MemberRepository;
import campusloop.persistence.FeedbackRepository;
import campusloop.persistence.GovernanceRepository;
import campusloop.persistence.OperationsRepository;
import campusloop.persistence.OrderRepository;
import campusloop.persistence.SeedData;
import campusloop.reliability.NotificationEvents;
import campusloop.reliability.RuntimeMaintenance;
import campusloop.reliability.ConsistencyService;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CampusLoopSettings.class)
class CoreConfiguration {
  @Bean
  Clock applicationClock() { return Clock.systemDefaultZone(); }

  @Bean(destroyMethod = "close")
  // 根据演示开关决定数据库目录，按顺序初始化库表、权限和可选演示样例。
  Database database(CampusLoopSettings settings, Clock clock) throws IOException {
    var directory = Files.createDirectories(settings.dataDirectory());
    Files.createDirectories(directory.resolve("uploads"));
    var database = new Database(directory.resolve("campusloop"));
    try {
      // Spring只发布已完成建表与示例数据初始化的连接池。
      SeedData.initialize(database, clock, settings.demo());
      return database;
    } catch (IOException | RuntimeException | Error failure) {
      database.close();
      throw failure;
    }
  }

  @Bean(initMethod = "start", destroyMethod = "close")
  // 维护调度作为容器组件统一启动和关闭，负责周期性的过期清理与通知补偿。
  RuntimeMaintenance maintenance(Database database, Clock clock, NotificationEvents events,
      ConversationRepository conversations, MemberFeed feed) {
    return new RuntimeMaintenance(database, clock, events, conversations, id -> feed.changed("order", id));
  }

  @Bean
  NotificationEvents notificationEvents(Database database, Clock clock) {
    return new NotificationEvents(database, clock);
  }

  @Bean
  CampusAccounts campusAccounts(Database database, Clock clock) {
    return new CampusAccounts(database, clock);
  }

  @Bean
  AccessControl accessControl(Database database, Clock clock) {
    return new AccessControl(database, clock);
  }

  @Bean
  CatalogRepository catalogRepository(Database database) { return new CatalogRepository(database); }

  @Bean
  MemberRepository memberRepository(Database database) { return new MemberRepository(database); }

  @Bean
  campusloop.application.TradeCredit tradeCredit(Database database, Clock clock) {
    return new campusloop.application.TradeCredit(new campusloop.persistence.TradeCreditRepository(database), clock);
  }

  @Bean
  ListingService listingService(Database database, Clock clock, NotificationEvents events) {
    return new ListingService(database, clock, events);
  }

  @Bean
  PickupCodes pickupCodes(Database database, Clock clock) { return new PickupCodes(database, clock); }

  @Bean
  PickupMeetings pickupMeetings(Database database, Clock clock, NotificationEvents events) {
    return new PickupMeetings(database, clock, events);
  }

  @Bean
  OrderService orderService(Database database, Clock clock, NotificationEvents events, PickupCodes codes) {
    return new OrderService(database, clock, events, codes);
  }

  @Bean
  OrderRepository orderRepository(Database database) { return new OrderRepository(database); }

  @Bean
  AddressBook addressBook(Database database) { return new AddressBook(database); }

  @Bean
  AccountService accountService(Database database) { return new AccountService(database); }

  @Bean
  ListingPreferences listingPreferences(Database database, Clock clock) {
    return new ListingPreferences(database, clock);
  }

  @Bean
  FeedbackRepository feedbackRepository(Database database) { return new FeedbackRepository(database); }

  @Bean
  FeedbackService feedbackService(Database database, Clock clock, NotificationEvents events) {
    return new FeedbackService(database, clock, events);
  }

  @Bean
  GovernanceRepository governanceRepository(Database database) { return new GovernanceRepository(database); }

  @Bean
  GovernanceService governanceService(Database database, Clock clock) { return new GovernanceService(database, clock); }

  @Bean
  OperationsRepository operationsRepository(Database database, Clock clock, RuntimeMaintenance runtime) {
    return new OperationsRepository(database, clock, runtime);
  }

  @Bean(initMethod = "start", destroyMethod = "close")
  // 后台任务的导出文件使用当前工作目录配置，方便演示库与日常数据隔离。
  JobService jobService(Database database, Clock clock, CampusLoopSettings settings) throws IOException {
    return new JobService(database, clock, settings.dataDirectory().resolve("exports"));
  }

  @Bean
  JobViews jobViews(Database database, JobService jobs) { return new JobViews(database, jobs); }

  @Bean
  ConsistencyService consistencyService(Database database, Clock clock, JobService jobs) {
    return new ConsistencyService(database, clock, jobs.files());
  }

  @Bean
  ConversationRepository conversationRepository(Database database, Clock clock) {
    return new ConversationRepository(database, clock);
  }

  @Bean
  ConversationService conversationService(Database database, Clock clock) {
    return new ConversationService(database, clock);
  }
}
