package com.virtualpath.sim.run;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Streams NDJSON event logs line by line.
 *
 * <p>An inactive filter copies the log bytes untouched (byte-identical passthrough). An active
 * filter reads the file line by line, keeps only matching lines and stops reading as soon as
 * {@code limit} matching lines have been written, so the whole log is never loaded into memory.</p>
 */
@Component
public class EventLogStreamer {

    private static final Logger log = LoggerFactory.getLogger(EventLogStreamer.class);

    private final ObjectMapper objectMapper;

    public EventLogStreamer(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    /**
     * Writes the (filtered) NDJSON log of {@code file} to {@code output} and flushes it. The
     * output stream is not closed.
     *
     * @return number of lines written, or {@code -1} for the unfiltered passthrough
     */
    public long write(Path file, EventLogFilter filter, OutputStream output) throws IOException {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(output, "output");

        if (!filter.isActive()) {
            Files.copy(file, output);
            output.flush();
            return -1L;
        }

        long written = 0;
        Integer limit = filter.limit();
        if (limit != null && limit == 0) {
            output.flush();
            return 0L;
        }

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8), 64 * 1024)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode node;
                try {
                    node = objectMapper.readTree(line);
                } catch (JsonProcessingException ex) {
                    log.debug("Skipping malformed NDJSON line in {}: {}", file, ex.getOriginalMessage());
                    continue;
                }
                if (!filter.matches(node)) {
                    continue;
                }
                output.write(line.getBytes(StandardCharsets.UTF_8));
                output.write('\n');
                written++;
                if (limit != null && written >= limit) {
                    break;
                }
            }
        }
        output.flush();
        return written;
    }
}
