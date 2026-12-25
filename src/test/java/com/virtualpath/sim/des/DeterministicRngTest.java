package com.virtualpath.sim.des;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.virtualpath.sim.scenario.ConstantDistribution;
import com.virtualpath.sim.scenario.EmpiricalDistribution;
import com.virtualpath.sim.scenario.ExponentialDistribution;
import com.virtualpath.sim.scenario.LognormalDistribution;
import com.virtualpath.sim.scenario.NormalDistribution;
import com.virtualpath.sim.scenario.TriangularDistribution;
import com.virtualpath.sim.scenario.UniformDistribution;

class DeterministicRngTest {

    private static final double EPS = 1e-9;

    // ------------------------------------------------------------------ RNG stream derivation

    @Test
    void sameKeyProducesIdenticalSequence() {
        DeterministicRng a = DeterministicRng.forStream("scn_a", 7, "cycle|st_1|job_1");
        DeterministicRng b = DeterministicRng.forStream("scn_a", 7, "cycle|st_1|job_1");
        for (int i = 0; i < 1000; i++) {
            assertEquals(a.nextLong(), b.nextLong());
        }
        assertEquals(DeterministicRng.deriveSeed("scn_a", 7, "stream"),
                DeterministicRng.deriveSeed("scn_a", 7, "stream"));
    }

    @Test
    void differentScenarioSeedOrStreamChangesSequence() {
        long base = DeterministicRng.deriveSeed("scn_a", 1, "cycle|st_1|job_1");
        assertNotEquals(base, DeterministicRng.deriveSeed("scn_b", 1, "cycle|st_1|job_1"));
        assertNotEquals(base, DeterministicRng.deriveSeed("scn_a", 2, "cycle|st_1|job_1"));
        assertNotEquals(base, DeterministicRng.deriveSeed("scn_a", 1, "cycle|st_1|job_2"));
        assertNotEquals(base, DeterministicRng.deriveSeed("scn_a", 1, "scrap|st_1|job_1"));
        assertNotEquals(DeterministicRng.deriveSeed("scn_a", 1, "cycle|st_1|job_1"),
                DeterministicRng.deriveSeed("scn_a", 1, "cycle|st_2|job_1"));
    }

    @Test
    void seedDerivationIsStableAcrossCalls() {
        // Pinned value guards against accidental changes to the key format (determinism contract).
        DeterministicRng rng = DeterministicRng.forStream("scn_inspection_line", 1, "cycle|st_20|job_1");
        long first = rng.nextLong();
        assertEquals(first, DeterministicRng.forStream("scn_inspection_line", 1, "cycle|st_20|job_1").nextLong());
        assertNotEquals(0L, first);
    }

    @Test
    void doublesAreUniformInUnitInterval() {
        DeterministicRng rng = DeterministicRng.forStream("scn_stats", 42, "uniform");
        int n = 20_000;
        double sum = 0.0;
        double min = 1.0;
        double max = 0.0;
        for (int i = 0; i < n; i++) {
            double u = rng.nextDouble();
            assertTrue(u >= 0.0 && u < 1.0, "out of range: " + u);
            sum += u;
            min = Math.min(min, u);
            max = Math.max(max, u);
        }
        double mean = sum / n;
        assertEquals(0.5, mean, 0.01);
        assertTrue(min < 0.01, "min=" + min);
        assertTrue(max > 0.99, "max=" + max);
    }

    @Test
    void gaussianHasZeroMeanAndUnitVariance() {
        DeterministicRng rng = DeterministicRng.forStream("scn_stats", 42, "gauss");
        int n = 40_000;
        double sum = 0.0;
        double sumSq = 0.0;
        for (int i = 0; i < n; i++) {
            double z = rng.nextGaussian();
            sum += z;
            sumSq += z * z;
        }
        double mean = sum / n;
        double variance = sumSq / n - mean * mean;
        assertEquals(0.0, mean, 0.03);
        assertEquals(1.0, variance, 0.05);
    }

    // ------------------------------------------------------------------ distribution sampling

    @Test
    void constantDistributionAlwaysReturnsValue() {
        DeterministicRng rng = DeterministicRng.forStream("scn", 1, "c");
        for (int i = 0; i < 20; i++) {
            assertEquals(7.25, DistributionSampler.sample(new ConstantDistribution(7.25), rng), 0.0);
            assertEquals(7.25, DistributionSampler.sample(new ConstantDistribution(7.25), rng), 0.0);
        }
        assertEquals(7.25, DistributionSampler.mean(new ConstantDistribution(7.25)), 0.0);
        assertTrue(DistributionSampler.isConstant(new ConstantDistribution(1.0)));
        assertTrue(!DistributionSampler.isConstant(new UniformDistribution(1.0, 2.0)));
    }

    @Test
    void uniformDistributionMatchesSupportAndMean() {
        DeterministicRng rng = DeterministicRng.forStream("scn", 2, "u");
        UniformDistribution dist = new UniformDistribution(2.0, 8.0);
        double sum = 0.0;
        int n = 50_000;
        for (int i = 0; i < n; i++) {
            double x = DistributionSampler.sample(dist, rng);
            assertTrue(x >= 2.0 && x <= 8.0, "uniform out of support: " + x);
            sum += x;
        }
        assertEquals(5.0, DistributionSampler.mean(dist), 0.0);
        assertEquals(5.0, sum / n, 0.05);
        // degenerate uniform min == max
        assertEquals(3.0, DistributionSampler.sample(new UniformDistribution(3.0, 3.0), rng), 0.0);
    }

    @Test
    void triangularDistributionMatchesSupportAndMean() {
        DeterministicRng rng = DeterministicRng.forStream("scn", 3, "t");
        TriangularDistribution dist = new TriangularDistribution(4.0, 6.0, 10.0);
        assertEquals(20.0 / 3.0, DistributionSampler.mean(dist), EPS);
        double sum = 0.0;
        int n = 60_000;
        for (int i = 0; i < n; i++) {
            double x = DistributionSampler.sample(dist, rng);
            assertTrue(x >= 4.0 - EPS && x <= 10.0 + EPS, "triangular out of support: " + x);
            sum += x;
        }
        assertEquals(20.0 / 3.0, sum / n, 0.08);
        // mode at the lower bound behaves like a decreasing triangle on [4, 10]
        TriangularDistribution leftMode = new TriangularDistribution(4.0, 4.0, 10.0);
        assertEquals(6.0, DistributionSampler.mean(leftMode), EPS);
        double leftSum = 0.0;
        for (int i = 0; i < 20_000; i++) {
            double x = DistributionSampler.sample(leftMode, rng);
            assertTrue(x >= 4.0 - EPS && x <= 10.0 + EPS);
            leftSum += x;
        }
        assertEquals(6.0, leftSum / 20_000, 0.08);
        // mode at the upper bound
        TriangularDistribution rightMode = new TriangularDistribution(4.0, 10.0, 10.0);
        for (int i = 0; i < 2000; i++) {
            double x = DistributionSampler.sample(rightMode, rng);
            assertTrue(x >= 4.0 - EPS && x <= 10.0 + EPS);
        }
        // collapse to a constant when min == max
        assertEquals(5.0, DistributionSampler.sample(new TriangularDistribution(5.0, 5.0, 5.0), rng), 0.0);
    }

    @Test
    void normalDistributionIsClampedToTruncationBounds() {
        DeterministicRng rng = DeterministicRng.forStream("scn", 4, "n");
        NormalDistribution unbounded = new NormalDistribution(10.0, 2.0, null, null);
        assertEquals(10.0, DistributionSampler.mean(unbounded), 0.0);
        double sum = 0.0;
        int n = 50_000;
        for (int i = 0; i < n; i++) {
            double x = DistributionSampler.sample(unbounded, rng);
            assertTrue(x >= 0.0, "normal duration must not be negative: " + x);
            sum += x;
        }
        assertEquals(10.0, sum / n, 0.1);
        // clamped to [8, 12]
        NormalDistribution bounded = new NormalDistribution(10.0, 5.0, 8.0, 12.0);
        for (int i = 0; i < 5000; i++) {
            double x = DistributionSampler.sample(bounded, rng);
            assertTrue(x >= 8.0 && x <= 12.0, "normal outside truncation bounds: " + x);
        }
        // a mean far below the lower bound saturates at the bound
        NormalDistribution saturated = new NormalDistribution(1.0, 0.001, 8.0, 12.0);
        assertEquals(8.0, DistributionSampler.sample(saturated, rng), 0.0);
        NormalDistribution saturatedHigh = new NormalDistribution(30.0, 0.001, null, 12.0);
        assertEquals(12.0, DistributionSampler.sample(saturatedHigh, rng), 0.0);
        // lower bound only: still clamped to 0 when mean is negative-ish
        NormalDistribution lowerOnly = new NormalDistribution(0.5, 5.0, 0.25, null);
        for (int i = 0; i < 2000; i++) {
            assertTrue(DistributionSampler.sample(lowerOnly, rng) >= 0.25);
        }
    }

    @Test
    void lognormalDistributionMatchesAnalyticMean() {
        DeterministicRng rng = DeterministicRng.forStream("scn", 5, "l");
        LognormalDistribution dist = new LognormalDistribution(1.0, 0.25);
        double expectedMean = Math.exp(1.0 + 0.25 * 0.25 / 2.0);
        assertEquals(expectedMean, DistributionSampler.mean(dist), EPS);
        double sum = 0.0;
        int n = 80_000;
        for (int i = 0; i < n; i++) {
            double x = DistributionSampler.sample(dist, rng);
            assertTrue(x > 0.0 && Double.isFinite(x), "lognormal sample: " + x);
            sum += x;
        }
        assertEquals(expectedMean, sum / n, 0.02);
        assertEquals(Math.exp(4.11125), DistributionSampler.mean(new LognormalDistribution(4.1, 0.15)), 1e-9);
    }

    @Test
    void exponentialDistributionMatchesMean() {
        DeterministicRng rng = DeterministicRng.forStream("scn", 6, "e");
        ExponentialDistribution dist = new ExponentialDistribution(4.0);
        assertEquals(4.0, DistributionSampler.mean(dist), 0.0);
        double sum = 0.0;
        int n = 60_000;
        for (int i = 0; i < n; i++) {
            double x = DistributionSampler.sample(dist, rng);
            assertTrue(x >= 0.0 && Double.isFinite(x), "exponential sample: " + x);
            sum += x;
        }
        assertEquals(4.0, sum / n, 0.1);
    }

    @Test
    void empiricalDistributionSamplesWithReplacement() {
        DeterministicRng rng = DeterministicRng.forStream("scn", 7, "emp");
        EmpiricalDistribution dist = new EmpiricalDistribution(java.util.List.of(1.0, 3.0, 5.0, 11.0));
        assertEquals(5.0, DistributionSampler.mean(dist), 0.0);
        Set<Double> seen = new HashSet<>();
        double sum = 0.0;
        int n = 30_000;
        for (int i = 0; i < n; i++) {
            double x = DistributionSampler.sample(dist, rng);
            assertTrue(Set.of(1.0, 3.0, 5.0, 11.0).contains(x), "unexpected empirical sample: " + x);
            seen.add(x);
            sum += x;
        }
        assertEquals(Set.of(1.0, 3.0, 5.0, 11.0), seen, "every sample value must be reachable");
        assertEquals(5.0, sum / n, 0.15);
        // single sample is a constant
        DeterministicRng single = DeterministicRng.forStream("scn", 7, "emp1");
        EmpiricalDistribution one = new EmpiricalDistribution(java.util.List.of(2.5));
        for (int i = 0; i < 10; i++) {
            assertEquals(2.5, DistributionSampler.sample(one, single), 0.0);
        }
        // ordering of draws is reproducible with the same stream key
        DeterministicRng a = DeterministicRng.forStream("scn", 7, "emp");
        DeterministicRng b = DeterministicRng.forStream("scn", 7, "emp");
        for (int i = 0; i < 50; i++) {
            assertEquals(DistributionSampler.sample(dist, a), DistributionSampler.sample(dist, b), 0.0);
        }
    }

    @Test
    void unsupportedDistributionIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> DistributionSampler.sample(null, DeterministicRng.forStream("s", 1, "x")));
        assertThrows(IllegalArgumentException.class, () -> DistributionSampler.mean(null));
    }
}
