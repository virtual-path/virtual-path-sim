package com.virtualpath.sim.des;

import java.util.List;

import com.virtualpath.sim.scenario.ConstantDistribution;
import com.virtualpath.sim.scenario.Distribution;
import com.virtualpath.sim.scenario.EmpiricalDistribution;
import com.virtualpath.sim.scenario.ExponentialDistribution;
import com.virtualpath.sim.scenario.LognormalDistribution;
import com.virtualpath.sim.scenario.NormalDistribution;
import com.virtualpath.sim.scenario.TriangularDistribution;
import com.virtualpath.sim.scenario.UniformDistribution;

/**
 * Sampling and analytic mean of the seven Scenario v1 cycle time distributions.
 *
 * <p>Sampling rules:</p>
 * <ul>
 *   <li>{@code constant}: {@code value}</li>
 *   <li>{@code uniform}: inverse transform on {@code [min, max]}</li>
 *   <li>{@code triangular}: inverse CDF (mode may equal min or max)</li>
 *   <li>{@code normal}: {@code mean + stdDev * z}, clamped to the optional truncation bounds
 *       (lower bound defaults to 0 so a sampled duration is never negative)</li>
 *   <li>{@code lognormal}: {@code exp(mu + sigma * z)} with {@code z} standard normal</li>
 *   <li>{@code exponential}: {@code -mean * ln(1 - u)}</li>
 *   <li>{@code empirical}: uniform integer index with replacement into {@code samples}</li>
 * </ul>
 *
 * <p>Means: constant = value; uniform = (min + max) / 2; triangular = (min + mode + max) / 3;
 * normal = mean; lognormal = exp(mu + sigma^2 / 2); exponential = mean;
 * empirical = arithmetic mean of {@code samples}.</p>
 */
public final class DistributionSampler {

    private DistributionSampler() {
    }

    /**
     * Draws one sample from the distribution using the given generator.
     */
    public static double sample(Distribution distribution, DeterministicRng rng) {
        if (distribution instanceof ConstantDistribution constant) {
            return nonNegative(constant.value());
        }
        if (distribution instanceof UniformDistribution uniform) {
            double min = uniform.min();
            double max = uniform.max();
            if (max <= min) {
                return nonNegative(min);
            }
            return min + rng.nextDouble() * (max - min);
        }
        if (distribution instanceof TriangularDistribution triangular) {
            double min = triangular.min();
            double mode = triangular.mode();
            double max = triangular.max();
            if (max <= min) {
                return nonNegative(min);
            }
            double u = rng.nextDouble();
            double split = (mode - min) / (max - min);
            double value;
            if (u < split) {
                value = min + Math.sqrt(u * (max - min) * (mode - min));
            } else {
                value = max - Math.sqrt((1.0 - u) * (max - min) * (max - mode));
            }
            return value;
        }
        if (distribution instanceof NormalDistribution normal) {
            double value = normal.mean() + normal.stdDev() * rng.nextGaussian();
            double lower = normal.min() != null ? normal.min() : 0.0;
            if (value < lower) {
                value = lower;
            }
            if (normal.max() != null && value > normal.max()) {
                value = normal.max();
            }
            return value;
        }
        if (distribution instanceof LognormalDistribution lognormal) {
            double value = Math.exp(lognormal.mu() + lognormal.sigma() * rng.nextGaussian());
            return Double.isFinite(value) ? value : Double.MAX_VALUE;
        }
        if (distribution instanceof ExponentialDistribution exponential) {
            double u = 1.0 - rng.nextDouble();
            return -exponential.mean() * Math.log(u);
        }
        if (distribution instanceof EmpiricalDistribution empirical) {
            List<Double> samples = empirical.samples();
            int size = samples.size();
            int index = (int) Math.floor(rng.nextDouble() * size);
            if (index >= size) {
                index = size - 1;
            }
            return samples.get(index);
        }
        throw new IllegalArgumentException("Unsupported distribution type: "
                + (distribution == null ? "null" : distribution.getClass().getName()));
    }

    /**
     * Analytic mean of the distribution (deterministic, used for capacity checks, due date
     * estimates, ideal cycle time and KPI normalisation).
     */
    public static double mean(Distribution distribution) {
        if (distribution instanceof ConstantDistribution constant) {
            return constant.value() == null ? 0.0 : constant.value();
        }
        if (distribution instanceof UniformDistribution uniform) {
            return (uniform.min() + uniform.max()) / 2.0;
        }
        if (distribution instanceof TriangularDistribution triangular) {
            return (triangular.min() + triangular.mode() + triangular.max()) / 3.0;
        }
        if (distribution instanceof NormalDistribution normal) {
            return normal.mean();
        }
        if (distribution instanceof LognormalDistribution lognormal) {
            double mu = lognormal.mu();
            double sigma = lognormal.sigma();
            return Math.exp(mu + sigma * sigma / 2.0);
        }
        if (distribution instanceof ExponentialDistribution exponential) {
            return exponential.mean();
        }
        if (distribution instanceof EmpiricalDistribution empirical) {
            List<Double> samples = empirical.samples();
            if (samples == null || samples.isEmpty()) {
                return 0.0;
            }
            double sum = 0.0;
            for (Double sample : samples) {
                sum += sample == null ? 0.0 : sample;
            }
            return sum / samples.size();
        }
        throw new IllegalArgumentException("Unsupported distribution type: "
                + (distribution == null ? "null" : distribution.getClass().getName()));
    }

    /**
     * True when the distribution always yields the same value (constant distribution).
     */
    public static boolean isConstant(Distribution distribution) {
        return distribution instanceof ConstantDistribution;
    }

    private static double nonNegative(Double value) {
        return value == null ? 0.0 : Math.max(0.0, value);
    }
}
