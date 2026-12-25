# Virtual Path Sim · Simulation & Validation Engine

A **discrete-event simulation (DES) and deterministic rule validation** service for whole-plant scenarios. It is the "simulation and validation authority" of the Virtual Path suite.

- **Core** (`virtual-path-core`) turns Sim scenarios into 3D scenes and plays back event logs;
- **Vision** (`virtual-path-vision`) runs quality feasibility validation against a scenario;
- **MES** (`virtual-path-mes`) AI orchestrator and scenario workbench call this service for validation, simulation and scenario comparison;
- This service is **not coupled to MES transactional data** — it collaborates through the JSON Schemas under `contracts/` and a REST API.

> Status: **M0 scaffold (`0.1.0-SNAPSHOT`)** — contract schemas v1, example fixtures, contract tests, Spring Boot skeleton, `/api/v1/health` and `/api/v1/meta` are in place. Scenario store, rule validation, DES kernel and snapshot comparison land in M2 (see `../DEVELOPMENT_PLAN.md`).

---

## Contracts

| File | Purpose |
| --- | --- |
| `contracts/schemas/scenario.v1.schema.json` | Whole-plant scenario: zone → line → station → equipment, process distributions, product routes, orders, shifts, aisles, connections, simulation settings |
| `contracts/schemas/sim-event.v1.schema.json` | One line of an NDJSON event log: `t`, `type`, `entityId`, `entityType`, `state`, ... |
| `contracts/schemas/validation-result.v1.schema.json` | Rule validation outcome: valid flag + violations (`code`, `severity`, `entityIds`, `message`, `fixHint`) |
| `contracts/schemas/feasibility-report.v1.schema.json` | Vision quality feasibility report (produced by Vision and consumed by the orchestrator) |

See [`contracts/README.md`](contracts/README.md) for fields, enums and versioning rules.

**Conventions**: millimetres (mm), seconds (s), right-handed Y-up (glTF / Core / Three.js compatible); CAD Z-up and metres are converted at the import layer; `schemaVersion` is `"1.0"`.

---

## Capabilities (from M2)

| Capability | Description |
| --- | --- |
| **DES kernel** | Virtual-clock event scheduler + deterministic RNG derived per `(scenarioId, seed, entityId)`; Machine / Buffer / Job / Shift / Failure entities; processing, failures, changeover, scrap and rework; distributions (constant / uniform / triangular / normal / lognormal / exponential / empirical) |
| **KPIs & event log** | Throughput, lead time, OEE, station utilization, blocked/starved ratio, on-time delivery, bottleneck ranking; NDJSON event log (filterable by time window/entity, gzip streaming) |
| **Deterministic rule validation** | Layout (footprint overlap, clearance, aisle width), equipment count vs demand, process route completeness, connection reachability, shift and BOM consistency; valid/invalid + violation details |
| **Snapshots & comparison** | Scenario version table (scenario id, parameter JSON, KPIs, timestamp); A/B comparison of throughput, bottlenecks, utilization, due-date performance |

---

## Quick start

Prerequisites: JDK 17, Maven 3.9+, Python 3.12 (for contract tests only).

```powershell
# 1) Run the service (default port 8090, override with SIM_PORT)
mvn spring-boot:run

# 2) Health check
curl http://localhost:8090/api/v1/health
# {"status":"UP","service":"virtual-path-sim","version":"0.1.0","schemaVersion":"1.0"}

# 3) Java build and tests
mvn test

# 4) Contract tests (JSON Schema + example fixtures)
py -3 -m pip install jsonschema==4.26.0 pytest==8.3.4
py -3 -m pytest contracts/tests -q
```

### API (current)

| Method | Path | Description |
| --- | --- | --- |
| GET | `/api/v1/health` | Service status, version, contract version |
| GET | `/api/v1/meta` | Service metadata and contract versions |
| GET | `/actuator/health` | Actuator health (including liveness / readiness probes) |

Planned M2 API (`/api/v1`): `POST/PUT/GET /scenarios`, `POST /scenarios/{id}/validate`, `POST /sim-runs`, `GET /sim-runs/{runId}`, `GET /sim-runs/{runId}/events`, `POST /comparisons`, `GET /scenarios/{id}/snapshots`.

---

## Repository layout

```text
virtual-path-sim/
├── contracts/
│   ├── schemas/            # 4 JSON Schemas (Draft 2020-12)
│   ├── examples/           # 3 sample scenarios + event log + validation results + feasibility report
│   └── tests/              # pytest contract tests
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

## Roadmap

The overall development plan (M0–M8, schedule, acceptance criteria) lives at [`../DEVELOPMENT_PLAN.md`](../DEVELOPMENT_PLAN.md).

- **M0 (done)**: contracts v1 + example fixtures + service skeleton + CI
- **M2 (next)**: DES kernel, rule validation engine, scenario store / snapshots / comparison API
- **M5 / M6**: consumed by the MES scenario workbench, dispatch and exception grading

## License

[MIT](LICENSE)
