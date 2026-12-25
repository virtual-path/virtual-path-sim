package com.virtualpath.sim.des;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Deterministic pseudo random number generator of the DES kernel (pure Java, no Spring).
 *
 * <p>Every random decision is drawn from a stream derived from the triple
 * {@code (scenarioId, seed, streamName)}: the 64-bit seed is the first 8 bytes (big-endian)
 * of {@code SHA-256(scenarioId + '\0' + seed + '\0' + streamName)}. The generator itself is
 * SplitMix64, so the sequence is fully specified here and independent of the JDK version.</p>
 *
 * <p>The kernel uses keyed streams instead of one global generator so that the cycle time
 * sampled for job {@code job_7} at station {@code st_20} depends only on the scenario id,
 * the seed and that (station, job) pair, never on scheduling order.</p>
 */
public final class DeterministicRng {

    private static final long GAMMA = 0x9E3779B97F4A7C15L;
    private static final double DOUBLE_UNIT = 0x1.0p-53;

    private static final ThreadLocal<MessageDigest> SHA_256 = ThreadLocal.withInitial(() -> {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available in this JVM", ex);
        }
    });

    private long state;

    private DeterministicRng(long state) {
        this.state = state;
    }

    /**
     * Derives the 64-bit seed of a named stream.
     */
    public static long deriveSeed(String scenarioId, int seed, String streamName) {
        MessageDigest digest = SHA_256.get();
        digest.reset();
        String key = (scenarioId == null ? "" : scenarioId) + '\0' + seed + '\0'
                + (streamName == null ? "" : streamName);
        byte[] hash = digest.digest(key.getBytes(StandardCharsets.UTF_8));
        long value = 0L;
        for (int i = 0; i < 8; i++) {
            value = (value << 8) | (hash[i] & 0xFFL);
        }
        return value;
    }

    /**
     * Creates the generator for the named stream of a scenario replication.
     */
    public static DeterministicRng forStream(String scenarioId, int seed, String streamName) {
        return new DeterministicRng(deriveSeed(scenarioId, seed, streamName));
    }

    /**
     * Next 64 random bits (SplitMix64).
     */
    public long nextLong() {
        long z = (state += GAMMA);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /**
     * Uniform double in {@code [0, 1)} with 53 bits of precision.
     */
    public double nextDouble() {
        return (nextLong() >>> 11) * DOUBLE_UNIT;
    }

    /**
     * Standard normal variate in {@code (-inf, +inf)} via the Box-Muller transform.
     */
    public double nextGaussian() {
        double u1 = 1.0 - nextDouble();
        double u2 = nextDouble();
        return Math.sqrt(-2.0 * Math.log(u1)) * Math.cos(2.0 * Math.PI * u2);
    }
}
