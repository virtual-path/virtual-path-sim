# Virtual Path Sim · 推演与校验引擎

面向整厂方案的**离散事件仿真（DES）与确定性规则校验**服务，是 Virtual Path 套件的「推演与校验权威」。

- **Core**（`virtual-path-core`）用本服务的 Scenario 生成 3D 场景并回放事件日志；
- **Vision**（`virtual-path-vision`）按 Scenario 做质量可行性验证；
- **MES**（`virtual-path-mes`）的 AI 编排器与方案工作台调用本服务做校验、仿真与方案对比；
- 本服务**不耦合 MES 交易数据模型**，通过 `contracts/` 下的 JSON Schema 与 REST API 与三方协作。

> 当前状态：**M2 已完成（`0.1.0-SNAPSHOT`）**——契约 Schema v1、带严格 JSON 绑定的 Scenario v1 领域模型与文件型存储、确定性规则校验引擎（17 条规则代码）、带按 key 派生确定性 RNG 与虚拟时钟事件调度的 DES 内核、KPI 与 NDJSON 事件日志（SimEvent v1）、同步与可选异步运行 API、带过滤与 gzip 压缩的事件流、A/B/N 方案对比 API、不可变方案快照、OpenAPI 文档（`/v3/api-docs`）与 Swagger UI，均已实现并通过测试。

---

## 契约（先看这里）

| 文件 | 说明 |
| --- | --- |
| `contracts/schemas/scenario.v1.schema.json` | 整厂方案：区域 → 产线 → 工位 → 设备、工艺分布、产品路线、工单、班次、通道、连接、仿真参数 |
| `contracts/schemas/sim-event.v1.schema.json` | 事件日志单行（NDJSON）：`t`、`type`、`entityId`、`entityType`、`state` 等 |
| `contracts/schemas/validation-result.v1.schema.json` | 规则校验结果：合法 / 违规明细（`code`、`severity`、`entityIds`、`message`、`fixHint`） |
| `contracts/schemas/feasibility-report.v1.schema.json` | Vision 质量可行性报告（由 Vision 生成，供编排器消费） |

详细字段、枚举、版本规则见 [`contracts/README.zh-CN.md`](contracts/README.zh-CN.md)。

**统一约定**：长度单位毫米（mm）、时间单位秒（s）、右手系 Y-up（对齐 glTF / Core / Three.js）；CAD 的 Z-up 与米在导入层转换；`schemaVersion` 为 `"1.0"`。

---

## 核心能力（M2）

| 能力 | 状态 | 说明 |
| --- | --- | --- |
| **Scenario v1 模型与严格 JSON** | 已完成 | 完整映射 `scenario.v1.schema.json`（Scenario、Units、Zone、Line、Station、Transform、Footprint、Process、Buffer、Distribution、Product、Order、Shift、Aisle、Connection、SimulationSettings、Metadata）。未知 JSON 属性、未知 `dist` 判别值、整数字段收到小数均返回 `400`；Schema 约束（`@Pattern`、`@Min`、`@Size` 等）由 Bean Validation 强制执行 |
| **方案存储** | 已完成 | `ScenarioStore` + 文件型 `FileScenarioStore`，写入 `data/scenarios/<scenarioId>.json`（`sim.storage.scenario-dir`）。线程安全缓存、原子写文件、启动时重新加载已有文档 |
| **确定性规则校验** | 已完成 | 纯函数规则引擎，共 17 条规则代码（重复 ID、路线完整性、工单产品、连接完整性与可达性、旋转 OBB footprint 重叠与间隙、通道宽度、班次窗口/休息/重叠、分布语义、产能与班次日历、BOM 完整性、交期可达性、产品覆盖）。`ValidationResult` v1 按规范排序输出；3 套示例方案均以零违规通过校验 |
| **DES 内核** | 已完成 | 纯 Java 虚拟时钟事件调度（优先队列 + 插入序号打破平局）、按 key 派生的确定性 RNG、工单/作业/机器/缓冲区/班次/故障实体、换型、报废、阻塞与饥饿、班次/休息暂停、直达边或 Dijkstra 最短路运输、全部 7 种分布。50 工位 × 500 工单 × 8h 单线程远低于 2s |
| **KPI 与事件日志** | 已完成 | 产出、提前期（均值与 P95）、交期达成率、报废、各工位状态时长/占比、利用率、OEE（可用率 × 表现 × 质量）、瓶颈排序、确定性告警；SimEvent v1 NDJSON 日志支持 `minimal` / `standard` / `full` 三档明细 |
| **运行、对比与快照** | 已完成 | `/sim-runs` 默认同步（非法方案拒绝并返回完整 `ValidationResult`），可选异步（`async=true`：`202 QUEUED` → `RUNNING` → `COMPLETED`/`FAILED`、有界执行器、队列满 `503 RUN_QUEUE_FULL`）；`/sim-runs/{id}/events` NDJSON 流式下载支持 `from`/`to`/`stationId`/`entityType`/`types`/`limit` 过滤与 gzip；`/comparisons` 相对首个运行的标量 KPI 与工位利用率差值表；不可变 `/scenarios/{id}/snapshots`（含 SHA-256 内容哈希、时间戳与可选运行 KPI 摘要） |
| **OpenAPI 文档** | 已完成 | `springdoc-openapi-starter-webmvc-ui` 2.6.0 在 `/v3/api-docs` 提供 OpenAPI 3 JSON 文档（标题 `virtual-path-sim`、版本 `0.1.0`，列出全部 `/api/v1` 路径），在 `/swagger-ui.html` 提供 Swagger UI；`/actuator/health` 保持可用 |

### 规则代码（17 条）

当且仅当结果不含 `error` 级违规时 `valid: true`。

| 代码 | 级别 | 规则 |
| --- | --- | --- |
| `DUPLICATE_ID` | error | zone、line、station、product、order、shift（带 `id` 时）或 aisle 内部出现重复 ID |
| `ROUTE_UNKNOWN_STATION` | error | 产品路线引用了不存在的工位 ID |
| `ROUTE_REPEATED_STATION` | error | 产品路线多次经过同一工位 |
| `ORDER_UNKNOWN_PRODUCT` | error | 工单引用了不存在的产品 ID |
| `CONNECTION_UNKNOWN_STATION` | error | 连接的 `from` 或 `to` 引用了不存在的工位 ID |
| `CONNECTION_UNREACHABLE` | error | 当 `connections` 存在时，产品路线相邻两工位之间不存在有向路径（省略 `connections` 表示路线隐式连接；显式空数组表示无连接） |
| `LAYOUT_FOOTPRINT_OVERLAP` | error | 两个工位 footprint 相交（以 `transform.pos` X/Z 为中心、按 `rotY` 旋转的 `footprint.size` 矩形；分离轴定理 SAT） |
| `LAYOUT_CLEARANCE_VIOLATION` | error | 两个不重叠 footprint 的边到边间隙小于 `max(clearanceA, clearanceB)` |
| `AISLE_WIDTH_BELOW_MIN` | error | `aisle.width < aisle.minWidth`（存在 `minWidth` 时） |
| `SHIFT_WINDOW_INVALID` | error | `shift.start >= shift.end` 或 `shift.end > simulation.horizon` |
| `SHIFT_BREAK_INVALID` | error | 休息时段落在 `[shift.start, shift.end]` 之外，或 `break.start >= break.end` |
| `SHIFT_OVERLAP` | error | 两个班次存在正时长重叠（首尾相接如 `[0, 14400]` 与 `[14400, 28800]` 允许） |
| `DISTRIBUTION_INVALID` | error | `triangular`：`min <= mode <= max`；`uniform`：`min <= max`；`normal`：同时给出截断上下界时 `min <= max`；`empirical`：`samples` 非空（并对各类分布做基本正数保护） |
| `CAPACITY_INSUFFICIENT` | error | 每个工位：所需负荷 = Σ（经过该工位的工单 `order.qty × mean(cycleTime)`，路线中重复经过按次数累计）超过可用时间 = Σ 各班次 `(时长 − 休息)` 并裁剪到 `[0, horizon]`。仅当所有班次窗口与休息时段结构合法时才评估（否则由 `SHIFT_*` 违规报告问题） |
| `PRODUCT_BOM_MISSING` | warning | 产品 `bom` 缺省或为空数组 |
| `ORDER_DUE_DATE_UNREACHABLE` | warning | 带 `dueAt` 的工单满足 `releaseAt + qty × Σ（路线各工位 mean(cycleTime)） > dueAt`（未知工位跳过） |
| `PRODUCT_WITHOUT_ORDERS` | info | 产品未被任何工单引用 |

`CAPACITY_INSUFFICIENT` 与 `ORDER_DUE_DATE_UNREACHABLE` 使用的分布均值：

| `dist` | 均值 |
| --- | --- |
| `constant` | `value` |
| `uniform` | `(min + max) / 2` |
| `triangular` | `(min + mode + max) / 3` |
| `normal` | `mean` |
| `lognormal` | `exp(mu + sigma² / 2)` |
| `exponential` | `mean` |
| `empirical` | `samples` 的算术平均 |

**确定性**：规则引擎是方案的纯函数。违规按 `code`、`entityIds`、`message` 依次排序；每条违规的 `entityIds` 去重并排序；完全相同的违规项去重。输出符合 `contracts/schemas/validation-result.v1.schema.json`。

---

## DES 内核（`com.virtualpath.sim.des`）

纯 Java、不依赖 Spring。`DesKernel.run(scenario, seed, detail)` 返回 `SimulationResult`（确定性 `SimKpi` + 有序 `List<SimEvent>`）。

### 确定性保证

- **按 key 派生 RNG**：每个随机决策使用独立流 `DeterministicRng.forStream(scenarioId, seed, streamName)`，种子取 `SHA-256(scenarioId + '\0' + seed + '\0' + streamName)` 前 8 字节，再用 SplitMix64 展开（完全确定、与 JDK 版本无关）。
  - 加工周期：`cycle|<stationId>|<jobId>`（每个作业-工位访问抽样 1 次）
  - 报废判定：`scrap|<stationId>|<jobId>`（完工时取均匀随机数与 `scrapRate` 比较）
  - 故障间隔：`failure|<stationId>|<failureEpoch>`（均值 `mtbf` 的指数分布）
- **事件顺序**：内部事件按 `(时间, 插入序号)` 排序；同一时刻的工位动作按工位下标升序结算；作业 ID 按工单下达顺序连续编号（`job_1`、`job_2`、…）。
- **结果**：相同方案 + 相同 seed + 相同 detail 始终复现完全一致的 KPI 数值（`SimKpi` 不含时间戳或耗时）与逐字节一致的 NDJSON 事件日志。只要存在非恒定分布、报废或故障抽样，不同 seed 会产生不同结果；仅含常量、零报废且无故障的方案对任意 seed 结果一致。
- 事件日志的 `t` 单调不减，从 0 开始且不超过 `simulation.horizon`；KPI 窗口 `(warmup, horizon]` 不会截断事件日志。

### 流模型

- **工单**：每个工单在 `releaseAt`（默认 0）释放 `qty` 个作业；作业到达产品路线首个工位并进入该工位的下达待处理队列，顺序为 `order.priority` 降序、工单下标升序、单位下标升序。`releaseAt` 晚于 horizon 的工单被忽略并记录告警。
- **工位**：每个工位有输入缓冲区（`buffer.in.capacity`，默认 **0**）、输出缓冲区（`buffer.out.capacity`，默认 **0**）和一次加工一个作业的机器。
  - 在工位 P 完工的作业，若 `outCap > 0` 且有空位则压入 `P.out`；否则机器继续持有该完工作业并进入 `blocked`，直到 `P.out` 出现空位。
  - 完工作业在运输就绪（`完工时刻 + travelTime`）且下游工位 N 可接收时离开 `P.out`（或 `outCap == 0` 时离开被阻塞的机器）：`N.in` 有空位（`inCap > 0`），或 `inCap == 0` 时 N 的机器空闲（直接交接；零容量即「无等待位」）。
  - 路线最后一个工位完工后直接入库（不使用输出缓冲区）；报废品在报废工位立即离开产线。
- **运输**：提供显式 `connections` 时，直达边 `from → to`（平行边取最小 `travelTime`）始终优先；否则在有向连接图上取最短旅行时间（Dijkstra）。不存在路径时旅行时间按 0 处理并记录告警。省略 `connections` 时，路线相邻工位为 0 时间隐式连接。
- **换型**：工位启动的作业产品与上一作业产品不同且 `process.setup > 0` 时，先进入 `setup` 状态持续 `setup` 秒再加工；工位首个作业不换型。
- **故障**：仅当 `process.mtbf`（> 0）与 `process.mttr` 同时存在时启用。故障间隔 ~ 指数分布（均值 `mtbf`），仅在 `setup` 或 `processing` 状态计时（`blocked`、`starved`、`idle`、`down` 期间暂停）。故障后机器 `down` 固定 `mttr` 秒（维修跨休息/非班次继续），随后以剩余工作量恢复被中断的阶段。只有 `mtbf` 没有 `mttr` 时禁用该工位故障并记录告警。
- **报废**：加工完工时用 `scrap|<stationId>|<jobId>` 与 `process.scrapRate` 比较；报废品计入该工位报废，不再继续流转，并取消其后续工位访问。
- **班次日历**：仅在班次窗口扣除休息后的时段内工作（裁剪到 `[0, horizon]`）。进行中的加工与换型在休息/非班次边界暂停，并在下一个上班边界恢复；非班次时间不消耗周期或换型时间。休息期间下达的作业在下达队列等待至班次恢复。
- **机器状态**：`idle`（上班、可用且该工位已无待完成访问——或非班次暂停）、`starved`（上班、可用且该工位仍有未来访问待完成）、`setup`、`processing`、`blocked`（持有无法送出的完工件）、`down`。

### 分布

`constant`（value）、`uniform`（逆变换）、`triangular`（逆 CDF，mode 可等于边界）、`normal`（Box-Muller，可选 `min`/`max` 截断钳制，下界默认 0）、`lognormal`（`exp(mu + sigma·z)`）、`exponential`（`-mean·ln(1-u)`）、`empirical`（按下标均匀有放回抽样）。

### KPI 定义

所有 KPI 只统计 **KPI 窗口 `(warmup, horizon]`**（严格晚于 `warmup`，包含 `horizon`）内的活动；时间类数值同时裁剪到班次日历。

| KPI | 定义 |
| --- | --- |
| `throughputUnits` | KPI 窗口内在路线末工位完工的良品数 |
| `leadTimeAvgSec` | 上述良品的 `完工时刻 − order.releaseAt` 均值（无则为 0） |
| `leadTimeP95Sec` | 同一提前期样本的 95 分位，最近秩法（升序样本取 `index = ceil(0.95·n) − 1`；无则为 0） |
| `onTimeRate` | KPI 窗口内完成的工单中，最后一个单位处置（良品或报废）时刻不晚于 `dueAt` 的比例；无 `dueAt` 的工单视为按期；窗口内无工单完成时为 **1.0** |
| `ordersCompleted` / `ordersOnTime` | 上述比例的分子与分母 |
| `scrapUnits` | KPI 窗口内所有工位报废数之和 |
| `averageUtilization` / `maximumUtilization` | 各工位 `utilization` 的均值 / 最大值 |
| `bottlenecks` | 工位按 `utilization` 降序排序、相同则按 `stationId` 升序；第 1 名为首要瓶颈。每项含 `rank`、`stationId`、`utilization`、`blockedFraction`、`starvedFraction` |
| `stations[]` | 各工位 KPI（见下） |
| `warnings` | 确定性内核告警（不可达连接、被忽略的工单/路线/工位、重复 ID、`mtbf` 缺 `mttr`、无效班次） |

单工位 KPI（`StationKpi`）：

- `availableSec`：KPI 窗口内的上班秒数（班次扣除休息）。
- `processingSec`、`setupSec`、`blockedSec`、`starvedSec`、`downSec`、`idleSec`：`availableSec` 内的状态时长；六个占比（`*Fraction = 秒数 / availableSec`，`availableSec = 0` 时为 0）之和为 1。
- `utilization = processingFraction + setupFraction`。
- `completedUnits`：KPI 窗口内在该工位完成访问的良品数；`scrapUnits`：在该工位报废的数量。
- **OEE** = `availability × performance × quality`：
  - `availability = 1 − downFraction`（`availableSec = 0` 时为 0）
  - `performance = meanCycleTimeSec × (completedUnits + scrapUnits) / (availableSec − downSec)`（分母为 0 时取 0；理想速率为平均周期时间一件，因此阻塞/饥饿/空闲会拉低表现）
  - `quality = completedUnits / (completedUnits + scrapUnits)`（无加工时为 0）
- `meanCycleTimeSec`（用于表现）为该工位 `cycleTime` 分布的解析均值。

**聚合 KPI**（运行记录与对比中的 `KpiAggregate`）为各 seed 标量 KPI 与工位 KPI 的算术平均；`aggregate.oee` 用平均可用率 × 平均表现 × 平均质量重新计算；`warnings` 为各 seed 告警的有序并集。

### 事件日志（SimEvent v1，NDJSON）

每行严格符合 `contracts/schemas/sim-event.v1.schema.json`：仅允许 `t`、`type`、`entityId`、`entityType`、`state`、`orderId`、`productId`、`stationId`、`data`（空值省略），`t` 单调不减。

| 类型 | entityId / entityType | 字段 | `data` |
| --- | --- | --- | --- |
| `shift.change` | 班次 id（或 `shift_<n>`）/ `shift` | — | `{ "state": "on" \| "off" }` |
| `job.arrive` | `job_<n>` / `job` | `orderId`、`productId`、`stationId`（首工位） | `{ "unit": 1..qty }` |
| `job.start` | `job_<n>` / `job` | `orderId`、`productId`、`stationId` | `{ "visit": 1..routeLength }` |
| `job.finish` | `job_<n>` / `job` | `orderId`、`productId`、`stationId` | `{ "scrapped": bool, "cycleTime": 秒 }` |
| `machine.state` | stationId / `machine` | `state`（必需）、涉及作业时带 `orderId`、`productId` | `down`、`off_shift`、`repaired`、`repaired_off_shift`、`resume`、`product_change`、`output_blocked` 时带 `{ "reason": ... }` |
| `buffer.push` | `<stationId>.in` \| `<stationId>.out` / `buffer` | `orderId`、`productId`、`stationId` | `{ "jobId", "occupancy", "capacity" }` |
| `buffer.pop` | `<stationId>.in` \| `<stationId>.out` / `buffer` | `orderId`、`productId`、`stationId` | `{ "jobId", "occupancy", "capacity" }` |
| `order.done` | orderId / `order` | `orderId`（必需）、`productId` | `{ "produced", "scrap" }`；工单有 `dueAt` 时另含 `"dueAt"`、`"onTime"` |

明细档位（`POST /api/v1/sim-runs` 的 `detail`，默认取 `scenario.simulation.detail`）：

| 档位 | 写入的事件 |
| --- | --- |
| `minimal` | `order.done`、`shift.change`，以及仅 `state == "down"` 的 `machine.state` |
| `standard` | 除 `buffer.push` / `buffer.pop` 外的全部事件类型 |
| `full` | 包含缓冲区 push/pop 在内的全部事件 |

明细过滤不改变 KPI 数值，只改变 `eventCount` 与日志本身。

---

## PLC 场景模拟器（`com.virtualpath.sim.plc`）

在已有产线离散事件仿真（DES，秒级吞吐/瓶颈）之外，新增**毫秒级扫描周期的轻量 PLC 逻辑与场景仿真器**：用一个 JSON 场景描述梯形图程序、定时 I/O 激励与数据块读写，`POST /api/v1/plc/scenarios/run` 确定性地返回最终内存映像、定时器/计数器状态、每个输出的翻转次数与导通时长、以及变化轨迹（trace）。场景可选带 `plant` **闭环设备模型**（气缸 / 视觉工位 / 输送带）：PLC 输出驱动设备，设备反过来驱动传感器与结果位，无需再手写传感器时刻，并输出逐设备 `plantStats` 与汇总 `kpis`。无需硬件或数据库，纯函数式执行（同一场景永远得到相同结果）。

- **梯形图**：rung 按顺序执行、输出立即生效（同一次扫描内后面的 rung 能读到前面的线圈）；每条 rung = 串联条件（AND）AND（可选并联分支 OR）→ 输出。
  - 触点：位地址常开/常闭；数值 DB 地址比较（`== != < <= > >=`，`normallyClosed` 对结果取反）。
  - 输出：`COIL`（每扫描写入）、`SET`/`RESET`（保持）、`TON` 接通延时、`TOF` 断开延时（`presetMs`，从输入变化的下一扫描开始累计，零延时立即动作）、`CTU` 上升沿计数（`preset`，`resetAddress` 复位优先）。
- **地址与内存布局**（S7 风格、大端）：`DBn.DBBk` / `DBn.DBWk`（k 为字序号，`DB1.DBW0..DB1.DBW15` 即 Vision 的 16 字配方）/ `DBn.DBDk`（字 2k 高、2k+1 低）/ `DBn.DBXk.b` / `Mn.b` / `In.b` / `Qn.b`。`dataBlocks` 只返回被访问到的字（DB1 写入 16 字即返回 16 个 word）。
- **激励**：`SET_BIT` / `CLEAR_BIT`（I/M/DBX 位）、`PULSE_BIT`（`durationMs`）、`WRITE_VALUE`（数值 DB 地址，`value` 按字节/字/双字限幅）；在首个 `>= atMs` 的扫描前按顺序生效。
- **扫描语义**：扫描时刻 `t = 0, scanCycleMs, 2·scanCycleMs, …`（默认 10 ms，直到 `floor(durationMs / scanCycleMs)·scanCycleMs`），`scanCount = floor(durationMs / scanCycleMs) + 1`；事件先于 rung 应用；`onMs` 统计输出为 ON 的总时长（含末尾不足一个周期的余量）。
- **内置示例**（`GET /api/v1/plc/examples`，每个示例可直接原样 POST 运行）：

  | id | 内容 |
  | --- | --- |
  | `start-stop-self-hold` | 启保停自锁回路（启动脉冲 + 停止优先） |
  | `counter-batch` | 光电计数 + CTU 满 3 件亮灯 + 复位 |
  | `vision-recipe-handshake` | Vision `PLC_PROTOCOL.md` 兼容布局：DB1 16 字配方、DB2 告警字、M10.0–M10.3 握手（TON 延时 30ms 完成、NG 分支、TOF 蜂鸣器延时 120ms） |
  | `cylinder-vision-sort` | 开环版：气缸伸出 → 到位 → 视觉触发 → PASS/NG 分拣 → 缩回 → 整轮复位（传感器时刻由事件注入）；把 t=520ms 的 `M20.1` 改为 `M20.2` 即 NG 路径 |
  | `closed-loop-cylinder-sort` | **闭环版**：同一梯形图，双击气缸（200ms 行程）+ 视觉工位（200ms 检测）由 `plant` 驱动，唯一激励是启动按钮脉冲；`passProbability: 0` 即 NG 路径 |
  | `closed-loop-conveyor-count` | **闭环版**：输送带每 200ms 送一个零件经过光电（遮挡 40ms），CTU 满 3 件亮灯并自动停机，I0.2 复位 |

```bash
# 列出并运行内置示例
curl http://localhost:8090/api/v1/plc/examples
curl http://localhost:8090/api/v1/plc/examples/cylinder-vision-sort > plc.json
curl -X POST http://localhost:8090/api/v1/plc/scenarios/run -H "Content-Type: application/json" --data-binary "@plc.json"
# 返回：outputs / inputs / memoryBits / dataBlocks / timers / counters / outputStats / trace
```

### 闭环设备模型（`plant`）与 KPI

场景可选带 `plant`：设备模型在每个扫描开始时先读**上一扫描写入的 PLC 输出**、按扫描间隔 `dt` 推进物理状态，再写回传感器/结果位；随后才应用定时 `events` 并执行 rung。因此按键、急停仍用 `SET_BIT/PULSE_BIT` 等激励，而传感器/到位/视觉结果全部由设备模型闭环驱动，改行程时间或节拍后时序自动跟随。

| `kind` | 读取（PLC 输出，`Q/M/DBX`） | 写入（传感器/结果位，`I/M/DBX`） | 关键参数与行为 |
| --- | --- | --- | --- |
| `CYLINDER` | `extendOutput`（必填）、`retractOutput`（可选） | `extendedInput`、`retractedInput` | `strokeMs`（必填）、`retractMs`（默认同 `strokeMs`）、`strokeJitterMs`（默认 0，按 seed 均匀抖动 `±jitter`，行程 ≥1ms）、`initialPosition`（`RETRACTED` 默认 / `EXTENDED`）。仅一个阀得电才运动；两阀同时得电或都失电时保持（中途为 `STALLED`）；到位传感器只在行程两端为真 |
| `VISION_STATION` | `triggerOutput` | `passBit`、`ngBit` | `inspectionMs`（必填，可为 0）、`inspectionJitterMs`（默认 0）、`passProbability`（0..1，默认 1.0）。空闲时 trigger 变高 → `BUSY`，检测完成按 RNG 写 PASS 或 NG 结果位（`TRIGGER` 仍为高时保持）；`triggerOutput` 变低时清结果位并回到 `IDLE`；`BUSY` 期间 trigger 变低则中止且不计入统计 |
| `CONVEYOR` | `runOutput` | `partSensor` | `spacingMs`（必填）、`presentMs`（必填，1..spacingMs）、`offsetMs`（默认 0，0..spacingMs-1）。运行期间每 `spacingMs` 在起始 `presentMs` 内 `partSensor` 为真；停止会清零运行计时并复位相位 |

- **随机与确定性**：`plant.seed`（默认 0）；每个设备用 DES 的 `DeterministicRng` 按 `(program.id, seed, "plant:" + device.id)` 派生独立随机流（不依赖设备顺序与 JDK 版本），同一场景每次运行结果逐字节一致。
- **结果**：`plantStats[]` 按设备顺序给出最终 `state` 与分类型统计（CYLINDER：`extendCount` / `retractCount` / `movingMs` / `stalledMs`；VISION_STATION：`inspections` / `passCount` / `ngCount` / `yieldRate` / `busyMs`；CONVEYOR：`partsDetected` / `runningMs`）；`kpis` 为汇总 KPI（`cylindersExtended`、`cylindersRetracted`、`cylinderMovingMs`、`cylinderStalledMs`、`inspections`、`passed`、`rejected`、`yieldRate`、`visionBusyMs`、`partsDetected`、`conveyorRunningMs`）。未带 `plant` 的场景不输出这两个字段。
- **轨迹**：新增 `PLANT` 轨迹条目（`address` = 设备 id，`value` = 状态名，如 `RETRACTED → EXTENDING → EXTENDED → RETRACTING → RETRACTED`、`BUSY → PASS/NG → IDLE`、`RUNNING/STOPPED`）；设备驱动的位变化仍以 `INPUT`/`MEMORY`/`DB` 记录。
- **校验**：`plant.devices` 1..100 台，设备 id 唯一；每台设备只能出现其 `kind` 的字段；设备读取地址必须在 `Q/M/DBX`，写入地址必须在 `I/M/DBX` 且写位全局唯一（不允许两个字段/设备写同一位）；`presentMs ≤ spacingMs`、`offsetMs < spacingMs` 等由校验器保证。

```bash
# 闭环示例：只有启动按钮脉冲，气缸行程/到位/视觉检测/结果全部由 plant 模型驱动
curl -X POST http://localhost:8090/api/v1/plc/scenarios/run -H "Content-Type: application/json" --data-binary "@contracts/examples/plc-scenario-closed-loop-cylinder-sort.json"
```

契约见 `contracts/schemas/plc-scenario.v1.schema.json` 与 `contracts/examples/plc-scenario-*.json`；校验失败返回 `400 INVALID_PLC_SCENARIO`，`details[]` 逐条给出 JSON 路径。单次运行最多 200000 次扫描、10000 个事件、500 条 rung、100 台 plant 设备、100000 条轨迹变化。

---

## 快速开始

前置：JDK 17、Maven 3.9+、Python 3.12（仅契约测试需要）。

```bash
# 1) 启动服务（默认端口 8090；可用 SIM_PORT、SIM_SCENARIO_DIR、SIM_RUN_DIR、SIM_SNAPSHOT_DIR 覆盖）
mvn spring-boot:run

# 2) 健康检查、OpenAPI 文档与 Swagger UI
curl http://localhost:8090/api/v1/health
# {"status":"UP","service":"virtual-path-sim","version":"0.1.0","schemaVersion":"1.0"}
curl http://localhost:8090/v3/api-docs          # OpenAPI 3 JSON（全部 /api/v1 路径；info.title=virtual-path-sim，info.version=0.1.0）
# Swagger UI: http://localhost:8090/swagger-ui.html

# 3) 存入并校验检测线示例方案
curl -X POST http://localhost:8090/api/v1/scenarios -H "Content-Type: application/json" --data-binary "@contracts/examples/scenario-inspection-line.json"
curl -X POST http://localhost:8090/api/v1/scenarios/scn_inspection_line/validate
# {"schemaVersion":"1.0","scenarioId":"scn_inspection_line","valid":true,"violations":[],"summary":{"errors":0,"warnings":0,"infos":0}}

# 4) 运行仿真（默认同步执行全部配置 seed；201 返回 runId、各 seed 的 kpis、aggregate 与 eventLogRefs）
curl -X POST http://localhost:8090/api/v1/sim-runs -H "Content-Type: application/json" -d '{"scenarioId":"scn_inspection_line"}'
curl http://localhost:8090/api/v1/sim-runs
curl "http://localhost:8090/api/v1/sim-runs/<runId>/events?seed=1"   # NDJSON 流
# 4b) 过滤 + gzip 压缩事件流（from 含、to 不含）
curl --compressed -H "Accept-Encoding: gzip" "http://localhost:8090/api/v1/sim-runs/<runId>/events?seed=1&from=0&to=600&stationId=st_10&entityType=machine&types=machine.state&limit=20"
# 4c) 可选异步运行：202 Accepted 返回 QUEUED，随后轮询 GET /api/v1/sim-runs/<runId> 直至 COMPLETED
curl -X POST "http://localhost:8090/api/v1/sim-runs?async=true" -H "Content-Type: application/json" -d '{"scenarioId":"scn_inspection_line"}'
curl http://localhost:8090/api/v1/sim-runs/<runId>

# 5) 生成带运行摘要的方案快照，并将两次运行与首个运行对比
curl -X POST http://localhost:8090/api/v1/scenarios/scn_inspection_line/snapshots -H "Content-Type: application/json" -d '{"label":"baseline","runIds":["<runId>"]}'
curl http://localhost:8090/api/v1/scenarios/scn_inspection_line/snapshots
curl -X POST http://localhost:8090/api/v1/comparisons -H "Content-Type: application/json" -d '{"runIds":["<runIdA>","<runIdB>"]}'

# 5b) PLC 场景模拟：列出内置示例并原样运行（毫秒级扫描周期逻辑仿真）
curl http://localhost:8090/api/v1/plc/examples
curl -X POST http://localhost:8090/api/v1/plc/scenarios/run -H "Content-Type: application/json" --data-binary "@contracts/examples/plc-scenario-cylinder-sort.json"
# 5c) 闭环设备模型示例：只需启动按钮，传感器/到位/视觉结果由 plant 驱动，结果含 plantStats 与 kpis
curl -X POST http://localhost:8090/api/v1/plc/scenarios/run -H "Content-Type: application/json" --data-binary "@contracts/examples/plc-scenario-closed-loop-cylinder-sort.json"

# 6) Java 构建与测试（355 个测试，含 50 工位 × 500 工单 × 8h 性能测试与 PLC 场景/闭环设备模型测试）
mvn test

# 7) 契约测试（JSON Schema + 示例 fixture，72 个测试）
py -3 -m pip install jsonschema==4.26.0 pytest==8.3.4
py -3 -m pytest contracts/tests -q
```

> 单引号 JSON 为 bash/curl 写法；PowerShell 请使用 `--data-binary "@file.json"` 或转义双引号。

### API（`/api/v1`）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/scenarios` | 存入新方案。`201` + 已存方案 + `Location` 头；非法负载 `400`；`scenarioId` 已存在 `409` |
| PUT | `/scenarios/{scenarioId}` | 替换已存方案。`200` + 已存方案；负载非法或 body `scenarioId` 与路径不一致 `400`；不存在 `404` |
| GET | `/scenarios/{scenarioId}` | 读取已存方案（`200`）；不存在 `404` |
| GET | `/scenarios` | 按 `scenarioId` 排序返回摘要列表：`{ "scenarioId", "name", "zones", "stations", "products", "orders" }` |
| POST | `/scenarios/{scenarioId}/validate` | 校验已存方案并返回 `ValidationResult` v1（`200`）；不存在 `404` |
| POST | `/validate` | 校验请求体中的方案**但不存储**（草稿校验），返回 `ValidationResult` v1（`200`）；负载非法 `400` |
| POST | `/sim-runs` | 先用规则引擎校验已存方案，再仿真全部 seed 并持久化运行。默认同步：`201` + `COMPLETED` 运行记录 + `Location`。可选异步（查询参数 `?async=true` 或请求体 `"async": true`）：`202` + `QUEUED` 运行记录 + `Location`，由有界后台执行器执行。两种模式：`400` 请求非法；`404` 方案不存在；`422` 方案存在 error 级规则违规（错误体带 `details` 及 `validation` 中的完整 `ValidationResult`）；异步队列已满：`503` `RUN_QUEUE_FULL` |
| GET | `/sim-runs` | 按最新优先（`createdAt` 降序，其次 `runId` 降序）列出运行记录（含 `QUEUED` / `RUNNING` / `FAILED` 异步运行）；可选 `?scenarioId=` 过滤 |
| GET | `/sim-runs/{runId}` | 单个运行记录（`200`）：当前 `status`，`COMPLETED` 时带 KPIs/aggregate，`FAILED` 时带 `error`；`404` `RUN_NOT_FOUND` |
| GET | `/sim-runs/{runId}/events` | 以 `Content-Type: application/x-ndjson` 流式返回某个 seed 的 NDJSON 事件日志。可选查询参数 `seed`、`from`、`to`、`stationId`、`entityType`、`types`、`limit`；请求带 `Accept-Encoding: gzip` 时返回 gzip 压缩体。`seed` 省略时取该运行首个 seed；`400` `INVALID_EVENT_FILTER` / `BAD_REQUEST`；`404` `RUN_NOT_FOUND` / `RUN_SEED_NOT_FOUND`；运行处于 `QUEUED`、`RUNNING` 或 `FAILED` 时 `409` `RUN_NOT_COMPLETED` |
| POST | `/comparisons` | 将 ≥ 2 个已持久化运行与首个运行（基线）对比；`400` 非法/重复 ID；`404` 运行不存在 |
| POST | `/scenarios/{scenarioId}/snapshots` | 对已存方案生成不可变快照。`201` + 快照 + `Location`；`404` 方案/运行不存在；`400` 运行属于其他方案 |
| GET | `/scenarios/{scenarioId}/snapshots` | 按最新优先（`createdAt` 降序，其次 `snapshotId` 降序）列出该方案快照；`404` 方案不存在 |
| GET | `/scenarios/{scenarioId}/snapshots/{snapshotId}` | 单个快照（`200`）；`404` `SNAPSHOT_NOT_FOUND` |
| POST | `/plc/scenarios/run` | 校验并运行 PLC 场景（扫描周期解释器），`200` + `PlcRunResult`（最终 IO/内存/DB、定时器/计数器、输出统计、变化轨迹）；非法场景 `400` `INVALID_PLC_SCENARIO`（`details` 列出全部问题）；产生超过 100000 条轨迹变化同样 `400` |
| GET | `/plc/examples` | 列出内置 PLC 场景示例摘要（id、名称、说明、时长、扫描周期、rung 数、事件数） |
| GET | `/plc/examples/{exampleId}` | 获取单个内置 PLC 场景示例完整文档（可直接 POST 到 `/plc/scenarios/run`）；不存在 `404` `PLC_EXAMPLE_NOT_FOUND` |
| GET | `/health` | 服务状态、版本、契约版本 |
| GET | `/meta` | 服务元信息与各契约版本号 |
| GET | `/actuator/health` | Actuator 健康检查（含 liveness / readiness 探针） |
| GET | `/v3/api-docs` | OpenAPI 3 JSON 文档（`info.title` = `virtual-path-sim`，`info.version` = `0.1.0`），列出全部 `/api/v1` 路径与 Schema；供 MES 网关 OpenAPI 聚合使用 |
| GET | `/swagger-ui.html` | Swagger UI（重定向到 `/swagger-ui/index.html`）；其配置位于 `/v3/api-docs/swagger-config` |

#### 运行仿真

`POST /api/v1/sim-runs` 请求体（拒绝未知属性）：

```json
{ "scenarioId": "scn_inspection_line", "seeds": [1, 2], "detail": "standard", "async": false }
```

- `scenarioId`（必填）：已存方案，先经规则引擎校验。**存在任何 error 级违规即拒绝运行**并返回 `422 SCENARIO_INVALID`；warning 与 info 不阻塞运行。
- `seeds`（可选）：非空、不重复、非负整数；省略时取 `scenario.simulation.seeds`。
- `detail`（可选）：`minimal` | `standard` | `full`；省略时取 `scenario.simulation.detail`。
- `async`（可选，默认 `false`）：可选异步执行。也可通过查询参数 `?async=true|false` 提供；两者同时出现时**查询参数优先于请求体字段**。校验（`404` 方案、`422` 规则违规、`400` seed/请求体）始终在提交时同步完成，之后才可能入队。

**同步模式（默认，`async=false`）**：内核在响应前跑完全部 seed；`201 Created`，`status: "COMPLETED"`，带 `Location: /api/v1/sim-runs/{runId}` 头。既有行为不变。

**异步模式（`async=true`）**：

1. 运行按与同步完全相同的方式校验，随后以 `QUEUED` 持久化（尚无事件日志），返回 `202 Accepted`，带 `Location: /api/v1/sim-runs/{runId}` 与 `QUEUED` 状态的 `SimRunRecord`（`kpis: []`、`eventLogRefs: []`，无 `aggregate`、无 `error`）。
2. 运行被交给有界 `ThreadPoolTaskExecutor`（`sim.async.core-pool-size` 默认 `1`、`sim.async.max-pool-size` 默认 `2`、`sim.async.queue-capacity` 默认 `4`、`sim.async.await-termination-seconds` 默认 `30`，通过 `@PreDestroy` 优雅关闭）。工作线程先把持久化记录更新为 `RUNNING`，仿真全部 seed，最后发布 `events-<seed>.ndjson` 与 `COMPLETED` 记录（或带 `error` 的 `FAILED` 记录）。
3. `GET /api/v1/sim-runs/{runId}` 随时返回当前状态：`QUEUED` → `RUNNING` → `COMPLETED`（带 KPIs、aggregate 与 `eventLogRefs`）或 `FAILED`（`error` 为失败原因，最长 1000 字符；`kpis`/`eventLogRefs` 保持为空，省略 `aggregate`）。
4. 运行处于 `QUEUED`、`RUNNING` 或 `FAILED` 时，`GET /api/v1/sim-runs/{runId}/events` 返回 `409 RUN_NOT_COMPLETED`；只有 `COMPLETED` 的运行才有事件日志。
5. **队列已满**：所有工作线程忙碌且队列已满时，提交被拒绝并返回 `503 RUN_QUEUE_FULL`（`error: "RUN_QUEUE_FULL"`，消息中包含被拒绝的 `runId`）；被拒绝的运行仍记录为 `FAILED`，`error: "Async run was rejected because the background executor queue is full."`（无事件日志）。
6. **重启恢复**：启动时在磁盘上发现状态为 `QUEUED` 或 `RUNNING` 的记录无法继续执行，会被标记为 `FAILED`，`error: "Interrupted by service restart before completion."`。
7. 记录字段为增量扩展：`status` 取值 `QUEUED` | `RUNNING` | `COMPLETED` | `FAILED`，`error`（可选，仅失败时出现）承载失败原因。同步运行及所有历史运行文件仍为 `COMPLETED` 且无 `error`。

`201 Created` 响应（`SimRunRecord`，同时持久化为 `<run-dir>/<runId>/run.json`，`GET /sim-runs/{runId}` 返回同一记录）：

```json
{
  "runId": "run_5f0c2a91d4b8e6a1",
  "scenarioId": "scn_inspection_line",
  "status": "COMPLETED",
  "createdAt": "2026-12-25T13:04:05.123Z",
  "detail": "standard",
  "seeds": [1, 2, 3],
  "kpis": [
    { "scenarioId": "scn_inspection_line", "seed": 1, "detail": "standard", "horizonSec": 28800.0, "warmupSec": 1800.0,
      "throughputUnits": 80, "leadTimeAvgSec": 523.6665665617509, "leadTimeP95Sec": 954.287919915676, "onTimeRate": 1.0,
      "ordersCompleted": 1, "ordersOnTime": 1, "scrapUnits": 0, "averageUtilization": 0.024437060183786878, "maximumUtilization": 0.03705779118864856,
      "stations": [ { "stationId": "st_10", "availableSec": 26400.0, "processingSec": 640.0, "starvedSec": 10200.0, "idleSec": 15560.0, "utilization": 0.024242424242424242, "...": "..." } ],
      "bottlenecks": [ { "rank": 1, "stationId": "st_40", "utilization": 0.03705779118864856, "blockedFraction": 0.0, "starvedFraction": 0.3874254481530872 } ],
      "warnings": [], "eventCount": 3213 }
  ],
  "aggregate": { "seedCount": 3, "throughputUnits": 80.0, "leadTimeAvgSec": 518.1686363638173, "leadTimeP95Sec": 946.5736299124861, "...": "...", "stations": [ "..." ], "warnings": [] },
  "eventLogRefs": [
    { "seed": 1, "events": 3213, "file": "events-1.ndjson", "href": "/api/v1/sim-runs/run_5f0c2a91d4b8e6a1/events?seed=1" },
    { "seed": 2, "events": 3219, "file": "events-2.ndjson", "href": "/api/v1/sim-runs/run_5f0c2a91d4b8e6a1/events?seed=2" },
    { "seed": 3, "events": 3222, "file": "events-3.ndjson", "href": "/api/v1/sim-runs/run_5f0c2a91d4b8e6a1/events?seed=3" }
  ]
}
```

`GET /api/v1/sim-runs/{runId}/events` 以 `application/x-ndjson;charset=UTF-8` 流式返回文件 `<run-dir>/<runId>/events-<seed>.ndjson`；每行一个 SimEvent v1 对象，无过滤时行数等于该 seed KPI 的 `eventCount` 与对应 `eventLogRef` 的 `events`。未知运行或 seed 返回统一 JSON 错误体 `404`；状态不是 `COMPLETED` 的运行返回 `409 RUN_NOT_COMPLETED`。

`async=true` 的 `202 Accepted` 响应（`QUEUED` 记录；`GET /sim-runs/{runId}` 随后可见 `RUNNING`，完成后字段与上方同步示例一致，失败时为 `FAILED` 并带 `error`）：

```json
{
  "runId": "run_5f0c2a91d4b8e6a1",
  "scenarioId": "scn_inspection_line",
  "status": "QUEUED",
  "createdAt": "2026-12-25T13:04:05.123Z",
  "detail": "standard",
  "seeds": [1, 2, 3],
  "kpis": [],
  "eventLogRefs": []
}
```

##### 事件流过滤与压缩

全部查询参数均可选，多个条件按 **AND** 组合；不带任何参数时日志逐字节原样输出。

| 查询参数 | 类型 | 语义 |
| --- | --- | --- |
| `seed` | 整数 | 要读取的 seed 日志；省略时取该运行首个 seed；不在该运行中的 seed 返回 `404 RUN_SEED_NOT_FOUND` |
| `from` | 数值（秒） | 下界，**包含**：保留 `t >= from` 的事件 |
| `to` | 数值（秒） | 上界，**不包含**：保留 `t < to` 的事件；`from == to` 时输出空体 |
| `stationId` | 字符串 | 保留 `stationId` 等于该值的事件，**或** `entityId` 等于该值的事件（如 `machine.state`：其 `entityId` 为工位 ID 且没有 `stationId` 字段），**或** 缓冲区事件中 `entityId` 以 `<stationId>.` 开头的事件（如 `st_10.in`、`st_10.out`） |
| `entityType` | 枚举 | `job`、`machine`、`buffer`、`order`、`shift` 之一 |
| `types` | 逗号分隔列表 | `job.arrive`、`job.start`、`job.finish`、`machine.state`、`buffer.push`、`buffer.pop`、`order.done`、`shift.change` 的子集（去空白、忽略重复、与顺序无关） |
| `limit` | 整数 ≥ 0 | 最多输出的**匹配**行数；`0` 返回空体；达到上限后立即停止读取文件 |

- 带过滤时逐行读取文件并写出（不会把整份日志载入内存），每条输出为原始 NDJSON 行加 `\n`；无匹配时返回 `200` 与零长度响应体。
- 非法取值返回 `400 INVALID_EVENT_FILTER`：`from > to`、`from`/`to` 非有限值、`stationId` 为空白、未知 `entityType`、未知/空 `types`（或含空项）、负数 `limit`。`from`/`to`/`limit` 无法解析为数字时仍为 `400 BAD_REQUEST`。校验顺序：未知运行（`404 RUN_NOT_FOUND`）→ 未完成（`409 RUN_NOT_COMPLETED`）→ 过滤参数合法性（`400`）→ seed 是否属于该运行（`404 RUN_SEED_NOT_FOUND`）。
- **gzip**：请求带 `Accept-Encoding: gzip`（或 `x-gzip`，或 `*`；`gzip;q=0` 即使在 `*` 存在时也禁用压缩）时，响应带 `Content-Encoding: gzip` 与 `Vary: Accept-Encoding`，响应体为 gzip 压缩后的 NDJSON（`Content-Type` 仍为 `application/x-ndjson;charset=UTF-8`）。整份日志、过滤后的日志与空结果均适用；不带该请求头时返回未压缩内容。示例：`curl --compressed -H "Accept-Encoding: gzip" ".../events?seed=1&from=0&to=600&stationId=st_10&types=machine.state&limit=20"`。

#### OpenAPI 文档

- 由 `springdoc-openapi-starter-webmvc-ui` **2.6.0**（兼容 Spring Boot 3.3.13）生成，并在 `application.yml` 中配置（`springdoc.api-docs.path=/v3/api-docs`、`springdoc.swagger-ui.path=/swagger-ui.html`、`springdoc.packages-to-scan=com.virtualpath.sim.api`）。
- `GET /v3/api-docs` 返回 OpenAPI 3 JSON 文档：`info.title` = `virtual-path-sim`，`info.version` = `0.1.0`，`paths` 列出全部 `/api/v1` 端点（`/scenarios`、`/scenarios/{scenarioId}`、`/scenarios/{scenarioId}/validate`、`/validate`、`/sim-runs`、`/sim-runs/{runId}`、`/sim-runs/{runId}/events`、`/comparisons`、`/scenarios/{scenarioId}/snapshots`、`/scenarios/{scenarioId}/snapshots/{snapshotId}`、`/plc/scenarios/run`、`/plc/examples`、`/plc/examples/{exampleId}`、`/health`、`/meta`），并包含事件过滤查询参数与 `async` 标志（查询参数及 `SimRunRequest.async`）。
- `GET /swagger-ui.html` 重定向到 `/swagger-ui/index.html`（Swagger UI，配置位于 `/v3/api-docs/swagger-config`）。
- `/actuator/health` 与 `/api/v1/health` 保持可用；actuator 端点不进入生成的 API 文档。

#### 方案对比

`POST /api/v1/comparisons` 请求体：`{ "runIds": ["runA", "runB", ...] }`（至少两个**互不相同**的运行 ID；首个运行为基线）。

```json
{
  "baselineRunId": "runA",
  "runIds": ["runA", "runB"],
  "runs": [ { "runId": "runA", "scenarioId": "scn_x", "createdAt": "...", "detail": "standard", "seeds": [1, 2, 3], "aggregate": { } }, { } ],
  "kpis": [
    { "kpi": "throughputUnits", "baseline": 100.0,
      "values": [ { "runId": "runA", "value": 100.0, "absoluteDelta": 0.0, "percentageDelta": 0.0 },
                  { "runId": "runB", "value": 80.0, "absoluteDelta": -20.0, "percentageDelta": -20.0 } ] }
  ],
  "stations": [
    { "stationId": "st_10", "baseline": 0.5,
      "values": [ { "runId": "runA", "utilization": 0.5, "absoluteDelta": 0.0, "percentageDelta": 0.0 },
                  { "runId": "runB", "utilization": 0.4, "absoluteDelta": -0.1, "percentageDelta": -20.0 } ] }
  ]
}
```

- `runs[]`：按请求顺序给出各运行的聚合 KPI。
- `kpis[]`：每个标量聚合 KPI 一行，固定顺序：`throughputUnits`、`leadTimeAvgSec`、`leadTimeP95Sec`、`onTimeRate`、`ordersCompleted`、`ordersOnTime`、`scrapUnits`、`averageUtilization`、`maximumUtilization`。单元格按请求顺序；`absoluteDelta = value − baseline`；`percentageDelta = absoluteDelta / baseline × 100`。基线单元格差值/百分比为 0；`baseline == 0` 时非基线单元格省略 `percentageDelta`（无定义）。
- `stations[]`：各工位利用率对比表；行取所有运行工位 ID 的并集并按升序排列。每行含 `baseline`（基线运行没有该工位时省略）与每个运行一格 `utilization`、`absoluteDelta`、`percentageDelta`（基线格为 0；任一值或基线缺失时省略差值，基线为 0 时省略百分比）。由于 JSON 映射省略空值，某运行缺失该工位时对应单元格仅含 `runId`。
- 相同请求始终返回完全一致的响应体。

#### 方案快照

`POST /api/v1/scenarios/{scenarioId}/snapshots` 请求体：

```json
{ "label": "baseline v1", "note": "可选备注", "runIds": ["runA", "runB"] }
```

- `label`（必填，1–200 字符）、`note`（可选，≤ 4000 字符）、`runIds`（可选；按请求顺序去重；每个运行必须存在且属于同一方案，否则 `404 RUN_NOT_FOUND` / `400 INVALID_SNAPSHOT_REQUEST`）。
- `201` 响应（`SnapshotRecord`）：`snapshotId`（`snp_<16 位十六进制>`）、`scenarioId`、`label`、`note`、`createdAt`（UTC ISO-8601 `yyyy-MM-dd'T'HH:mm:ss.SSS'Z'`）、`contentHash`、`runIds`、`runKpis`（`[{ runId, scenarioId, seeds, aggregate }]`）与 `scenario`（创建时刻方案文档的深拷贝）。
- `contentHash` = `scenario` 文档紧凑 JSON 序列化文本的 SHA-256 小写十六进制（与 `GET /api/v1/scenarios/{scenarioId}` 返回的文本一致）。
- 快照不可变：之后的 `PUT /scenarios/{scenarioId}` 不会改变已有快照；修改后方案的新快照会得到新哈希。没有更新或删除接口。
- `GET /scenarios/{scenarioId}/snapshots` 按最新优先（`createdAt` 降序，其次 `snapshotId` 降序）返回完整快照记录。

#### 校验语义

- `POST`/`PUT /scenarios` 强制执行 **Schema 层**的 Scenario v1 规则（JSON 形态、必填字段、模式、范围、未知属性），违规返回 `400`。
- 规则校验（`POST /scenarios/{id}/validate`、`POST /validate`）针对 Schema 合法的方案运行，在 `200` 的 `ValidationResult` 中报告**语义**违规（`valid: false`）。语义非法的方案允许先存储再校验；`POST /sim-runs` 拒绝仿真（`422`）。
- `400` 且 `"error": "VALIDATION_FAILED"` 的错误体带排序后的 `details` 数组，例如 `"zones[0].lines[0].stations[0].footprint.size[1]: must be greater than 0"`；`"error": "MALFORMED_JSON"` 覆盖 JSON 语法错误、未知属性（带父级路径）、未知/缺失 `dist`、值类型错误与非法枚举值。

#### 统一错误体

所有错误共用同一 JSON 结构（可选字段缺省时省略）：

```json
{ "error": "SCENARIO_NOT_FOUND", "message": "Scenario 'scn_x' was not found.", "details": ["可选列表"], "validation": { "schemaVersion": "1.0", "valid": false, "violations": [], "summary": {} } }
```

`validation`（完整 `ValidationResult` v1）仅在 `422 SCENARIO_INVALID` 时出现。

| HTTP 状态码 | `error` | 触发场景 |
| --- | --- | --- |
| 400 | `VALIDATION_FAILED` | Bean Validation 拒绝请求负载（方案、运行请求、对比或快照） |
| 400 | `MALFORMED_JSON` | 请求体缺失/语法错误、未知属性、未知/缺失 `dist`、值类型错误或非法枚举 |
| 400 | `BAD_REQUEST` | 请求参数无法转换（如 `seed`、`from`、`to`、`limit` 非数字） |
| 400 | `INVALID_EVENT_FILTER` | 事件流过滤参数语义非法：`from > to`、`from`/`to` 非有限值、`stationId` 为空白、未知 `entityType`、未知/空 `types`、负数 `limit` |
| 400 | `SCENARIO_ID_MISMATCH` | `PUT /scenarios` 请求体 `scenarioId` 与路径不一致 |
| 400 | `INVALID_RUN_REQUEST` | `POST /sim-runs` 的 `seeds` 重复（同步或异步） |
| 400 | `INVALID_COMPARISON_REQUEST` | `POST /comparisons` 的 `runIds` 重复 |
| 400 | `INVALID_SNAPSHOT_REQUEST` | 快照引用了属于其他方案的运行 |
| 404 | `SCENARIO_NOT_FOUND` | 方案 ID 不存在 |
| 404 | `RUN_NOT_FOUND` | 运行 ID 不存在（运行记录、事件、对比、快照） |
| 404 | `RUN_SEED_NOT_FOUND` | 运行中没有所请求 seed 的事件日志 |
| 404 | `SNAPSHOT_NOT_FOUND` | 该方案下不存在该快照 |
| 404 | `NOT_FOUND` | 未知端点 |
| 405 | `METHOD_NOT_ALLOWED` | 路径不支持该方法 |
| 409 | `SCENARIO_ALREADY_EXISTS` | `POST /scenarios` 的 `scenarioId` 已存在 |
| 409 | `RUN_NOT_COMPLETED` | 对状态为 `QUEUED`、`RUNNING` 或 `FAILED` 的运行请求 `GET /sim-runs/{runId}/events`（仅 `COMPLETED` 运行有事件日志） |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | 请求 `Content-Type` 不是 JSON |
| 422 | `SCENARIO_INVALID` | `POST /sim-runs` 的方案存在 error 级规则违规；`details` 列出 `CODE: message`，`validation` 内嵌完整 `ValidationResult` |
| 500 | `SCENARIO_STORAGE_ERROR` / `RUN_STORAGE_ERROR` / `SNAPSHOT_STORAGE_ERROR` / `INTERNAL_ERROR` | 存储失败或未预期错误（含同步运行的仿真失败） |
| 503 | `RUN_QUEUE_FULL` | 异步 `POST /sim-runs` 因有界执行器队列已满被拒绝；被拒绝的运行记录为 `FAILED` 并带拒绝原因 |

#### 存储布局

所有目录已加入 `.gitignore`（`data/`），首次写入时创建，启动时重新加载；无法解析或不匹配的文件记录警告并跳过。

| 数据 | 配置 / 环境变量 | 默认值 | 布局 |
| --- | --- | --- | --- |
| 方案 | `sim.storage.scenario-dir` / `SIM_SCENARIO_DIR` | `./data/scenarios` | `<dir>/<scenarioId>.json`（格式化输出、原子写入） |
| 运行 | `sim.storage.run-dir` / `SIM_RUN_DIR` | `./data/runs` | `<dir>/<runId>/run.json`（元数据含 `status`/`error` + 各 seed KPI + 聚合 + 事件日志引用）与 `<dir>/<runId>/events-<seed>.ndjson`（运行完成时写入） |
| 快照 | `sim.storage.snapshot-dir` / `SIM_SNAPSHOT_DIR` | `./data/snapshots` | `<dir>/<scenarioId>/<snapshotId>.json`（只创建、不修改） |

其他运行时配置（`application.yml`，可用环境变量或测试属性覆盖）：

| 配置项 | 属性 / 环境变量 | 默认值 | 说明 |
| --- | --- | --- | --- |
| OpenAPI JSON | `springdoc.api-docs.path` | `/v3/api-docs` | OpenAPI 3 文档路径 |
| Swagger UI | `springdoc.swagger-ui.path` | `/swagger-ui.html` | Swagger UI 入口（重定向到 `/swagger-ui/index.html`） |
| 文档扫描包 | `springdoc.packages-to-scan` | `com.virtualpath.sim.api` | 纳入 `/v3/api-docs` 的控制器包 |
| 异步核心线程数 | `sim.async.core-pool-size` / `SIM_ASYNC_CORE_POOL_SIZE` | `1` | 异步运行执行器核心线程数 |
| 异步最大线程数 | `sim.async.max-pool-size` / `SIM_ASYNC_MAX_POOL_SIZE` | `2` | 异步运行执行器最大线程数 |
| 异步队列容量 | `sim.async.queue-capacity` / `SIM_ASYNC_QUEUE_CAPACITY` | `4` | 有界队列；队列与线程均满时异步提交返回 `503 RUN_QUEUE_FULL` |
| 异步关闭等待 | `sim.async.await-termination-seconds` / `SIM_ASYNC_AWAIT_TERMINATION_SECONDS` | `30` | `@PreDestroy` 关闭时为运行中/排队中异步运行保留的等待秒数 |

严格 JSON 绑定：拒绝未知属性（`spring.jackson.deserialization.fail-on-unknown-properties: true`）；整数字段拒绝小数（`accept-float-as-int: false`）；带 Schema 默认值的可选字段（`rotY`、`scale`、`clearance`、`releaseAt`、`priority`、连接 `type`/`travelTime`、`warmup`、`detail`）在反序列化时归一并在序列化时显式输出；未提供的可选字段保持缺省（`non_null` 包含策略）。

---

## 仓库结构

```text
virtual-path-sim/
├── contracts/
│   ├── schemas/            # 5 份 JSON Schema（Draft 2020-12，含 plc-scenario.v1）
│   ├── examples/           # 3 套示例方案 + 4 个 PLC 场景（含 2 个闭环）+ 事件日志 + 校验结果 + 可行性报告
│   └── tests/              # pytest 契约测试（72 个）
├── src/
│   ├── main/java/com/virtualpath/sim/
│   │   ├── SimApplication.java
│   │   ├── api/            # System、Scenario、SimRun、Comparison、Snapshot、PlcScenario 控制器；OpenApiConfig；ApiError；ApiExceptionHandler
│   │   ├── common/         # UtcClock（yyyy-MM-dd'T'HH:mm:ss.SSS'Z'）
│   │   ├── des/            # DesKernel、DeterministicRng、DistributionSampler、SimEvent、SimEventJson、SimKpi、StationKpi、BottleneckRank、SimulationResult
│   │   ├── plc/            # PlcScenario/PlcProgram/PlcRung/PlcCondition/PlcOutput/PlcEvent、PlcPlant/PlcDevice、PlcAddress、PlcMemory、PlcValidator、PlcRunner、PlcPlantEngine（CYLINDER/VISION_STATION/CONVEYOR + KPI）、PlcExamples、PlcScenarioService、PlcRunResult/PlcPlantStats/PlcKpis/trace 记录与异常
│   │   ├── run/            # SimRunService、RunSimulator/DesRunSimulator、AsyncRunService、AsyncRunExecutor、EventLogFilter、EventLogStreamer、ComparisonService、FileRunStore、KpiAggregator、运行/对比记录与异常
│   │   ├── scenario/       # Scenario v1 记录与分布类型、ScenarioStore、FileScenarioStore、异常
│   │   ├── snapshot/       # SnapshotService、FileSnapshotStore、SnapshotRecord、异常
│   │   └── validation/     # ScenarioValidator（17 条规则）、Obb（SAT 几何）、ValidationResult、Violation、Severity、summary
│   ├── main/resources/     # application.yml、plc/examples/*.json（6 个内置 PLC 场景，含 2 个闭环设备模型示例）
│   └── test/java/com/virtualpath/sim/
│       ├── api/            # SystemControllerTest、ScenarioControllerTest、SimRunControllerTest、SnapshotControllerTest、SimRunEventsStreamTest、AsyncRunControllerTest、PlcScenarioControllerTest、OpenApiDocsTest
│       ├── des/            # DeterministicRngTest、DesKernelTest、EventLogContractTest、DesPerformanceTest
│       ├── plc/            # PlcAddressTest、PlcMemoryTest、PlcValidatorTest、PlcRunnerTest、PlcPlantTest、PlcExamplesTest
│       ├── run/            # FileRunStoreTest、FileRunStoreAsyncTest、KpiAggregatorTest、ComparisonServiceTest、EventLogFilterTest
│       ├── scenario/       # ScenarioJsonTest、FileScenarioStoreTest
│       ├── snapshot/       # FileSnapshotStoreTest
│       ├── validation/     # ScenarioValidatorTest（覆盖全部 17 条规则）、ObbTest
│       └── support/        # ScenarioTestFiles（示例加载 / JSON 变更辅助）、TestScenarios（编程式方案构建器）、PlcTestExamples
├── .github/workflows/ci.yml
├── pom.xml
└── README.md / README.zh-CN.md
```

## 路线图

整体开发计划（M0–M8、排期、验收标准）见工作区根目录的 [`../DEVELOPMENT_PLAN.md`](../DEVELOPMENT_PLAN.md)。

- **M0（已完成）**：契约 v1 + 示例 fixture + 服务骨架 + CI
- **M2（已完成）**：方案存储、17 条规则校验引擎、DES 内核、KPI + NDJSON 事件日志、运行/事件/对比/快照 API——M2 无剩余项
- **PLC 场景模拟器（已完成）**：毫秒级扫描周期梯形图逻辑 + 定时 I/O/DB 激励 + 变化轨迹、**闭环设备模型（气缸 / 视觉工位 / 输送带）+ KPI**、6 个内置示例（含 Vision 配方握手、开环与闭环气缸视觉分拣、闭环输送带计数）与 PlcScenario v1 契约——无头、确定性、无需硬件
- **M3–M8**：其他仓库与后续里程碑（Core 场景生成与回放、MES AI 工作台、PLC 绑定、实时同步、Vision 质量门）

## 许可证

[MIT](LICENSE)
