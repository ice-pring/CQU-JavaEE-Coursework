# CQU-JavaEE-Coursework

[English](README.md) | **简体中文**

《Java 企业级应用》课程作业与 5 次阶段性实验代码归档，涵盖从纯 JDK 命令行面向对象设计、JDBC 权限治理、Java Web（Servlet/JSP）单体应用、Spring Boot + Vue 3 前后端分离，到网络爬虫与新闻检索平台的完整工程演进。

> **期末分布式微服务项目**：课程期末大作业在实验一、实验三、实验四的 `CampusLoop` 业务基础上完成了 **7 类微服务 / 8 实例分布式集群架构** 升级（含服务注册中心、API 网关限流与负载均衡、Lucene 双副本检索 Failover、多消费者 Outbox + CQRS 行情大盘、PostgreSQL 16 与全链路追踪），独立维护于仓库 **[ice-pring/CampusLoop](https://github.com/ice-pring/CampusLoop)**。

## 仓库目录与技术演进

| 目录 | 类型 | 项目名称 | 核心技术栈与主要内容 |
| --- | --- | --- | --- |
| [`assignments/atm`](assignments/atm) | 课堂作业 | ATM 模拟系统 | JDK 17、面向对象建模、策略/模板模式、控制台交互与单元测试 |
| [`labs/exp01-campusloop-cli`](labs/exp01-campusloop-cli) | 实验一 | CampusLoop 命令行版 | 纯 JDK 17 内存集合（无数据库）、可解释商品匹配、订单快照与交易时间线 |
| [`labs/exp02-labgate-rbac`](labs/exp02-labgate-rbac) | 实验二 | LabGate 权限管理系统 | JDK 17 + JDBC + H2 嵌入式数据库、RBAC 权限矩阵、事务控制、异步导出与文件日志 |
| [`labs/exp03-campusloop-web`](labs/exp03-campusloop-web) | 实验三 | CampusLoop Web 单体版 | Servlet / JSP / Filter / Listener、JDBC + H2、Apache Lucene 检索、CSRF 与会话安全 |
| [`labs/exp04-campusloop-spring`](labs/exp04-campusloop-spring) | 实验四 | CampusLoop 前后端分离版 | Spring Boot 3 + RESTful API + Vue 3 / Vite、四套主题切换、双向信用统计与自提核码 |
| [`labs/exp05-cqupulse-crawler`](labs/exp05-cqupulse-crawler) | 实验五 | CQUPulse 新闻爬虫网站 | Spring Boot 3 + Jsoup/HTTP 爬虫调度、SSRF 防护、媒体本地化缓存、正文检索与 Vue 3 前端 |

## 环境说明

- **基础环境**：JDK 17+；Web 与微服务实验另需 Maven 3.9+ 与 Node.js 22+。
- **独立运行方式**：每个子目录均包含各自的 `README.md` 与启动脚本（如 `run.ps1`、`start.ps1`、`test.ps1`），进入对应目录按其说明即可一键启动或运行测试。
- **演示账号说明**：仓库中所有演示账号与学号均已替换为虚拟示例数据（如 `20240001` / `Demo123!`），不包含真实个人信息或本地运行产物。
