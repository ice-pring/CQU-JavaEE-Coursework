# CQU-JavaEE-Coursework

**English** | [简体中文](README.zh-CN.md)

Coursework archive for *Java Enterprise Application Development*, containing 1 classroom assignment and 5 progressive lab projects — spanning pure-JDK object-oriented CLI design, JDBC-backed RBAC governance, Java Web (Servlet/JSP) monolithic architecture, Spring Boot + Vue 3 SPA, and a Java web crawler & news search portal.

> **Final Capstone Project**: Built directly upon the `CampusLoop` domain from Labs 1, 3, and 4, the final project upgrades the backend into a **7-service / 8-instance distributed microservices cluster** (service registry, API gateway rate limiting & load balancing, dual-replica Lucene failover, multi-consumer Outbox + CQRS analytics, PostgreSQL 16, and distributed tracing). It is maintained in its own dedicated repository: **[ice-pring/CampusLoop](https://github.com/ice-pring/CampusLoop)**.

## Repository Structure & Architecture Evolution

| Directory | Category | Project | Tech Stack & Highlights |
| --- | --- | --- | --- |
| [`assignments/atm`](assignments/atm) | Assignment | ATM Console Simulator | JDK 17, object-oriented domain modeling, Strategy/Template Method patterns, interactive CLI, and unit tests |
| [`labs/exp01-campusloop-cli`](labs/exp01-campusloop-cli) | Lab 1 | CampusLoop CLI | Pure JDK 17 in-memory collections (no DB), explainable item matching, order snapshots, and trade timelines |
| [`labs/exp02-labgate-rbac`](labs/exp02-labgate-rbac) | Lab 2 | LabGate RBAC Console | JDK 17 + JDBC + embedded H2, RBAC permission matrix, transaction management, async export, and file logging |
| [`labs/exp03-campusloop-web`](labs/exp03-campusloop-web) | Lab 3 | CampusLoop Web Monolith | Servlet / JSP / Filter / Listener, JDBC + H2, Apache Lucene search, CSRF & session security |
| [`labs/exp04-campusloop-spring`](labs/exp04-campusloop-spring) | Lab 4 | CampusLoop Spring Boot + Vue 3 | Spring Boot 3 RESTful API + Vue 3 / Vite, 4 switchable UI themes, bilateral credit profiles, and pickup verification codes |
| [`labs/exp05-cqupulse-crawler`](labs/exp05-cqupulse-crawler) | Lab 5 | CQUPulse News Crawler | Spring Boot 3 + Jsoup/HTTP scheduled crawler, SSRF protection, local media caching, full-text news search, and Vue 3 SPA |

## Getting Started

- **Prerequisites**: JDK 17+; Web and Spring Boot labs also require Maven 3.9+ and Node.js 22+.
- **Running Each Project**: Every subdirectory contains its own `README.md` and launcher scripts (`run.ps1`, `start.ps1`, `test.ps1`). Enter the target folder and follow its README to build, run, or execute tests.
- **Demo Accounts & Privacy**: All demo accounts and student IDs in this repository use synthetic placeholder data (e.g., `20240001` / `Demo123!`); no personal information, reports, videos, or runtime artifacts are included.
