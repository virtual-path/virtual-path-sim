package com.virtualpath.sim.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.scenario.Scenario;

/**
 * Shared helpers for reading and mutating contract example scenarios in tests.
 *
 * <p>The mapper mirrors the Spring Boot Jackson configuration used by the service:
 * unknown properties fail, non-null inclusion, and no silent float-to-int coercion.</p>
 */
public final class ScenarioTestFiles {

    public static final Path EXAMPLE_DIR = Path.of("contracts", "examples");

    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .serializationInclusion(JsonInclude.Include.NON_NULL)
            .build();

    private ScenarioTestFiles() {
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }

    public static ObjectNode example(String fileName) {
        return read(EXAMPLE_DIR.resolve(fileName));
    }

    public static ObjectNode exampleWithId(String fileName, String scenarioId) {
        ObjectNode node = example(fileName);
        node.put("scenarioId", scenarioId);
        return node;
    }

    public static ObjectNode read(Path file) {
        try {
            JsonNode node = MAPPER.readTree(file.toFile());
            if (!(node instanceof ObjectNode objectNode)) {
                throw new IllegalStateException(file + " does not contain a JSON object");
            }
            return objectNode;
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot read " + file, ex);
        }
    }

    public static ObjectNode json(String json) {
        try {
            JsonNode node = MAPPER.readTree(json);
            if (!(node instanceof ObjectNode objectNode)) {
                throw new IllegalArgumentException("JSON is not an object: " + json);
            }
            return objectNode;
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot parse JSON: " + json, ex);
        }
    }

    /**
     * Parses a JSON object written with single quotes (converted to double quotes) to keep
     * inline distribution literals readable in tests.
     */
    public static ObjectNode dist(String singleQuotedJson) {
        return json(singleQuotedJson.replace('\'', '"'));
    }

    public static Scenario toScenario(JsonNode node) {
        try {
            return MAPPER.treeToValue(node, Scenario.class);
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot map JSON to Scenario", ex);
        }
    }

    public static ObjectNode station(ObjectNode scenario, String stationId) {
        for (JsonNode zone : scenario.withArray("zones")) {
            for (JsonNode line : ((ObjectNode) zone).withArray("lines")) {
                for (JsonNode station : ((ObjectNode) line).withArray("stations")) {
                    if (stationId.equals(station.path("id").asText())) {
                        return (ObjectNode) station;
                    }
                }
            }
        }
        throw new IllegalArgumentException("Unknown station " + stationId);
    }

    public static ArrayNode stations(ObjectNode scenario) {
        ObjectNode zone = (ObjectNode) scenario.withArray("zones").get(0);
        ObjectNode line = (ObjectNode) zone.withArray("lines").get(0);
        return line.withArray("stations");
    }

    public static ObjectNode product(ObjectNode scenario, String productId) {
        return findById(scenario.withArray("products"), productId, "product");
    }

    public static ObjectNode order(ObjectNode scenario, String orderId) {
        return findById(scenario.withArray("orders"), orderId, "order");
    }

    public static ObjectNode shift(ObjectNode scenario, String shiftId) {
        return findById(scenario.withArray("shifts"), shiftId, "shift");
    }

    public static ObjectNode aisle(ObjectNode scenario, String aisleId) {
        return findById(scenario.withArray("aisles"), aisleId, "aisle");
    }

    public static void setPos(ObjectNode station, double x, double y, double z) {
        ObjectNode transform = (ObjectNode) station.get("transform");
        ArrayNode pos = transform.putArray("pos");
        pos.add(x).add(y).add(z);
    }

    public static void setRotY(ObjectNode station, double rotY) {
        ((ObjectNode) station.get("transform")).put("rotY", rotY);
    }

    public static void setCycleTime(ObjectNode station, String singleQuotedDistributionJson) {
        ((ObjectNode) station.get("process")).set("cycleTime", dist(singleQuotedDistributionJson));
    }

    private static ObjectNode findById(ArrayNode array, String id, String kind) {
        for (JsonNode item : array) {
            if (id.equals(item.path("id").asText())) {
                return (ObjectNode) item;
            }
        }
        throw new IllegalArgumentException("Unknown " + kind + " " + id);
    }
}
