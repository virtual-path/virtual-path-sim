package com.virtualpath.sim.scenario;

import static java.lang.annotation.ElementType.ANNOTATION_TYPE;
import static java.lang.annotation.ElementType.CONSTRUCTOR;
import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.TYPE_USE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Composed Bean Validation constraint for required Scenario v1 entity ids
 * ({@code ^[A-Za-z][A-Za-z0-9_.-]*$}, at most 128 characters).
 */
@Documented
@Constraint(validatedBy = {})
@NotBlank
@Size(max = 128)
@Pattern(regexp = ScenarioPatterns.ID_REGEX)
@ReportAsSingleViolation
@Retention(RUNTIME)
@Target({ FIELD, METHOD, PARAMETER, CONSTRUCTOR, TYPE_USE, ANNOTATION_TYPE })
public @interface ValidId {

    String message() default "must be a valid id matching ^[A-Za-z][A-Za-z0-9_.-]*$ (1-128 characters)";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
