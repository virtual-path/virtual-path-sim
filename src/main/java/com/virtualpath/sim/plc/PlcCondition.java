package com.virtualpath.sim.plc;

/**
 * One ladder condition of a rung.
 *
 * <p>For a <strong>bit address</strong> ({@code I0.0}, {@code Q0.0}, {@code M10.0},
 * {@code DB1.DBX0.0}) the condition is an open contact when {@code normallyClosed} is
 * {@code false} or omitted, and a closed contact when it is {@code true}. {@code op} and
 * {@code value} must be omitted.
 *
 * <p>For a <strong>numeric data block address</strong> ({@code DB1.DBWk}, {@code DB1.DBBk},
 * {@code DB1.DBDk}) the condition compares the current value with {@code value} using
 * {@code op} ({@code ==}, {@code !=}, {@code <}, {@code <=}, {@code >}, {@code >=});
 * {@code normallyClosed} inverts the comparison result when {@code true}.
 *
 * @param address        bit or numeric data block address
 * @param normallyClosed optional; inverts the condition result when {@code true}
 * @param op             comparison operator for numeric addresses; must be {@code null} for bits
 * @param value          unsigned comparison value for numeric addresses; must be {@code null} for bits
 */
public record PlcCondition(
        String address,
        Boolean normallyClosed,
        String op,
        Long value) {
}
