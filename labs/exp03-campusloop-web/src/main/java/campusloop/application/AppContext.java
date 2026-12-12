package campusloop.application;

import campusloop.authorization.AccessControl;
import campusloop.authorization.GovernanceService;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.FeedbackRepository;
import campusloop.persistence.MemberRepository;
import campusloop.persistence.OrderRepository;
import java.nio.file.Path;
import java.time.Clock;

// 应用级依赖显式装配，Servlet字段只持有共享服务，请求身份留在请求内。
public record AppContext(
    Database database,
    CatalogRepository catalog,
    OrderRepository orders,
    OrderService orderService,
    ListingService listingService,
    MemberRepository members,
    FeedbackService feedbackService,
    FeedbackRepository feedback,
    AccountService accounts,
    AccessControl access,
    GovernanceService governance,
    campusloop.reliability.NotificationEvents notifications,
    campusloop.reliability.RuntimeMaintenance runtime,
    campusloop.reliability.ConsistencyService checks,
    campusloop.persistence.OperationsRepository operations,
    campusloop.jobs.JobService jobs,
    campusloop.jobs.JobViews jobViews,
    ConversationService conversationService,
    campusloop.persistence.ConversationRepository conversations,
    CampusAccounts admission,
    AddressBook addressBook,
    ListingPreferences preferences,
    Clock clock,
    Path uploads,
    boolean demo) {}
