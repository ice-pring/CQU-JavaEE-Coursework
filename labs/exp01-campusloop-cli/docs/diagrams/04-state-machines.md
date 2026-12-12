# 商品与订单状态图

## 商品状态（`ListingStatus`）

```mermaid
stateDiagram-v2
    [*] --> PENDING_REVIEW: 卖家发布
    PENDING_REVIEW --> AVAILABLE: 管理员审核通过
    PENDING_REVIEW --> WITHDRAWN: 审核拒绝 / 卖家撤回
    AVAILABLE --> RESERVED: 创建订单（绑定订单ID）
    AVAILABLE --> WITHDRAWN: 卖家下架 / 管理员平台下架 / 账号冻结
    WITHDRAWN --> PENDING_REVIEW: 卖家重新提交审核
    RESERVED --> AVAILABLE: 交付前取消且卖家账号正常
    RESERVED --> WITHDRAWN: 交付前取消且卖家账号已冻结
    RESERVED --> SOLD: 买家确认完成（清除绑定）
    SOLD --> [*]
```

补充说明（写进报告时值得强调）：

- `AVAILABLE` 是多个动作的目标（审核通过、取消后释放），因此 `approve()` 与 `releaseReservation()`
  除了查迁移表，还必须额外校验前驱状态，否则已预订商品会被「审核通过」。
- 已售商品是终态，不能下架、不能再被预订。
- 只有已下架商品可以编辑内容，编辑后必须重新提交审核（`version` 递增表示内容变化）。

## 订单状态（`OrderStatus`）

```mermaid
stateDiagram-v2
    [*] --> REQUESTED: 买家下单
    REQUESTED --> WAITING_HANDOVER: 截止前卖家接单
    REQUESTED --> CANCELLED: 买家取消 / 卖家拒绝 / 命令入口超时清理
    WAITING_HANDOVER --> WAITING_CONFIRMATION: 卖家标记交付
    WAITING_HANDOVER --> CANCELLED: 买家取消 / 卖家取消
    WAITING_CONFIRMATION --> COMPLETED: 买家确认完成
    COMPLETED --> [*]
    CANCELLED --> [*]
```

补充说明：

- 交付之后没有通往 `CANCELLED` 的迁移，因此「交付后取消」在状态表层面就被拒绝。
- 取消原因与操作者强绑定：买家只能用「买家取消」，卖家接单前用「卖家拒绝接单」、接单后用「卖家取消」。
- 重复接单、重复交付、重复确认、重复取消都会因为迁移表不含自环而被拒绝，并且不产生新事件。
- 接单服务再次检查截止，防止用户在输入提示处停留到期后接单；失败接单本身不提交变更，系统清理由独立入口执行。
