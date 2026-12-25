# Virtual Path Sim · 推演与校验引擎

面向整厂方案的**离散事件仿真（DES）与确定性规则校验**服务，是 Virtual Path 套件的「推演与校验权威」。

- **Core**（`virtual-path-core`）用本服务的 Scenario 生成 3D 场景并回放事件日志；
- **Vision**（`virtual-path-vision`）按 Scenario 做质量可行性验证；
- **MES**（`virtual-path-mes`）的 AI 编排器与方案工作台调用本服务做校验、仿真与方案对比；
- 本服务**不耦合 MES 交易数据模型**，通过 `contracts/` 下的 JSON Schema 与 REST API 与三方协作。

> 当前状态：**M2 基础切片（`0.1.0-SNAPSHOT`）**——契约 Schema v1、带严格 JSON 绑定的 Scenario v1 领域模型、文件型方案存储、确定性规则校验引擎与方案/校验 REST API 已实现；DES 内核、快照与 A/B 对比仍在 M2 后续切片中（见 `../DEVELOPMENT_PLAN.md`）。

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
| **方案存储** | 已完成 | `ScenarioStore` 接口 + 文件型 `FileScenarioStore`，写入 `data/scenarios/<scenarioId>.json`（`sim.storage.scenario-dir`，默认 `./data/scenarios`）。线程安全内存缓存（`ConcurrentHashMap`）、原子写文件（临时文件 + 原子移动）、启动时重新加载已有文档 |
| **确定性规则校验** | 已完成 | 纯函数规则引擎，覆盖重复 ID、路线完整性、工单产品、连接完整性与可达性、footprint 重叠（旋转 OBB / SAT）、间隙、通道宽度、班次窗口/休息/重叠、分布语义。`ValidationResult` v1 按规范排序输出；3 套示例方案均以零违规通过校验 |
| **DES 内核** | 待做（M2） | 虚拟时钟事件调度 + 按 `(scenarioId, seed, entityId)` 派生的确定性 RNG；Machine / Buffer / Job / Shift / Failure 实体；加工、故障、换型、报废返工；分布抽样（常数 / 均匀 / 三角 / 正态 / 对数正态 / 指数 / 经验） |
| **KPI 与事件日志** | 待做（M2） | 产出、提前期、OEE、工位利用率、阻塞/饥饿、交期达成率、瓶颈排序；NDJSON 事件日志（可按时间窗/实体过滤、gzip 流式返回） |
| **方案快照与对比** | 待做（M2） | 方案版本表（方案 ID、参数 JSON、仿真指标、时间戳）；A/B 对比产出、瓶颈、利用率、交期等差异（`/sim-runs`、`/comparisons`、`/scenarios/{id}/snapshots`） |

### 已实现的规则代码

当前所有已实现规则的严重级别均为 `severity: "error"`；当且仅当结果不含 error 级违规时 `valid: true`。

| 代码 | 规则 |
| --- | --- |
| `DUPLICATE_ID` | zone、line、station、product、order、shift（带 `id` 时）或 aisle 内部出现重复 ID |
| `ROUTE_UNKNOWN_STATION` | 产品路线引用了不存在的工位 ID |
| `ROUTE_REPEATED_STATION` | 产品路线多次经过同一工位 |
| `ORDER_UNKNOWN_PRODUCT` | 工单引用了不存在的产品 ID |
| `CONNECTION_UNKNOWN_STATION` | 连接的 `from` 或 `to` 引用了不存在的工位 ID |
| `CONNECTION_UNREACHABLE` | 当 `connections` 存在时，产品路线相邻两工位之间不存在有向路径（省略 `connections` 表示路线隐式连接；显式空数组表示无连接） |
| `LAYOUT_FOOTPRINT_OVERLAP` | 两个工位 footprint 相交。footprint 为以 `transform.pos`（X/Z）为中心、按 `rotY` 旋转的 `footprint.size` 矩形；采用分离轴定理（SAT）判定重叠 |
| `LAYOUT_CLEARANCE_VIOLATION` | 两个不重叠 footprint 的边到边间隙小于 `max(clearanceA, clearanceB)` |
| `AISLE_WIDTH_BELOW_MIN` | `aisle.width < aisle.minWidth`（存在 `minWidth` 时） |
| `SHIFT_WINDOW_INVALID` | `shift.start >= shift.end` 或 `shift.end > simulation.horizon` |
| `SHIFT_BREAK_INVALID` | 休息时段落在 `[shift.start, shift.end]` 之外，或 `break.start >= break.end` |
| `SHIFT_OVERLAP` | 两个班次存在正时长重叠（首尾相接如 `[0, 14400]` 与 `[14400, 28800]` 允许） |
| `DISTRIBUTION_INVALID` | `triangular`：`min <= mode <= max`；`uniform`：`min <= max`；`normal`：同时给出截断上下界时 `min <= max`；`empirical`：`samples` 非空（并对各类分布做基本正数保护） |

**确定性**：引擎是方案的纯函数。违规按 `code`、`entityIds`、`message` 依次排序；每条违规的 `entityIds` 去重并排序；完全相同的违规项去重。输出符合 `contracts/schemas/validation-result.v1.schema.json`。

尚未实现（M2 后续）：设备数量与需求一致性（`EQUIPMENT_COUNT_INSUFFICIENT`）、BOM 一致性、工艺路线完整性、工单交期预警及其他产能类规则。

---

## 快速开始

前置：JDK 17、Maven 3.9+、Python 3.12（仅契约测试需要）。

```powershell
# 1) 启动服务（默认端口 8090，可用 SIM_PORT 覆盖；方案目录可用 SIM_SCENARIO_DIR 覆盖）
mvn spring-boot:run

# 2) 健康检查
curl http://localhost:8090/api/v1/health
# {"status":"UP","service":"virtual-path-sim","version":"0.1.0","schemaVersion":"1.0"}

# 3) 存入并校验检测线示例方案
curl -X POST http://localhost:8090/api/v1/scenarios -H "Content-Type: application/json" --data-binary "@contracts/examples/scenario-inspection-line.json"
curl -X POST http://localhost:8090/api/v1/scenarios/scn_inspection_line/validate
# {"schemaVersion":"1.0","scenarioId":"scn_inspection_line","valid":true,"violations":[],"summary":{"errors":0,"warnings":0,"infos":0}}

# 4) Java 构建与测试（117 个测试）
mvn test

# 5) 契约测试（JSON Schema + 示例 fixture，43 个测试）
py -3 -m pip install jsonschema==4.26.0 pytest==8.3.4
py -3 -m pytest contracts/tests -q
```

### API

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/scenarios` | 存入新方案。`201` + 已存方案 + `Location` 头；非法负载 `400`；`scenarioId` 已存在 `409` |
| PUT | `/api/v1/scenarios/{scenarioId}` | 替换已存方案。`200` + 已存方案；负载非法或 body `scenarioId` 与路径不一致 `400`；不存在 `404` |
| GET | `/api/v1/scenarios/{scenarioId}` | 读取已存方案（`200`）；不存在 `404` |
| GET | `/api/v1/scenarios` | 按 `scenarioId` 排序返回摘要列表：`{ "scenarioId", "name", "zones", "stations", "products", "orders" }` |
| POST | `/api/v1/scenarios/{scenarioId}/validate` | 校验已存方案并返回 `ValidationResult` v1（`200`）；不存在 `404` |
| POST | `/api/v1/validate` | 校验请求体中的方案**但不存储**（草稿校验），返回 `ValidationResult` v1（`200`）；负载非法 `400` |
| GET | `/api/v1/health` | 服务状态、版本、契约版本 |
| GET | `/api/v1/meta` | 服务元信息与各契约版本号 |
| GET | `/actuator/health` | Actuator 健康检查（含 liveness / readiness 探针） |

#### 校验语义

- `POST`/`PUT` 强制执行 **Schema 层**的 Scenario v1 规则（JSON 形态、必填字段、模式、范围、未知属性），违规返回 `400`。
- 规则校验（`POST /scenarios/{id}/validate`、`POST /validate`）针对 Schema 合法的方案运行，在 `200` 的 `ValidationResult` 中报告**语义**违规（`valid: false`）。语义非法的方案允许先存储再校验。
- `400` 且 `"error": "VALIDATION_FAILED"` 的错误体带排序后的 `details` 数组，例如 `"zones[0].lines[0].stations[0].footprint.size[1]: must be greater than 0"`；`"error": "MALFORMED_JSON"` 覆盖 JSON 语法错误、未知属性（带父级路径）、未知/缺失 `dist` 与值类型错误。

#### 统一错误体

所有错误共用同一 JSON 结构：

```json
{ "error": "SCENARIO_NOT_FOUND", "message": "Scenario 'scn_x' was not found.", "details": ["可选列表"] }
```

| HTTP 状态码 | `error` | 触发场景 |
| --- | --- | --- |
| 400 | `VALIDATION_FAILED` | Bean Validation 拒绝 Scenario 负载（Schema 约束） |
| 400 | `MALFORMED_JSON` | 请求体缺失/语法错误、未知属性、未知/缺失 `dist`、值类型错误 |
| 400 | `SCENARIO_ID_MISMATCH` | `PUT` 请求体 `scenarioId` 与路径不一致 |
| 404 | `SCENARIO_NOT_FOUND` | 方案 ID 不存在（GET / PUT / 校验已存方案） |
| 404 | `NOT_FOUND` | 未知端点 |
| 405 | `METHOD_NOT_ALLOWED` | 路径不支持该方法 |
| 409 | `SCENARIO_ALREADY_EXISTS` | `POST /scenarios` 的 `scenarioId` 已存在 |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | 请求 `Content-Type` 不是 JSON |
| 500 | `SCENARIO_STORAGE_ERROR` / `INTERNAL_ERROR` | 存储失败或未预期错误 |

#### 存储

- 目录：`sim.storage.scenario-dir`（环境变量 `SIM_SCENARIO_DIR`，默认 `./data/scenarios`，已加入 `.gitignore`）。
- 布局：每个方案一份格式化 UTF-8 JSON 文档 `<scenario-dir>/<scenarioId>.json`；先写同目录临时文件再原子移动，读取方不会看到半写入文档。
- 目录在首次写入时创建；启动时加载已有 `*.json` 文档。无法解析或文件名与 `scenarioId` 不一致的文件会记录警告并跳过。
- 严格 JSON 绑定：拒绝未知属性（`spring.jackson.deserialization.fail-on-unknown-properties: true`）；整数字段拒绝小数（`accept-float-as-int: false`）；带 Schema 默认值的可选字段（如 `rotY`、`scale`、`clearance`、`releaseAt`、`priority`、连接 `type`/`travelTime`、`warmup`、`detail`）在反序列化时归一并在序列化时显式输出；未提供的可选段落保持缺省（`non_null` 包含策略）。

---

## 仓库结构

```text
virtual-path-sim/
├── contracts/
│   ├── schemas/            # 4 份 JSON Schema（Draft 2020-12）
│   ├── examples/           # 3 套示例方案 + 事件日志 + 校验结果 + 可行性报告
│   └── tests/              # pytest 契约测试
├── src/
│   ├── main/java/com/virtualpath/sim/
│   │   ├── SimApplication.java
│   │   ├── api/            # SystemController、ScenarioController、ScenarioSummary、ApiError、ApiExceptionHandler
│   │   ├── scenario/       # Scenario v1 记录与分布类型、ScenarioStore、FileScenarioStore、异常
│   │   └── validation/     # ScenarioValidator、Obb（SAT 几何）、ValidationResult、Violation、Severity、summary
│   ├── main/resources/application.yml
│   └── test/java/com/virtualpath/sim/
│       ├── api/            # SystemControllerTest、ScenarioControllerTest（MockMvc + 临时方案目录）
│       ├── scenario/       # ScenarioJsonTest、FileScenarioStoreTest
│       ├── validation/     # ScenarioValidatorTest（覆盖全部规则代码、3 套示例合法）、ObbTest
│       └── support/        # ScenarioTestFiles（示例加载 / JSON 变更辅助）
├── .github/workflows/ci.yml
├── pom.xml
└── README.md / README.zh-CN.md
```

## 路线图

整体开发计划（M0–M8、排期、验收标准）见工作区根目录的 [`../DEVELOPMENT_PLAN.md`](../DEVELOPMENT_PLAN.md)。

- **M0（已完成）**：契约 v1 + 示例 fixture + 服务骨架 + CI
- **M2（进行中）**：方案存储、规则校验引擎与 REST API 已完成；待做：DES 内核（调度器、确定性 RNG、实体、KPI、NDJSON 事件日志）、快照与 A/B 对比 API、其余规则（设备数量与需求一致性、BOM 一致性、工艺覆盖）
- **M5 / M6**：被 MES 方案工作台、下发与异常分级调用

## 许可证

[MIT](LICENSE)
