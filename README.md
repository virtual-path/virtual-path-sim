# Virtual Path Sim · Simulation & Validation Engine

A **discrete-event simulation (DES) and deterministic rule validation** service for whole-plant scenarios. It is the "simulation and validation authority" of the Virtual Path suite.

- **Core** (`virtual-path-core`) turns Sim scenarios into 3D scenes and plays back event logs;
- **Vision** (`virtual-path-vision`) runs quality feasibility validation against a scenario;
- **MES** (`virtual-path-mes`) AI orchestrator and scenario workbench call this service for validation, simulation and scenario comparison;
- This service is **not coupled to MES transactional data** — it collaborates through the JSON Schemas under `contracts/` and a REST API.

> Status: **M2 complete (`0.1.0-SNAPSHOT`)** — contract schemas v1, Scenario v1 domain model with strict JSON binding and file-backed store, deterministic rule validation engine (17 rule codes), DES kernel with deterministic keyed RNG and virtual-clock event scheduling, KPIs and NDJSON event log (SimEvent v1), synchronous and opt-in asynchronous run API, filtered and gzip-compressed event streaming, A/B/N-way comparison API, immutable scenario snapshots, OpenAPI document (`/v3/api-docs`) and Swagger UI — all implemented and tested.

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
| **Scenario store** | Done | `ScenarioStore` + file-backed `FileScenarioStore` writing `data/scenarios/<scenarioId>.json` (`sim.storage.scenario-dir`). Thread-safe cache, atomic file writes, documents reloaded on startup |
| **Deterministic rule validation** | Done | Pure rule engine with 17 rule codes (duplicate ids, route integrity, order products, connections & reachability, rotated-OBB footprint overlap & clearance, aisles, shift windows/breaks/overlap, distribution semantics, capacity vs. shift calendar, BOM presence, due-date reachability, product coverage). Canonically sorted `ValidationResult` v1; all three example scenarios validate with zero violations |
| **DES kernel** | Done | Pure-Java virtual-clock event scheduler (priority queue with insertion-sequence tie-break), keyed deterministic RNG, jobs/orders/machines/buffers/shifts/failures, setup on product change, scrap, blocking & starvation, shift/break pausing, transport via direct edge or Dijkstra shortest path, all 7 distribution types. 50 stations × 500 orders × 8 h runs in well under 2 s single-threaded |
| **KPIs & event log** | Done | Throughput, lead time (avg & P95), on-time rate, scrap, per-station state times/fractions, utilization, OEE (availability × performance × quality), bottleneck ranking, deterministic warnings; SimEvent v1 NDJSON logs with `minimal` / `standard` / `full` detail levels |
| **Runs, comparisons & snapshots** | Done | `/sim-runs` synchronous by default (rejects invalid scenarios with a full `ValidationResult`) or opt-in asynchronous (`async=true`: `202 QUEUED` → `RUNNING` → `COMPLETED`/`FAILED`, bounded executor, queue-full `503 RUN_QUEUE_FULL`); `/sim-runs/{id}/events` NDJSON streaming with `from`/`to`/`stationId`/`entityType`/`types`/`limit` filters and gzip; `/comparisons` with scalar KPI and per-station utilization deltas vs. the first run; immutable `/scenarios/{id}/snapshots` with SHA-256 content hash, timestamps and optional run KPI summaries |
| **OpenAPI documentation** | Done | `springdoc-openapi-starter-webmvc-ui` 2.6.0 serves the OpenAPI 3 JSON document at `/v3/api-docs` (title `virtual-path-sim`, version `0.1.0`, every `/api/v1` path) and Swagger UI at `/swagger-ui.html`; `/actuator/health` remains available for probes |

### Rule codes (17)

A validation result is `valid: true` exactly when it contains no `error`-severity violation.

| Code | Severity | Rule |
| --- | --- | --- |
| `DUPLICATE_ID` | error | Duplicate id among zones, lines, stations, products, orders, shifts (when `id` is present) or aisles |
| `ROUTE_UNKNOWN_STATION` | error | A product route references a station id that does not exist |
| `ROUTE_REPEATED_STATION` | error | A product route visits the same station more than once |
| `ORDER_UNKNOWN_PRODUCT` | error | An order references a product id that does not exist |
| `CONNECTION_UNKNOWN_STATION` | error | A connection `from` or `to` references a station id that does not exist |
| `CONNECTION_UNREACHABLE` | error | No directed path exists between two consecutive stations of a product route when `connections` is present (omitted `connections` means implicit route links; an explicit empty array means no links) |
| `LAYOUT_FOOTPRINT_OVERLAP` | error | Two station footprints intersect (rectangles of `footprint.size` centred on `transform.pos` X/Z and rotated by `rotY`; Separating Axis Theorem) |
| `LAYOUT_CLEARANCE_VIOLATION` | error | Two non-overlapping footprints have an edge-to-edge gap smaller than `max(clearanceA, clearanceB)` |
| `AISLE_WIDTH_BELOW_MIN` | error | `aisle.width < aisle.minWidth` (when `minWidth` is present) |
| `SHIFT_WINDOW_INVALID` | error | `shift.start >= shift.end` or `shift.end > simulation.horizon` |
| `SHIFT_BREAK_INVALID` | error | A break lies outside `[shift.start, shift.end]` or has `break.start >= break.end` |
| `SHIFT_OVERLAP` | error | Two shifts overlap with positive duration (touching windows such as `[0, 14400]` and `[14400, 28800]` are allowed) |
| `DISTRIBUTION_INVALID` | error | `triangular`: `min <= mode <= max`; `uniform`: `min <= max`; `normal`: `min <= max` when both truncation bounds are present; `empirical`: `samples` non-empty (plus basic positivity guards for all kinds) |
| `CAPACITY_INSUFFICIENT` | error | Per station, required load = Σ over orders routed through the station of `order.qty × mean(cycleTime)` (a station repeated in a route is counted per visit) exceeds available time = Σ over shifts of `(duration − breaks)` clipped to `[0, horizon]`. Only evaluated when every shift window and break is structurally valid (otherwise `SHIFT_*` violations already report the problem) |
| `PRODUCT_BOM_MISSING` | warning | A product has an absent or empty `bom` |
| `ORDER_DUE_DATE_UNREACHABLE` | warning | An order with `dueAt` satisfies `releaseAt + qty × Σ over route stations of mean(cycleTime) > dueAt` (unknown route stations are skipped) |
| `PRODUCT_WITHOUT_ORDERS` | info | A product is not referenced by any order |

Distribution means used by `CAPACITY_INSUFFICIENT` and `ORDER_DUE_DATE_UNREACHABLE`:

| `dist` | Mean |
| --- | --- |
| `constant` | `value` |
| `uniform` | `(min + max) / 2` |
| `triangular` | `(min + mode + max) / 3` |
| `normal` | `mean` |
| `lognormal` | `exp(mu + sigma² / 2)` |
| `exponential` | `mean` |
| `empirical` | arithmetic mean of `samples` |

**Determinism**: the rule engine is a pure function of the scenario. Violations are sorted by `code`, then `entityIds`, then `message`; each violation's `entityIds` are sorted and unique; identical violations are de-duplicated. Output conforms to `contracts/schemas/validation-result.v1.schema.json`.

---

## DES kernel (`com.virtualpath.sim.des`)

Pure Java, no Spring. `DesKernel.run(scenario, seed, detail)` returns a `SimulationResult` (deterministic `SimKpi` + ordered `List<SimEvent>`).

### Determinism guarantees

- **Keyed RNG**: every random decision uses its own stream `DeterministicRng.forStream(scenarioId, seed, streamName)`, seeded with the first 8 bytes of `SHA-256(scenarioId + '\0' + seed + '\0' + streamName)` and expanded with SplitMix64 (fully specified, JDK-independent).
  - cycle time: `cycle|<stationId>|<jobId>` (one draw per job-station visit)
  - scrap draw: `scrap|<stationId>|<jobId>` (uniform compared with `scrapRate` on finish)
  - time to failure: `failure|<stationId>|<failureEpoch>` (exponential with mean `mtbf`)
- **Event ordering**: internal events are ordered by `(time, insertion sequence)`; station work at the same time is settled in ascending station index order; job ids are assigned sequentially (`job_1`, `job_2`, ...) in order-release order.
- **Result**: the same scenario + seed + detail always reproduces identical KPI values (no timestamps or timings inside `SimKpi`) and a byte-identical NDJSON event log. Different seeds change outcomes whenever a non-constant distribution, scrap or failure is sampled. A scenario made only of constant values, zero scrap and no failures produces identical results for every seed.
- The event log's `t` is non-decreasing, starts at 0 and never exceeds `simulation.horizon`; the KPI window `(warmup, horizon]` never truncates the event log.

### Flow model

- **Orders**: each order releases `qty` jobs at `releaseAt` (default 0); jobs arrive at the first station of the product route and wait in that station's release backlog, ordered by `order.priority` descending, then order index, then unit index ascending. Orders releasing after the horizon are ignored with a warning.
- **Stations**: every station has an input buffer (`buffer.in.capacity`, default **0**), an output buffer (`buffer.out.capacity`, default **0**) and a machine processing one job at a time.
  - A job finishing at station P is pushed into `P.out` when `outCap > 0` and there is space; otherwise the machine holds the finished job and becomes `blocked` until `P.out` has space again.
  - A finished job leaves `P.out` (or the blocked machine when `outCap == 0`) for the next station N once its travel is ready (`finish + travelTime`) and N can accept it: `N.in` has space (`inCap > 0`), or for `inCap == 0` N's machine is free (direct hand-off; "no waiting room").
  - The last route station hands finished units straight to shipping (its output buffer is not used). Scrapped units leave the line immediately at the station where they were scrapped.
- **Transport**: with explicit `connections`, the direct edge `from → to` (minimum `travelTime` if parallel edges exist) always wins; otherwise the shortest travel time over the directed connection graph is used (Dijkstra). If no path exists, travel time is treated as 0 and a warning is recorded. When `connections` is omitted, consecutive route stations are implicit links with travel time 0.
- **Setup**: when a station starts a job whose product differs from the previous job's product and `process.setup > 0`, it spends `setup` seconds in state `setup` before processing. The first job on a station never needs setup.
- **Failures**: active when both `process.mtbf` (> 0) and `process.mttr` are present. Time-to-failure ~ Exponential(mean `mtbf`) runs only while the machine is in `setup` or `processing` (paused while `blocked`, `starved`, `idle` or `down`). On failure the machine is `down` for the constant `mttr` seconds (repair continues through breaks/off-shift) and then resumes the interrupted phase with its remaining work. `mtbf` without `mttr` disables failures for that station with a warning.
- **Scrap**: on processing finish, `scrap|<stationId>|<jobId>` is compared with `process.scrapRate`; a scrapped unit counts as scrap at that station, does not continue routing and cancels its remaining downstream visits.
- **Shift calendar**: work happens only inside shifts minus breaks (clipped to `[0, horizon]`). Processing and setup in progress pause at break/off-shift boundaries and resume at the next on-shift boundary; off-shift time never consumes cycle or setup time. Jobs released during a break wait in the release backlog until the shift resumes.
- **Machine states**: `idle` (in-shift, available, no pending visit left for this station — or paused off-shift), `starved` (in-shift, available, at least one future visit to this station is still pending), `setup`, `processing`, `blocked` (holding a finished job that cannot move), `down`.

### Distributions

`constant` (value), `uniform` (inverse transform), `triangular` (inverse CDF, mode may equal a bound), `normal` (Box-Muller, optional `min`/`max` clamp, lower clamp defaults to 0), `lognormal` (`exp(mu + sigma·z)`), `exponential` (`-mean·ln(1-u)`), `empirical` (uniform index with replacement).

### KPIs

All KPIs aggregate activity in the **KPI window `(warmup, horizon]`** (strictly after `warmup`, up to and including `horizon`); time based values are additionally clipped to the shift calendar.

| KPI | Definition |
| --- | --- |
| `throughputUnits` | Good (non-scrap) units that finished their last route station in the KPI window |
| `leadTimeAvgSec` | Mean of `completion − order.releaseAt` over those good units (0 if none) |
| `leadTimeP95Sec` | 95th percentile of the same lead times, nearest-rank (`index = ceil(0.95·n) − 1` on the sorted samples; 0 if none) |
| `onTimeRate` | Orders completed in the KPI window whose last unit was disposed (good or scrap) at or before `dueAt`, divided by all orders completed in the window; orders without `dueAt` count as on-time; **1.0** when no order completed in the window |
| `ordersCompleted` / `ordersOnTime` | Counts behind `onTimeRate` |
| `scrapUnits` | Units scrapped at any station in the KPI window (sum of station `scrapUnits`) |
| `averageUtilization` / `maximumUtilization` | Mean / maximum of station `utilization` |
| `bottlenecks` | Stations ranked by `utilization` descending, ties broken by `stationId` ascending; rank 1 is the primary constraint. Each entry carries `rank`, `stationId`, `utilization`, `blockedFraction`, `starvedFraction` |
| `stations[]` | Per-station KPI (below) |
| `warnings` | Deterministic kernel warnings (unreachable connection, ignored order/route/station, duplicate ids, `mtbf` without `mttr`, unusable shift) |

Per-station KPI (`StationKpi`):

- `availableSec`: shift-on seconds inside the KPI window (shift windows minus breaks).
- `processingSec`, `setupSec`, `blockedSec`, `starvedSec`, `downSec`, `idleSec`: state durations inside `availableSec`; the six fractions (`*Fraction = sec / availableSec`, 0 when `availableSec = 0`) add up to 1.
- `utilization = processingFraction + setupFraction`.
- `completedUnits`: good units that finished their visit at this station in the KPI window; `scrapUnits`: units scrapped at this station in the KPI window.
- **OEE** = `availability × performance × quality`:
  - `availability = 1 − downFraction` (0 when `availableSec = 0`)
  - `performance = meanCycleTimeSec × (completedUnits + scrapUnits) / (availableSec − downSec)` (0 when the denominator is 0; the ideal rate is one unit per mean cycle time, so blocked/starved/idle time lowers performance)
  - `quality = completedUnits / (completedUnits + scrapUnits)` (0 when nothing was processed)
- `meanCycleTimeSec` (used for performance) is the analytic mean of the station's `cycleTime` distribution.

**Aggregate KPIs** (`KpiAggregate` in a run record and comparisons) are the arithmetic means of the per-seed scalar and per-station KPIs; `aggregate.oee` is recomputed as `mean availability × mean performance × mean quality`; `warnings` is the ordered union of the seeds' warnings.

### Event log (SimEvent v1, NDJSON)

Each line matches `contracts/schemas/sim-event.v1.schema.json`: only the keys `t`, `type`, `entityId`, `entityType`, `state`, `orderId`, `productId`, `stationId`, `data` (nulls omitted), `t` non-decreasing.

| Type | entityId / entityType | Fields | `data` |
| --- | --- | --- | --- |
| `shift.change` | shift id (or `shift_<n>`) / `shift` | — | `{ "state": "on" \| "off" }` |
| `job.arrive` | `job_<n>` / `job` | `orderId`, `productId`, `stationId` (first station) | `{ "unit": 1..qty }` |
| `job.start` | `job_<n>` / `job` | `orderId`, `productId`, `stationId` | `{ "visit": 1..routeLength }` |
| `job.finish` | `job_<n>` / `job` | `orderId`, `productId`, `stationId` | `{ "scrapped": bool, "cycleTime": seconds }` |
| `machine.state` | stationId / `machine` | `state` (required), `orderId`, `productId` when a job is involved | `{ "reason": ... }` for `down`, `off_shift`, `repaired`, `repaired_off_shift`, `resume`, `product_change`, `output_blocked` |
| `buffer.push` | `<stationId>.in` \| `<stationId>.out` / `buffer` | `orderId`, `productId`, `stationId` | `{ "jobId", "occupancy", "capacity" }` |
| `buffer.pop` | `<stationId>.in` \| `<stationId>.out` / `buffer` | `orderId`, `productId`, `stationId` | `{ "jobId", "occupancy", "capacity" }` |
| `order.done` | orderId / `order` | `orderId` (required), `productId` | `{ "produced", "scrap" }` plus `"dueAt"`, `"onTime"` when the order has `dueAt` |

Detail levels (`POST /api/v1/sim-runs` `detail`, default `scenario.simulation.detail`):

| Level | Events written |
| --- | --- |
| `minimal` | `order.done`, `shift.change`, `machine.state` with `state == "down"` only |
| `standard` | All event types except `buffer.push` / `buffer.pop` |
| `full` | Every event including buffer pushes and pops |

Detail filtering never changes KPI values, only `eventCount` and the log itself.

---

## PLC scenario simulator (`com.virtualpath.sim.plc`)

Alongside the plant-level discrete-event simulation (DES, seconds-scale throughput / bottlenecks), the service now ships a **lightweight millisecond scan-cycle PLC logic and scenario simulator**: one JSON document describes a ladder program, timed I/O stimuli and data block writes; `POST /api/v1/plc/scenarios/run` deterministically returns the final memory image, timer/counter states, per-output transition count and on-time, and the ordered change trace. A scenario may include an optional `plant` **closed-loop device model** (cylinders / vision station / conveyor): PLC outputs drive the devices which in turn drive sensor and result bits, replacing hand-timed sensor events and adding per-device `plantStats` plus aggregate `kpis`. No hardware or database is involved and runs are pure functions (the same scenario always yields the same result).

- **Ladder program**: rungs execute in order with immediate output effect (a later rung can read a coil written by an earlier one in the same scan); each rung = series conditions (AND) AND (optional parallel OR branches) -> output.
  - Contacts: NO/NC bit contacts; numeric DB comparison contacts (`== != < <= > >=`, `normallyClosed` inverts the result).
  - Outputs: `COIL` (written every scan), `SET`/`RESET` (latched), `TON` on-delay, `TOF` off-delay (`presetMs`, accumulated from the scan after the input changes, zero preset acts immediately), `CTU` rising-edge counter (`preset`, `resetAddress` takes priority).
- **Addressing and memory layout** (S7-style, big-endian): `DBn.DBBk` / `DBn.DBWk` (k is the word index; `DB1.DBW0..DB1.DBW15` are the Vision 16-word recipe) / `DBn.DBDk` (words 2k high, 2k+1 low) / `DBn.DBXk.b` / `Mn.b` / `In.b` / `Qn.b`. `dataBlocks` returns only the words touched (writing 16 words to DB1 returns 16 words).
- **Stimuli**: `SET_BIT` / `CLEAR_BIT` (I/M/DBX bits), `PULSE_BIT` (`durationMs`), `WRITE_VALUE` (numeric DB operand, value bounded by byte/word/dword width); applied in order before the first scan `>= atMs`.
- **Scan semantics**: scan times `t = 0, scanCycleMs, 2*scanCycleMs, ...` (default 10 ms, up to `floor(durationMs / scanCycleMs)*scanCycleMs`), `scanCount = floor(durationMs / scanCycleMs) + 1`; stimuli are applied before rungs; `onMs` is the total time an output was on (including any trailing partial cycle).
- **Built-in examples** (`GET /api/v1/plc/examples`; every example can be posted back unchanged):

  | id | Content |
  | --- | --- |
  | `start-stop-self-hold` | Start/hold/stop self-hold latch (start pulse, stop priority) |
  | `counter-batch` | Photo-eye counting + CTU batch-full lamp at 3 parts + reset |
  | `vision-recipe-handshake` | Vision `PLC_PROTOCOL.md` compatible layout: DB1 16-word recipe, DB2 alarm word, M10.0-M10.3 handshake (TON 30 ms complete, NG branch, TOF 120 ms buzzer hold) |
  | `cylinder-vision-sort` | Open-loop version: cylinder extend -> extended sensor -> vision trigger -> PASS/NG sort -> retract -> cycle reset (sensor timings injected as events); swap `M20.1` for `M20.2` at t=520 ms for the NG path |
  | `closed-loop-cylinder-sort` | **Closed-loop version**: same ladder, double-acting cylinder (200 ms stroke) + vision station (200 ms inspection) driven by `plant`; the only stimulus is a start-button pulse; `passProbability: 0` gives the NG path |
  | `closed-loop-conveyor-count` | **Closed-loop version**: conveyor feeds a part through the photo-eye every 200 ms (40 ms present); CTU lights the batch-full lamp at 3 parts and stops the conveyor; I0.2 resets |

```bash
# List and run a built-in example
curl http://localhost:8090/api/v1/plc/examples
curl http://localhost:8090/api/v1/plc/examples/cylinder-vision-sort > plc.json
curl -X POST http://localhost:8090/api/v1/plc/scenarios/run -H "Content-Type: application/json" --data-binary "@plc.json"
# Response: outputs / inputs / memoryBits / dataBlocks / timers / counters / outputStats / trace
```

### Closed-loop plant model (`plant`) and KPIs

A scenario may include an optional `plant`. At the start of every scan the plant devices first read the PLC outputs written by the **previous** scan, advance their physical state by the scan interval `dt`, and write back sensor / result bits; only then are timed `events` applied and the rungs evaluated. Pushbuttons and e-stops therefore stay as stimuli (`SET_BIT` / `PULSE_BIT` ...), while end sensors and vision results are driven closed-loop by the plant — change the stroke time or cycle rate and the timing follows automatically.

| `kind` | Reads (PLC output, `Q/M/DBX`) | Writes (sensor / result bit, `I/M/DBX`) | Parameters and behaviour |
| --- | --- | --- | --- |
| `CYLINDER` | `extendOutput` (required), `retractOutput` (optional) | `extendedInput`, `retractedInput` | `strokeMs` (required), `retractMs` (defaults to `strokeMs`), `strokeJitterMs` (default 0; seeded uniform `±jitter`, travel >= 1 ms), `initialPosition` (`RETRACTED` default / `EXTENDED`). Moves only while exactly one valve is energised; both or neither energised holds position (mid-stroke becomes `STALLED`); end sensors are true only at the ends |
| `VISION_STATION` | `triggerOutput` | `passBit`, `ngBit` | `inspectionMs` (required, may be 0), `inspectionJitterMs` (default 0), `passProbability` (0..1, default 1.0). A high trigger starts `BUSY` from `IDLE`; completion writes PASS or NG by RNG and holds it while the trigger stays high; a low trigger clears the result bits and returns to `IDLE`; dropping the trigger during `BUSY` aborts without counting |
| `CONVEYOR` | `runOutput` | `partSensor` | `spacingMs` (required), `presentMs` (required, 1..spacingMs), `offsetMs` (default 0, 0..spacingMs-1). While running, `partSensor` is true for the first `presentMs` of every `spacingMs` period; stopping resets the run timer and phase |

- **Randomness & determinism**: `plant.seed` (default 0); each device draws from its own DES `DeterministicRng` stream keyed by `(program.id, seed, "plant:" + device.id)` (independent of device order and JDK version), so the same scenario always yields byte-identical runs.
- **Results**: `plantStats[]` in device order with the final `state` and kind-specific statistics (CYLINDER: `extendCount` / `retractCount` / `movingMs` / `stalledMs`; VISION_STATION: `inspections` / `passCount` / `ngCount` / `yieldRate` / `busyMs`; CONVEYOR: `partsDetected` / `runningMs`); `kpis` aggregates them (`cylindersExtended`, `cylindersRetracted`, `cylinderMovingMs`, `cylinderStalledMs`, `inspections`, `passed`, `rejected`, `yieldRate`, `visionBusyMs`, `partsDetected`, `conveyorRunningMs`). Scenarios without a plant omit both fields.
- **Trace**: new `PLANT` entries (`address` = device id, `value` = state name such as `RETRACTED -> EXTENDING -> EXTENDED -> RETRACTING -> RETRACTED`, `BUSY -> PASS/NG -> IDLE`, `RUNNING/STOPPED`); plant-driven bit changes are still traced as `INPUT` / `MEMORY` / `DB`.
- **Validation**: `plant.devices` holds 1..100 devices with unique ids; only the fields of the selected `kind` are allowed; device read addresses must be `Q/M/DBX`, write addresses must be `I/M/DBX` and globally unique across plant write fields (no two fields/devices may write the same bit); `presentMs <= spacingMs`, `offsetMs < spacingMs` and the other cross-field limits are enforced by the validator.

```bash
# Closed-loop example: only a start-button pulse; stroke, end sensors, inspection and result are driven by the plant
curl -X POST http://localhost:8090/api/v1/plc/scenarios/run -H "Content-Type: application/json" --data-binary "@contracts/examples/plc-scenario-closed-loop-cylinder-sort.json"
```

Contract: `contracts/schemas/plc-scenario.v1.schema.json` and `contracts/examples/plc-scenario-*.json`; validation failures return `400 INVALID_PLC_SCENARIO` with every problem in `details[]`. A run is capped at 200000 scans, 10000 events, 500 rungs, 100 plant devices and 100000 trace changes.

---

## Quick start

Prerequisites: JDK 17, Maven 3.9+, Python 3.12 (for contract tests only).

```bash
# 1) Run the service (default port 8090; SIM_PORT, SIM_SCENARIO_DIR, SIM_RUN_DIR, SIM_SNAPSHOT_DIR override the defaults)
mvn spring-boot:run

# 2) Health check, OpenAPI document and Swagger UI
curl http://localhost:8090/api/v1/health
# {"status":"UP","service":"virtual-path-sim","version":"0.1.0","schemaVersion":"1.0"}
curl http://localhost:8090/v3/api-docs          # OpenAPI 3 JSON (all /api/v1 paths; info.title=virtual-path-sim, info.version=0.1.0)
# Swagger UI: http://localhost:8090/swagger-ui.html

# 3) Store and validate the inspection line example
curl -X POST http://localhost:8090/api/v1/scenarios -H "Content-Type: application/json" --data-binary "@contracts/examples/scenario-inspection-line.json"
curl -X POST http://localhost:8090/api/v1/scenarios/scn_inspection_line/validate
# {"schemaVersion":"1.0","scenarioId":"scn_inspection_line","valid":true,"violations":[],"summary":{"errors":0,"warnings":0,"infos":0}}

# 4) Simulate (synchronous by default: runs all configured seeds; 201 returns runId, per-seed kpis, aggregate and eventLogRefs)
curl -X POST http://localhost:8090/api/v1/sim-runs -H "Content-Type: application/json" -d '{"scenarioId":"scn_inspection_line"}'
curl http://localhost:8090/api/v1/sim-runs
curl "http://localhost:8090/api/v1/sim-runs/<runId>/events?seed=1"   # NDJSON stream
# 4b) Filtered + gzip-compressed event stream (from inclusive, to exclusive)
curl --compressed -H "Accept-Encoding: gzip" "http://localhost:8090/api/v1/sim-runs/<runId>/events?seed=1&from=0&to=600&stationId=st_10&entityType=machine&types=machine.state&limit=20"
# 4c) Opt-in asynchronous run: 202 Accepted with status QUEUED, then poll GET /api/v1/sim-runs/<runId> until COMPLETED
curl -X POST "http://localhost:8090/api/v1/sim-runs?async=true" -H "Content-Type: application/json" -d '{"scenarioId":"scn_inspection_line"}'
curl http://localhost:8090/api/v1/sim-runs/<runId>

# 5) Snapshot the scenario with a run summary, then compare two runs against the first one
curl -X POST http://localhost:8090/api/v1/scenarios/scn_inspection_line/snapshots -H "Content-Type: application/json" -d '{"label":"baseline","runIds":["<runId>"]}'
curl http://localhost:8090/api/v1/scenarios/scn_inspection_line/snapshots
curl -X POST http://localhost:8090/api/v1/comparisons -H "Content-Type: application/json" -d '{"runIds":["<runIdA>","<runIdB>"]}'

# 5b) PLC scenario simulator: list built-in examples and run one unchanged (millisecond scan-cycle logic simulation)
curl http://localhost:8090/api/v1/plc/examples
curl -X POST http://localhost:8090/api/v1/plc/scenarios/run -H "Content-Type: application/json" --data-binary "@contracts/examples/plc-scenario-cylinder-sort.json"
# 5c) Closed-loop plant example: only a start pulse; sensors, end positions and vision result are driven by the plant (plantStats + kpis in the response)
curl -X POST http://localhost:8090/api/v1/plc/scenarios/run -H "Content-Type: application/json" --data-binary "@contracts/examples/plc-scenario-closed-loop-cylinder-sort.json"

# 6) Java build and tests (355 tests; includes the 50 stations x 500 orders x 8 h performance check and PLC scenario / closed-loop plant tests)
mvn test

# 7) Contract tests (JSON Schema + example fixtures, 72 tests)
py -3 -m pip install jsonschema==4.26.0 pytest==8.3.4
py -3 -m pytest contracts/tests -q
```

> JSON bodies shown with single quotes are bash/curl syntax; in PowerShell use `--data-binary "@file.json"` or escape the double quotes.

### API (`/api/v1`)

| Method | Path | Description |
| --- | --- | --- |
| POST | `/scenarios` | Store a new scenario. `201` + stored scenario + `Location`; `400` invalid payload; `409` when `scenarioId` already exists |
| PUT | `/scenarios/{scenarioId}` | Replace a stored scenario. `200` + stored scenario; `400` invalid payload or body `scenarioId` differs from the path; `404` when not stored |
| GET | `/scenarios/{scenarioId}` | Fetch a stored scenario (`200`); `404` when not stored |
| GET | `/scenarios` | List summaries sorted by `scenarioId`: `{ "scenarioId", "name", "zones", "stations", "products", "orders" }` |
| POST | `/scenarios/{scenarioId}/validate` | Validate a stored scenario → `ValidationResult` v1 (`200`); `404` when not stored |
| POST | `/validate` | Validate a scenario sent in the body **without storing it** → `ValidationResult` v1 (`200`); `400` invalid payload |
| POST | `/sim-runs` | Validate the stored scenario, simulate every seed and persist the run. Synchronous by default: `201` + `COMPLETED` run record + `Location`. Opt-in async via query `?async=true` or body `"async": true`: `202` + `QUEUED` run record + `Location`, executed on the bounded background executor. Both modes: `400` bad request; `404` unknown scenario; `422` scenario has error-severity rule violations (body carries details + the full `ValidationResult` in `validation`); async queue full: `503` `RUN_QUEUE_FULL` |
| GET | `/sim-runs` | List persisted run records, newest first (`createdAt` descending, then `runId` descending), including `QUEUED` / `RUNNING` / `FAILED` async runs; optional `?scenarioId=` filter |
| GET | `/sim-runs/{runId}` | One run record (`200`) with its current `status`, KPIs/aggregate when `COMPLETED`, and `error` when `FAILED`; `404` `RUN_NOT_FOUND` |
| GET | `/sim-runs/{runId}/events` | Stream the NDJSON event log of one seed (`Content-Type: application/x-ndjson`). Optional query params `seed`, `from`, `to`, `stationId`, `entityType`, `types`, `limit`; gzip when `Accept-Encoding: gzip`. `seed` defaults to the first seed of the run; `400` `INVALID_EVENT_FILTER` / `BAD_REQUEST`; `404` `RUN_NOT_FOUND` / `RUN_SEED_NOT_FOUND`; `409` `RUN_NOT_COMPLETED` while the run is `QUEUED`, `RUNNING` or `FAILED` |
| POST | `/comparisons` | Compare ≥ 2 persisted runs against the first (baseline); `400` invalid/duplicate ids; `404` unknown run |
| POST | `/scenarios/{scenarioId}/snapshots` | Take an immutable snapshot of the stored scenario. `201` + snapshot + `Location`; `404` unknown scenario/run; `400` run of another scenario |
| GET | `/scenarios/{scenarioId}/snapshots` | List snapshots of the scenario, newest first (`createdAt` descending, then `snapshotId` descending); `404` unknown scenario |
| GET | `/scenarios/{scenarioId}/snapshots/{snapshotId}` | One snapshot (`200`); `404` `SNAPSHOT_NOT_FOUND` |
| POST | `/plc/scenarios/run` | Validate and run a PLC scenario (scan-cycle interpreter); `200` + `PlcRunResult` (final I/O, memory and data blocks, timers/counters, output statistics, change trace). Invalid scenarios return `400` `INVALID_PLC_SCENARIO` with every problem in `details`; exceeding 100000 trace changes also returns `400` |
| GET | `/plc/examples` | List built-in PLC scenario example summaries (id, name, description, duration, scan cycle, rung count, event count) |
| GET | `/plc/examples/{exampleId}` | Fetch one built-in PLC scenario example document (ready to POST to `/plc/scenarios/run`); unknown ids return `404` `PLC_EXAMPLE_NOT_FOUND` |
| GET | `/health` | Service status, version, contract version |
| GET | `/meta` | Service metadata and contract versions |
| GET | `/actuator/health` | Actuator health (including liveness / readiness probes) |
| GET | `/v3/api-docs` | OpenAPI 3 JSON document (`info.title` = `virtual-path-sim`, `info.version` = `0.1.0`) listing every `/api/v1` path and schema; intended for MES gateway OpenAPI aggregation |
| GET | `/swagger-ui.html` | Swagger UI (redirects to `/swagger-ui/index.html`); its configuration is served at `/v3/api-docs/swagger-config` |

#### Simulation runs

`POST /api/v1/sim-runs` request body (unknown properties are rejected):

```json
{ "scenarioId": "scn_inspection_line", "seeds": [1, 2], "detail": "standard", "async": false }
```

- `scenarioId` (required): stored scenario; validated with the rule engine first. **Any error-severity violation rejects the run** with `422 SCENARIO_INVALID`; warnings and infos do not block a run.
- `seeds` (optional): non-empty, unique, non-negative integers; defaults to `scenario.simulation.seeds`.
- `detail` (optional): `minimal` | `standard` | `full`; defaults to `scenario.simulation.detail`.
- `async` (optional, default `false`): opt-in asynchronous execution. Can also be supplied as the query parameter `?async=true|false`; when both are present **the query parameter takes precedence** over the body field. Validation (`404` scenario, `422` rule violations, `400` seeds/body) always happens synchronously at submission, before anything is queued.

**Synchronous mode (default, `async=false`)**: the kernel runs every seed before the response; `201 Created` with `status: "COMPLETED"` and a `Location: /api/v1/sim-runs/{runId}` header. Existing behaviour is unchanged.

**Asynchronous mode (`async=true`)**:

1. The run is validated exactly like a synchronous run, then persisted as `QUEUED` (without event logs) and the response is `202 Accepted` with `Location: /api/v1/sim-runs/{runId}` and the `SimRunRecord` in status `QUEUED` (`kpis: []`, `eventLogRefs: []`, no `aggregate`, no `error`).
2. The run is handed to a bounded `ThreadPoolTaskExecutor` (`sim.async.core-pool-size` default `1`, `sim.async.max-pool-size` default `2`, `sim.async.queue-capacity` default `4`, `sim.async.await-termination-seconds` default `30`, shut down via `@PreDestroy`). A worker updates the persisted record to `RUNNING`, simulates every seed and finally publishes `events-<seed>.ndjson` plus the `COMPLETED` record (or `FAILED` with `error`).
3. `GET /api/v1/sim-runs/{runId}` returns the current status at any time: `QUEUED` → `RUNNING` → `COMPLETED` (KPIs, aggregate and `eventLogRefs` present) or `FAILED` (`error` holds the failure message, truncated to 1000 characters; `kpis`/`eventLogRefs` stay empty and `aggregate` is omitted).
4. `GET /api/v1/sim-runs/{runId}/events` returns `409 RUN_NOT_COMPLETED` while the run is `QUEUED`, `RUNNING` or `FAILED`; event logs exist only once the run is `COMPLETED`.
5. **Queue full**: when all worker threads are busy and the queue is full, submission is rejected with `503 RUN_QUEUE_FULL` (`error: "RUN_QUEUE_FULL"`, message names the rejected `runId`); the rejected run is still recorded as `FAILED` with `error: "Async run was rejected because the background executor queue is full."` (no event logs).
6. **Restart recovery**: a record found on disk as `QUEUED` or `RUNNING` during startup cannot resume and is marked `FAILED` with `error: "Interrupted by service restart before completion."`.
7. Status records are additive to the `SimRunRecord` schema: `status` now takes `QUEUED` | `RUNNING` | `COMPLETED` | `FAILED` and `error` (optional, omitted unless failed) carries the failure reason. Synchronous runs and all pre-existing run files keep `COMPLETED` with no `error`.

`201 Created` response (`SimRunRecord`, also persisted as `<run-dir>/<runId>/run.json` and returned by `GET /sim-runs/{runId}`):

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

`GET /api/v1/sim-runs/{runId}/events` streams the file `<run-dir>/<runId>/events-<seed>.ndjson` as `application/x-ndjson;charset=UTF-8`; every line is one SimEvent v1 object and, without filters, the number of lines equals `eventCount` of the seed's KPI and `events` of its `eventLogRef`. Unknown runs or seeds return the uniform JSON error body with `404`; non-`COMPLETED` runs return `409 RUN_NOT_COMPLETED`.

`202 Accepted` response for `async=true` (the `QUEUED` record; `GET /sim-runs/{runId}` shows the same shape with `RUNNING`, then `COMPLETED` with the same fields as the synchronous example above, or `FAILED` with `error`):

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

##### Event stream filtering & compression

All query parameters are optional and combined with **AND**; without any of them the log is copied byte-identically.

| Query param | Type | Semantics |
| --- | --- | --- |
| `seed` | integer | Seed whose log is streamed; defaults to the first seed of the run; a seed not in the run returns `404 RUN_SEED_NOT_FOUND` |
| `from` | number (seconds) | Inclusive lower bound: keep events with `t >= from` |
| `to` | number (seconds) | Exclusive upper bound: keep events with `t < to`; `from == to` yields an empty body |
| `stationId` | string | Keep events whose `stationId` equals the value, **or** whose `entityId` equals the value (e.g. `machine.state`, where `entityId` is the station id and `stationId` is absent), **or** buffer events whose `entityId` starts with `<stationId>.` (e.g. `st_10.in`, `st_10.out`) |
| `entityType` | enum | One of `job`, `machine`, `buffer`, `order`, `shift` |
| `types` | comma-separated list | Subset of `job.arrive`, `job.start`, `job.finish`, `machine.state`, `buffer.push`, `buffer.pop`, `order.done`, `shift.change` (whitespace trimmed, duplicates ignored, order irrelevant) |
| `limit` | integer ≥ 0 | Maximum number of **matching** lines to emit; `0` yields an empty body; reading stops as soon as the limit is reached |

- Filtered responses are produced line by line from the file (no full-log load into memory) and each emitted line is the original NDJSON line followed by `\n`; an empty result is a `200` with a zero-length body.
- Invalid values return `400 INVALID_EVENT_FILTER`: `from > to`, non-finite `from`/`to`, blank `stationId`, unknown `entityType`, unknown/empty `types` (or empty list entries), negative `limit`. Non-numeric `from`/`to`/`limit` keep `400 BAD_REQUEST`. Check order: unknown run (`404 RUN_NOT_FOUND`) → not completed (`409 RUN_NOT_COMPLETED`) → filter validity (`400`) → seed membership (`404 RUN_SEED_NOT_FOUND`).
- **gzip**: when the request carries `Accept-Encoding: gzip` (or `x-gzip`, or `*`; `gzip;q=0` disables compression even with `*`) the response carries `Content-Encoding: gzip` and `Vary: Accept-Encoding` with a gzip-compressed NDJSON body (`Content-Type` stays `application/x-ndjson;charset=UTF-8`). It works for the whole log, filtered logs and empty logs alike; without the header the body is uncompressed. Example: `curl --compressed -H "Accept-Encoding: gzip" ".../events?seed=1&from=0&to=600&stationId=st_10&types=machine.state&limit=20"`.

#### OpenAPI documentation

- Generated by `springdoc-openapi-starter-webmvc-ui` **2.6.0** (compatible with Spring Boot 3.3.13) and configured in `application.yml` (`springdoc.api-docs.path=/v3/api-docs`, `springdoc.swagger-ui.path=/swagger-ui.html`, `springdoc.packages-to-scan=com.virtualpath.sim.api`).
- `GET /v3/api-docs` returns the OpenAPI 3 JSON document: `info.title` = `virtual-path-sim`, `info.version` = `0.1.0`, and `paths` lists every `/api/v1` endpoint (`/scenarios`, `/scenarios/{scenarioId}`, `/scenarios/{scenarioId}/validate`, `/validate`, `/sim-runs`, `/sim-runs/{runId}`, `/sim-runs/{runId}/events`, `/comparisons`, `/scenarios/{scenarioId}/snapshots`, `/scenarios/{scenarioId}/snapshots/{snapshotId}`, `/plc/scenarios/run`, `/plc/examples`, `/plc/examples/{exampleId}`, `/health`, `/meta`), including the event filter query parameters and the `async` flag (query parameter and `SimRunRequest.async`).
- `GET /swagger-ui.html` redirects to `/swagger-ui/index.html` (Swagger UI, configuration at `/v3/api-docs/swagger-config`).
- `/actuator/health` and `/api/v1/health` remain available unchanged; actuator endpoints are not part of the generated API document.

#### Comparisons

`POST /api/v1/comparisons` body: `{ "runIds": ["runA", "runB", ...] }` (at least two **distinct** run ids; the first run is the baseline).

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

- `runs[]`: per-run aggregate KPIs in request order.
- `kpis[]`: one row per scalar aggregate KPI in fixed order: `throughputUnits`, `leadTimeAvgSec`, `leadTimeP95Sec`, `onTimeRate`, `ordersCompleted`, `ordersOnTime`, `scrapUnits`, `averageUtilization`, `maximumUtilization`. Cells follow request order; `absoluteDelta = value − baseline`; `percentageDelta = absoluteDelta / baseline × 100`. The baseline cell carries delta 0 and percentage 0; when `baseline == 0` the `percentageDelta` of non-baseline cells is omitted (undefined).
- `stations[]`: per-station utilization table; rows are the union of station ids of all runs, sorted ascending. Each row has `baseline` (omitted when the baseline run has no such station) and one cell per run with `utilization`, `absoluteDelta`, `percentageDelta` (0 for the baseline cell; deltas omitted when either value or the baseline is missing, percentage omitted when the baseline is 0). Because the JSON mapper omits nulls, a cell for a station missing in a run only contains `runId`.
- Identical requests always produce identical bodies.

#### Snapshots

`POST /api/v1/scenarios/{scenarioId}/snapshots` body:

```json
{ "label": "baseline v1", "note": "optional note", "runIds": ["runA", "runB"] }
```

- `label` (required, 1–200 chars), `note` (optional, ≤ 4000 chars), `runIds` (optional; de-duplicated in request order; each run must exist and belong to the same scenario, otherwise `404 RUN_NOT_FOUND` / `400 INVALID_SNAPSHOT_REQUEST`).
- Response `201` (`SnapshotRecord`): `snapshotId` (`snp_<16 hex>`), `scenarioId`, `label`, `note`, `createdAt` (UTC ISO-8601 `yyyy-MM-dd'T'HH:mm:ss.SSS'Z'`), `contentHash`, `runIds`, `runKpis` (`[{ runId, scenarioId, seeds, aggregate }]`), and `scenario` — a deep copy of the scenario document as it was at creation time.
- `contentHash` = lowercase hex SHA-256 of the compact JSON serialization of the `scenario` document (the same text returned by `GET /api/v1/scenarios/{scenarioId}`).
- Snapshots are immutable: later `PUT /scenarios/{scenarioId}` updates never change an existing snapshot; a new snapshot of the edited scenario gets a new hash. There is no update or delete endpoint.
- `GET /scenarios/{scenarioId}/snapshots` returns full snapshot records newest first (`createdAt` descending, then `snapshotId` descending).

#### Validation semantics

- `POST`/`PUT /scenarios` enforce the **schema-level** Scenario v1 rules (JSON shape, required fields, patterns, ranges, unknown properties) and return `400` on violations.
- Rule validation (`POST /scenarios/{id}/validate`, `POST /validate`) runs on schema-valid scenarios and reports **semantic** violations in the `200` `ValidationResult` (`valid: false`). Semantically invalid scenarios can be stored and validated afterwards; `POST /sim-runs` refuses to simulate them (`422`).
- `400` error bodies with `"error": "VALIDATION_FAILED"` carry a sorted `details` array such as `"zones[0].lines[0].stations[0].footprint.size[1]: must be greater than 0"`; `"error": "MALFORMED_JSON"` covers malformed JSON, unknown properties (with parent path), unknown/missing `dist`, wrong value types and invalid enum values.

#### Error body

All errors share one JSON shape (optional fields are omitted when absent):

```json
{ "error": "SCENARIO_NOT_FOUND", "message": "Scenario 'scn_x' was not found.", "details": ["optional list"], "validation": { "schemaVersion": "1.0", "valid": false, "violations": [], "summary": {} } }
```

`validation` (a full `ValidationResult` v1) is only present for `422 SCENARIO_INVALID`.

| HTTP status | `error` | When |
| --- | --- | --- |
| 400 | `VALIDATION_FAILED` | Bean Validation rejected the request payload (scenario, run request, comparison or snapshot) |
| 400 | `MALFORMED_JSON` | Body missing/malformed, unknown property, unknown/missing `dist`, wrong value type or invalid enum |
| 400 | `BAD_REQUEST` | Request parameter could not be converted (e.g. non-numeric `seed`, `from`, `to` or `limit`) |
| 400 | `INVALID_EVENT_FILTER` | Event stream filter parameter is semantically invalid: `from > to`, non-finite `from`/`to`, blank `stationId`, unknown `entityType`, unknown/empty `types`, negative `limit` |
| 400 | `SCENARIO_ID_MISMATCH` | `PUT /scenarios` body `scenarioId` differs from the path |
| 400 | `INVALID_RUN_REQUEST` | `POST /sim-runs` with duplicate seeds (sync or async) |
| 400 | `INVALID_COMPARISON_REQUEST` | `POST /comparisons` with duplicate run ids |
| 400 | `INVALID_SNAPSHOT_REQUEST` | Snapshot references a run of another scenario |
| 404 | `SCENARIO_NOT_FOUND` | Scenario id not stored |
| 404 | `RUN_NOT_FOUND` | Run id not stored (run record, events, comparison, snapshot) |
| 404 | `RUN_SEED_NOT_FOUND` | Run has no event log for the requested seed |
| 404 | `SNAPSHOT_NOT_FOUND` | Snapshot id not stored for the scenario |
| 404 | `NOT_FOUND` | Unknown endpoint |
| 405 | `METHOD_NOT_ALLOWED` | Method not supported on the path |
| 409 | `SCENARIO_ALREADY_EXISTS` | `POST /scenarios` with an existing `scenarioId` |
| 409 | `RUN_NOT_COMPLETED` | `GET /sim-runs/{runId}/events` for a run whose status is `QUEUED`, `RUNNING` or `FAILED` (event logs exist only for `COMPLETED` runs) |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Request `Content-Type` is not JSON |
| 422 | `SCENARIO_INVALID` | `POST /sim-runs` on a scenario with error-severity rule violations; `details` lists `CODE: message` and `validation` embeds the full `ValidationResult` |
| 500 | `SCENARIO_STORAGE_ERROR` / `RUN_STORAGE_ERROR` / `SNAPSHOT_STORAGE_ERROR` / `INTERNAL_ERROR` | Storage failure or unexpected error (including a synchronous run whose simulation fails) |
| 503 | `RUN_QUEUE_FULL` | Async `POST /sim-runs` rejected because the bounded executor queue is full; the rejected run is recorded as `FAILED` with the rejection reason |

#### Storage layout

All directories are ignored by git (`data/`), created on first write and reloaded on startup; unreadable or mismatching files are skipped with a warning.

| Data | Property / env | Default | Layout |
| --- | --- | --- | --- |
| Scenarios | `sim.storage.scenario-dir` / `SIM_SCENARIO_DIR` | `./data/scenarios` | `<dir>/<scenarioId>.json` (pretty-printed, atomic write) |
| Runs | `sim.storage.run-dir` / `SIM_RUN_DIR` | `./data/runs` | `<dir>/<runId>/run.json` (metadata incl. `status`/`error`, per-seed KPIs, aggregate, event refs) and `<dir>/<runId>/events-<seed>.ndjson` (written when the run completes) |
| Snapshots | `sim.storage.snapshot-dir` / `SIM_SNAPSHOT_DIR` | `./data/snapshots` | `<dir>/<scenarioId>/<snapshotId>.json` (created once, never modified) |

Other runtime settings (`application.yml`, overridable by environment variable or test properties):

| Setting | Property / env | Default | Meaning |
| --- | --- | --- | --- |
| OpenAPI JSON | `springdoc.api-docs.path` | `/v3/api-docs` | OpenAPI 3 document path |
| Swagger UI | `springdoc.swagger-ui.path` | `/swagger-ui.html` | Swagger UI entry point (redirects to `/swagger-ui/index.html`) |
| Documented packages | `springdoc.packages-to-scan` | `com.virtualpath.sim.api` | Controllers included in `/v3/api-docs` |
| Async core threads | `sim.async.core-pool-size` / `SIM_ASYNC_CORE_POOL_SIZE` | `1` | Core worker threads of the async run executor |
| Async max threads | `sim.async.max-pool-size` / `SIM_ASYNC_MAX_POOL_SIZE` | `2` | Maximum worker threads of the async run executor |
| Async queue capacity | `sim.async.queue-capacity` / `SIM_ASYNC_QUEUE_CAPACITY` | `4` | Bounded queue; when full and all workers are busy, async submissions get `503 RUN_QUEUE_FULL` |
| Async shutdown wait | `sim.async.await-termination-seconds` / `SIM_ASYNC_AWAIT_TERMINATION_SECONDS` | `30` | Grace period for running/queued async runs during `@PreDestroy` shutdown |

Strict JSON binding: unknown properties are rejected (`spring.jackson.deserialization.fail-on-unknown-properties: true`), floats are rejected for integer fields (`accept-float-as-int: false`), optional fields with schema defaults (`rotY`, `scale`, `clearance`, `releaseAt`, `priority`, connection `type`/`travelTime`, `warmup`, `detail`) are normalised on deserialization and serialized explicitly; absent optional fields stay absent (`non_null` inclusion).

---

## Repository layout

```text
virtual-path-sim/
├── contracts/
│   ├── schemas/            # 5 JSON Schemas (Draft 2020-12, including plc-scenario.v1)
│   ├── examples/           # 3 sample scenarios + 4 PLC scenarios (2 closed-loop) + event log + validation results + feasibility report
│   └── tests/              # pytest contract tests (72)
├── src/
│   ├── main/java/com/virtualpath/sim/
│   │   ├── SimApplication.java
│   │   ├── api/            # System, Scenario, SimRun, Comparison, Snapshot, PlcScenario controllers; OpenApiConfig; ApiError; ApiExceptionHandler
│   │   ├── common/         # UtcClock (yyyy-MM-dd'T'HH:mm:ss.SSS'Z')
│   │   ├── des/            # DesKernel, DeterministicRng, DistributionSampler, SimEvent, SimEventJson, SimKpi, StationKpi, BottleneckRank, SimulationResult
│   │   ├── plc/            # PlcScenario/PlcProgram/PlcRung/PlcCondition/PlcOutput/PlcEvent, PlcPlant/PlcDevice, PlcAddress, PlcMemory, PlcValidator, PlcRunner, PlcPlantEngine (CYLINDER/VISION_STATION/CONVEYOR + KPIs), PlcExamples, PlcScenarioService, PlcRunResult/PlcPlantStats/PlcKpis/trace records and exceptions
│   │   ├── run/            # SimRunService, RunSimulator/DesRunSimulator, AsyncRunService, AsyncRunExecutor, EventLogFilter, EventLogStreamer, ComparisonService, FileRunStore, KpiAggregator, run/comparison records, exceptions
│   │   ├── scenario/       # Scenario v1 records + distributions, ScenarioStore, FileScenarioStore, exceptions
│   │   ├── snapshot/       # SnapshotService, FileSnapshotStore, SnapshotRecord, exceptions
│   │   └── validation/     # ScenarioValidator (17 rules), Obb (SAT geometry), ValidationResult, Violation, Severity, summary
│   ├── main/resources/     # application.yml, plc/examples/*.json (6 built-in PLC scenarios, including 2 closed-loop plant examples)
│   └── test/java/com/virtualpath/sim/
│       ├── api/            # SystemControllerTest, ScenarioControllerTest, SimRunControllerTest, SnapshotControllerTest, SimRunEventsStreamTest, AsyncRunControllerTest, PlcScenarioControllerTest, OpenApiDocsTest
│       ├── des/            # DeterministicRngTest, DesKernelTest, EventLogContractTest, DesPerformanceTest
│       ├── plc/            # PlcAddressTest, PlcMemoryTest, PlcValidatorTest, PlcRunnerTest, PlcPlantTest, PlcExamplesTest
│       ├── run/            # FileRunStoreTest, FileRunStoreAsyncTest, KpiAggregatorTest, ComparisonServiceTest, EventLogFilterTest
│       ├── scenario/       # ScenarioJsonTest, FileScenarioStoreTest
│       ├── snapshot/       # FileSnapshotStoreTest
│       ├── validation/     # ScenarioValidatorTest (all 17 rules), ObbTest
│       └── support/        # ScenarioTestFiles (example loader / JSON mutators), TestScenarios (programmatic builder), PlcTestExamples
├── .github/workflows/ci.yml
├── pom.xml
└── README.md / README.zh-CN.md
```

## Roadmap

The overall development plan (M0–M8, schedule, acceptance criteria) lives at [`../DEVELOPMENT_PLAN.md`](../DEVELOPMENT_PLAN.md).

- **M0 (done)**: contracts v1 + example fixtures + service skeleton + CI
- **M2 (done)**: scenario store, 17-rule validation engine, DES kernel, KPIs + NDJSON event log, runs / events / comparisons / snapshots API — nothing left in M2
- **PLC scenario simulator (done)**: millisecond scan-cycle ladder logic + timed I/O/DB stimuli + change trace, **closed-loop plant model (cylinder / vision station / conveyor) + KPIs**, 6 built-in examples (including the Vision recipe handshake, open-loop and closed-loop cylinder -> vision -> sort cells, and closed-loop conveyor counting) and the PlcScenario v1 contract — headless, deterministic, no hardware
- **M3–M8**: other repositories / later milestones (Core scene generation & playback, MES AI workbench, PLC bindings, real-time sync, Vision quality gates)

## License

[MIT](LICENSE)
