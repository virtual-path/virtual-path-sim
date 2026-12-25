# Virtual Path Sim · 推演与校验引擎

面向整厂方案的**离散事件仿真（DES）与确定性规则校验**服务，是 Virtual Path 套件的「推演与校验权威」。

- **Core**（`virtual-path-core`）用本服务的 Scenario 生成 3D 场景并回放事件日志；
- **Vision**（`virtual-path-vision`）按 Scenario 做质量可行性验证；
- **MES**（`virtual-path-mes`）的 AI 编排器与方案工作台调用本服务做校验、仿真与方案对比；
- 本服务**不耦合 MES 交易数据模型**，通过 `contracts/` 下的 JSON Schema 与 REST API 与三方协作。

> 当前状态：**M0 脚手架（`0.1.0-SNAPSHOT`）**——契约 Schema v1、示例 fixture、契约测试、Spring Boot 骨架与 `/api/v1/health`、`/api/v1/meta` 已就绪；Scenario 存储、规则校验、DES 内核、快照对比由 M2 交付（见 `../DEVELOPMENT_PLAN.md`）。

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

## 核心能力（M2 起）

| 能力 | 说明 |
| --- | --- |
| **DES 仿真内核** | 虚拟时钟事件调度 + 按 `(scenarioId, seed, entityId)` 派生的确定性 RNG；Machine / Buffer / Job / Shift / Failure 实体；加工、故障、换型、报废返工；多种分布（常数 / 均匀 / 三角 / 正态 / 对数正态 / 指数 / 经验） |
| **KPI 与事件日志** | 产出、提前期、OEE、工位利用率、阻塞/饥饿、交期达成率、瓶颈排序；NDJSON 事件日志（可按时间窗/实体过滤、gzip 流式返回） |
| **确定性规则校验** | 布局（footprint 重叠、间隙、通道宽度）、设备数量与需求一致性、工艺路线完整性、连接可达性、班次与 BOM 一致性；输出合法/非法与违规明细 |
| **方案快照与对比** | 方案版本表（方案 ID、参数 JSON、仿真指标、时间戳）；A/B 对比产出、瓶颈、利用率、交期等差异 |

---

## 快速开始

前置：JDK 17、Maven 3.9+、Python 3.12（仅契约测试需要）。

```powershell
# 1) 启动服务（默认端口 8090，可用 SIM_PORT 覆盖）
mvn spring-boot:run

# 2) 健康检查
curl http://localhost:8090/api/v1/health
# {"status":"UP","service":"virtual-path-sim","version":"0.1.0","schemaVersion":"1.0"}

# 3) Java 构建与测试
mvn test

# 4) 契约测试（JSON Schema + 示例 fixture）
py -3 -m pip install jsonschema==4.26.0 pytest==8.3.4
py -3 -m pytest contracts/tests -q
```

### API（当前）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/health` | 服务状态、版本、契约版本 |
| GET | `/api/v1/meta` | 服务元信息与各契约版本号 |
| GET | `/actuator/health` | Actuator 健康检查（含 liveness / readiness 探针） |

规划中的 M2 API（`/api/v1`）：`POST/PUT/GET /scenarios`、`POST /scenarios/{id}/validate`、`POST /sim-runs`、`GET /sim-runs/{runId}`、`GET /sim-runs/{runId}/events`、`POST /comparisons`、`GET /scenarios/{id}/snapshots`。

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
│   │   └── api/SystemController.java
│   ├── main/resources/application.yml
│   └── test/java/com/virtualpath/sim/api/SystemControllerTest.java
├── .github/workflows/ci.yml
├── pom.xml
└── README.md / README.zh-CN.md
```

## 路线图

整体开发计划（M0–M8、排期、验收标准）见工作区根目录的 [`../DEVELOPMENT_PLAN.md`](../DEVELOPMENT_PLAN.md)。

- **M0（已完成）**：契约 v1 + 示例 fixture + 服务骨架 + CI
- **M2（下一步）**：DES 内核、规则校验引擎、方案存储/快照/对比 API
- **M5 / M6**：被 MES 方案工作台、下发与异常分级调用

## 许可证

[MIT](LICENSE)
