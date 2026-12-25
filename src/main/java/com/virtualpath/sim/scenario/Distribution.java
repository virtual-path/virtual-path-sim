package com.virtualpath.sim.scenario;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * Processing time distribution in seconds ({@code $defs/distribution} of Scenario v1).
 *
 * <p>The JSON discriminator is the {@code dist} property. Unknown or missing
 * discriminators and unknown properties fail deserialization (strict mode).</p>
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "dist")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ConstantDistribution.class, name = "constant"),
        @JsonSubTypes.Type(value = UniformDistribution.class, name = "uniform"),
        @JsonSubTypes.Type(value = TriangularDistribution.class, name = "triangular"),
        @JsonSubTypes.Type(value = NormalDistribution.class, name = "normal"),
        @JsonSubTypes.Type(value = LognormalDistribution.class, name = "lognormal"),
        @JsonSubTypes.Type(value = ExponentialDistribution.class, name = "exponential"),
        @JsonSubTypes.Type(value = EmpiricalDistribution.class, name = "empirical")
})
public sealed interface Distribution
        permits ConstantDistribution, UniformDistribution, TriangularDistribution, NormalDistribution,
                LognormalDistribution, ExponentialDistribution, EmpiricalDistribution {
}
