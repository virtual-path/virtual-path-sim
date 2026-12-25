package com.virtualpath.sim.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.support.ScenarioTestFiles;

class ScenarioJsonTest {

    private final ObjectMapper mapper = ScenarioTestFiles.mapper();

    @Test
    void exampleScenariosDeserializeAndRoundTrip() throws Exception {
        for (String file : List.of(
                "scenario-inspection-line.json",
                "scenario-machining.json",
                "scenario-palletizing.json")) {
            ObjectNode node = ScenarioTestFiles.example(file);
            Scenario scenario = ScenarioTestFiles.toScenario(node);

            String serialized = mapper.writeValueAsString(scenario);
            Scenario roundTripped = mapper.readValue(serialized, Scenario.class);
            assertEquals(scenario, roundTripped, file + " must survive a JSON round-trip");

            JsonNode tree = mapper.readTree(serialized);
            assertNoNullValues(tree, file);
        }
    }

    @Test
    void serializedScenarioUsesContractFieldNamesAndDiscriminators() throws Exception {
        Scenario scenario = ScenarioTestFiles.toScenario(ScenarioTestFiles.example("scenario-inspection-line.json"));
        JsonNode tree = mapper.readTree(mapper.writeValueAsString(scenario));

        assertEquals("1.0", tree.get("schemaVersion").asText());
        assertEquals("scn_inspection_line", tree.get("scenarioId").asText());
        assertEquals("mm", tree.at("/units/length").asText());
        assertEquals("s", tree.at("/units/time").asText());
        assertEquals("Y", tree.at("/units/upAxis").asText());

        JsonNode stations = tree.at("/zones/0/lines/0/stations");
        assertEquals(4, stations.size());

        // Defaulted transform fields are serialized explicitly.
        assertEquals(1.0, stations.get(0).at("/transform/scale").asDouble(), 0.0);
        assertEquals(0.0, stations.get(0).at("/transform/rotY").asDouble(), 0.0);

        JsonNode triangular = stations.get(1).at("/process/cycleTime");
        assertEquals("triangular", triangular.get("dist").asText());
        assertEquals(5.0, triangular.get("min").asDouble(), 0.0);
        assertEquals(6.0, triangular.get("mode").asDouble(), 0.0);
        assertEquals(9.0, triangular.get("max").asDouble(), 0.0);
        assertFalse(triangular.has("value"));

        JsonNode normal = stations.get(3).at("/process/cycleTime");
        assertEquals("normal", normal.get("dist").asText());
        assertEquals(8.0, normal.get("min").asDouble(), 0.0);
        assertEquals(20.0, normal.get("max").asDouble(), 0.0);
    }

    static Stream<Arguments> distributions() {
        return Stream.of(
                Arguments.of("constant", "{'dist':'constant','value':8}", ConstantDistribution.class),
                Arguments.of("uniform", "{'dist':'uniform','min':2,'max':9}", UniformDistribution.class),
                Arguments.of("triangular", "{'dist':'triangular','min':5,'mode':6,'max':9}",
                        TriangularDistribution.class),
                Arguments.of("normal", "{'dist':'normal','mean':12,'stdDev':2}", NormalDistribution.class),
                Arguments.of("normal", "{'dist':'normal','mean':12,'stdDev':2,'min':8,'max':20}",
                        NormalDistribution.class),
                Arguments.of("lognormal", "{'dist':'lognormal','mu':4.1,'sigma':0.15}", LognormalDistribution.class),
                Arguments.of("exponential", "{'dist':'exponential','mean':3}", ExponentialDistribution.class),
                Arguments.of("empirical", "{'dist':'empirical','samples':[3,4.5,6]}", EmpiricalDistribution.class));
    }

    @ParameterizedTest
    @MethodSource("distributions")
    void distributionTypesRoundTrip(String dist, String singleQuotedJson, Class<? extends Distribution> expectedType)
            throws Exception {
        String json = singleQuotedJson.replace('\'', '"');
        Distribution distribution = mapper.readValue(json, Distribution.class);

        assertInstanceOf(expectedType, distribution);
        String serialized = mapper.writeValueAsString(distribution);
        JsonNode tree = mapper.readTree(serialized);
        assertEquals(dist, tree.get("dist").asText());
        assertEquals(distribution, mapper.readValue(serialized, Distribution.class));
    }

    @Test
    void normalDistributionKeepsOptionalBoundsNullWhenAbsent() throws Exception {
        NormalDistribution distribution =
                (NormalDistribution) mapper.readValue("{\"dist\":\"normal\",\"mean\":5,\"stdDev\":1}", Distribution.class);
        assertEquals(5.0, distribution.mean(), 0.0);
        assertEquals(1.0, distribution.stdDev(), 0.0);
        assertNull(distribution.min());
        assertNull(distribution.max());

        NormalDistribution bounded = (NormalDistribution) mapper.readValue(
                "{\"dist\":\"normal\",\"mean\":5,\"stdDev\":1,\"min\":2,\"max\":10}", Distribution.class);
        assertEquals(2.0, bounded.min(), 0.0);
        assertEquals(10.0, bounded.max(), 0.0);
    }

    @Test
    void unknownTopLevelPropertyFailsDeserialization() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        node.put("unexpectedField", true);

        UnrecognizedPropertyException ex = assertThrows(UnrecognizedPropertyException.class,
                () -> mapper.treeToValue(node, Scenario.class));
        assertEquals("unexpectedField", ex.getPropertyName());
    }

    @Test
    void unknownNestedPropertyFailsDeserialization() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.station(node, "st_20").put("firmware", "1.2.3");

        UnrecognizedPropertyException ex = assertThrows(UnrecognizedPropertyException.class,
                () -> mapper.treeToValue(node, Scenario.class));
        assertEquals("firmware", ex.getPropertyName());
        assertTrue(ex.getPath().stream().anyMatch(ref -> "stations".equals(ref.getFieldName())));
        assertTrue(ex.getPath().stream().anyMatch(ref -> ref.getFrom() instanceof Station
                && ref.getFrom().toString().contains("st_20")));
    }

    @Test
    void unknownPropertyInsideDistributionFailsDeserialization() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.setCycleTime(ScenarioTestFiles.station(node, "st_10"),
                "{'dist':'constant','value':8,'mode':2}");

        UnrecognizedPropertyException ex = assertThrows(UnrecognizedPropertyException.class,
                () -> mapper.treeToValue(node, Scenario.class));
        assertEquals("mode", ex.getPropertyName());
    }

    @Test
    void missingDistributionFieldIsPreservedAsNullInsteadOfDefaultingToZero() throws Exception {
        ConstantDistribution constant =
                (ConstantDistribution) mapper.readValue("{\"dist\":\"constant\"}", Distribution.class);
        assertNull(constant.value());

        TriangularDistribution triangular =
                (TriangularDistribution) mapper.readValue("{\"dist\":\"triangular\",\"min\":1,\"mode\":2}", Distribution.class);
        assertEquals(1.0, triangular.min(), 0.0);
        assertEquals(2.0, triangular.mode(), 0.0);
        assertNull(triangular.max());

        EmpiricalDistribution empirical =
                (EmpiricalDistribution) mapper.readValue("{\"dist\":\"empirical\"}", Distribution.class);
        assertNull(empirical.samples());
    }

    @Test
    void unknownOrMissingDistributionTypeFailsDeserialization() {
        JsonProcessingException unknownType = assertThrows(JsonProcessingException.class,
                () -> mapper.readValue("{\"dist\":\"weibull\",\"scale\":1,\"shape\":2}", Distribution.class));
        assertTrue(unknownType.getOriginalMessage().contains("weibull"),
                () -> "message was: " + unknownType.getOriginalMessage());

        assertThrows(JsonProcessingException.class,
                () -> mapper.readValue("{\"value\":8}", Distribution.class));
    }

    @Test
    void unknownEnumValuesFailDeserialization() {
        ObjectNode badConnectionType = ScenarioTestFiles.example("scenario-inspection-line.json");
        ((ObjectNode) badConnectionType.withArray("connections").get(0)).put("type", "drone");
        assertThrows(JsonProcessingException.class, () -> mapper.treeToValue(badConnectionType, Scenario.class));

        ObjectNode badDetail = ScenarioTestFiles.example("scenario-inspection-line.json");
        ((ObjectNode) badDetail.get("simulation")).put("detail", "verbose");
        assertThrows(JsonProcessingException.class, () -> mapper.treeToValue(badDetail, Scenario.class));
    }

    @Test
    void floatValuesAreRejectedForIntegerFields() {
        ObjectNode node = ScenarioTestFiles.example("scenario-inspection-line.json");
        ScenarioTestFiles.order(node, "wo_001").put("qty", 1.5);

        assertThrows(JsonProcessingException.class, () -> mapper.treeToValue(node, Scenario.class));
    }

    @Test
    void defaultsAreAppliedForOptionalFieldsWithSchemaDefaults() throws Exception {
        ObjectNode node = ScenarioTestFiles.json("""
                {
                  "schemaVersion": "1.0",
                  "scenarioId": "scn_defaults",
                  "name": "Defaults",
                  "units": { "length": "mm", "time": "s", "upAxis": "Y" },
                  "zones": [{
                    "id": "zone_1",
                    "lines": [{
                      "id": "line_1",
                      "stations": [{
                        "id": "st_1",
                        "modelId": "eq.test",
                        "transform": { "pos": [0, 0, 0] },
                        "footprint": { "size": [1000, 1000] },
                        "process": { "cycleTime": { "dist": "constant", "value": 5 } }
                      }]
                    }]
                  }],
                  "products": [{ "id": "p_1", "route": ["st_1"] }],
                  "orders": [{ "id": "wo_1", "productId": "p_1", "qty": 1 }],
                  "shifts": [{ "start": 0, "end": 100 }],
                  "connections": [{ "from": "st_1", "to": "st_1" }],
                  "simulation": { "horizon": 100, "seeds": [1] }
                }
                """);

        Scenario scenario = mapper.treeToValue(node, Scenario.class);
        Station station = scenario.zones().get(0).lines().get(0).stations().get(0);

        assertEquals(0.0, station.transform().rotY(), 0.0);
        assertEquals(1.0, station.transform().scale(), 0.0);
        assertEquals(0.0, station.footprint().clearance(), 0.0);
        assertNull(station.buffer());
        assertNull(station.tags());

        Order order = scenario.orders().get(0);
        assertEquals(0.0, order.releaseAt(), 0.0);
        assertNull(order.dueAt());
        assertEquals(0, order.priority());

        Connection connection = scenario.connections().get(0);
        assertEquals(ConnectionType.conveyor, connection.type());
        assertEquals(0.0, connection.travelTime(), 0.0);

        Shift shift = scenario.shifts().get(0);
        assertNull(shift.id());
        assertNull(shift.breaks());

        assertEquals(0.0, scenario.simulation().warmup(), 0.0);
        assertEquals(SimulationDetail.standard, scenario.simulation().detail());
        assertNull(scenario.aisles());
        assertNull(scenario.metadata());

        // Serialized output stays valid for Scenario v1 and round-trips to the same record values.
        String serialized = mapper.writeValueAsString(scenario);
        Scenario roundTripped = mapper.readValue(serialized, Scenario.class);
        assertEquals(scenario, roundTripped);
        JsonNode tree = mapper.readTree(serialized);
        assertEquals(1.0, tree.at("/zones/0/lines/0/stations/0/transform/scale").asDouble(), 0.0);
        assertEquals("conveyor", tree.at("/connections/0/type").asText());
        assertEquals("standard", tree.at("/simulation/detail").asText());
        assertTrue(tree.at("/simulation/warmup").isNumber());
    }

    private static void assertNoNullValues(JsonNode node, String path) {
        assertFalse(node.isNull(), "Unexpected null value at " + path);
        if (node.isObject()) {
            node.fields().forEachRemaining(entry -> assertNoNullValues(entry.getValue(), path + "." + entry.getKey()));
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                assertNoNullValues(node.get(i), path + "[" + i + "]");
            }
        }
    }
}
