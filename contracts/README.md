# Virtual Path Sim Contracts

This directory is the **single source of truth** for the JSON Schemas, example fixtures and contract tests of the "simulation & validation" boundary of the Virtual Path suite. `virtual-path-core`, `virtual-path-vision` and `virtual-path-mes` copy the relevant schemas and fixtures into their own contract tests (following the pytest approach in MES `contracts/tests`) so CI can detect drift.

## Layout

| Path | Description |
| --- | --- |
| `schemas/scenario.v1.schema.json` | Scenario v1: whole-plant scenario (Draft 2020-12) |
| `schemas/sim-event.v1.schema.json` | SimEvent v1: one line of an NDJSON simulation event log |
| `schemas/validation-result.v1.schema.json` | ValidationResult v1: deterministic rule validation result |
| `schemas/feasibility-report.v1.schema.json` | FeasibilityReport v1: Vision quality feasibility report |
| `schemas/plc-scenario.v1.schema.json` | PlcScenario v1: PLC scan-cycle scenario (ladder logic + timed I/O/DB stimuli, Draft 2020-12) |
| `examples/scenario-inspection-line.json` | Sample scenario: inspection line (single product, single shift, triangular/normal distributions) |
| `examples/scenario-palletizing.json` | Sample scenario: palletizing cell (AGV connection) |
| `examples/scenario-machining.json` | Sample scenario: machining line (multi-product, multi-shift, setup, MTBF/MTTR, scrap) |
| `examples/sim-events.ndjson` | Sample event log (13 lines covering every event type and machine state) |
| `examples/validation-result.json` | Invalid scenario result sample (2 errors + 1 warning) |
| `examples/validation-result-valid.json` | Valid scenario result sample |
| `examples/feasibility-report.json` | Feasibility report sample |
| `examples/plc-scenario-cylinder-sort.json` | Sample PLC scenario: cylinder extend -> vision inspection -> sort |
| `examples/plc-scenario-vision-handshake.json` | Sample PLC scenario: Vision recipe handshake (DB1/DB2/M10 layout) |
| `examples/plc-scenario-closed-loop-cylinder-sort.json` | Sample PLC scenario (closed-loop): cylinder + vision station plant model sort cell |
| `examples/plc-scenario-closed-loop-conveyor-count.json` | Sample PLC scenario (closed-loop): conveyor feed + photo-eye counting + batch-full stop |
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

## PLC Scenario v1

- Required: `schemaVersion` (`"1.0"`), `name`, `durationMs` (1..3600000 ms), `program` (`id` + non-empty `rungs[]`); optional `description`, `scanCycleMs` (1..60000, default 10), `events[]` (<= 10000).
- Addresses: `DBn.DBBk` byte, `DBn.DBWk` 16-bit word (k is the word index; `DB1.DBW0..DB1.DBW15` are the Vision 16-word recipe), `DBn.DBDk` 32-bit double word (words 2k high, 2k+1 low), `DBn.DBXk.b` bit, `Mn.b` / `In.b` / `Qn.b` bits; multi-byte values are big-endian (S7 byte order).
- Conditions: bit addresses are NO/NC contacts (`normallyClosed`); numeric DB addresses require `op` (`==`, `!=`, `<`, `<=`, `>`, `>=`) and `value` (bounded by the operand width), with `normallyClosed` inverting the comparison result.
- Outputs: `COIL`/`SET`/`RESET` write a bit (`Qn.b`/`Mn.b`/`DBn.DBXk.b`; `In.b` is read-only); `TON`/`TOF` require `name` + `presetMs`; `CTU` requires `name` + `preset` (1..1000000) + optional `resetAddress`.
- Stimuli: `SET_BIT`/`CLEAR_BIT` (I/M/DBX bits), `PULSE_BIT` (+`durationMs`, pulse must finish within `durationMs`), `WRITE_VALUE` (numeric DB operand + `value`); each applies before the first scan `>= atMs`.
- Cross-field limits (event time and pulse end <= `durationMs`, at most 200000 scans, unique rung/timer/counter names, operand width bounds, and more) are enforced by the service validator and reported as `400 INVALID_PLC_SCENARIO` with `details[]`.

- Optional closed-loop `plant`: `seed` (0..2147483647, default 0) + `devices[]` (1..100). `kind` selects one of three shapes and only that kind's fields are allowed:
  - `CYLINDER`: `extendOutput` (required) / `retractOutput` (optional) read `Q/M/DBX`; `extendedInput` / `retractedInput` write `I/M/DBX`; `strokeMs` (required), `retractMs`, `strokeJitterMs` (0..60000), `initialPosition` (`RETRACTED` / `EXTENDED`).
  - `VISION_STATION`: `triggerOutput` (read), `passBit` / `ngBit` (write), `inspectionMs` (>= 0), `inspectionJitterMs`, `passProbability` (0..1).
  - `CONVEYOR`: `runOutput` (read), `partSensor` (write), `spacingMs`, `presentMs`, `offsetMs`.
  - Device read addresses must be `Q/M/DBX`, write addresses must be `I/M/DBX` and globally unique; cross-field limits (`presentMs <= spacingMs`, `offsetMs < spacingMs`, `retractOutput != extendOutput`, and more) are enforced by the service validator.
- Examples using `plant`: `examples/plc-scenario-closed-loop-cylinder-sort.json`, `examples/plc-scenario-closed-loop-conveyor-count.json`.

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

Coverage: schema validity (Draft 2020-12) and `$id` stability; all examples validate; referential integrity inside sample scenarios (routes/connections/orders point to existing stations and products); non-decreasing event timestamps; negative cases for Scenario / SimEvent / ValidationResult / FeasibilityReport / PLC Scenario (missing fields, unknown fields, out-of-range values, invalid enums, `valid=true` carrying an error, PLC outputs writing input bits, pulses without duration, PLC plant device kind/field mismatches, plant reading input bits or writing output bits, negative seeds, and more).
