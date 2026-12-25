package com.virtualpath.sim;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point of Virtual Path Sim - the deterministic discrete-event simulation
 * and scenario validation service of the Virtual Path suite.
 */
@SpringBootApplication
public class SimApplication {

    public static void main(String[] args) {
        SpringApplication.run(SimApplication.class, args);
    }
}
