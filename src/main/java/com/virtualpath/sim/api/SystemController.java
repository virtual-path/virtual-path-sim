package com.virtualpath.sim.api;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service metadata endpoints.
 *
 * <p>The scenario store, validation and DES run APIs are introduced by milestone
 * M2 on top of this skeleton.</p>
 */
@RestController
@RequestMapping("/api/v1")
public class SystemController {

    private final String version;

    public SystemController(@Value("${info.app.version:0.1.0}") String version) {
        this.version = version;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "UP");
        body.put("service", "virtual-path-sim");
        body.put("version", version);
        body.put("schemaVersion", "1.0");
        return body;
    }

    @GetMapping("/meta")
    public Map<String, Object> meta() {
        Map<String, Object> contracts = new LinkedHashMap<>();
        contracts.put("scenario", "1.0");
        contracts.put("simEvent", "1.0");
        contracts.put("validationResult", "1.0");
        contracts.put("feasibilityReport", "1.0");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("service", "virtual-path-sim");
        body.put("version", version);
        body.put("contracts", contracts);
        return body;
    }
}
