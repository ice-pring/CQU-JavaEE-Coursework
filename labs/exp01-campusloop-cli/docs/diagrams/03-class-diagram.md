# 核心类图

```mermaid
classDiagram
    class Identifiable {
        <<interface>>
        +id() String
    }

    class User {
        <<abstract>>
        -String id
        -String username
        -String displayName
        -AccountStatus status
        +capabilities() Set~Capability~
        +hasCapability(Capability) boolean
        +isFreezable() boolean
        +freeze() boolean
        +unfreeze() boolean
        +deepCopy() User
    }
    class CampusMember {
        -MemberKind kind
        +capabilities() Set~Capability~
    }
    class Administrator {
        +isFreezable() boolean
    }
    User <|-- CampusMember
    User <|-- Administrator
    Identifiable <|.. User

    class Listing {
        -String id
        -String sellerId
        -String title
        -String category
        -BigDecimal price
        -ConditionGrade condition
        -boolean hasDefect
        -String defectDescription
        -String pickupPoint
        -ListingStatus status
        -int version
        -String reservedOrderId
        +publishNew(...)$ Listing
        +approve() void
        +withdraw() void
        +resubmitForReview() void
        +reserve(String) void
        +releaseReservation() void
        +markSold() void
        +applyContentEdit(...) void
    }
    Identifiable <|.. Listing

    class ListingSnapshot {
        <<record>>
        +String listingId
        +int listingVersion
        +String sellerId
        +String buyerId
        +BigDecimal price
        +ConditionGrade condition
        +String defectDisclosure()
    }

    class Order {
        -String id
        -String buyerId
        -String sellerId
        -String listingId
        -ListingSnapshot snapshot
        -OrderStatus status
        -Instant createdAt
        -Instant expireAt
        -OrderCancelReason cancelReason
        +create(...)$ Order
        +accept(Instant) void
        +markHandover(Instant) void
        +confirm(Instant) void
        +cancel(OrderCancelReason, String, String, Instant) void
        +canCancel() boolean
        +isExpiredAt(Instant) boolean
        +expire(Instant) void
    }
    Identifiable <|.. Order
    Order --> ListingSnapshot : 下单时固定

    class Review {
        -String id
        -String orderId
        -String buyerId
        -String sellerId
        -int rating
        -String content
        -ReviewVisibility visibility
        +hide() void
    }
    Identifiable <|.. Review
    Review --> Order : 属于已完成的订单

    class AuditEvent {
        <<record>>
        +long sequence
        +Instant time
        +String actorId
        +AuditAction action
        +TargetType targetType
        +String targetId
    }

    class RankingPolicy {
        <<interface>>
        +id() String
        +label() String
        +weight(ScoreComponent) int
        +participates(ScoreComponent, MatchCriteria) boolean
    }
    class BudgetFirstPolicy
    class ConditionFirstPolicy
    class LocationFirstPolicy
    RankingPolicy <|.. BudgetFirstPolicy
    RankingPolicy <|.. ConditionFirstPolicy
    RankingPolicy <|.. LocationFirstPolicy

    class DataStore {
        -State state
        +beginWorkCopy() WorkCopy
        +commit(WorkCopy) void
        +setCommitInterceptor(CommitInterceptor) void
    }
    class WorkCopy {
        +user(String) Optional~User~
        +listing(String) Optional~Listing~
        +saveListing(Listing) void
        +appendEvent(...) AuditEvent
    }
    DataStore --> WorkCopy : 生成深拷贝
    WorkCopy --> Listing : 深拷贝实体
    WorkCopy --> Order
    WorkCopy --> Review
    WorkCopy --> User

    class ConsoleMenu {
        -Object owner
        +entries(Object, MenuGroup)$ List~MenuEntry~
    }
    class MenuEntry {
        -int order
        -String title
        -Method method
        +invoke() boolean
    }
    MenuEntry --> ConsoleMenu : 绑定外部注册实例
```

说明：`Order` 与 `Listing` 之间没有直接对象引用，只通过 ID 关联（`sellerId`、`listingId`），
这样快照与商品当前内容可以各自独立演化。`AuditEvent` 与 `ListingSnapshot` 用 `record` 表达不可变。
`MenuEntry`为非静态成员内部类，每次注册的菜单项绑定自己的`ConsoleMenu`外部实例，由其保存动作所属对象。
