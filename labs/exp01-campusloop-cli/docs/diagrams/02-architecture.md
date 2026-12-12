# 架构与依赖方向图

```mermaid
flowchart TD
    Main[campusloop.Main<br/>普通模式初始化管理员 / 演示模式装载数据]
    Demo[demo.DemoData<br/>演示数据：经真实服务流程创建]
    UI[ui.ConsoleApp / ConsoleIO / ConsoleMenu<br/>菜单、输入收集、结果展示]
    App[service.CampusLoopApp<br/>装配入口：共享存储与各服务]
    SVC[service.*Service<br/>用户 / 商品 / 订单 / 评价 / 匹配 / 审计 / 一致性检查]
    DTO[service.dto.*<br/>只读展示对象]
    POL[policy.RankingPolicy / MatchScorer<br/>匹配策略与打分算法]
    REPO[repository.DataStore / WorkCopy / Repository<br/>共享内存存储与工作副本]
    DOM[domain.*<br/>实体、枚举、不可变快照与事件、金额与文本规则]
    ANN[annotation.MenuAction<br/>仅菜单展示元数据]

    Main --> App
    Main --> Demo
    Demo --> App
    UI --> App
    UI --> DTO
    UI --> POL
    UI -. 反射读取元数据 .-> ANN
    App --> SVC
    SVC --> DTO
    SVC --> POL
    SVC --> REPO
    SVC --> DOM
    POL --> DOM
    REPO --> DOM
```

依赖方向只有一条：**界面 → 服务 → 领域 / 仓储 / 策略**。
领域对象不读取键盘、不打印菜单、不认识仓储；泛型仓储以Identifiable约束类型，具体工作副本与状态也认识领域实体并执行复制。
`annotation` 只被界面用于渲染菜单，不参与权限判断。
