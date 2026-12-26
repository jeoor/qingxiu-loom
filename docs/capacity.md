# 容量与并发上限

最后核对：2026-12-26

本项目没有对外承诺一个固定的“最大访问量”数字。访问量取决于页面类型、静态/动态比例、AI 调用比例、硬件和网络；下面列出当前代码与线上配置中的**硬上限**和过载行为，不能把其中任何一个数字当成已压测的“最大日访问量”。

## 当前上限

| 层 | 当前值 | 超出后的行为 | 配置/来源 |
| --- | --- | --- | --- |
| 线上 Tomcat HTTP 线程 | `maxThreads=50`、`acceptCount=100`、`maxConnections=1000` | 无空闲线程时进入 accept 队列，队列满后连接被拒绝/超时 | 线上 `conf/server.xml`（2026-12-26 核对） |
| 嵌入式 Tomcat（本地） | `HTTP_MAX_THREADS=64`、`HTTP_MAX_CONNECTIONS=256`、`HTTP_ACCEPT_COUNT=64` | 同上 | `docs/deployment.md` 环境变量表 |
| 同步 API 并发 | `API_MAX_CONCURRENT=48`（可配置 4–128） | 第 49 个并发 API 请求返回 `503 SERVER_BUSY`，`Retry-After: 2`；`/api/health` 不占名额 | `CapacityFilter`，作用于 `/api/*` |
| 纹样识别 | 4 个并发许可，等待 500ms | 500ms 内拿不到许可返回 `429 RECOGNIZE_BUSY` | `ApiServlet` |
| AI 运行 | Java 同时 2 个（等待队列 64）；ai-service Node 同时 2 个；同一 Session 同时 1 个 | 超出返回 `429 AGENT_BUSY` | `AgentServlet`、`ai-service/src/server.mjs` |
| AI 运行状态 | 内存最多 100 条，TTL 10 分钟；单次 4 个模型回合、6 次工具调用、55s（Node）/75s（Java） | 到期/淘汰/超时进入明确终态 | `AgentServlet`、ai-service |
| AI 提交频控 | 当前只限制同时运行数；**10 分钟内 5 次提交的限流尚未实现** | — | 见 `docs/ai-architecture.md` |
| 数据库连接池 | HikariCP 最大 10 个连接（最小空闲 2，连接超时 10s） | 申请连接超时后请求失败/503（取决于错误处理） | `Db.java` |
| 在线人数记录 | 最多跟踪 5000 个浏览器 Session，2 分钟窗口、45 秒心跳 | Map 满时淘汰最旧记录；这是统计上限，不是访问限制 | `PresenceService` |
| 静态资源 | 由 Nginx/Tomcat 提供；线上 Nginx 当前未见 `limit_req`/`limit_conn` 规则 | 受 Tomcat 静态回源或 Nginx 连接数限制 | 线上 Nginx 配置（2026-12-26 核对） |

## 线上服务器只读模拟压测（2026-12-26）

在线上 2 vCPU / 1.9 GiB 服务器上，直接访问 `127.0.0.1:8080` 做了 10 秒只读混合请求测试：`/` 35%、`/catalog` 30%、`/api/analytics` 20%、`/patterns/minhe-pillow-flower` 15%，使用 keep-alive，不包含静态资源、TLS/Nginx、AI 调用或写操作。

> **口径**：这组数据是**线上服务器本机回环**的结果，不是开发机/本机桌面环境的结果。压测客户端与被压测 Tomcat 共用同一台 2 vCPU 服务器，压测进程本身也在抢 CPU，因此结果偏保守；它不能直接与开发机、CI 容器或其他规格服务器的 RPS/延迟对比。

| 并发连接 | 请求数 | RPS | p50 | p95 | p99 | 错误 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 5 | 6370 | 636.5 | 5.5ms | 22.9ms | 40.9ms | 0 |
| 20 | 10632 | 1060.8 | 15.5ms | 46.0ms | 65.8ms | 0 |
| 30 | 11283 | 1124.9 | 20.0ms | 73.0ms | 123.5ms | 0 |

20→30 并发时吞吐已接近平台（约 1.1k RPS），30 并发后 load average 约 5.27（2 核），p99 升至约 124ms。它只能说明这台 2 vCPU / 1.9 GiB 服务器、这组 Tomcat 配置与请求混合下的模拟基线，**不是生产 SLA，也不是“最大在线人数”**。真实 SLA 还需要从外部网络、带静态资源和真实用户思考时间、按目标并发和时长压测。

## 口径说明

- 页面 HTML、SSR、API 都要占用 Tomcat 请求线程；图片/CSS/JS 由 Nginx 或 Tomcat 静态路径提供，静态资源请求不经过 `CapacityFilter`。
- 识别和 AI 的许可数是**同时执行数**，不是每日次数；AI 另受单 Session 同时 1 个运行限制。
- “最大访问量”应按目标硬件用真实场景压测后给出；当前完成的是上面的**线上服务器回环**只读模拟，不是生产 SLA 压测，因此文档仍只给出并发上限和模拟基线。
- **不可跨机比较**：开发机、CI 容器、不同规格云主机的 RPS/p95/p99 只在该环境成立。CPU 核数、内存、JDK/GC、MySQL 缓存、Tomcat 线程数、Nginx/TLS、请求混合，以及压测客户端是否与服务器同机，都会改变结果；开发机跑出的数字不能替代线上容量结论。
- **同机压测偏保守**：本轮客户端和 Tomcat 共享同一 2 核 CPU，包含压测自身的资源竞争。需要更接近服务器上限的数据时，应使用独立压测机，预热后固定并发、多轮运行取中位数/分位数，并同时记录 CPU、load、错误率和测试脚本版本。
- 线上 Tomcat 参数若在 `server.xml` 中调整，以服务器实际配置为准；仓库代码默认值不覆盖外部 Tomcat 的 Connector 配置。
