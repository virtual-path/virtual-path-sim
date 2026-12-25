package com.virtualpath.sim.api;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.virtualpath.sim.support.ScenarioTestFiles;

/**
 * End-to-end tests for {@code GET /api/v1/sim-runs/{runId}/events}: query filters (from/to/
 * stationId/entityType/types/limit and combinations) and gzip content encoding.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest
@AutoConfigureMockMvc
class SimRunEventsStreamTest {

    private static final Path ROOT = createTempDir();
    private static final Path SCENARIO_DIR = ROOT.resolve("scenarios");
    private static final Path RUN_DIR = ROOT.resolve("runs");
    private static final Path SNAPSHOT_DIR = ROOT.resolve("snapshots");

    private static final Set<String> BUFFER_TYPES = Set.of("buffer.push", "buffer.pop");

    @DynamicPropertySource
    static void storageProperties(DynamicPropertyRegistry registry) {
        registry.add("sim.storage.scenario-dir", () -> SCENARIO_DIR.toString());
        registry.add("sim.storage.run-dir", () -> RUN_DIR.toString());
        registry.add("sim.storage.snapshot-dir", () -> SNAPSHOT_DIR.toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private String runId;
    private Path runDir;
    private final List<String> fullLines = new ArrayList<>();
    private final List<JsonNode> fullNodes = new ArrayList<>();
    private String fullText;

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("vpsim-events-stream-it-");
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot create temporary test directory", ex);
        }
    }

    @BeforeAll
    void setUpRun() throws Exception {
        String scenarioId = "scn_events_filter";
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", scenarioId);
        mockMvc.perform(post("/api/v1/scenarios").contentType(MediaType.APPLICATION_JSON).content(payload.toString()))
                .andExpect(status().isCreated());
        MvcResult created = mockMvc.perform(post("/api/v1/sim-runs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"" + scenarioId + "\",\"seeds\":[1],\"detail\":\"full\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        runId = objectMapper.readTree(created.getResponse().getContentAsByteArray()).get("runId").asText();
        runDir = RUN_DIR.resolve(runId);
        fullText = Files.readString(runDir.resolve("events-1.ndjson"), StandardCharsets.UTF_8);
        for (String line : fullText.split("\n", -1)) {
            if (!line.isEmpty()) {
                fullLines.add(line);
                fullNodes.add(objectMapper.readTree(line));
            }
        }
        // full detail must contain every event family so the filters are meaningfully exercised
        assertTrue(fullLines.size() > 100, "expected a sizeable inspection-line event log");
        assertEquals(Set.of("job", "machine", "buffer", "order", "shift"),
                Set.copyOf(fullNodes.stream().map(node -> text(node, "entityType")).toList()));
    }

    @AfterAll
    void deleteStorage() throws IOException {
        if (Files.exists(ROOT)) {
            try (Stream<Path> paths = Files.walk(ROOT)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private MvcResult events(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andExpect(status().isOk()).andReturn();
    }

    private static String bodyText(MvcResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private static String expectedText(List<String> lines) {
        return lines.isEmpty() ? "" : String.join("\n", lines) + "\n";
    }

    private static double time(JsonNode node) {
        return node.get("t").asDouble();
    }

    private static String text(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.get(field).asText() : null;
    }

    private static boolean stationMatches(JsonNode node, String stationId) {
        if (stationId.equals(text(node, "stationId")) || stationId.equals(text(node, "entityId"))) {
            return true;
        }
        String entityId = text(node, "entityId");
        return "buffer".equals(text(node, "entityType")) && entityId != null && entityId.startsWith(stationId + ".");
    }

    private List<String> expectedFromFull(Predicate<JsonNode> predicate) {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < fullNodes.size(); i++) {
            if (predicate.test(fullNodes.get(i))) {
                lines.add(fullLines.get(i));
            }
        }
        return lines;
    }

    private List<String> expectedFromFile(Path file, Predicate<JsonNode> predicate, Integer limit) throws IOException {
        List<String> lines = new ArrayList<>();
        if (limit != null && limit == 0) {
            return lines;
        }
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isEmpty()) {
                continue;
            }
            if (!predicate.test(objectMapper.readTree(line))) {
                continue;
            }
            lines.add(line);
            if (limit != null && lines.size() >= limit) {
                break;
            }
        }
        return lines;
    }

    private List<JsonNode> parseLines(String text) throws IOException {
        List<JsonNode> nodes = new ArrayList<>();
        for (String line : text.split("\n", -1)) {
            if (!line.isEmpty()) {
                nodes.add(objectMapper.readTree(line));
            }
        }
        return nodes;
    }

    private static byte[] gunzip(byte[] compressed) throws IOException {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(compressed));
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            in.transferTo(out);
            return out.toByteArray();
        }
    }

    // ------------------------------------------------------------------ defaults

    @Test
    void defaultRequestStreamsWholeLogByteForByte() throws Exception {
        MvcResult result = events(get("/api/v1/sim-runs/{runId}/events", runId));
        String contentType = result.getResponse().getContentType();
        assertNotNull(contentType);
        assertTrue(contentType.startsWith("application/x-ndjson"), "Content-Type was " + contentType);
        assertNull(result.getResponse().getHeader("Content-Encoding"));
        assertTrue(result.getResponse().getHeader("Vary").contains("Accept-Encoding"));
        byte[] onDisk = Files.readAllBytes(runDir.resolve("events-1.ndjson"));
        assertArrayEquals(onDisk, result.getResponse().getContentAsByteArray());
        assertEquals(fullText, bodyText(result));

        MvcResult explicitSeed = events(get("/api/v1/sim-runs/{runId}/events", runId).param("seed", "1"));
        assertArrayEquals(onDisk, explicitSeed.getResponse().getContentAsByteArray());

        // a limit above the log size still reproduces the whole log unchanged
        MvcResult largeLimit = events(get("/api/v1/sim-runs/{runId}/events", runId).param("limit", "1000000"));
        assertEquals(fullText, bodyText(largeLimit));
    }

    // ------------------------------------------------------------------ limit

    @Test
    void limitCapsMatchingLinesAndZeroYieldsEmptyBody() throws Exception {
        MvcResult limited = events(get("/api/v1/sim-runs/{runId}/events", runId).param("limit", "5"));
        List<String> actual = nonEmptyLines(bodyText(limited));
        assertEquals(fullLines.subList(0, 5), actual);
        assertEquals(expectedText(fullLines.subList(0, 5)), bodyText(limited));
        assertTrue(bodyText(limited).endsWith("\n"));

        MvcResult zero = events(get("/api/v1/sim-runs/{runId}/events", runId).param("limit", "0"));
        assertEquals("", bodyText(zero));
        assertEquals(0, zero.getResponse().getContentAsByteArray().length);

        // limit counts matching lines, not raw lines
        MvcResult filtered = events(get("/api/v1/sim-runs/{runId}/events", runId)
                .param("types", "order.done")
                .param("limit", "1"));
        List<String> expected = expectedFromFull(node -> "order.done".equals(text(node, "type"))).subList(0, 1);
        assertEquals(expected, nonEmptyLines(bodyText(filtered)));
    }

    // ------------------------------------------------------------------ from / to

    @Test
    void timeWindowIsInclusiveFromAndExclusiveTo() throws Exception {
        double t0 = time(fullNodes.get(0));
        double tMid = time(fullNodes.get(fullNodes.size() / 2));
        double tLast = time(fullNodes.get(fullNodes.size() - 1));
        assertTrue(tMid > t0 && tLast > tMid, "expected a spread of event times: " + t0 + " / " + tMid + " / " + tLast);
        assertTrue(fullNodes.stream().anyMatch(node -> time(node) == tMid), "expected events exactly at tMid");
        assertTrue(fullNodes.stream().anyMatch(node -> time(node) == t0), "expected events exactly at t0");

        // from inclusive, to exclusive: [t0, tMid)
        List<String> expectedBefore = expectedFromFull(node -> time(node) >= t0 && time(node) < tMid);
        MvcResult before = events(get("/api/v1/sim-runs/{runId}/events", runId)
                .param("from", Double.toString(t0))
                .param("to", Double.toString(tMid)));
        assertEquals(expectedText(expectedBefore), bodyText(before));
        assertFalse(expectedBefore.isEmpty());
        for (JsonNode node : parseLines(bodyText(before))) {
            assertTrue(time(node) >= t0 && time(node) < tMid, "t outside [from, to): " + node);
        }
        // events at t == to are excluded
        assertTrue(expectedBefore.size() < fullLines.size());

        // from is inclusive: [tMid, tLast)
        List<String> expectedFromMid = expectedFromFull(node -> time(node) >= tMid && time(node) < tLast);
        MvcResult fromMid = events(get("/api/v1/sim-runs/{runId}/events", runId)
                .param("from", Double.toString(tMid))
                .param("to", Double.toString(tLast)));
        assertEquals(expectedText(expectedFromMid), bodyText(fromMid));
        assertTrue(parseLines(bodyText(fromMid)).stream().anyMatch(node -> time(node) == tMid),
                "events at t == from must be included");
        assertTrue(parseLines(bodyText(fromMid)).stream().noneMatch(node -> time(node) >= tLast));

        // from only
        List<String> expectedTail = expectedFromFull(node -> time(node) >= tMid);
        MvcResult tail = events(get("/api/v1/sim-runs/{runId}/events", runId).param("from", Double.toString(tMid)));
        assertEquals(expectedText(expectedTail), bodyText(tail));

        // to only (t0 = 0 includes the first events, excludes tMid and later)
        List<String> expectedHead = expectedFromFull(node -> time(node) < tMid);
        MvcResult head = events(get("/api/v1/sim-runs/{runId}/events", runId).param("to", Double.toString(tMid)));
        assertEquals(expectedText(expectedHead), bodyText(head));
        assertTrue(expectedHead.get(0).startsWith("{\"t\":0,"));

        // from == to -> empty body; window after the horizon -> empty body
        MvcResult empty = events(get("/api/v1/sim-runs/{runId}/events", runId)
                .param("from", Double.toString(tMid)).param("to", Double.toString(tMid)));
        assertEquals("", bodyText(empty));
        MvcResult beyond = events(get("/api/v1/sim-runs/{runId}/events", runId).param("from", "1000000"));
        assertEquals("", bodyText(beyond));

        // fractional bounds work
        double half = tMid + 0.5;
        List<String> expectedFractional = expectedFromFull(node -> time(node) >= half && time(node) < tLast);
        MvcResult fractional = events(get("/api/v1/sim-runs/{runId}/events", runId)
                .param("from", Double.toString(half)).param("to", Double.toString(tLast)));
        assertEquals(expectedText(expectedFractional), bodyText(fractional));
    }

    // ------------------------------------------------------------------ stationId

    @Test
    void stationIdFilterMatchesStationEntityIdAndBufferEntities() throws Exception {
        List<String> expected = expectedFromFull(node -> stationMatches(node, "st_10"));
        MvcResult result = events(get("/api/v1/sim-runs/{runId}/events", runId).param("stationId", "st_10"));
        assertEquals(expectedText(expected), bodyText(result));
        assertFalse(expected.isEmpty());

        List<JsonNode> matched = parseLines(bodyText(result));
        // machine.state events have entityId == stationId and no stationId field
        assertTrue(matched.stream().anyMatch(node -> "machine.state".equals(text(node, "type"))
                && "st_10".equals(text(node, "entityId")) && text(node, "stationId") == null));
        // buffer events have entityId "<stationId>.in" / "<stationId>.out"
        assertTrue(matched.stream().anyMatch(node -> "buffer".equals(text(node, "entityType"))
                && text(node, "entityId").startsWith("st_10.")));
        // job events match through their stationId field
        assertTrue(matched.stream().anyMatch(node -> "job".equals(text(node, "entityType"))
                && "st_10".equals(text(node, "stationId"))));
        assertTrue(matched.stream().allMatch(node -> stationMatches(node, "st_10")));

        // stationId + buffer types: only this station's buffer pushes/pops
        List<String> expectedBuffers = expectedFromFull(node -> stationMatches(node, "st_10")
                && BUFFER_TYPES.contains(text(node, "type")));
        MvcResult buffers = events(get("/api/v1/sim-runs/{runId}/events", runId)
                .param("stationId", "st_10")
                .param("types", "buffer.push,buffer.pop"));
        assertEquals(expectedText(expectedBuffers), bodyText(buffers));
        assertFalse(expectedBuffers.isEmpty());
        for (JsonNode node : parseLines(bodyText(buffers))) {
            assertEquals("buffer", text(node, "entityType"));
            assertTrue(text(node, "entityId").startsWith("st_10."), "unexpected buffer entity " + node);
        }

        // stationId + machine entity type
        List<String> expectedMachine = expectedFromFull(node -> stationMatches(node, "st_10")
                && "machine".equals(text(node, "entityType")));
        MvcResult machine = events(get("/api/v1/sim-runs/{runId}/events", runId)
                .param("stationId", "st_10").param("entityType", "machine"));
        assertEquals(expectedText(expectedMachine), bodyText(machine));
        for (JsonNode node : parseLines(bodyText(machine))) {
            assertEquals("machine.state", text(node, "type"));
            assertEquals("st_10", text(node, "entityId"));
        }

        // unknown station -> empty 200 body
        MvcResult unknown = events(get("/api/v1/sim-runs/{runId}/events", runId).param("stationId", "st_99"));
        assertEquals("", bodyText(unknown));
    }

    // ------------------------------------------------------------------ entityType / types / combinations

    @Test
    void entityTypeAndTypesFiltersAndCombinations() throws Exception {
        // entityType alone for every SimEvent v1 entity type
        for (String entityType : List.of("job", "machine", "buffer", "order", "shift")) {
            List<String> expected = expectedFromFull(node -> entityType.equals(text(node, "entityType")));
            MvcResult result = events(get("/api/v1/sim-runs/{runId}/events", runId).param("entityType", entityType));
            assertEquals(expectedText(expected), bodyText(result), "entityType=" + entityType);
            assertFalse(expected.isEmpty(), "no events for entityType " + entityType);
            for (JsonNode node : parseLines(bodyText(result))) {
                assertEquals(entityType, text(node, "entityType"));
            }
        }

        // types subset (with whitespace and duplicates tolerated)
        List<String> expectedTypes = expectedFromFull(node -> Set.of("order.done", "shift.change").contains(text(node, "type")));
        for (String types : List.of("order.done,shift.change", " order.done , shift.change ", "shift.change,order.done,order.done")) {
            MvcResult result = events(get("/api/v1/sim-runs/{runId}/events", runId).param("types", types));
            assertEquals(expectedText(expectedTypes), bodyText(result), "types=" + types);
        }
        List<JsonNode> typed = parseLines(expectedText(expectedTypes));
        assertTrue(typed.stream().anyMatch(node -> "order.done".equals(text(node, "type"))));
        assertTrue(typed.stream().anyMatch(node -> "shift.change".equals(text(node, "type"))));
        assertTrue(typed.stream().allMatch(node -> Set.of("order.done", "shift.change").contains(text(node, "type"))));

        // entityType + types
        List<String> expectedOrder = expectedFromFull(node -> "order".equals(text(node, "entityType"))
                && "order.done".equals(text(node, "type")));
        assertEquals(expectedText(expectedOrder), bodyText(events(get("/api/v1/sim-runs/{runId}/events", runId)
                .param("entityType", "order").param("types", "order.done"))));
        assertFalse(expectedOrder.isEmpty());

        // full AND combination of every criterion
        double tLow = time(fullNodes.get(fullNodes.size() / 4));
        double tHigh = time(fullNodes.get(fullNodes.size() / 2));
        String station = "st_20";
        Predicate<JsonNode> combined = node -> time(node) >= tLow && time(node) < tHigh
                && stationMatches(node, station)
                && "machine".equals(text(node, "entityType"))
                && "machine.state".equals(text(node, "type"));
        List<String> expectedCombined = expectedFromFull(combined);
        MvcResult combinedResult = events(get("/api/v1/sim-runs/{runId}/events", runId)
                .param("from", Double.toString(tLow))
                .param("to", Double.toString(tHigh))
                .param("stationId", station)
                .param("entityType", "machine")
                .param("types", "machine.state"));
        assertEquals(expectedText(expectedCombined), bodyText(combinedResult));
        assertFalse(expectedCombined.isEmpty());

        // same combination with limit=2
        MvcResult limitedCombined = events(get("/api/v1/sim-runs/{runId}/events", runId)
                .param("from", Double.toString(tLow))
                .param("to", Double.toString(tHigh))
                .param("stationId", station)
                .param("entityType", "machine")
                .param("types", "machine.state")
                .param("limit", "2"));
        assertEquals(expectedText(expectedCombined.subList(0, 2)), bodyText(limitedCombined));

        // contradictory combination -> empty body
        MvcResult contradictory = events(get("/api/v1/sim-runs/{runId}/events", runId)
                .param("entityType", "machine").param("types", "job.arrive"));
        assertEquals("", bodyText(contradictory));
    }

    // ------------------------------------------------------------------ multi-seed

    @Test
    void multiSeedRunFiltersTheRequestedSeedOrDefaultSeed() throws Exception {
        String scenarioId = "scn_events_filter_multi";
        ObjectNode payload = ScenarioTestFiles.exampleWithId("scenario-inspection-line.json", scenarioId);
        mockMvc.perform(post("/api/v1/scenarios").contentType(MediaType.APPLICATION_JSON).content(payload.toString()))
                .andExpect(status().isCreated());
        MvcResult created = mockMvc.perform(post("/api/v1/sim-runs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"" + scenarioId + "\",\"seeds\":[2,3],\"detail\":\"standard\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String multiRunId = objectMapper.readTree(created.getResponse().getContentAsByteArray()).get("runId").asText();
        Path seed2 = RUN_DIR.resolve(multiRunId).resolve("events-2.ndjson");
        Path seed3 = RUN_DIR.resolve(multiRunId).resolve("events-3.ndjson");
        assertTrue(Files.isRegularFile(seed2) && Files.isRegularFile(seed3));
        assertFalse(Files.readString(seed2, StandardCharsets.UTF_8).equals(Files.readString(seed3, StandardCharsets.UTF_8)),
                "seeds 2 and 3 of the inspection line should differ (random cycle times)");

        // seed omitted -> first seed of the run (2)
        MvcResult defaultSeed = events(get("/api/v1/sim-runs/{runId}/events", multiRunId).param("limit", "3"));
        assertEquals(expectedText(Files.readAllLines(seed2, StandardCharsets.UTF_8).subList(0, 3)), bodyText(defaultSeed));

        // explicit seed 3 with limit
        MvcResult thirdSeed = events(get("/api/v1/sim-runs/{runId}/events", multiRunId)
                .param("seed", "3").param("limit", "3"));
        assertEquals(expectedText(Files.readAllLines(seed3, StandardCharsets.UTF_8).subList(0, 3)), bodyText(thirdSeed));

        // filters read from the selected seed's file
        List<String> expectedSeed3 = expectedFromFile(seed3,
                node -> stationMatches(node, "st_10") && "job".equals(text(node, "entityType")), null);
        MvcResult filteredSeed3 = events(get("/api/v1/sim-runs/{runId}/events", multiRunId)
                .param("seed", "3").param("stationId", "st_10").param("entityType", "job"));
        assertEquals(expectedText(expectedSeed3), bodyText(filteredSeed3));
        assertFalse(expectedSeed3.isEmpty());
        // seed 1 is not part of this run even though it exists on other runs
        mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", multiRunId).param("seed", "1"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("RUN_SEED_NOT_FOUND"));
    }

    // ------------------------------------------------------------------ gzip

    @Test
    void gzipResponseMatchesPlainBody() throws Exception {
        MvcResult plain = events(get("/api/v1/sim-runs/{runId}/events", runId).param("seed", "1"));
        byte[] plainBytes = plain.getResponse().getContentAsByteArray();
        assertArrayEquals(Files.readAllBytes(runDir.resolve("events-1.ndjson")), plainBytes);
        assertNull(plain.getResponse().getHeader("Content-Encoding"));

        // full unfiltered log with gzip
        MvcResult gzip = mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId)
                        .param("seed", "1")
                        .header("Accept-Encoding", "gzip, deflate"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Encoding", "gzip"))
                .andExpect(header().string("Content-Type", containsString("application/x-ndjson")))
                .andExpect(header().string("Vary", containsString("Accept-Encoding")))
                .andReturn();
        byte[] gzipBytes = gzip.getResponse().getContentAsByteArray();
        assertTrue(gzipBytes.length > 2, "gzip body should not be empty");
        assertEquals(0x1f, gzipBytes[0] & 0xff, "gzip magic byte 1");
        assertEquals(0x8b, gzipBytes[1] & 0xff, "gzip magic byte 2");
        assertArrayEquals(plainBytes, gunzip(gzipBytes));
        assertEquals(fullText, new String(gunzip(gzipBytes), StandardCharsets.UTF_8));

        // filtered log with gzip decompresses to the same body as the identical plain request
        MvcResult filteredPlain = events(get("/api/v1/sim-runs/{runId}/events", runId)
                .param("stationId", "st_10").param("entityType", "machine").param("limit", "4"));
        List<String> filteredLines = nonEmptyLines(bodyText(filteredPlain));
        assertFalse(filteredLines.isEmpty());
        assertTrue(filteredLines.size() <= 4);

        MvcResult filteredGzip = mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId)
                        .param("stationId", "st_10").param("entityType", "machine").param("limit", "4")
                        .header("Accept-Encoding", "gzip"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Encoding", "gzip"))
                .andReturn();
        assertEquals(bodyText(filteredPlain),
                new String(gunzip(filteredGzip.getResponse().getContentAsByteArray()), StandardCharsets.UTF_8));
        assertEquals(expectedText(filteredLines), bodyText(filteredPlain));

        // empty filtered body still arrives as valid gzip
        MvcResult emptyGzip = mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId)
                        .param("limit", "0")
                        .header("Accept-Encoding", "gzip"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Encoding", "gzip"))
                .andReturn();
        assertEquals("", new String(gunzip(emptyGzip.getResponse().getContentAsByteArray()), StandardCharsets.UTF_8));

        // q=0 disables gzip; other codings and explicit * handling
        MvcResult rejected = mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId)
                        .param("seed", "1")
                        .header("Accept-Encoding", "gzip;q=0"))
                .andExpect(status().isOk())
                .andReturn();
        assertNull(rejected.getResponse().getHeader("Content-Encoding"));
        assertArrayEquals(plainBytes, rejected.getResponse().getContentAsByteArray());

        MvcResult gzipExcludedEvenWithWildcard = mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId)
                        .param("seed", "1")
                        .header("Accept-Encoding", "gzip;q=0, *;q=0.5"))
                .andExpect(status().isOk())
                .andReturn();
        assertNull(gzipExcludedEvenWithWildcard.getResponse().getHeader("Content-Encoding"));

        MvcResult otherCoding = mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId)
                        .param("seed", "1")
                        .header("Accept-Encoding", "br, deflate"))
                .andExpect(status().isOk())
                .andReturn();
        assertNull(otherCoding.getResponse().getHeader("Content-Encoding"));
        assertArrayEquals(plainBytes, otherCoding.getResponse().getContentAsByteArray());

        MvcResult wildcard = mockMvc.perform(get("/api/v1/sim-runs/{runId}/events", runId)
                        .param("seed", "1")
                        .header("Accept-Encoding", "*"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Encoding", "gzip"))
                .andReturn();
        assertArrayEquals(plainBytes, gunzip(wildcard.getResponse().getContentAsByteArray()));
    }

    // ------------------------------------------------------------------ validation

    private void expectFilterError(MockHttpServletRequestBuilder request, String expectedError) throws Exception {
        mockMvc.perform(request)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(expectedError))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void invalidFilterParametersAreRejectedWith400() throws Exception {
        String path = "/api/v1/sim-runs/{runId}/events";
        expectFilterError(get(path, runId).param("entityType", "widget"), "INVALID_EVENT_FILTER");
        expectFilterError(get(path, runId).param("types", "job.arrive,boom"), "INVALID_EVENT_FILTER");
        expectFilterError(get(path, runId).param("types", ""), "INVALID_EVENT_FILTER");
        expectFilterError(get(path, runId).param("types", "job.arrive,,job.start"), "INVALID_EVENT_FILTER");
        expectFilterError(get(path, runId).param("stationId", ""), "INVALID_EVENT_FILTER");
        expectFilterError(get(path, runId).param("from", "20").param("to", "10"), "INVALID_EVENT_FILTER");
        expectFilterError(get(path, runId).param("from", "NaN"), "INVALID_EVENT_FILTER");
        expectFilterError(get(path, runId).param("to", "Infinity"), "INVALID_EVENT_FILTER");
        expectFilterError(get(path, runId).param("limit", "-1"), "INVALID_EVENT_FILTER");

        // type conversion failures keep the existing BAD_REQUEST code
        expectFilterError(get(path, runId).param("from", "abc"), "BAD_REQUEST");
        expectFilterError(get(path, runId).param("limit", "abc"), "BAD_REQUEST");

        // run lookup and seed validation still take precedence appropriately
        mockMvc.perform(get(path, "run_ffffffffffffffff").param("entityType", "widget"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("RUN_NOT_FOUND"));
        mockMvc.perform(get(path, runId).param("seed", "99").param("entityType", "widget"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_EVENT_FILTER"));
        mockMvc.perform(get(path, runId).param("seed", "99").param("stationId", "st_10"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("RUN_SEED_NOT_FOUND"));
    }

    private static List<String> nonEmptyLines(String text) throws IOException {
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\n", -1)) {
            if (!line.isEmpty()) {
                lines.add(line);
            }
        }
        return lines;
    }
}
