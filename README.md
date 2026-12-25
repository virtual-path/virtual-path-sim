# Virtual Path Sim · Simulation & Validation Engine

A **discrete-event simulation (DES) and deterministic rule validation** service for whole-plant scenarios. It is the "simulation and validation authority" of the Virtual Path suite.

- **Core** (`virtual-path-core`) turns Sim scenarios into 3D scenes and plays back event logs;
- **Vision** (`virtual-path-vision`) runs quality feasibility validation against a scenario;
- **MES** (`virtual-path-mes`) AI orchestrator and scenario workbench call this service for validation, simulation and scenario comparison;
- This service is **not coupled to MES transactional data** — it collaborates through the JSON Schemas under `contracts/` and a REST API.

> Status: **M2 foundation (`0.1.0-SNAPSHOT`)** — contract schemas v1, the Scenario v1 domain model with strict JSON binding, a file-backed scenario store, the deterministic rule validation engine and the scenario/validation REST API are implemented. The DES kernel, snapshots and A/B comparison are still pending (see `../DEVELOPMENT_PLAN.md`).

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

## Capabilities (M2)

| Capability | Status | Description |
| --- | --- | --- |
| **Scenario v1 model & strict JSON** | Done | Full Java mapping of `scenario.v1.schema.json` (Scenario, Units, Zone, Line, Station, Transform, Footprint, Process, Buffer, Distribution, Product, Order, Shift, Aisle, Connection, SimulationSettings, Metadata). Unknown JSON properties, unknown `dist` discriminators and non-integer values for integer fields fail with `400`; schema constraints (`@Pattern`, `@Min`, `@Size`, ...) are enforced with Bean Validation |
| **Scenario store** | Done | `ScenarioStore` interface + file-backed `FileScenarioStore` writing `data/scenarios/<scenarioId>.json` (`sim.storage.scenario-dir`, default `./data/scenarios`). Thread-safe in-memory cache (`ConcurrentHashMap`), atomic file writes (temp file + atomic move), documents reloaded on startup |
| **Deterministic rule validation** | Done | Pure rule engine covering duplicate ids, route integrity, order products, connection integrity & reachability, footprint overlap (rotated OBB / SAT), clearance, aisle width, shift windows/breaks/overlap and distribution semantics. Canonically sorted `ValidationResult` v1; all three example scenarios validate with zero violations |
| **DES kernel** | Pending (M2) | Virtual-clock event scheduler + deterministic RNG derived per `(scenarioId, seed, entityId)`; Machine / Buffer / Job / Shift / Failure entities; processing, failures, changeover, scrap and rework; distribution sampling (constant / uniform / triangular / normal / lognormal / exponential / empirical) |
| **KPIs & event log** | Pending (M2) | Throughput, lead time, OEE, station utilization, blocked/starved ratio, on-time delivery, bottleneck ranking; NDJSON event log (filterable by time window/entity, gzip streaming) |
| **Snapshots & comparison** | Pending (M2) | Scenario version table (scenario id, parameter JSON, KPIs, timestamp); A/B comparison of throughput, bottlenecks, utilization, due-date performance (`/sim-runs`, `/comparisons`, `/scenarios/{id}/snapshots`) |

### Implemented rule codes

All implemented rules currently emit `severity: "error"`; a result is `valid: true` exactly when it contains no error-severity violation.

| Code | Rule |
| --- | --- |
| `DUPLICATE_ID` | Duplicate id among zones, lines, stations, products, orders, shifts (when `id` is present) or aisles |
| `ROUTE_UNKNOWN_STATION` | A product route references a station id that does not exist |
| `ROUTE_REPEATED_STATION` | A product route visits the same station more than once |
| `ORDER_UNKNOWN_PRODUCT` | An order references a product id that does not exist |
| `CONNECTION_UNKNOWN_STATION` | A connection `from` or `to` references a station id that does not exist |
| `CONNECTION_UNREACHABLE` | No directed path exists between two consecutive stations of a product route when `connections` is present (omitted `connections` means implicit route links; an explicit empty array means no links) |
| `LAYOUT_FOOTPRINT_OVERLAP` | Two station footprints intersect. Footprints are rectangles of `footprint.size` centred on `transform.pos` (X/Z) and rotated by `rotY`; overlap is decided with the Separating Axis Theorem |
| `LAYOUT_CLEARANCE_VIOLATION` | Two non-overlapping footprints have an edge-to-edge gap smaller than `max(clearanceA, clearanceB)` |
| `AISLE_WIDTH_BELOW_MIN` | `aisle.width < aisle.minWidth` (when `minWidth` is present) |
| `SHIFT_WINDOW_INVALID` | `shift.start >= shift.end` or `shift.end > simulation.horizon` |
| `SHIFT_BREAK_INVALID` | A break lies outside `[shift.start, shift.end]` or has `break.start >= break.end` |
| `SHIFT_OVERLAP` | Two shifts overlap with positive duration (touching windows such as `[0, 14400]` and `[14400, 28800]` are allowed) |
| `DISTRIBUTION_INVALID` | `triangular`: `min <= mode <= max`; `uniform`: `min <= max`; `normal`: `min <= max` when both truncation bounds are present; `empirical`: `samples` must be non-empty (plus basic positivity guards for all distribution kinds) |

**Determinism**: the engine is a pure function of the scenario. Violations are sorted by `code`, then `entityIds`, then `message`; each violation's `entityIds` are sorted and unique; identical items are de-duplicated. Output conforms to `contracts/schemas/validation-result.v1.schema.json`.

Not yet implemented (planned for the rest of M2): equipment count vs demand (`EQUIPMENT_COUNT_INSUFFICIENT`), BOM consistency, process route completeness, order due-date warnings and other capacity-related rules.

---

## Quick start

Prerequisites: JDK 17, Maven 3.9+, Python 3.12 (for contract tests only).

```powershell
# 1) Run the service (default port 8090, override with SIM_PORT; scenario dir override with SIM_SCENARIO_DIR)
mvn spring-boot:run

# 2) Health check
curl http://localhost:8090/api/v1/health
# {"status":"UP","service":"virtual-path-sim","version":"0.1.0","schemaVersion":"1.0"}

# 3) Store and validate the inspection line example
curl -X POST http://localhost:8090/api/v1/scenarios -H "Content-Type: application/json" --data-binary "@contracts/examples/scenario-inspection-line.json"
curl -X POST http://localhost:8090/api/v1/scenarios/scn_inspection_line/validate
# {"schemaVersion":"1.0","scenarioId":"scn_inspection_line","valid":true,"violations":[],"summary":{"errors":0,"warnings":0,"infos":0}}

# 4) Java build and tests (117 tests)
mvn test

# 5) Contract tests (JSON Schema + example fixtures, 43 tests)
py -3 -m pip install jsonschema==4.26.0 pytest==8.3.4
py -3 -m pytest contracts/tests -q
```

### API

| Method | Path | Description |
| --- | --- | --- |
| POST | `/api/v1/scenarios` | Store a new scenario. `201` + stored scenario + `Location` header; `400` invalid payload; `409` when `scenarioId` already exists |
| PUT | `/api/v1/scenarios/{scenarioId}` | Replace a stored scenario. `200` + stored scenario; `400` invalid payload or body `scenarioId` differs from the path; `404` when not stored |
| GET | `/api/v1/scenarios/{scenarioId}` | Fetch a stored scenario (`200`), `404` when not stored |
| GET | `/api/v1/scenarios` | List summaries sorted by `scenarioId`: `{ "scenarioId", "name", "zones", "stations", "products", "orders" }` |
| POST | `/api/v1/scenarios/{scenarioId}/validate` | Validate a stored scenario and return a `ValidationResult` v1 (`200`); `404` when not stored |
| POST | `/api/v1/validate` | Validate a scenario sent in the body **without storing it** (draft validation) and return a `ValidationResult` v1 (`200`); `400` invalid payload |
| GET | `/api/v1/health` | Service status, version, contract version |
| GET | `/api/v1/meta` | Service metadata and contract versions |
| GET | `/actuator/health` | Actuator health (including liveness / readiness probes) |

#### Validation semantics

- `POST`/`PUT` enforce the **schema-level** Scenario v1 rules (JSON shape, required fields, patterns, ranges, unknown properties) and return `400` on violations.
- Rule validation (`POST /scenarios/{id}/validate`, `POST /validate`) runs on schema-valid scenarios and reports **semantic** violations in the `200` `ValidationResult` (`valid: false`). Semantically invalid scenarios can be stored and validated afterwards.
- `400` error bodies with `"error": "VALIDATION_FAILED"` carry a sorted `details` array such as `"zones[0].lines[0].stations[0].footprint.size[1]: must be greater than 0"`; `"error": "MALFORMED_JSON"` covers malformed JSON, unknown properties (with parent path), unknown/missing `dist` and wrong value types.

#### Error body

All errors share one JSON shape:

```json
{ "error": "SCENARIO_NOT_FOUND", "message": "Scenario 'scn_x' was not found.", "details": ["optional list"] }
```

| HTTP status | `error` | When |
| --- | --- | --- |
| 400 | `VALIDATION_FAILED` | Bean Validation rejected the Scenario payload (schema constraints) |
| 400 | `MALFORMED_JSON` | Body missing/malformed, unknown property, unknown/missing `dist`, wrong value type |
| 400 | `SCENARIO_ID_MISMATCH` | `PUT` body `scenarioId` differs from the path |
| 404 | `SCENARIO_NOT_FOUND` | Scenario id not stored (GET / PUT / validate stored) |
| 404 | `NOT_FOUND` | Unknown endpoint |
| 405 | `METHOD_NOT_ALLOWED` | Method not supported on the path |
| 409 | `SCENARIO_ALREADY_EXISTS` | `POST /scenarios` with an existing `scenarioId` |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Request `Content-Type` is not JSON |
| 500 | `SCENARIO_STORAGE_ERROR` / `INTERNAL_ERROR` | Storage failure or unexpected error |

#### Storage

- Directory: `sim.storage.scenario-dir` (env `SIM_SCENARIO_DIR`, default `./data/scenarios`, ignored by git).
- Layout: one pretty-printed UTF-8 JSON document per scenario at `<scenario-dir>/<scenarioId>.json`; written via a temporary file and an atomic move so readers never see partial documents.
- The directory is created on first write; existing `*.json` documents are loaded on startup. Unreadable files or files whose name does not match their `scenarioId` are skipped with a warning.
- Strict JSON binding: unknown properties are rejected (`spring.jackson.deserialization.fail-on-unknown-properties: true`), floats are rejected for integer fields (`accept-float-as-int: false`), optional fields with schema defaults (for example `rotY`, `scale`, `clearance`, `releaseAt`, `priority`, connection `type`/`travelTime`, `warmup`, `detail`) are normalised on deserialization and serialized explicitly; absent optional sections stay absent (`non_null` inclusion).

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
│   │   ├── api/            # SystemController, ScenarioController, ScenarioSummary, ApiError, ApiExceptionHandler
│   │   ├── scenario/       # Scenario v1 records + distributions, ScenarioStore, FileScenarioStore, exceptions
│   │   └── validation/     # ScenarioValidator, Obb (SAT geometry), ValidationResult, Violation, Severity, summary
│   ├── main/resources/application.yml
│   └── test/java/com/virtualpath/sim/
│       ├── api/            # SystemControllerTest, ScenarioControllerTest (MockMvc + temp scenario dir)
│       ├── scenario/       # ScenarioJsonTest, FileScenarioStoreTest
│       ├── validation/     # ScenarioValidatorTest (all rule codes, 3 examples valid), ObbTest
│       └── support/        # ScenarioTestFiles (example loader / JSON mutators)
├── .github/workflows/ci.yml
├── pom.xml
└── README.md / README.zh-CN.md
```

## Roadmap

The overall development plan (M0–M8, schedule, acceptance criteria) lives at [`../DEVELOPMENT_PLAN.md`](../DEVELOPMENT_PLAN.md).

- **M0 (done)**: contracts v1 + example fixtures + service skeleton + CI
- **M2 (in progress)**: scenario store, rule validation engine and REST API are done; still pending: DES kernel (scheduler, deterministic RNG, entities, KPIs, NDJSON event log), snapshots & A/B comparison API, remaining rules (equipment count vs demand, BOM consistency, process coverage)
- **M5 / M6**: consumed by the MES scenario workbench, dispatch and exception grading

## License

[MIT](LICENSE)
