package com.virtualpath.sim.support;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;

import org.springframework.core.io.ClassPathResource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.plc.PlcScenario;

/**
 * Helpers for loading the bundled PLC scenario examples ({@code src/main/resources/plc/examples})
 * and mapping JSON nodes with the same strict mapper the service uses.
 */
public final class PlcTestExamples {

    public static final List<String> IDS = List.of(
            "start-stop-self-hold",
            "counter-batch",
            "vision-recipe-handshake",
            "cylinder-vision-sort",
            "closed-loop-cylinder-sort",
            "closed-loop-conveyor-count");

    private static final ObjectMapper MAPPER = ScenarioTestFiles.mapper();

    private PlcTestExamples() {
    }

    public static ObjectNode node(String exampleId) {
        String resource = "plc/examples/" + exampleId + ".json";
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            JsonNode node = MAPPER.readTree(in);
            if (!(node instanceof ObjectNode objectNode)) {
                throw new IllegalStateException(resource + " does not contain a JSON object");
            }
            return objectNode;
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot read " + resource, ex);
        }
    }

    public static PlcScenario scenario(String exampleId) {
        return toScenario(node(exampleId));
    }

    public static PlcScenario toScenario(JsonNode node) {
        try {
            return MAPPER.treeToValue(node, PlcScenario.class);
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot map JSON to PlcScenario", ex);
        }
    }
}
