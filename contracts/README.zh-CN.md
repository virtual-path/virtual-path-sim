# Virtual Path Sim 契约

本目录是 Virtual Path 套件「推演与校验」相关 JSON Schema、示例 fixture 与契约测试的**单一来源**。`virtual-path-core`、`virtual-path-vision`、`virtual-path-mes` 各自复制对应 Schema 与 fixture 到自己的契约测试中（参照 MES `contracts/tests` 的 pytest 做法），CI 校验漂移。

## 目录结构

| 路径 | 说明 |
| --- | --- |
| `schemas/scenario.v1.schema.json` | Scenario v1：整厂方案（Draft 2020-12） |
| `schemas/sim-event.v1.schema.json` | SimEvent v1：仿真事件日志单行（NDJSON） |
| `schemas/validation-result.v1.schema.json` | ValidationResult v1：确定性规则校验结果 |
| `schemas/feasibility-report.v1.schema.json` | FeasibilityReport v1：Vision 质量可行性报告 |
| `examples/scenario-inspection-line.json` | 示例方案：检测线（单产品、单班次、三角/正态分布） |
| `examples/scenario-palletizing.json` | 示例方案：码垛单元（AGV 连接） |
| `examples/scenario-machining.json` | 示例方案：机加线（多产品、多班次、换型、MTBF/MTTR、报废） |
| `examples/sim-events.ndjson` | 示例事件日志（13 行，覆盖全部事件类型与工位状态） |
| `examples/validation-result.json` | 非法方案校验结果示例（2 error + 1 warning） |
| `examples/validation-result-valid.json` | 合法方案校验结果示例 |
| `examples/feasibility-report.json` | 可行性报告示例 |
| `tests/test_contracts.py` | Schema 校验与正反例契约测试 |

## 统一约定

- **单位**：长度毫米（`mm`）、时间秒（`s`）、右手系 **Y-up**（对齐 glTF / Core / Three.js）。CAD 的 Z-up、米在导入层转换。
- **ID**：`^[A-Za-z][A-Za-z0-9_.-]*$`，最大 128 字符；`scenarioId` 以 `scn_` 开头；`modelId` 为 `eq.<name>` 或带版本 `eq.<name>@<major>.<minor>.<patch>`。
- **坐标**：`transform.pos = [x, y, z]`，`y` 为设备底面标高；`rotY` 为绕 +Y 轴角度（度，俯视逆时针），默认 0；`scale` 默认 1。
- **footprint**：`size = [width(X), depth(Z)]`，施加 `rotY` 之前；`clearance` 为四周要求的最小净距。
- **时间**：全部为仿真秒；`horizon` 为仿真时长；`shifts[].start/end` 与 `breaks[].start/end` 都在 `[0, horizon]` 内（该约束由 sim 规则引擎做语义校验，JSON Schema 无法表达跨字段大小关系）。
- **严格模式**：所有对象 `additionalProperties: false`，拼写错误或未知字段直接报错；扩展需要升版本。

## Scenario v1 要点

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `schemaVersion` | 是 | 固定 `"1.0"` |
| `scenarioId` / `name` | 是 | 方案 ID（`scn_*`）与显示名 |
| `units` | 是 | 固定 `{ "length": "mm", "time": "s", "upAxis": "Y" }` |
| `zones[].lines[].stations[]` | 是 | 层级：区域 → 产线 → 工位（设备实例） |
| `stations[].modelId` | 是 | 设备模型库标识（Core 负责解析为 glTF） |
| `stations[].transform` / `footprint` | 是 | 布局位置与占地（供规则校验、场景生成） |
| `stations[].process.cycleTime` | 是 | 加工时间分布（秒） |
| `stations[].process.setup/mtbf/mttr/scrapRate` | 否 | 换型、故障（MTBF/MTTR）、报废率 |
| `stations[].buffer.in/out.capacity` | 否 | 入口/出口缓冲区容量 |
| `products[]` | 是 | `id` + 按序访问的 `route`（工位 ID 列表）+ 可选 `bom`（物料 ID 列表） |
| `orders[]` | 是（可为空数组） | `id`、`productId`、`qty`、可选 `releaseAt`、`dueAt`、`priority` |
| `shifts[]` | 是 | 班次窗口 `start`/`end` 与可选 `breaks` |
| `aisles[]` | 否 | 通道实际宽度 `width` 与要求最小宽度 `minWidth`（规则 `AISLE_WIDTH_BELOW_MIN`） |
| `connections[]` | 否 | 有向物流连接 `from → to`，`type`：`conveyor`/`agv`/`manual`/`chute`，`travelTime` 秒；缺省时按产品路线相邻工位视为隐式输送连接 |
| `simulation` | 是 | `horizon`、`seeds[]`（每个 seed 一次独立重复）、可选 `warmup`、`detail`：`minimal`/`standard`/`full` |
| `metadata` | 否 | `author`、`createdAt`（UTC ISO-8601）、`notes` |

### 分布（`cycleTime` 等）

| `dist` | 必填字段 | 说明 |
| --- | --- | --- |
| `constant` | `value` | 固定值 |
| `uniform` | `min`, `max` | 均匀分布 |
| `triangular` | `min`, `mode`, `max` | 三角分布（`min ≤ mode ≤ max` 由引擎校验） |
| `normal` | `mean`, `stdDev`，可选 `min`/`max` 截断 | 正态分布 |
| `lognormal` | `mu`, `sigma` | 底层正态分布参数（非变量均值） |
| `exponential` | `mean` | 指数分布 |
| `empirical` | `samples[]` | 经验样本，有放回均匀抽样 |

## SimEvent v1（NDJSON 单行）

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `t` | 是 | 仿真秒；**整份日志内非递减**（引擎保证，契约测试对示例日志断言） |
| `type` | 是 | `job.arrive` / `job.start` / `job.finish` / `machine.state` / `buffer.push` / `buffer.pop` / `order.done` / `shift.change` |
| `entityId` / `entityType` | 是 | 事件主体；`entityType`：`job`/`machine`/`buffer`/`order`/`shift` |
| `state` | `machine.state` 时必填 | `idle` / `setup` / `processing` / `blocked` / `starved` / `down` |
| `orderId` | `order.done` 时必填 | 工单 ID |
| `productId` / `stationId` | 否 | 便于按产品/工位过滤回放 |
| `data` | 否 | 自由扩展负载（如 `qty`、`reason`、`duration`） |

## ValidationResult v1

- 必填：`schemaVersion`、`valid`、`violations[]`（可为空数组）；可选 `scenarioId`、`summary`。
- 每条违规：`code`（大写下划线，如 `LAYOUT_FOOTPRINT_OVERLAP`、`AISLE_WIDTH_BELOW_MIN`、`ROUTE_UNKNOWN_STATION`、`CONNECTION_UNREACHABLE`、`EQUIPMENT_COUNT_INSUFFICIENT`、`SHIFT_OVERLAP`）、`severity`（`error`/`warning`/`info`）、`entityIds[]`、`message`、可选 `fixHint`。
- **一致性约束**：`valid: true` 时 `violations` 中不得出现 `severity: "error"` 的条目（警告与提示允许），由 Schema 的 `if/then` + `not/contains` 强制。

## FeasibilityReport v1

- 必填：`schemaVersion`、`feasible`、`sampleCount`、`defectTypeBreakdown[]`（`defectType`/`total`/`detected`）、`algorithmProfile`、`generatedAt`（UTC ISO-8601）。
- 可选：`scenarioId`、`productId`、`detectionRate`、`falsePositiveRate`（0–1 或 `null`）、`minDefectSizeMm`、`cameraSpec`、`evidenceRefs[]`、`notes`。

## 版本规则

- 只**新增可选字段**、放宽描述 → 保持同一主版本 `schemaVersion: "1.0"`。
- 删除字段、改名、改类型/单位/枚举、把可选改为必填 → 新主版本（新建 `*.v2.schema.json` 与对应示例，`$id` 同步升级，旧版本至少保留一个迭代周期并双边迁移）。
- 变更 Schema 时同步更新：`examples/`、`tests/test_contracts.py`、本 README 中英文版本，以及下游仓库（Core / MES / Vision）复制的契约与测试。

## 验证方式

```bash
# 在 virtual-path-sim 仓库根目录
py -3 -m pip install jsonschema==4.26.0 pytest==8.3.4
py -3 -m pytest contracts/tests -q
```

测试覆盖：Schema 自身合法性（Draft 2020-12）与 `$id` 稳定性；全部示例通过校验；示例方案内部引用完整性（route/connection/order 引用的工位与产品存在）；事件日志时间非递减；Scenario / SimEvent / ValidationResult / FeasibilityReport 的各类反例（缺字段、未知字段、越界、非法枚举、`valid=true` 携带 error 等）均被拒绝。
