import copy
import json
from pathlib import Path

import pytest
from jsonschema import Draft202012Validator, FormatChecker
from referencing import Registry, Resource
from referencing.jsonschema import DRAFT202012

ROOT = Path(__file__).resolve().parents[1]
SCHEMA_DIR = ROOT / "schemas"
EXAMPLE_DIR = ROOT / "examples"

SCHEMA_ID_BASE = "https://virtual-path.github.io/virtual-path-sim/contracts/schemas/"
SCHEMA_FILES = [
    "scenario.v1.schema.json",
    "sim-event.v1.schema.json",
    "validation-result.v1.schema.json",
    "feasibility-report.v1.schema.json",
    "plc-scenario.v1.schema.json",
]
PLC_SCENARIO_EXAMPLES = [
    "plc-scenario-cylinder-sort.json",
    "plc-scenario-vision-handshake.json",
    "plc-scenario-closed-loop-cylinder-sort.json",
    "plc-scenario-closed-loop-conveyor-count.json",
]
SCENARIO_EXAMPLES = [
    "scenario-inspection-line.json",
    "scenario-palletizing.json",
    "scenario-machining.json",
]


def load_json(path: Path):
    with path.open(encoding="utf-8") as handle:
        return json.load(handle)


def load_schemas():
    return {name: load_json(SCHEMA_DIR / name) for name in SCHEMA_FILES}


def build_validators():
    schemas = load_schemas()
    registry = Registry().with_resources(
        [
            (schema["$id"], Resource.from_contents(schema, default_specification=DRAFT202012))
            for schema in schemas.values()
        ]
    )
    return {
        name: Draft202012Validator(schema, registry=registry, format_checker=FormatChecker())
        for name, schema in schemas.items()
    }


def _set(target, path, value):
    node = target
    for key in path[:-1]:
        node = node[key]
    node[path[-1]] = value


def _delete(target, path):
    node = target
    for key in path[:-1]:
        node = node[key]
    del node[path[-1]]


@pytest.fixture(scope="module")
def validators():
    return build_validators()


def test_schemas_are_valid_draft_2020_12():
    for name, schema in load_schemas().items():
        Draft202012Validator.check_schema(schema)
        assert schema["$schema"] == "https://json-schema.org/draft/2020-12/schema"
        assert schema["$id"] == f"{SCHEMA_ID_BASE}{name}"


@pytest.mark.parametrize("name", SCENARIO_EXAMPLES)
def test_scenario_examples_are_valid(validators, name):
    validators["scenario.v1.schema.json"].validate(load_json(EXAMPLE_DIR / name))


@pytest.mark.parametrize("name", SCENARIO_EXAMPLES)
def test_scenario_examples_reference_existing_entities(name):
    scenario = load_json(EXAMPLE_DIR / name)
    station_ids = [
        station["id"]
        for zone in scenario["zones"]
        for line in zone["lines"]
        for station in line["stations"]
    ]
    assert len(station_ids) == len(set(station_ids)), f"{name}: duplicate station ids"
    stations = set(station_ids)
    products = {product["id"] for product in scenario["products"]}

    for product in scenario["products"]:
        for station_id in product["route"]:
            assert station_id in stations, (
                f"{name}: product {product['id']} route references unknown station {station_id}"
            )
        assert len(product["route"]) == len(set(product["route"])), (
            f"{name}: product {product['id']} route visits a station more than once"
        )

    for connection in scenario.get("connections", []):
        assert connection["from"] in stations, f"{name}: unknown connection source {connection['from']}"
        assert connection["to"] in stations, f"{name}: unknown connection target {connection['to']}"

    for order in scenario["orders"]:
        assert order["productId"] in products, (
            f"{name}: order {order['id']} references unknown product {order['productId']}"
        )

    order_ids = [order["id"] for order in scenario["orders"]]
    assert len(order_ids) == len(set(order_ids)), f"{name}: duplicate order ids"


def test_scenario_examples_have_sequential_aisles_within_limits():
    for name in SCENARIO_EXAMPLES:
        scenario = load_json(EXAMPLE_DIR / name)
        for aisle in scenario.get("aisles", []):
            if "minWidth" in aisle:
                assert aisle["width"] >= aisle["minWidth"], (
                    f"{name}: aisle {aisle['id']} width {aisle['width']} is below minWidth {aisle['minWidth']}"
                )


def test_sim_event_log_example_is_valid(validators):
    raw = (EXAMPLE_DIR / "sim-events.ndjson").read_text(encoding="utf-8")
    events = [json.loads(line) for line in raw.splitlines() if line.strip()]
    assert events, "sim-events.ndjson must contain at least one event"

    times = [event["t"] for event in events]
    assert times == sorted(times), "simulation event timestamps must be non-decreasing"

    validator = validators["sim-event.v1.schema.json"]
    for event in events:
        validator.validate(event)


@pytest.mark.parametrize("name", ["validation-result.json", "validation-result-valid.json"])
def test_validation_result_examples_are_valid(validators, name):
    validators["validation-result.v1.schema.json"].validate(load_json(EXAMPLE_DIR / name))


def test_validation_result_allows_warnings_when_valid(validators):
    result = {
        "schemaVersion": "1.0",
        "valid": True,
        "violations": [
            {"code": "CAPACITY_TIGHT", "severity": "warning", "message": "Utilization above 90%."}
        ],
    }
    validators["validation-result.v1.schema.json"].validate(result)


def test_feasibility_report_example_is_valid(validators):
    validators["feasibility-report.v1.schema.json"].validate(
        load_json(EXAMPLE_DIR / "feasibility-report.json")
    )


SCENARIO_INVALID_CASES = [
    pytest.param(lambda s: _delete(s, ["units"]), id="missing-units"),
    pytest.param(lambda s: _set(s, ["units", "length"], "m"), id="wrong-length-unit"),
    pytest.param(lambda s: _set(s, ["units", "upAxis"], "Z"), id="wrong-up-axis"),
    pytest.param(lambda s: s.__setitem__("extra", True), id="unknown-top-level-field"),
    pytest.param(lambda s: _set(s, ["scenarioId"], "bad id!"), id="bad-scenario-id"),
    pytest.param(
        lambda s: _set(s, ["zones", 0, "lines", 0, "stations", 0, "modelId"], "eq.bad@1.2"),
        id="bad-model-id",
    ),
    pytest.param(
        lambda s: _set(
            s,
            ["zones", 0, "lines", 0, "stations", 0, "process", "cycleTime"],
            {"dist": "constant"},
        ),
        id="cycle-time-missing-value",
    ),
    pytest.param(
        lambda s: _set(
            s,
            ["zones", 0, "lines", 0, "stations", 0, "process", "cycleTime"],
            {"dist": "constant", "value": 8, "mode": 2},
        ),
        id="cycle-time-extra-field",
    ),
    pytest.param(
        lambda s: _set(
            s,
            ["zones", 0, "lines", 0, "stations", 0, "process", "cycleTime"],
            {"dist": "triangular", "min": 10, "mode": 15, "max": 30, "value": 1},
        ),
        id="cycle-time-extra-field",
    ),
    pytest.param(lambda s: _set(s, ["simulation", "seeds"], []), id="empty-seeds"),
    pytest.param(lambda s: _set(s, ["orders", 0, "qty"], 0), id="zero-quantity-order"),
    pytest.param(
        lambda s: _set(
            s, ["zones", 0, "lines", 0, "stations", 0, "process", "scrapRate"], 1.5
        ),
        id="scrap-rate-above-one",
    ),
    pytest.param(
        lambda s: _set(s, ["zones", 0, "lines", 0, "stations", 0, "footprint", "size"], [3000, -900]),
        id="negative-footprint",
    ),
]


@pytest.mark.parametrize("mutate", SCENARIO_INVALID_CASES)
def test_scenario_rejects_invalid_mutations(validators, mutate):
    scenario = load_json(EXAMPLE_DIR / "scenario-inspection-line.json")
    mutate(scenario)
    errors = list(validators["scenario.v1.schema.json"].iter_errors(scenario))
    assert errors, "expected a schema violation"


EVENT_INVALID_CASES = [
    pytest.param(
        {"t": 1, "type": "job.explode", "entityId": "job_1", "entityType": "job"},
        id="unknown-type",
    ),
    pytest.param(
        {"t": 1, "type": "machine.state", "entityId": "st_10", "entityType": "machine"},
        id="machine-state-without-state",
    ),
    pytest.param(
        {"t": 1, "type": "order.done", "entityId": "wo_1", "entityType": "order"},
        id="order-done-without-order-id",
    ),
    pytest.param(
        {"t": -1, "type": "job.arrive", "entityId": "job_1", "entityType": "job"},
        id="negative-time",
    ),
    pytest.param(
        {"t": 1, "type": "job.arrive", "entityId": "job_1", "entityType": "job", "unexpected": True},
        id="unknown-field",
    ),
    pytest.param(
        {"t": 1, "type": "machine.state", "entityId": "st_10", "entityType": "machine", "state": "flying"},
        id="unknown-state",
    ),
]


@pytest.mark.parametrize("event", EVENT_INVALID_CASES)
def test_sim_event_rejects_invalid_mutations(validators, event):
    errors = list(validators["sim-event.v1.schema.json"].iter_errors(event))
    assert errors, "expected a schema violation"


VALIDATION_INVALID_CASES = [
    pytest.param(
        {
            "schemaVersion": "1.0",
            "valid": True,
            "violations": [{"code": "ANY_RULE", "severity": "error", "message": "boom"}],
        },
        id="valid-true-with-error",
    ),
    pytest.param(
        {
            "schemaVersion": "1.0",
            "valid": False,
            "violations": [{"code": "any rule", "severity": "error", "message": "boom"}],
        },
        id="bad-code-format",
    ),
    pytest.param(
        {
            "schemaVersion": "1.0",
            "valid": False,
            "violations": [{"code": "ANY_RULE", "severity": "fatal", "message": "boom"}],
        },
        id="bad-severity",
    ),
    pytest.param(
        {
            "schemaVersion": "1.0",
            "valid": False,
            "violations": [{"code": "ANY_RULE", "severity": "error"}],
        },
        id="missing-message",
    ),
    pytest.param({"schemaVersion": "1.0", "valid": True}, id="missing-violations"),
]


@pytest.mark.parametrize("result", VALIDATION_INVALID_CASES)
def test_validation_result_rejects_invalid_mutations(validators, result):
    errors = list(validators["validation-result.v1.schema.json"].iter_errors(result))
    assert errors, "expected a schema violation"


FEASIBILITY_INVALID_CASES = [
    pytest.param(lambda r: r.__setitem__("detectionRate", 1.2), id="detection-rate-out-of-range"),
    pytest.param(lambda r: r.__setitem__("falsePositiveRate", -0.1), id="false-positive-negative"),
    pytest.param(lambda r: r.pop("algorithmProfile"), id="missing-algorithm-profile"),
    pytest.param(
        lambda r: r.__setitem__("generatedAt", "2026-12-25 08:00:00"), id="invalid-timestamp"
    ),
    pytest.param(
        lambda r: r["defectTypeBreakdown"][0].__setitem__("detected", 99.5),
        id="fractional-detected-count",
    ),
    pytest.param(
        lambda r: r.__setitem__("sampleCount", -1),
        id="negative-sample-count",
    ),
]


@pytest.mark.parametrize("mutate", FEASIBILITY_INVALID_CASES)
def test_feasibility_report_rejects_invalid_mutations(validators, mutate):
    report = copy.deepcopy(load_json(EXAMPLE_DIR / "feasibility-report.json"))
    mutate(report)
    errors = list(validators["feasibility-report.v1.schema.json"].iter_errors(report))
    assert errors, "expected a schema violation"


@pytest.mark.parametrize("name", PLC_SCENARIO_EXAMPLES)
def test_plc_scenario_examples_are_valid(validators, name):
    validators["plc-scenario.v1.schema.json"].validate(load_json(EXAMPLE_DIR / name))


PLC_SCENARIO_INVALID_CASES = [
    pytest.param(lambda s: s.__setitem__("extra", True), id="unknown-top-level-field"),
    pytest.param(lambda s: s.pop("program"), id="missing-program"),
    pytest.param(lambda s: s["program"].__setitem__("rungs", []), id="empty-rungs"),
    pytest.param(
        lambda s: s["program"]["rungs"][0]["output"].__setitem__("kind", "LATCH"),
        id="unknown-output-kind",
    ),
    pytest.param(lambda s: s["program"]["rungs"][0].__setitem__("conditions", []), id="empty-conditions"),
    pytest.param(
        lambda s: s["program"]["rungs"][0]["conditions"][0].__setitem__("address", "Q0.8"),
        id="bad-bit-number",
    ),
    pytest.param(
        lambda s: _set(s, ["events", 0], {"atMs": 0, "kind": "SET_BIT", "address": "Q0.0"}),
        id="stimulus-writes-output",
    ),
    pytest.param(
        lambda s: _set(s, ["events", 0], {"atMs": 0, "kind": "PULSE_BIT", "address": "I0.0"}),
        id="pulse-missing-duration",
    ),
    pytest.param(
        lambda s: _set(
            s, ["events", 0], {"atMs": 0, "kind": "WRITE_VALUE", "address": "DB1.DBW0", "value": 4294967296}
        ),
        id="value-too-large",
    ),
    pytest.param(
        lambda s: _set(s, ["events", 0], {"atMs": 0, "kind": "WRITE_VALUE", "address": "I0.0", "value": 1}),
        id="write-non-db-address",
    ),
    pytest.param(lambda s: _set(s, ["durationMs"], 0), id="zero-duration"),
    pytest.param(lambda s: _set(s, ["scanCycleMs"], 60001), id="scan-cycle-too-large"),
    pytest.param(lambda s: _set(s, ["schemaVersion"], "2.0"), id="wrong-schema-version"),
]


@pytest.mark.parametrize("mutate", PLC_SCENARIO_INVALID_CASES)
def test_plc_scenario_rejects_invalid_mutations(validators, mutate):
    scenario = copy.deepcopy(load_json(EXAMPLE_DIR / "plc-scenario-cylinder-sort.json"))
    mutate(scenario)
    errors = list(validators["plc-scenario.v1.schema.json"].iter_errors(scenario))
    assert errors, "expected a schema violation"


def test_plc_scenario_condition_requires_op_and_value_for_numeric_addresses():
    validator = build_validators()["plc-scenario.v1.schema.json"]
    scenario = load_json(EXAMPLE_DIR / "plc-scenario-vision-handshake.json")
    conditions = scenario["program"]["rungs"][0]["conditions"]

    conditions[0] = {"address": "DB1.DBW0"}
    assert list(validator.iter_errors(scenario)), "numeric contact without op/value must fail"

    conditions[0] = {"address": "DB1.DBW0", "op": "!=", "value": 0}
    assert not list(validator.iter_errors(scenario))

    conditions[0] = {"address": "I0.0", "op": "==", "value": 1}
    assert list(validator.iter_errors(scenario)), "bit contact with op/value must fail"


def test_plc_scenario_outputs_are_kind_specific():
    validator = build_validators()["plc-scenario.v1.schema.json"]
    scenario = load_json(EXAMPLE_DIR / "plc-scenario-vision-handshake.json")
    rung = scenario["program"]["rungs"][0]
    original = copy.deepcopy(rung["output"])

    rung["output"] = {"kind": "TON", "address": "Q0.0"}  # missing name and presetMs
    assert list(validator.iter_errors(scenario))

    rung["output"] = {"kind": "COIL", "address": "I0.0"}  # input is read-only
    assert list(validator.iter_errors(scenario))

    rung["output"] = {"kind": "CTU", "name": "C1", "preset": 0, "address": "Q0.0"}  # preset < 1
    assert list(validator.iter_errors(scenario))

    rung["output"] = original
    assert not list(validator.iter_errors(scenario))


def test_plc_scenario_conveyor_device_schema():
    validator = build_validators()["plc-scenario.v1.schema.json"]
    scenario = load_json(EXAMPLE_DIR / "plc-scenario-closed-loop-conveyor-count.json")
    device = scenario["plant"]["devices"][0]
    assert device["kind"] == "CONVEYOR"
    assert not list(validator.iter_errors(scenario))

    scenario["plant"]["devices"][0] = {**device, "presentMs": 500}
    # Schema cannot compare fields; the service validator rejects presentMs > spacingMs.
    assert not list(validator.iter_errors(scenario))

    scenario["plant"]["devices"][0] = {**device, "inspectionMs": 10}
    assert list(validator.iter_errors(scenario)), "CONVEYOR must not accept VISION_STATION fields"

    scenario["plant"]["devices"][0] = {**device, "spacingMs": 0}
    assert list(validator.iter_errors(scenario)), "spacingMs must be >= 1"


PLC_PLANT_INVALID_CASES = [
    pytest.param(lambda s: s["plant"].pop("devices"), id="plant-missing-devices"),
    pytest.param(lambda s: _set(s, ["plant", "devices"], []), id="plant-empty-devices"),
    pytest.param(lambda s: _set(s, ["plant", "devices", 0, "kind"], "ROBOT"), id="unknown-device-kind"),
    pytest.param(
        lambda s: _set(s, ["plant", "devices", 0, "triggerOutput"], "Q0.9"), id="cylinder-with-vision-field"
    ),
    pytest.param(
        lambda s: _set(s, ["plant", "devices", 1, "passProbability"], 1.5), id="pass-probability-too-high"
    ),
    pytest.param(
        lambda s: _set(s, ["plant", "devices", 0, "extendOutput"], "I0.0"), id="plant-reads-input-bit"
    ),
    pytest.param(
        lambda s: _set(s, ["plant", "devices", 1, "passBit"], "Q0.0"), id="plant-writes-output-bit"
    ),
    pytest.param(lambda s: _set(s, ["plant", "seed"], -1), id="negative-plant-seed"),
    pytest.param(lambda s: _set(s, ["plant", "devices", 0], {"id": "cyl1", "kind": "CYLINDER"}), id="cylinder-missing-fields"),
]


@pytest.mark.parametrize("mutate", PLC_PLANT_INVALID_CASES)
def test_plc_closed_loop_scenario_rejects_invalid_plants(validators, mutate):
    scenario = copy.deepcopy(load_json(EXAMPLE_DIR / "plc-scenario-closed-loop-cylinder-sort.json"))
    mutate(scenario)
    errors = list(validators["plc-scenario.v1.schema.json"].iter_errors(scenario))
    assert errors, "expected a schema violation"
