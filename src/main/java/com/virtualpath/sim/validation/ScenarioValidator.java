package com.virtualpath.sim.validation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.stereotype.Component;

import com.virtualpath.sim.des.DistributionSampler;
import com.virtualpath.sim.scenario.Aisle;
import com.virtualpath.sim.scenario.Connection;
import com.virtualpath.sim.scenario.ConstantDistribution;
import com.virtualpath.sim.scenario.Distribution;
import com.virtualpath.sim.scenario.EmpiricalDistribution;
import com.virtualpath.sim.scenario.ExponentialDistribution;
import com.virtualpath.sim.scenario.Line;
import com.virtualpath.sim.scenario.LognormalDistribution;
import com.virtualpath.sim.scenario.NormalDistribution;
import com.virtualpath.sim.scenario.Order;
import com.virtualpath.sim.scenario.Product;
import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.Shift;
import com.virtualpath.sim.scenario.ShiftBreak;
import com.virtualpath.sim.scenario.Station;
import com.virtualpath.sim.scenario.TriangularDistribution;
import com.virtualpath.sim.scenario.UniformDistribution;
import com.virtualpath.sim.scenario.Zone;

/**
 * Deterministic rule validation engine for Scenario v1.
 *
 * <p>All rules are pure functions of the scenario: the same input always yields the same
 * {@link ValidationResult}, with violations sorted by {@code code}, then {@code entityIds},
 * then {@code message}, and each violation's {@code entityIds} sorted and de-duplicated.</p>
 *
 * <p>Implemented rule codes (all severity {@code error}):</p>
 * <ul>
 *   <li>{@code DUPLICATE_ID} – duplicate zone, line, station, product, order, shift or aisle ids</li>
 *   <li>{@code ROUTE_UNKNOWN_STATION} / {@code ROUTE_REPEATED_STATION} – product route integrity</li>
 *   <li>{@code ORDER_UNKNOWN_PRODUCT} – work order references a missing product</li>
 *   <li>{@code CONNECTION_UNKNOWN_STATION} – connection endpoint is not a station</li>
 *   <li>{@code CONNECTION_UNREACHABLE} – no directed connection path between consecutive route stations
 *       (only when {@code connections} is present; omitted connections mean implicit links)</li>
 *   <li>{@code LAYOUT_FOOTPRINT_OVERLAP} – two station footprints intersect (rotated OBB, SAT)</li>
 *   <li>{@code LAYOUT_CLEARANCE_VIOLATION} – edge-to-edge gap below {@code max(clearanceA, clearanceB)}</li>
 *   <li>{@code AISLE_WIDTH_BELOW_MIN} – aisle {@code width < minWidth}</li>
 *   <li>{@code SHIFT_WINDOW_INVALID} – {@code start >= end} or {@code end > simulation.horizon}</li>
 *   <li>{@code SHIFT_BREAK_INVALID} – break outside the shift window or {@code break.start >= break.end}</li>
 *   <li>{@code SHIFT_OVERLAP} – two shifts overlap with positive duration</li>
 *   <li>{@code DISTRIBUTION_INVALID} – distribution parameters violate Scenario v1 semantics</li>
 * </ul>
 *
 * <p>Additional rules (severity {@code warning} / {@code info}, plus one capacity error):</p>
 * <ul>
 *   <li>{@code CAPACITY_INSUFFICIENT} (error) – per station, the required load
 *       {@code sum over orders routed through the station of qty * mean(cycleTime)} exceeds the
 *       available time of the shift calendar clipped to {@code [0, horizon]}
 *       ({@code sum over shifts of duration - breaks}). The mean of a distribution is
 *       constant = value, uniform = (min + max) / 2, triangular = (min + mode + max) / 3,
 *       normal = mean, lognormal = exp(mu + sigma^2 / 2), exponential = mean,
 *       empirical = average(samples). Capacity is only evaluated when every shift window and
 *       break is structurally valid; otherwise SHIFT_WINDOW_INVALID / SHIFT_BREAK_INVALID already
 *       report the problem and available time is undefined.</li>
 *   <li>{@code PRODUCT_BOM_MISSING} (warning) – product with absent or empty {@code bom}</li>
 *   <li>{@code ORDER_DUE_DATE_UNREACHABLE} (warning) – order with {@code dueAt} where
 *       {@code releaseAt + qty * sum over route stations of mean(cycleTime) > dueAt}
 *       (unknown route stations are skipped and reported by ROUTE_UNKNOWN_STATION)</li>
 *   <li>{@code PRODUCT_WITHOUT_ORDERS} (info) – product not referenced by any order</li>
 * </ul>
 */
@Component
public class ScenarioValidator {

    public static final String SCHEMA_VERSION = "1.0";

    public static final String DUPLICATE_ID = "DUPLICATE_ID";
    public static final String ROUTE_UNKNOWN_STATION = "ROUTE_UNKNOWN_STATION";
    public static final String ROUTE_REPEATED_STATION = "ROUTE_REPEATED_STATION";
    public static final String ORDER_UNKNOWN_PRODUCT = "ORDER_UNKNOWN_PRODUCT";
    public static final String CONNECTION_UNKNOWN_STATION = "CONNECTION_UNKNOWN_STATION";
    public static final String CONNECTION_UNREACHABLE = "CONNECTION_UNREACHABLE";
    public static final String LAYOUT_FOOTPRINT_OVERLAP = "LAYOUT_FOOTPRINT_OVERLAP";
    public static final String LAYOUT_CLEARANCE_VIOLATION = "LAYOUT_CLEARANCE_VIOLATION";
    public static final String AISLE_WIDTH_BELOW_MIN = "AISLE_WIDTH_BELOW_MIN";
    public static final String SHIFT_WINDOW_INVALID = "SHIFT_WINDOW_INVALID";
    public static final String SHIFT_BREAK_INVALID = "SHIFT_BREAK_INVALID";
    public static final String SHIFT_OVERLAP = "SHIFT_OVERLAP";
    public static final String DISTRIBUTION_INVALID = "DISTRIBUTION_INVALID";
    public static final String CAPACITY_INSUFFICIENT = "CAPACITY_INSUFFICIENT";
    public static final String PRODUCT_BOM_MISSING = "PRODUCT_BOM_MISSING";
    public static final String ORDER_DUE_DATE_UNREACHABLE = "ORDER_DUE_DATE_UNREACHABLE";
    public static final String PRODUCT_WITHOUT_ORDERS = "PRODUCT_WITHOUT_ORDERS";

    private static final double EPSILON = 1e-9;

    private static final Comparator<Violation> VIOLATION_ORDER = Comparator
            .comparing(Violation::code)
            .thenComparing(violation -> String.join("\u0000", violation.entityIds()))
            .thenComparing(Violation::message);

    /**
     * Validates a scenario and returns its deterministic {@link ValidationResult}.
     */
    public ValidationResult validate(Scenario scenario) {
        Objects.requireNonNull(scenario, "scenario");
        List<Violation> violations = new ArrayList<>();
        List<Station> stations = flattenStations(scenario);

        checkDuplicateIds(scenario, violations);
        checkProductRoutes(scenario, stations, violations);
        checkOrders(scenario, violations);
        checkConnections(scenario, stations, violations);
        checkLayout(stations, violations);
        checkAisles(scenario, violations);
        checkShifts(scenario, violations);
        checkDistributions(stations, violations);
        checkCapacity(scenario, stations, violations);
        checkProductBom(scenario, violations);
        checkOrderDueDates(scenario, stations, violations);
        checkProductsWithoutOrders(scenario, violations);

        return buildResult(scenario.scenarioId(), violations);
    }

    // ------------------------------------------------------------------ entities

    private static List<Station> flattenStations(Scenario scenario) {
        List<Station> stations = new ArrayList<>();
        for (Zone zone : safe(scenario.zones())) {
            if (zone == null) {
                continue;
            }
            for (Line line : safe(zone.lines())) {
                if (line == null) {
                    continue;
                }
                for (Station station : safe(line.stations())) {
                    if (station != null) {
                        stations.add(station);
                    }
                }
            }
        }
        return stations;
    }

    private static Set<String> collectStationIds(List<Station> stations) {
        Set<String> ids = new LinkedHashSet<>();
        for (Station station : stations) {
            if (station.id() != null) {
                ids.add(station.id());
            }
        }
        return ids;
    }

    // ------------------------------------------------------------------ duplicates

    private static void checkDuplicateIds(Scenario scenario, List<Violation> out) {
        List<String> zoneIds = new ArrayList<>();
        List<String> lineIds = new ArrayList<>();
        List<String> stationIds = new ArrayList<>();
        for (Zone zone : safe(scenario.zones())) {
            if (zone == null) {
                continue;
            }
            zoneIds.add(zone.id());
            for (Line line : safe(zone.lines())) {
                if (line == null) {
                    continue;
                }
                lineIds.add(line.id());
                for (Station station : safe(line.stations())) {
                    if (station != null) {
                        stationIds.add(station.id());
                    }
                }
            }
        }
        addDuplicateViolations(out, "zone", zoneIds);
        addDuplicateViolations(out, "line", lineIds);
        addDuplicateViolations(out, "station", stationIds);
        addDuplicateViolations(out, "product",
                safe(scenario.products()).stream().filter(Objects::nonNull).map(Product::id).toList());
        addDuplicateViolations(out, "order",
                safe(scenario.orders()).stream().filter(Objects::nonNull).map(Order::id).toList());
        addDuplicateViolations(out, "shift",
                safe(scenario.shifts()).stream().filter(Objects::nonNull).map(Shift::id).toList());
        addDuplicateViolations(out, "aisle",
                safe(scenario.aisles()).stream().filter(Objects::nonNull).map(Aisle::id).toList());
    }

    private static void addDuplicateViolations(List<Violation> out, String entityKind, List<String> ids) {
        Map<String, Integer> counts = new TreeMap<>();
        for (String id : ids) {
            if (id != null) {
                counts.merge(id, 1, Integer::sum);
            }
        }
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (entry.getValue() > 1) {
                String id = entry.getKey();
                out.add(new Violation(
                        DUPLICATE_ID,
                        Severity.error,
                        List.of(id),
                        "Duplicate " + entityKind + " id '" + id + "' is used " + entry.getValue() + " times.",
                        "Assign a unique id to every " + entityKind + "."));
            }
        }
    }

    // ------------------------------------------------------------------ products & routes

    private static void checkProductRoutes(Scenario scenario, List<Station> stations, List<Violation> out) {
        Set<String> knownStations = collectStationIds(stations);
        for (Product product : safe(scenario.products())) {
            if (product == null) {
                continue;
            }
            Map<String, List<Integer>> positionsByStation = new LinkedHashMap<>();
            List<String> route = safe(product.route());
            for (int position = 0; position < route.size(); position++) {
                positionsByStation.computeIfAbsent(route.get(position), key -> new ArrayList<>()).add(position);
            }
            for (Map.Entry<String, List<Integer>> entry : positionsByStation.entrySet()) {
                String stationId = entry.getKey();
                List<Integer> positions = entry.getValue();
                if (!knownStations.contains(stationId)) {
                    out.add(new Violation(
                            ROUTE_UNKNOWN_STATION,
                            Severity.error,
                            sortedIds(product.id(), stationId),
                            "Product " + product.id() + " route references unknown station '" + stationId
                                    + "' at " + describePositions(positions) + ".",
                            "Use an existing station id in the route of product " + product.id()
                                    + " or add station " + stationId + " to a line."));
                }
                if (positions.size() > 1) {
                    out.add(new Violation(
                            ROUTE_REPEATED_STATION,
                            Severity.error,
                            sortedIds(product.id(), stationId),
                            "Product " + product.id() + " route visits station '" + stationId
                                    + "' more than once at " + describePositions(positions) + ".",
                            "Remove the repeated station " + stationId + " from the route of product "
                                    + product.id() + "."));
                }
            }
        }
    }

    private static String describePositions(List<Integer> positions) {
        if (positions.size() == 1) {
            return "position " + positions.get(0);
        }
        StringBuilder builder = new StringBuilder("positions ");
        for (int i = 0; i < positions.size(); i++) {
            if (i > 0) {
                builder.append(", ");
            }
            builder.append(positions.get(i));
        }
        return builder.toString();
    }

    // ------------------------------------------------------------------ orders

    private static void checkOrders(Scenario scenario, List<Violation> out) {
        Set<String> productIds = new HashSet<>();
        for (Product product : safe(scenario.products())) {
            if (product != null && product.id() != null) {
                productIds.add(product.id());
            }
        }
        for (Order order : safe(scenario.orders())) {
            if (order == null) {
                continue;
            }
            if (!productIds.contains(order.productId())) {
                out.add(new Violation(
                        ORDER_UNKNOWN_PRODUCT,
                        Severity.error,
                        sortedIds(order.id(), order.productId()),
                        "Order " + order.id() + " references unknown product '" + order.productId() + "'.",
                        "Set productId of order " + order.id() + " to an existing product id or add product "
                                + order.productId() + "."));
            }
        }
    }

    // ------------------------------------------------------------------ connections & reachability

    private static void checkConnections(Scenario scenario, List<Station> stations, List<Violation> out) {
        List<Connection> connections = scenario.connections();
        if (connections == null) {
            // Omitted connections mean implicit consecutive links along every product route.
            return;
        }
        Set<String> knownStations = collectStationIds(stations);
        Map<String, Set<String>> adjacency = new HashMap<>();
        for (Connection connection : connections) {
            if (connection == null) {
                continue;
            }
            boolean fromKnown = knownStations.contains(connection.from());
            boolean toKnown = knownStations.contains(connection.to());
            List<String> entityIds = sortedIds(connection.from(), connection.to());
            if (!fromKnown) {
                out.add(new Violation(
                        CONNECTION_UNKNOWN_STATION,
                        Severity.error,
                        entityIds,
                        "Connection from '" + connection.from() + "' to '" + connection.to()
                                + "' references unknown source station '" + connection.from() + "'.",
                        "Use an existing station id as the connection source or add station "
                                + connection.from() + " to a line."));
            }
            if (!toKnown) {
                out.add(new Violation(
                        CONNECTION_UNKNOWN_STATION,
                        Severity.error,
                        entityIds,
                        "Connection from '" + connection.from() + "' to '" + connection.to()
                                + "' references unknown target station '" + connection.to() + "'.",
                        "Use an existing station id as the connection target or add station "
                                + connection.to() + " to a line."));
            }
            if (fromKnown && toKnown) {
                adjacency.computeIfAbsent(connection.from(), key -> new LinkedHashSet<>()).add(connection.to());
            }
        }
        for (Product product : safe(scenario.products())) {
            if (product == null) {
                continue;
            }
            List<String> route = safe(product.route());
            for (int i = 0; i + 1 < route.size(); i++) {
                String from = route.get(i);
                String to = route.get(i + 1);
                if (!knownStations.contains(from) || !knownStations.contains(to)) {
                    // Unknown route stations are reported by ROUTE_UNKNOWN_STATION.
                    continue;
                }
                if (!isReachable(adjacency, from, to)) {
                    out.add(new Violation(
                            CONNECTION_UNREACHABLE,
                            Severity.error,
                            sortedIds(product.id(), from, to),
                            "Product " + product.id() + " route requires travel from '" + from + "' to '" + to
                                    + "' but no directed connection path exists.",
                            "Add a directed connection path from " + from + " to " + to
                                    + " or remove the pair from the route of product " + product.id() + "."));
                }
            }
        }
    }

    private static boolean isReachable(Map<String, Set<String>> adjacency, String from, String to) {
        if (Objects.equals(from, to)) {
            return true;
        }
        Deque<String> queue = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        queue.add(from);
        visited.add(from);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            for (String next : adjacency.getOrDefault(current, Set.of())) {
                if (next.equals(to)) {
                    return true;
                }
                if (visited.add(next)) {
                    queue.add(next);
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ layout

    private static void checkLayout(List<Station> stations, List<Violation> out) {
        for (int i = 0; i < stations.size(); i++) {
            Station stationA = stations.get(i);
            Obb boxA = Obb.of(stationA);
            for (int j = i + 1; j < stations.size(); j++) {
                Station stationB = stations.get(j);
                Obb boxB = Obb.of(stationB);
                List<String> entityIds = sortedIds(stationA.id(), stationB.id());
                String nameA = entityIds.isEmpty() ? "?" : entityIds.get(0);
                String nameB = entityIds.size() > 1 ? entityIds.get(1) : nameA;

                if (boxA.overlaps(boxB)) {
                    out.add(new Violation(
                            LAYOUT_FOOTPRINT_OVERLAP,
                            Severity.error,
                            entityIds,
                            "Stations " + nameA + " and " + nameB + " footprints overlap.",
                            "Move stations " + nameA + " and " + nameB
                                    + " apart so that their footprints no longer intersect."));
                    continue;
                }
                double gap = boxA.distance(boxB);
                double clearanceA = stationA.footprint().clearance() == null ? 0.0 : stationA.footprint().clearance();
                double clearanceB = stationB.footprint().clearance() == null ? 0.0 : stationB.footprint().clearance();
                double required = Math.max(clearanceA, clearanceB);
                if (gap + EPSILON < required) {
                    out.add(new Violation(
                            LAYOUT_CLEARANCE_VIOLATION,
                            Severity.error,
                            entityIds,
                            "Stations " + nameA + " and " + nameB + " are " + formatNumber(gap)
                                    + " mm apart, below the required clearance of "
                                    + formatNumber(required) + " mm.",
                            "Increase the spacing between " + nameA + " and " + nameB
                                    + " to at least " + formatNumber(required) + " mm."));
                }
            }
        }
    }

    // ------------------------------------------------------------------ aisles

    private static void checkAisles(Scenario scenario, List<Violation> out) {
        for (Aisle aisle : safe(scenario.aisles())) {
            if (aisle == null || aisle.width() == null || aisle.minWidth() == null) {
                continue;
            }
            if (aisle.width() + EPSILON < aisle.minWidth()) {
                out.add(new Violation(
                        AISLE_WIDTH_BELOW_MIN,
                        Severity.error,
                        sortedIds(aisle.id()),
                        "Aisle " + aisle.id() + " is " + formatNumber(aisle.width())
                                + " mm wide but requires at least " + formatNumber(aisle.minWidth()) + " mm.",
                        "Widen " + aisle.id() + " to at least " + formatNumber(aisle.minWidth())
                                + " mm or remove blocking equipment."));
            }
        }
    }

    // ------------------------------------------------------------------ shifts

    private static void checkShifts(Scenario scenario, List<Violation> out) {
        Double horizon = scenario.simulation() == null ? null : scenario.simulation().horizon();
        List<Shift> shifts = safe(scenario.shifts());

        for (int i = 0; i < shifts.size(); i++) {
            Shift shift = shifts.get(i);
            if (shift == null) {
                continue;
            }
            String ref = shiftRef(shift, i);
            List<String> entityIds = shift.id() == null ? List.of() : List.of(shift.id());
            Double start = shift.start();
            Double end = shift.end();

            if (start != null && end != null && start >= end) {
                out.add(new Violation(
                        SHIFT_WINDOW_INVALID,
                        Severity.error,
                        entityIds,
                        "Shift " + ref + " starts at " + formatNumber(start) + " s and ends at "
                                + formatNumber(end) + " s; start must be before end.",
                        "Set start < end for shift " + ref + "."));
            }
            if (end != null && horizon != null && end > horizon) {
                out.add(new Violation(
                        SHIFT_WINDOW_INVALID,
                        Severity.error,
                        entityIds,
                        "Shift " + ref + " ends at " + formatNumber(end)
                                + " s, after the simulation horizon of " + formatNumber(horizon) + " s.",
                        "Shorten shift " + ref + " to end at or before " + formatNumber(horizon)
                                + " s or extend simulation.horizon."));
            }

            List<ShiftBreak> breaks = safe(shift.breaks());
            for (int b = 0; b < breaks.size(); b++) {
                ShiftBreak shiftBreak = breaks.get(b);
                if (shiftBreak == null || shiftBreak.start() == null || shiftBreak.end() == null) {
                    continue;
                }
                String breakLabel = "Break " + (b + 1) + " of shift " + ref;
                if (shiftBreak.start() >= shiftBreak.end()) {
                    out.add(new Violation(
                            SHIFT_BREAK_INVALID,
                            Severity.error,
                            entityIds,
                            breakLabel + " starts at " + formatNumber(shiftBreak.start()) + " s and ends at "
                                    + formatNumber(shiftBreak.end()) + " s; start must be before end.",
                            "Set break start < end for " + breakLabel + "."));
                }
                boolean beforeShift = start != null && shiftBreak.start() < start;
                boolean afterShift = end != null && shiftBreak.end() > end;
                if (beforeShift || afterShift) {
                    out.add(new Violation(
                            SHIFT_BREAK_INVALID,
                            Severity.error,
                            entityIds,
                            breakLabel + " [" + formatNumber(shiftBreak.start()) + ", "
                                    + formatNumber(shiftBreak.end()) + "] s lies outside the shift window ["
                                    + formatNumber(start) + ", " + formatNumber(end) + "] s.",
                            "Keep every break of shift " + ref + " inside its shift window."));
                }
            }
        }

        for (int i = 0; i < shifts.size(); i++) {
            Shift first = shifts.get(i);
            if (first == null || first.start() == null || first.end() == null) {
                continue;
            }
            for (int j = i + 1; j < shifts.size(); j++) {
                Shift second = shifts.get(j);
                if (second == null || second.start() == null || second.end() == null) {
                    continue;
                }
                boolean overlaps = first.start() < second.end() && second.start() < first.end();
                if (overlaps) {
                    out.add(new Violation(
                            SHIFT_OVERLAP,
                            Severity.error,
                            sortedIds(first.id(), second.id()),
                            "Shifts " + shiftRef(first, i) + " [" + formatNumber(first.start()) + ", "
                                    + formatNumber(first.end()) + "] s and " + shiftRef(second, j) + " ["
                                    + formatNumber(second.start()) + ", " + formatNumber(second.end())
                                    + "] s overlap.",
                            "Make the overlapping shifts disjoint or merge them."));
                }
            }
        }
    }

    private static String shiftRef(Shift shift, int index) {
        return shift.id() == null ? "#" + (index + 1) : shift.id();
    }

    // ------------------------------------------------------------------ distributions

    private static void checkDistributions(List<Station> stations, List<Violation> out) {
        for (Station station : stations) {
            if (station.process() == null) {
                continue;
            }
            String problem = describeDistributionProblem(station.process().cycleTime());
            if (problem != null) {
                out.add(new Violation(
                        DISTRIBUTION_INVALID,
                        Severity.error,
                        sortedIds(station.id()),
                        "Station " + station.id() + " process.cycleTime is invalid: " + problem + ".",
                        "Fix the cycleTime distribution parameters of station " + station.id()
                                + " to satisfy Scenario v1 semantics."));
            }
        }
    }

    private static String describeDistributionProblem(Distribution distribution) {
        if (distribution == null) {
            return "cycleTime distribution is missing";
        }
        if (distribution instanceof ConstantDistribution constant) {
            if (constant.value() == null) {
                return "constant distribution requires a value";
            }
            if (constant.value() < 0.0) {
                return "constant value must be >= 0, got " + formatNumber(constant.value());
            }
            return null;
        }
        if (distribution instanceof UniformDistribution uniform) {
            if (uniform.min() == null || uniform.max() == null) {
                return "uniform distribution requires min and max";
            }
            if (uniform.min() > uniform.max()) {
                return "uniform requires min <= max (min=" + formatNumber(uniform.min())
                        + ", max=" + formatNumber(uniform.max()) + ")";
            }
            return null;
        }
        if (distribution instanceof TriangularDistribution triangular) {
            if (triangular.min() == null || triangular.mode() == null || triangular.max() == null) {
                return "triangular distribution requires min, mode and max";
            }
            if (triangular.min() > triangular.mode() || triangular.mode() > triangular.max()) {
                return "triangular requires min <= mode <= max (min=" + formatNumber(triangular.min())
                        + ", mode=" + formatNumber(triangular.mode())
                        + ", max=" + formatNumber(triangular.max()) + ")";
            }
            return null;
        }
        if (distribution instanceof NormalDistribution normal) {
            if (normal.mean() == null || normal.stdDev() == null) {
                return "normal distribution requires mean and stdDev";
            }
            if (normal.stdDev() <= 0.0) {
                return "normal requires stdDev > 0, got " + formatNumber(normal.stdDev());
            }
            if (normal.min() != null && normal.max() != null && normal.min() > normal.max()) {
                return "normal truncation bounds require min <= max (min=" + formatNumber(normal.min())
                        + ", max=" + formatNumber(normal.max()) + ")";
            }
            return null;
        }
        if (distribution instanceof LognormalDistribution lognormal) {
            if (lognormal.mu() == null || lognormal.sigma() == null) {
                return "lognormal distribution requires mu and sigma";
            }
            if (lognormal.sigma() <= 0.0) {
                return "lognormal requires sigma > 0, got " + formatNumber(lognormal.sigma());
            }
            return null;
        }
        if (distribution instanceof ExponentialDistribution exponential) {
            if (exponential.mean() == null || exponential.mean() <= 0.0) {
                return "exponential requires mean > 0";
            }
            return null;
        }
        if (distribution instanceof EmpiricalDistribution empirical) {
            List<Double> samples = empirical.samples();
            if (samples == null || samples.isEmpty()) {
                return "empirical distribution requires at least one sample";
            }
            for (Double sample : samples) {
                if (sample == null || sample < 0.0) {
                    return "empirical samples must be non-negative numbers";
                }
            }
            return null;
        }
        return "unsupported distribution type " + distribution.getClass().getSimpleName();
    }

    // ------------------------------------------------------------------ capacity, BOM, due dates, product coverage

    private static void checkCapacity(Scenario scenario, List<Station> stations, List<Violation> out) {
        Double horizon = scenario.simulation() == null ? null : scenario.simulation().horizon();
        if (horizon == null) {
            return;
        }
        List<Shift> shifts = safe(scenario.shifts());
        if (!shiftCalendarValid(shifts, horizon)) {
            // Structural shift problems are reported by SHIFT_WINDOW_INVALID / SHIFT_BREAK_INVALID.
            return;
        }
        double available = availableSeconds(shifts, horizon);
        Map<String, Station> stationById = new LinkedHashMap<>();
        for (Station station : stations) {
            if (station.id() != null) {
                stationById.putIfAbsent(station.id(), station);
            }
        }
        Map<String, Product> productById = new LinkedHashMap<>();
        for (Product product : safe(scenario.products())) {
            if (product != null && product.id() != null) {
                productById.putIfAbsent(product.id(), product);
            }
        }
        Map<String, Double> loadByStation = new LinkedHashMap<>();
        for (Order order : safe(scenario.orders())) {
            if (order == null || order.qty() == null || order.qty() <= 0) {
                continue;
            }
            Product product = productById.get(order.productId());
            if (product == null || product.route() == null) {
                continue;
            }
            for (String stationId : product.route()) {
                Station station = stationId == null ? null : stationById.get(stationId);
                if (station == null) {
                    continue;
                }
                double mean = stationMean(station);
                if (mean > 0.0) {
                    loadByStation.merge(stationId, order.qty() * mean, Double::sum);
                }
            }
        }
        for (Map.Entry<String, Station> entry : stationById.entrySet()) {
            String stationId = entry.getKey();
            double load = loadByStation.getOrDefault(stationId, 0.0);
            if (load > available + EPSILON) {
                out.add(new Violation(
                        CAPACITY_INSUFFICIENT,
                        Severity.error,
                        sortedIds(stationId),
                        "Station " + stationId + " requires " + formatNumber(load)
                                + " s of processing for routed orders but only " + formatNumber(available)
                                + " s of shift time are available within the " + formatNumber(horizon)
                                + " s horizon.",
                        "Add shift capacity, reduce the ordered quantity or add a parallel station for "
                                + stationId + "."));
            }
        }
    }

    private static boolean shiftCalendarValid(List<Shift> shifts, double horizon) {
        for (Shift shift : shifts) {
            if (shift == null) {
                continue;
            }
            if (shift.start() == null || shift.end() == null
                    || shift.start() >= shift.end() || shift.end() > horizon + EPSILON) {
                return false;
            }
            for (ShiftBreak shiftBreak : safe(shift.breaks())) {
                if (shiftBreak == null || shiftBreak.start() == null || shiftBreak.end() == null
                        || shiftBreak.start() >= shiftBreak.end()
                        || shiftBreak.start() < shift.start() || shiftBreak.end() > shift.end()) {
                    return false;
                }
            }
        }
        return true;
    }

    private static double availableSeconds(List<Shift> shifts, double horizon) {
        double total = 0.0;
        for (Shift shift : shifts) {
            if (shift == null) {
                continue;
            }
            double start = Math.max(0.0, shift.start());
            double end = Math.min(horizon, shift.end());
            if (end <= start) {
                continue;
            }
            List<double[]> intervals = new ArrayList<>();
            if (shift.breaks() != null) {
                for (ShiftBreak shiftBreak : shift.breaks()) {
                    if (shiftBreak == null || shiftBreak.start() == null || shiftBreak.end() == null) {
                        continue;
                    }
                    double breakStart = Math.max(start, Math.min(end, shiftBreak.start()));
                    double breakEnd = Math.max(start, Math.min(end, shiftBreak.end()));
                    if (breakEnd > breakStart) {
                        intervals.add(new double[]{breakStart, breakEnd});
                    }
                }
            }
            intervals.sort(Comparator.comparingDouble(interval -> interval[0]));
            double cursor = start;
            double worked = 0.0;
            for (double[] interval : intervals) {
                if (interval[0] > cursor) {
                    worked += Math.min(interval[0], end) - cursor;
                }
                cursor = Math.max(cursor, interval[1]);
            }
            if (cursor < end) {
                worked += end - cursor;
            }
            total += worked;
        }
        return total;
    }

    private static double stationMean(Station station) {
        if (station == null || station.process() == null || station.process().cycleTime() == null) {
            return 0.0;
        }
        try {
            return DistributionSampler.mean(station.process().cycleTime());
        } catch (RuntimeException ex) {
            return 0.0;
        }
    }

    private static void checkProductBom(Scenario scenario, List<Violation> out) {
        for (Product product : safe(scenario.products())) {
            if (product == null || product.id() == null) {
                continue;
            }
            if (product.bom() == null || product.bom().isEmpty()) {
                out.add(new Violation(
                        PRODUCT_BOM_MISSING,
                        Severity.warning,
                        sortedIds(product.id()),
                        "Product " + product.id() + " has an absent or empty bom (no materials declared per unit).",
                        "Declare the material ids consumed per unit in bom of product " + product.id() + "."));
            }
        }
    }

    private static void checkOrderDueDates(Scenario scenario, List<Station> stations, List<Violation> out) {
        Map<String, Station> stationById = new LinkedHashMap<>();
        for (Station station : stations) {
            if (station.id() != null) {
                stationById.putIfAbsent(station.id(), station);
            }
        }
        Map<String, Product> productById = new LinkedHashMap<>();
        for (Product product : safe(scenario.products())) {
            if (product != null && product.id() != null) {
                productById.putIfAbsent(product.id(), product);
            }
        }
        for (Order order : safe(scenario.orders())) {
            if (order == null || order.id() == null || order.dueAt() == null
                    || order.qty() == null || order.qty() <= 0) {
                continue;
            }
            Product product = productById.get(order.productId());
            if (product == null || product.route() == null) {
                continue;
            }
            double perUnit = 0.0;
            for (String stationId : product.route()) {
                Station station = stationId == null ? null : stationById.get(stationId);
                if (station != null) {
                    perUnit += stationMean(station);
                }
            }
            double releaseAt = order.releaseAt() == null ? 0.0 : order.releaseAt();
            double earliestCompletion = releaseAt + order.qty() * perUnit;
            if (earliestCompletion > order.dueAt() + EPSILON) {
                out.add(new Violation(
                        ORDER_DUE_DATE_UNREACHABLE,
                        Severity.warning,
                        sortedIds(order.id()),
                        "Order " + order.id() + " earliest estimated completion is "
                                + formatNumber(earliestCompletion) + " s (releaseAt "
                                + formatNumber(releaseAt) + " s + " + order.qty() + " x "
                                + formatNumber(perUnit) + " s) which exceeds dueAt "
                                + formatNumber(order.dueAt()) + " s.",
                        "Relax dueAt of order " + order.id() + ", release it earlier or add capacity."));
            }
        }
    }

    private static void checkProductsWithoutOrders(Scenario scenario, List<Violation> out) {
        Set<String> referenced = new HashSet<>();
        for (Order order : safe(scenario.orders())) {
            if (order != null && order.productId() != null) {
                referenced.add(order.productId());
            }
        }
        for (Product product : safe(scenario.products())) {
            if (product == null || product.id() == null || referenced.contains(product.id())) {
                continue;
            }
            out.add(new Violation(
                    PRODUCT_WITHOUT_ORDERS,
                    Severity.info,
                    sortedIds(product.id()),
                    "Product " + product.id() + " is not referenced by any order.",
                    "Add a work order for product " + product.id() + " or remove the unused product."));
        }
    }

    // ------------------------------------------------------------------ result

    private static ValidationResult buildResult(String scenarioId, List<Violation> rawViolations) {
        List<Violation> violations = new ArrayList<>(new LinkedHashSet<>(rawViolations));
        violations.sort(VIOLATION_ORDER);

        int errors = 0;
        int warnings = 0;
        int infos = 0;
        for (Violation violation : violations) {
            if (violation.severity() == Severity.error) {
                errors++;
            } else if (violation.severity() == Severity.warning) {
                warnings++;
            } else if (violation.severity() == Severity.info) {
                infos++;
            }
        }
        return new ValidationResult(
                SCHEMA_VERSION,
                scenarioId,
                errors == 0,
                violations,
                new ValidationSummary(errors, warnings, infos));
    }

    // ------------------------------------------------------------------ helpers

    private static <T> List<T> safe(List<T> values) {
        return values == null ? List.of() : values;
    }

    private static List<String> sortedIds(String... ids) {
        return Arrays.stream(ids)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();
    }

    private static String formatNumber(Double value) {
        if (value == null) {
            return "?";
        }
        double number = value;
        if (number == Math.rint(number) && Math.abs(number) < 1e15) {
            return Long.toString((long) number);
        }
        return BigDecimal.valueOf(number)
                .setScale(2, RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString();
    }
}
