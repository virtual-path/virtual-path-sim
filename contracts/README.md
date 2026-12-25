# Virtual Path Sim Contracts

This directory is the **single source of truth** for the JSON Schemas, example fixtures and contract tests of the "simulation & validation" boundary of the Virtual Path suite. `virtual-path-core`, `virtual-path-vision` and `virtual-path-mes` copy the relevant schemas and fixtures into their own contract tests (following the pytest approach in MES `contracts/tests`) so CI can detect drift.

## Layout

| Path | Description |
| --- | --- |
| `schemas/scenario.v1.schema.json` | Scenario v1: whole-plant scenario (Draft 2020-12) |
| `schemas/sim-event.v1.schema.json` | SimEvent v1: one line of an NDJSON simulation event log |
| `schemas/validation-result.v1.schema.json` | ValidationResult v1: deterministic rule validation result |
| `schemas/feasibility-report.v1.schema.json` | FeasibilityReport v1: Vision quality feasibility report |
| `examples/scenario-inspection-line.json` | Sample scenario: inspection line (single product, single shift, triangular/normal distributions) |
| `examples/scenario-palletizing.json` | Sample scenario: palletizing cell (AGV connection) |
| `examples/scenario-machining.json` | Sample scenario: machining line (multi-product, multi-shift, setup, MTBF/MTTR, scrap) |
| `examples/sim-events.ndjson` | Sample event log (13 lines covering every event type and machine state) |
| `examples/validation-result.json` | Invalid scenario result sample (2 errors + 1 warning) |
| `examples/validation-result-valid.json` | Valid scenario result sample |
| `examples/feasibility-report.json` | Feasibility report sample |
| `tests/test_contracts.py` | Schema validation and positive/negative contract tests |

## Conventions

- **Units**: millimetres (`mm`), seconds (`s`), right-handed **Y-up** (glTF / Core / Three.js compatible). CAD Z-up and metres are converted at the import layer.
- **IDs**: `^[A-Za-z][A-Za-z0-9_.-]*$`, max 128 chars; `scenarioId` starts with `scn_`; `modelId` is `eq.<name>` or versioned `eq.<name>@<major>.<minor>.<patch>`.
- **Coordinates**: `transform.pos = [x, y, z]`, `y` is the equipment base elevation; `rotY` is rotation around +Y in degrees (counter-clockwise seen from above), default 0; `scale` defaults to 1.
- **footprint**: `size = [width(X), depth(Z)]` before `rotY` is applied; `clearance` is the minimum free gap required around the footprint.
- **Time**: all values are simulation seconds; `horizon` is the run length; `shifts[].start/end` and `breaks[].start/end` must lie within `[0, horizon]` (semantic checks enforced by the sim rule engine, as JSON Schema cannot compare fields).
- **Strict mode**: every object sets `additionalProperties: false`; typos and unknown fields fail validation. Extensions require a version bump.

## Scenario v1 highlights

| Field | Required | Description |
| --- | --- | --- |
| `schemaVersion` | yes | Constant `"1.0"` |
| `scenarioId` / `name` | yes | Scenario id (`scn_*`) and display name |
| `units` | yes | Constant `{ "length": "mm", "time": "s", "upAxis": "Y" }` |
| `zones[].lines[].stations[]` | yes | Hierarchy: zone → line → station (equipment instance) |
| `stations[].modelId` | yes | Equipment library identifier (resolved to glTF by Core) |
| `stations[].transform` / `footprint` | yes | Layout placement and footprint (rule validation, scene generation) |
| `stations[].process.cycleTime` | yes | Processing time distribution (seconds) |
| `stations[].process.setup/mtbf/mttr/scrapRate` | no | Changeover, failures (MTBF/MTTR), scrap rate |
| `stations[].buffer.in/out.capacity` | no | Inbound/outbound buffer capacity |
| `products[]` | yes | `id`, ordered `route` (station ids), optional `bom` (material ids) |
| `orders[]` | yes (may be empty) | `id`, `productId`, `qty`, optional `releaseAt`, `dueAt`, `priority` |
| `shifts[]` | yes | Shift window `start`/`end` and optional `breaks` |
| `aisles[]` | no | Actual aisle `width` and required `minWidth` (rule `AISLE_WIDTH_BELOW_MIN`) |
| `connections[]` | no | Directed material-flow links `from → to`, `type`: `conveyor`/`agv`/`manual`/`chute`, `travelTime` seconds. When omitted, consecutive stations of each product route form implicit zero-time conveyor links |
| `simulation` | yes | `horizon`, `seeds[]` (one independent replication per seed), optional `warmup`, `detail`: `minimal`/`standard`/`full` |
| `metadata` | no | `author`, `createdAt` (UTC ISO-8601), `notes` |

### Distributions (`cycleTime`, etc.)

| `dist` | Required fields | Notes |
| --- | --- | --- |
| `constant` | `value` | Fixed value |
| `uniform` | `min`, `max` | Uniform distribution |
| `triangular` | `min`, `mode`, `max` | Triangular (`min ≤ mode ≤ max` checked by the engine) |
| `normal` | `mean`, `stdDev`, optional `min`/`max` truncation | Normal distribution |
| `lognormal` | `mu`, `sigma` | Underlying normal parameters (not the variable mean) |
| `exponential` | `mean` | Exponential distribution |
| `empirical` | `samples[]` | Uniform sampling with replacement from samples |

## SimEvent v1 (one NDJSON line)

| Field | Required | Description |
| --- | --- | --- |
| `t` | yes | Simulation seconds; **non-decreasing across the whole log** (engine guarantee, asserted for the sample log in contract tests) |
| `type` | yes | `job.arrive`, `job.start`, `job.finish`, `machine.state`, `buffer.push`, `buffer.pop`, `order.done`, `shift.change` |
| `entityId` / `entityType` | yes | Event subject; `entityType`: `job`/`machine`/`buffer`/`order`/`shift` |
| `state` | required for `machine.state` | `idle` / `setup` / `processing` / `blocked` / `starved` / `down` |
| `orderId` | required for `order.done` | Work order id |
| `productId` / `stationId` | no | Convenience filters for playback |
| `data` | no | Free-form payload (for example `qty`, `reason`, `duration`) |

## ValidationResult v1

- Required: `schemaVersion`, `valid`, `violations[]` (may be empty); optional `scenarioId`, `summary`.
- Violation: `code` (UPPER_SNAKE_CASE such as `LAYOUT_FOOTPRINT_OVERLAP`, `AISLE_WIDTH_BELOW_MIN`, `ROUTE_UNKNOWN_STATION`, `CONNECTION_UNREACHABLE`, `EQUIPMENT_COUNT_INSUFFICIENT`, `SHIFT_OVERLAP`), `severity` (`error`/`warning`/`info`), `entityIds[]`, `message`, optional `fixHint`.
- **Consistency rule**: when `valid: true`, no violation may have `severity: "error"` (warnings and infos are allowed). Enforced by the schema with `if/then` + `not/contains`.

## FeasibilityReport v1

- Required: `schemaVersion`, `feasible`, `sampleCount`, `defectTypeBreakdown[]` (`defectType`/`total`/`detected`), `algorithmProfile`, `generatedAt` (UTC ISO-8601).
- Optional: `scenarioId`, `productId`, `detectionRate`, `falsePositiveRate` (0–1 or `null`), `minDefectSizeMm`, `cameraSpec`, `evidenceRefs[]`, `notes`.

## Versioning rules

- Adding **optional** fields or relaxing constraints keeps the same major version `schemaVersion: "1.0"`.
- Removing fields, renaming, changing types/units/enums, or making optional fields required needs a new major version (`*.v2.schema.json`, upgraded `$id`, corresponding examples, keep the previous version for at least one iteration with dual migration).
- When changing a schema, update together: `examples/`, `tests/test_contracts.py`, both READMEs, and the contract copies/tests in downstream repositories (Core / MES / Vision).

## Validation

```bash
# From the virtual-path-sim repository root
py -3 -m pip install jsonschema==4.26.0 pytest==8.3.4
py -3 -m pytest contracts/tests -q
```

Coverage: schema validity (Draft 2020-12) and `$id` stability; all examples validate; referential integrity inside sample scenarios (routes/connections/orders point to existing stations and products); non-decreasing event timestamps; negative cases for Scenario / SimEvent / ValidationResult / FeasibilityReport (missing fields, unknown fields, out-of-range values, invalid enums, `valid=true` carrying an error, and more).
