package com.virtualpath.sim.des;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.TreeSet;

import com.virtualpath.sim.scenario.Buffer;
import com.virtualpath.sim.scenario.Connection;
import com.virtualpath.sim.scenario.ConstantDistribution;
import com.virtualpath.sim.scenario.Distribution;
import com.virtualpath.sim.scenario.ExponentialDistribution;
import com.virtualpath.sim.scenario.Line;
import com.virtualpath.sim.scenario.Order;
import com.virtualpath.sim.scenario.Process;
import com.virtualpath.sim.scenario.Product;
import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.Shift;
import com.virtualpath.sim.scenario.ShiftBreak;
import com.virtualpath.sim.scenario.SimulationDetail;
import com.virtualpath.sim.scenario.Station;
import com.virtualpath.sim.scenario.Zone;

/**
 * Deterministic discrete-event simulation kernel (pure Java, no Spring).
 *
 * <p>The kernel simulates a valid Scenario v1 over {@code [0, simulation.horizon]} with a virtual
 * clock and a priority queue of internal events ordered by {@code (time, insertion sequence)}.
 * All random decisions come from {@link DeterministicRng} streams keyed by
 * {@code (scenarioId, seed, streamName)}: cycle time {@code cycle|<stationId>|<jobId>}, scrap
 * draw {@code scrap|<stationId>|<jobId>} and time-to-failure
 * {@code failure|<stationId>|<failureEpoch>}. Running the same scenario and seed always yields
 * identical KPIs and an identical event log.</p>
 *
 * <h2>Flow model</h2>
 * <ul>
 *   <li>Each order releases {@code qty} jobs at {@code releaseAt} (default 0). Jobs arrive at the
 *       first station of their product route and wait in that station's release backlog, ordered
 *       by {@code order.priority} descending, then order index, then unit index ascending. Orders
 *       releasing after the horizon are ignored (warning).</li>
 *   <li>Every station has an input buffer ({@code buffer.in.capacity}, default 0), an output buffer
 *       ({@code buffer.out.capacity}, default 0) and a machine that processes one job at a time.
 *       A capacity of 0 means "no waiting room": an input buffer of 0 requires direct hand-off to
 *       the machine, an output buffer of 0 requires direct hand-off to the next station.</li>
 *   <li>A finished job is pushed to the station's output buffer when it has a positive capacity
 *       and free space; otherwise the machine keeps (holds) the job and becomes {@code blocked}.
 *       A job leaves the output buffer (or the blocked machine) for the next station once its
 *       transfer is ready ({@code finish time + travel time}) and the next station can accept it:
 *       its input buffer has space, or (capacity 0) its machine is free. Travel time is the direct
 *       connection {@code from -> to} when present, otherwise the shortest path travel time over
 *       the explicit {@code connections} graph (Dijkstra); when {@code connections} is omitted
 *       consecutive route stations are implicit links with travel time 0. If {@code connections}
 *       is present but no path exists, travel time is treated as 0 and a warning is recorded.</li>
 *   <li>Scrap: when a job finishes processing, {@code scrap|<stationId>|<jobId>} is compared with
 *       {@code process.scrapRate}; a scrapped unit is counted at that station, does not continue
 *       routing and its downstream visits are cancelled.</li>
 *   <li>Setup: when a station starts a job whose product differs from the product of the previous
 *       job (and {@code process.setup > 0}), it spends {@code setup} seconds in {@code setup}
 *       before starting processing. No setup is applied for the first job.</li>
 *   <li>Failures: when both {@code mtbf} (positive) and {@code mttr} are present, a
 *       time-to-failure ~ Exponential(mean {@code mtbf}) runs while the machine is {@code setup}
 *       or {@code processing} (paused otherwise). On failure the machine is {@code down} for the
 *       constant {@code mttr} seconds (may be 0) and then resumes the interrupted phase with its
 *       remaining work. {@code mtbf} without {@code mttr} disables failures for that station with
 *       a warning.</li>
 *   <li>Shift calendar: work happens only inside shifts minus breaks (clipped to the horizon).
 *       Processing and setup in progress pause at break/off-shift boundaries and resume at the
 *       next on-shift boundary; off-shift time never consumes cycle or setup time. Down time
 *       (repair) continues through breaks.</li>
 * </ul>
 *
 * <h2>Machine states and KPI accumulation</h2>
 * <p>{@code idle}: in-shift, available and no pending visit to this station remains (or paused
 * off-shift). {@code starved}: in-shift, available while at least one future visit to this station
 * is still pending. {@code setup}, {@code processing}, {@code blocked} and {@code down} as
 * described above. State durations are accumulated only inside the KPI window
 * {@code (warmup, horizon]} and inside the shift calendar, so the six fractions add up to 1 over
 * the available shift time. KPI completion counters ({@code completedUnits}, {@code scrapUnits},
 * {@code throughputUnits}, lead times, {@code order.done} based on-time rate) only count activity
 * whose timestamp lies in {@code (warmup, horizon]}.</p>
 */
public final class DesKernel {

    private static final double EPS = 1e-9;

    /**
     * Runs one replication using the detail level stored in the scenario settings.
     */
    public SimulationResult run(Scenario scenario, int seed) {
        Objects.requireNonNull(scenario, "scenario");
        SimulationDetail detail = scenario.simulation() == null || scenario.simulation().detail() == null
                ? SimulationDetail.standard
                : scenario.simulation().detail();
        return run(scenario, seed, detail);
    }

    /**
     * Runs one replication with an explicit event log detail level.
     */
    public SimulationResult run(Scenario scenario, int seed, SimulationDetail detail) {
        Objects.requireNonNull(scenario, "scenario");
        return new Simulation(scenario, seed, detail == null ? SimulationDetail.standard : detail).execute();
    }

    // =====================================================================================
    // Simulation internals
    // =====================================================================================

    private enum MachineState {
        IDLE("idle"),
        SETUP("setup"),
        PROCESSING("processing"),
        BLOCKED("blocked"),
        STARVED("starved"),
        DOWN("down");

        final String json;

        MachineState(String json) {
            this.json = json;
        }

        boolean isWorking() {
            return this == SETUP || this == PROCESSING;
        }
    }

    private enum Phase {
        NONE,
        SETUP,
        PROCESSING
    }

    private static final int EV_ORDER_RELEASE = 0;
    private static final int EV_SHIFT_ON = 1;
    private static final int EV_SHIFT_OFF = 2;
    private static final int EV_PHASE_DONE = 3;
    private static final int EV_FAILURE = 4;
    private static final int EV_REPAIR_DONE = 5;
    private static final int EV_TRANSFER_READY = 6;

    private static final class Event implements Comparable<Event> {
        final double time;
        final long seq;
        final int kind;
        final int index;
        final long token;

        Event(double time, long seq, int kind, int index, long token) {
            this.time = time;
            this.seq = seq;
            this.kind = kind;
            this.index = index;
            this.token = token;
        }

        @Override
        public int compareTo(Event other) {
            int byTime = Double.compare(time, other.time);
            return byTime != 0 ? byTime : Long.compare(seq, other.seq);
        }
    }

    private static final class Edge {
        final int to;
        final double time;

        Edge(int to, double time) {
            this.to = to;
            this.time = time;
        }
    }

    private static final class Piece {
        final double start;
        double end;
        final String ref;

        Piece(double start, double end, String ref) {
            this.start = start;
            this.end = end;
            this.ref = ref;
        }
    }

    private static final class OrderState {
        final int index;
        final String id;
        final String productId;
        final int[] route;
        final int qty;
        final double releaseAt;
        final Double dueAt;
        final int priority;
        int remaining;
        int produced;
        int scrap;
        double doneAt = Double.NaN;

        OrderState(int index, Order order, int[] route, int qty, double releaseAt) {
            this.index = index;
            this.id = order.id();
            this.productId = order.productId();
            this.route = route;
            this.qty = qty;
            this.releaseAt = releaseAt;
            this.dueAt = order.dueAt();
            this.priority = order.priority() == null ? 0 : order.priority();
            this.remaining = qty;
        }
    }

    private static final class Job {
        final long seq;
        final String id;
        final OrderState order;
        final String orderId;
        final String productId;
        final int unitIndex;
        final double releaseAt;
        int routePos;
        double readyAt;
        double currentCycle;

        Job(long seq, OrderState order, int unitIndex) {
            this.seq = seq;
            this.id = "job_" + seq;
            this.order = order;
            this.orderId = order.id;
            this.productId = order.productId;
            this.unitIndex = unitIndex;
            this.releaseAt = order.releaseAt;
        }
    }

    private static final Comparator<Job> RELEASE_ORDER = (a, b) -> {
        int c = Integer.compare(b.order.priority, a.order.priority);
        if (c != 0) {
            return c;
        }
        c = Integer.compare(a.order.index, b.order.index);
        if (c != 0) {
            return c;
        }
        return Integer.compare(a.unitIndex, b.unitIndex);
    };

    private static final class StationState {
        final int index;
        final String id;
        final Distribution cycleTime;
        final double setup;
        final Double mtbf;
        final double mttr;
        final double scrapRate;
        final int inCap;
        final int outCap;

        final ArrayDeque<Job> inQueue = new ArrayDeque<>();
        final ArrayDeque<Job> outQueue = new ArrayDeque<>();
        final PriorityQueue<Job> releaseBacklog = new PriorityQueue<>(RELEASE_ORDER);

        Job jobInMachine;
        Job heldJob;
        Phase phase = Phase.NONE;
        double phaseRemaining;
        double phaseStartedAt;
        boolean phasePaused;
        long phaseToken;
        String currentProductId;

        MachineState state = MachineState.IDLE;
        double stateSince = 0.0;
        final double[] stateTime = new double[MachineState.values().length];

        Double ttfRemaining;
        double ttfActiveSince;
        long failureToken;
        long failureEpoch;
        long repairToken;
        boolean down;

        int completedUnits;
        int scrapUnits;

        StationState(int index, String id, Distribution cycleTime, double setup, Double mtbf, double mttr,
                double scrapRate, int inCap, int outCap) {
            this.index = index;
            this.id = id;
            this.cycleTime = cycleTime;
            this.setup = setup;
            this.mtbf = mtbf;
            this.mttr = mttr;
            this.scrapRate = scrapRate;
            this.inCap = inCap;
            this.outCap = outCap;
        }
    }

    private static final class Simulation {

        private final Scenario scenario;
        private final String scenarioId;
        private final int seed;
        private final SimulationDetail detail;
        private final double horizon;
        private final double warmup;

        private final LinkedHashSet<String> warningSet = new LinkedHashSet<>();

        private final StationState[] stations;
        private final int stationCount;
        private final int[][] predecessors;
        private long[] remainingVisits;

        private final OrderState[] orders;

        private Piece[] shiftPieces = new Piece[0];
        private double[] onStarts = new double[0];
        private double[] onEnds = new double[0];
        private double[] kpiStarts = new double[0];
        private double[] kpiEnds = new double[0];
        private double availableWindow;

        private final boolean connectionsOmitted;
        private List<Edge>[] adjacency;
        private Map<Long, Double> directTravel;
        private double[][] shortest;

        private final PriorityQueue<Event> queue = new PriorityQueue<>();
        private long nextSeq = 0;
        private final TreeSet<Integer> dirty = new TreeSet<>();
        private final ArrayList<SimEvent> log = new ArrayList<>();
        private long jobCounter = 0;

        private int throughputUnits;
        private double leadTimeSum;
        private double[] leadTimes = new double[1024];
        private int leadTimeCount;
        private int ordersCompleted;
        private int ordersOnTime;

        @SuppressWarnings("unchecked")
        Simulation(Scenario scenario, int seed, SimulationDetail detail) {
            this.scenario = scenario;
            this.scenarioId = scenario.scenarioId() == null ? "" : scenario.scenarioId();
            this.seed = seed;
            this.detail = detail;
            this.horizon = scenario.simulation() == null || scenario.simulation().horizon() == null
                    ? 0.0
                    : scenario.simulation().horizon();
            double configuredWarmup = scenario.simulation() == null || scenario.simulation().warmup() == null
                    ? 0.0
                    : scenario.simulation().warmup();
            this.warmup = Math.max(0.0, configuredWarmup);

            // ---------------------------------------------------------------- stations
            Map<String, Integer> stationIndex = new LinkedHashMap<>();
            List<StationState> stationList = new ArrayList<>();
            if (scenario.zones() != null) {
                for (Zone zone : scenario.zones()) {
                    if (zone == null || zone.lines() == null) {
                        continue;
                    }
                    for (Line line : zone.lines()) {
                        if (line == null || line.stations() == null) {
                            continue;
                        }
                        for (Station station : line.stations()) {
                            if (station == null) {
                                continue;
                            }
                            if (station.id() == null) {
                                warn("A station without id was ignored.");
                                continue;
                            }
                            if (stationIndex.containsKey(station.id())) {
                                warn("Duplicate station id '" + station.id() + "' was ignored.");
                                continue;
                            }
                            Process process = station.process();
                            Distribution cycleTime = process != null && process.cycleTime() != null
                                    ? process.cycleTime()
                                    : new ConstantDistribution(0.0);
                            double setup = process != null && process.setup() != null
                                    ? Math.max(0.0, process.setup())
                                    : 0.0;
                            Double mtbf = process == null ? null : process.mtbf();
                            if (mtbf != null && !(mtbf > 0.0)) {
                                mtbf = null;
                            }
                            Double configuredMttr = process == null ? null : process.mttr();
                            if (mtbf != null && configuredMttr == null) {
                                warn("Station '" + station.id()
                                        + "' defines mtbf without mttr; failures are disabled for this station.");
                                mtbf = null;
                            }
                            double mttr = configuredMttr != null ? Math.max(0.0, configuredMttr) : 0.0;
                            double scrapRate = process != null && process.scrapRate() != null
                                    ? Math.min(1.0, Math.max(0.0, process.scrapRate()))
                                    : 0.0;
                            int inCap = 0;
                            int outCap = 0;
                            Buffer buffer = station.buffer();
                            if (buffer != null) {
                                if (buffer.in() != null && buffer.in().capacity() != null) {
                                    inCap = Math.max(0, buffer.in().capacity());
                                }
                                if (buffer.out() != null && buffer.out().capacity() != null) {
                                    outCap = Math.max(0, buffer.out().capacity());
                                }
                            }
                            int idx = stationList.size();
                            stationIndex.put(station.id(), idx);
                            stationList.add(new StationState(idx, station.id(), cycleTime, setup, mtbf, mttr,
                                    scrapRate, inCap, outCap));
                        }
                    }
                }
            }
            this.stations = stationList.toArray(new StationState[0]);
            this.stationCount = stations.length;

            // ---------------------------------------------------------------- products
            Map<String, int[]> productRoutes = new LinkedHashMap<>();
            if (scenario.products() != null) {
                for (Product product : scenario.products()) {
                    if (product == null || product.id() == null) {
                        continue;
                    }
                    if (productRoutes.containsKey(product.id())) {
                        warn("Duplicate product id '" + product.id() + "' was ignored.");
                        continue;
                    }
                    List<Integer> route = new ArrayList<>();
                    if (product.route() != null) {
                        for (String stationId : product.route()) {
                            Integer idx = stationId == null ? null : stationIndex.get(stationId);
                            if (idx == null) {
                                warn("Product '" + product.id() + "' route references unknown station '"
                                        + stationId + "'; the station was skipped.");
                                continue;
                            }
                            route.add(idx);
                        }
                    }
                    if (route.isEmpty()) {
                        warn("Product '" + product.id() + "' has no routable station; its orders are ignored.");
                    }
                    int[] routeArray = new int[route.size()];
                    for (int i = 0; i < route.size(); i++) {
                        routeArray[i] = route.get(i);
                    }
                    productRoutes.put(product.id(), routeArray);
                }
            }

            // ---------------------------------------------------------------- orders
            List<OrderState> orderList = new ArrayList<>();
            if (scenario.orders() != null) {
                for (Order order : scenario.orders()) {
                    if (order == null || order.id() == null) {
                        continue;
                    }
                    int[] route = order.productId() == null ? null : productRoutes.get(order.productId());
                    if (route == null) {
                        warn("Order '" + order.id() + "' references unknown product '" + order.productId()
                                + "'; the order was ignored.");
                        continue;
                    }
                    if (route.length == 0) {
                        warn("Order '" + order.id() + "' has no routable stations; the order was ignored.");
                        continue;
                    }
                    int qty = order.qty() == null ? 0 : order.qty();
                    if (qty <= 0) {
                        warn("Order '" + order.id() + "' has non-positive qty and was ignored.");
                        continue;
                    }
                    double releaseAt = order.releaseAt() == null ? 0.0 : order.releaseAt();
                    if (releaseAt > horizon + EPS) {
                        warn("Order '" + order.id() + "' releases at " + formatNumber(releaseAt)
                                + " s after the horizon and was ignored.");
                        continue;
                    }
                    releaseAt = Math.max(0.0, Math.min(releaseAt, horizon));
                    orderList.add(new OrderState(orderList.size(), order, route, qty, releaseAt));
                }
            }
            this.orders = orderList.toArray(new OrderState[0]);

            // ---------------------------------------------------------------- visits & predecessors
            this.remainingVisits = new long[stationCount];
            TreeSet<Integer>[] predSets = new TreeSet[stationCount];
            for (int i = 0; i < stationCount; i++) {
                predSets[i] = new TreeSet<>();
            }
            for (OrderState order : orders) {
                for (int idx : order.route) {
                    remainingVisits[idx] += order.qty;
                }
                for (int k = 0; k + 1 < order.route.length; k++) {
                    predSets[order.route[k + 1]].add(order.route[k]);
                }
            }
            this.predecessors = new int[stationCount][];
            for (int i = 0; i < stationCount; i++) {
                predecessors[i] = predSets[i].stream().mapToInt(Integer::intValue).toArray();
            }

            // ---------------------------------------------------------------- transport
            this.connectionsOmitted = scenario.connections() == null;
            if (!connectionsOmitted) {
                this.adjacency = new List[stationCount];
                for (int i = 0; i < stationCount; i++) {
                    adjacency[i] = new ArrayList<>();
                }
                Map<Long, Double> minEdge = new HashMap<>();
                for (Connection connection : scenario.connections()) {
                    if (connection == null) {
                        continue;
                    }
                    Integer from = connection.from() == null ? null : stationIndex.get(connection.from());
                    Integer to = connection.to() == null ? null : stationIndex.get(connection.to());
                    if (from == null || to == null) {
                        warn("Connection '" + connection.from() + "' -> '" + connection.to()
                                + "' references an unknown station and was ignored.");
                        continue;
                    }
                    double travel = connection.travelTime() == null ? 0.0 : Math.max(0.0, connection.travelTime());
                    long key = ((long) from << 32) | (to & 0xFFFFFFFFL);
                    minEdge.merge(key, travel, Math::min);
                }
                this.directTravel = minEdge;
                minEdge.entrySet().stream()
                        .sorted(Map.Entry.comparingByKey())
                        .forEach(entry -> {
                            int from = (int) (entry.getKey() >>> 32);
                            int to = (int) (long) entry.getKey();
                            adjacency[from].add(new Edge(to, entry.getValue()));
                        });
                this.shortest = new double[stationCount][];
            }

            // ---------------------------------------------------------------- shift calendar
            buildCalendar();
        }

        // ------------------------------------------------------------------ setup helpers

        private void warn(String message) {
            warningSet.add(message);
        }

        private static Map<String, Object> data(Object... keyValues) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (int i = 0; i + 1 < keyValues.length; i += 2) {
                map.put((String) keyValues[i], keyValues[i + 1]);
            }
            return map;
        }

        private static String formatNumber(double value) {
            if (value == Math.rint(value) && Math.abs(value) < 1e15) {
                return Long.toString((long) value);
            }
            return Double.toString(value);
        }

        private boolean logs(String type, String state) {
            return switch (detail) {
                case full -> true;
                case standard -> !(SimEvent.BUFFER_PUSH.equals(type) || SimEvent.BUFFER_POP.equals(type));
                case minimal -> SimEvent.ORDER_DONE.equals(type) || SimEvent.SHIFT_CHANGE.equals(type)
                        || (SimEvent.MACHINE_STATE.equals(type) && MachineState.DOWN.json.equals(state));
            };
        }

        private void schedule(double time, int kind, int index, long token) {
            queue.add(new Event(time, nextSeq++, kind, index, token));
        }

        // ------------------------------------------------------------------ calendar

        @SuppressWarnings("unchecked")
        private void buildCalendar() {
            List<Piece> pieces = new ArrayList<>();
            List<Shift> shifts = scenario.shifts() == null ? List.of() : scenario.shifts();
            for (int i = 0; i < shifts.size(); i++) {
                Shift shift = shifts.get(i);
                if (shift == null || shift.start() == null || shift.end() == null) {
                    continue;
                }
                String ref = shift.id() != null ? shift.id() : "shift_" + (i + 1);
                if (shift.start() >= shift.end()) {
                    warn("Shift " + ref + " has start >= end and was ignored.");
                    continue;
                }
                double start = Math.max(0.0, shift.start());
                double end = Math.min(horizon, shift.end());
                if (end <= start) {
                    warn("Shift " + ref + " lies outside the simulation horizon and was ignored.");
                    continue;
                }
                List<double[]> breaks = new ArrayList<>();
                if (shift.breaks() != null) {
                    for (ShiftBreak shiftBreak : shift.breaks()) {
                        if (shiftBreak == null || shiftBreak.start() == null || shiftBreak.end() == null) {
                            continue;
                        }
                        double breakStart = Math.max(start, Math.min(end, shiftBreak.start()));
                        double breakEnd = Math.max(start, Math.min(end, shiftBreak.end()));
                        if (breakEnd > breakStart) {
                            breaks.add(new double[]{breakStart, breakEnd});
                        }
                    }
                }
                breaks.sort(Comparator.comparingDouble(interval -> interval[0]));
                double cursor = start;
                for (double[] interval : breaks) {
                    if (interval[0] > cursor) {
                        pieces.add(new Piece(cursor, Math.min(interval[0], end), ref));
                    }
                    if (interval[1] > cursor) {
                        cursor = interval[1];
                    }
                }
                if (cursor < end) {
                    pieces.add(new Piece(cursor, end, ref));
                }
            }
            pieces.sort(Comparator.comparingDouble(piece -> piece.start));
            List<Piece> merged = new ArrayList<>();
            for (Piece piece : pieces) {
                if (piece.end <= piece.start) {
                    continue;
                }
                if (!merged.isEmpty()) {
                    Piece last = merged.get(merged.size() - 1);
                    if (piece.start <= last.end + 1e-12) {
                        if (piece.end > last.end) {
                            last.end = piece.end;
                        }
                        continue;
                    }
                }
                merged.add(piece);
            }
            shiftPieces = merged.toArray(new Piece[0]);
            onStarts = new double[shiftPieces.length];
            onEnds = new double[shiftPieces.length];
            List<double[]> kpiIntervals = new ArrayList<>();
            for (int i = 0; i < shiftPieces.length; i++) {
                onStarts[i] = shiftPieces[i].start;
                onEnds[i] = shiftPieces[i].end;
                double a = Math.max(onStarts[i], warmup);
                double b = Math.min(onEnds[i], horizon);
                if (b > a) {
                    kpiIntervals.add(new double[]{a, b});
                }
            }
            kpiStarts = new double[kpiIntervals.size()];
            kpiEnds = new double[kpiIntervals.size()];
            availableWindow = 0.0;
            for (int i = 0; i < kpiIntervals.size(); i++) {
                kpiStarts[i] = kpiIntervals.get(i)[0];
                kpiEnds[i] = kpiIntervals.get(i)[1];
                availableWindow += kpiEnds[i] - kpiStarts[i];
            }
        }

        private boolean isOn(double t) {
            int lo = 0;
            int hi = onStarts.length - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                if (t < onStarts[mid]) {
                    hi = mid - 1;
                } else if (t >= onEnds[mid]) {
                    lo = mid + 1;
                } else {
                    return true;
                }
            }
            return false;
        }

        private boolean inKpiWindow(double t) {
            return t > warmup + EPS && t <= horizon + EPS;
        }

        // ------------------------------------------------------------------ transport

        private double[] shortestFrom(int from) {
            double[] cached = shortest[from];
            if (cached != null) {
                return cached;
            }
            int n = stationCount;
            double[] dist = new double[n];
            Arrays.fill(dist, Double.NaN);
            boolean[] visited = new boolean[n];
            dist[from] = 0.0;
            for (int iter = 0; iter < n; iter++) {
                int u = -1;
                double best = Double.POSITIVE_INFINITY;
                for (int i = 0; i < n; i++) {
                    if (!visited[i] && !Double.isNaN(dist[i]) && dist[i] < best) {
                        best = dist[i];
                        u = i;
                    }
                }
                if (u < 0) {
                    break;
                }
                visited[u] = true;
                for (Edge edge : adjacency[u]) {
                    double candidate = dist[u] + edge.time;
                    if (Double.isNaN(dist[edge.to]) || candidate < dist[edge.to]) {
                        dist[edge.to] = candidate;
                    }
                }
            }
            shortest[from] = dist;
            return dist;
        }

        private double travelTime(int fromIdx, int toIdx) {
            if (connectionsOmitted || fromIdx == toIdx) {
                return 0.0;
            }
            // A direct connection from -> to always wins over any (possibly shorter) indirect path.
            Double direct = directTravel.get(((long) fromIdx << 32) | (toIdx & 0xFFFFFFFFL));
            if (direct != null) {
                return direct;
            }
            double distance = shortestFrom(fromIdx)[toIdx];
            if (Double.isNaN(distance)) {
                warn("No connection path from '" + stations[fromIdx].id + "' to '" + stations[toIdx].id
                        + "'; travel time was treated as 0.");
                return 0.0;
            }
            return distance;
        }

        // ------------------------------------------------------------------ main loop

        SimulationResult execute() {
            for (int i = 0; i < shiftPieces.length; i++) {
                schedule(shiftPieces[i].start, EV_SHIFT_ON, i, 0L);
                if (shiftPieces[i].end < horizon - EPS) {
                    schedule(shiftPieces[i].end, EV_SHIFT_OFF, i, 0L);
                }
            }
            for (int i = 0; i < orders.length; i++) {
                schedule(orders[i].releaseAt, EV_ORDER_RELEASE, i, 0L);
            }

            while (!queue.isEmpty()) {
                Event event = queue.peek();
                if (event.time > horizon + EPS) {
                    break;
                }
                queue.poll();
                double t = Math.min(event.time, horizon);
                switch (event.kind) {
                    case EV_ORDER_RELEASE -> releaseOrder(event.index, t);
                    case EV_SHIFT_ON -> onShiftOn(event.index, t);
                    case EV_SHIFT_OFF -> onShiftOff(event.index, t);
                    case EV_PHASE_DONE -> onPhaseDone(event.index, event.token, t);
                    case EV_FAILURE -> onFailure(event.index, event.token, t);
                    case EV_REPAIR_DONE -> onRepairDone(event.index, event.token, t);
                    case EV_TRANSFER_READY -> {
                        dirty.add(event.index);
                        pump(t);
                    }
                    default -> throw new IllegalStateException("Unknown event kind " + event.kind);
                }
                if (!dirty.isEmpty() && event.kind != EV_SHIFT_OFF) {
                    pump(t);
                }
            }
            return finish();
        }

        // ------------------------------------------------------------------ event handlers

        private void releaseOrder(int orderIdx, double t) {
            OrderState order = orders[orderIdx];
            int first = order.route[0];
            StationState firstStation = stations[first];
            boolean logArrive = logs(SimEvent.JOB_ARRIVE, null);
            for (int unit = 0; unit < order.qty; unit++) {
                Job job = new Job(++jobCounter, order, unit);
                if (logArrive) {
                    log.add(new SimEvent(t, SimEvent.JOB_ARRIVE, job.id, SimEvent.ENTITY_JOB, null,
                            order.id, order.productId, firstStation.id, data("unit", unit + 1)));
                }
                firstStation.releaseBacklog.add(job);
            }
            dirty.add(first);
            pump(t);
        }

        private void onShiftOn(int pieceIdx, double t) {
            if (logs(SimEvent.SHIFT_CHANGE, null)) {
                log.add(new SimEvent(t, SimEvent.SHIFT_CHANGE, shiftPieces[pieceIdx].ref, SimEvent.ENTITY_SHIFT,
                        null, null, null, null, data("state", "on")));
            }
            for (int i = 0; i < stationCount; i++) {
                dirty.add(i);
            }
            pump(t);
        }

        private void onShiftOff(int pieceIdx, double t) {
            boolean logShift = logs(SimEvent.SHIFT_CHANGE, null);
            if (logShift) {
                log.add(new SimEvent(t, SimEvent.SHIFT_CHANGE, shiftPieces[pieceIdx].ref, SimEvent.ENTITY_SHIFT,
                        null, null, null, null, data("state", "off")));
            }
            for (int i = 0; i < stationCount; i++) {
                StationState s = stations[i];
                if (s.state.isWorking() && s.jobInMachine != null) {
                    pausePhase(s, t);
                    setState(s, i, MachineState.IDLE, t, s.jobInMachine.orderId, s.jobInMachine.productId,
                            "off_shift");
                }
            }
        }

        private void onPhaseDone(int idx, long token, double t) {
            StationState s = stations[idx];
            if (token != s.phaseToken || s.down || s.jobInMachine == null) {
                return;
            }
            if (s.phase == Phase.SETUP) {
                beginProcessing(s, idx, s.jobInMachine, t);
            } else if (s.phase == Phase.PROCESSING) {
                completeProcessing(s, idx, s.jobInMachine, t);
            }
        }

        private void onFailure(int idx, long token, double t) {
            StationState s = stations[idx];
            if (token != s.failureToken || !s.state.isWorking() || s.jobInMachine == null) {
                return;
            }
            pausePhase(s, t);
            s.down = true;
            setState(s, idx, MachineState.DOWN, t, s.jobInMachine.orderId, s.jobInMachine.productId, "failure");
            s.ttfRemaining = null;
            s.failureEpoch++;
            s.repairToken++;
            schedule(t + s.mttr, EV_REPAIR_DONE, idx, s.repairToken);
        }

        private void onRepairDone(int idx, long token, double t) {
            StationState s = stations[idx];
            if (token != s.repairToken || !s.down) {
                return;
            }
            s.down = false;
            Job job = s.jobInMachine;
            if (job == null) {
                dirty.add(idx);
                pump(t);
                return;
            }
            if (isOn(t)) {
                resumePhase(s, idx, t, "repaired");
            } else {
                setState(s, idx, MachineState.IDLE, t, job.orderId, job.productId, "repaired_off_shift");
            }
        }

        // ------------------------------------------------------------------ machine phases

        private void pausePhase(StationState s, double t) {
            double elapsed = t - s.phaseStartedAt;
            if (elapsed > 0) {
                s.phaseRemaining -= elapsed;
            }
            if (s.phaseRemaining < 0) {
                s.phaseRemaining = 0;
            }
            s.phasePaused = true;
            s.phaseToken++;
        }

        private void resumePhase(StationState s, int idx, double t, String reason) {
            Job job = s.jobInMachine;
            s.phasePaused = false;
            s.phaseStartedAt = t;
            MachineState resumed = s.phase == Phase.SETUP ? MachineState.SETUP : MachineState.PROCESSING;
            setState(s, idx, resumed, t, job.orderId, job.productId, reason);
            s.phaseToken++;
            schedule(t + s.phaseRemaining, EV_PHASE_DONE, idx, s.phaseToken);
        }

        private void startJob(StationState s, int idx, Job job, double t) {
            s.jobInMachine = job;
            s.phasePaused = false;
            if (logs(SimEvent.JOB_START, null)) {
                log.add(new SimEvent(t, SimEvent.JOB_START, job.id, SimEvent.ENTITY_JOB, null,
                        job.orderId, job.productId, s.id, data("visit", job.routePos + 1)));
            }
            boolean needsSetup = s.setup > 0.0 && s.currentProductId != null
                    && !s.currentProductId.equals(job.productId);
            s.currentProductId = job.productId;
            if (needsSetup) {
                s.phase = Phase.SETUP;
                s.phaseRemaining = s.setup;
                s.phaseStartedAt = t;
                setState(s, idx, MachineState.SETUP, t, job.orderId, job.productId, "product_change");
                s.phaseToken++;
                schedule(t + s.setup, EV_PHASE_DONE, idx, s.phaseToken);
            } else {
                beginProcessing(s, idx, job, t);
            }
        }

        private void beginProcessing(StationState s, int idx, Job job, double t) {
            s.phase = Phase.PROCESSING;
            double cycle = DistributionSampler.sample(s.cycleTime,
                    DeterministicRng.forStream(scenarioId, seed, "cycle|" + s.id + "|" + job.id));
            if (!(cycle >= 0.0)) {
                cycle = 0.0;
            }
            if (cycle > 1e12) {
                cycle = 1e12;
            }
            job.currentCycle = cycle;
            s.phaseRemaining = cycle;
            s.phasePaused = false;
            s.phaseStartedAt = t;
            setState(s, idx, MachineState.PROCESSING, t, job.orderId, job.productId, null);
            s.phaseToken++;
            schedule(t + cycle, EV_PHASE_DONE, idx, s.phaseToken);
        }

        private void completeProcessing(StationState s, int idx, Job job, double t) {
            s.jobInMachine = null;
            s.phase = Phase.NONE;
            s.phasePaused = false;
            if (s.inCap == 0) {
                notifyPredecessors(idx);
            }
            boolean scrapped = s.scrapRate > 0.0
                    && DeterministicRng.forStream(scenarioId, seed, "scrap|" + s.id + "|" + job.id).nextDouble()
                            < s.scrapRate;
            if (logs(SimEvent.JOB_FINISH, null)) {
                log.add(new SimEvent(t, SimEvent.JOB_FINISH, job.id, SimEvent.ENTITY_JOB, null,
                        job.orderId, job.productId, s.id,
                        data("scrapped", scrapped, "cycleTime", job.currentCycle)));
            }
            int routePos = job.routePos;
            remainingVisits[idx]--;
            boolean inWindow = inKpiWindow(t);
            if (scrapped) {
                if (inWindow) {
                    s.scrapUnits++;
                }
                for (int k = routePos + 1; k < job.order.route.length; k++) {
                    int downstream = job.order.route[k];
                    remainingVisits[downstream]--;
                    if (remainingVisits[downstream] == 0) {
                        dirty.add(downstream);
                    }
                }
                disposeUnit(job.order, true, t);
                dirty.add(idx);
                pump(t);
                return;
            }
            if (inWindow) {
                s.completedUnits++;
            }
            if (routePos + 1 >= job.order.route.length) {
                if (inWindow) {
                    throughputUnits++;
                    addLeadTime(t - job.releaseAt);
                }
                disposeUnit(job.order, false, t);
                dirty.add(idx);
                pump(t);
                return;
            }
            int nextIdx = job.order.route[routePos + 1];
            job.routePos = routePos + 1;
            job.readyAt = t + travelTime(idx, nextIdx);
            if (job.readyAt > t + EPS && job.readyAt <= horizon + EPS) {
                schedule(job.readyAt, EV_TRANSFER_READY, idx, 0L);
            }
            if (s.outCap > 0 && s.outQueue.size() < s.outCap) {
                s.outQueue.add(job);
                emitBuffer(SimEvent.BUFFER_PUSH, s, "out", job, t);
            } else {
                s.heldJob = job;
            }
            dirty.add(idx);
            pump(t);
        }

        private void disposeUnit(OrderState order, boolean scrapped, double t) {
            if (scrapped) {
                order.scrap++;
            } else {
                order.produced++;
            }
            order.remaining--;
            if (order.remaining > 0) {
                return;
            }
            order.doneAt = t;
            boolean onTime = order.dueAt == null || t <= order.dueAt + EPS;
            if (logs(SimEvent.ORDER_DONE, null)) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("produced", order.produced);
                payload.put("scrap", order.scrap);
                if (order.dueAt != null) {
                    payload.put("dueAt", order.dueAt);
                    payload.put("onTime", onTime);
                }
                log.add(new SimEvent(t, SimEvent.ORDER_DONE, order.id, SimEvent.ENTITY_ORDER, null,
                        order.id, order.productId, null, payload));
            }
            if (inKpiWindow(t)) {
                ordersCompleted++;
                if (onTime) {
                    ordersOnTime++;
                }
            }
        }

        private void addLeadTime(double leadTime) {
            if (leadTimeCount == leadTimes.length) {
                leadTimes = Arrays.copyOf(leadTimes, leadTimes.length * 2);
            }
            leadTimes[leadTimeCount++] = leadTime;
        }

        // ------------------------------------------------------------------ state & failure clock

        private void accrue(StationState s, double t) {
            double from = s.stateSince;
            double to = Math.min(t, horizon);
            if (to > from && kpiStarts.length > 0 && from < horizon) {
                double total = 0.0;
                for (int k = 0; k < kpiStarts.length; k++) {
                    double lo = Math.max(from, kpiStarts[k]);
                    double hi = Math.min(to, kpiEnds[k]);
                    if (hi > lo) {
                        total += hi - lo;
                    }
                }
                s.stateTime[s.state.ordinal()] += total;
            }
            s.stateSince = t;
        }

        private void setState(StationState s, int idx, MachineState newState, double t,
                String orderId, String productId, String reason) {
            MachineState old = s.state;
            if (old != newState) {
                accrue(s, t);
                boolean oldWorking = old.isWorking();
                boolean newWorking = newState.isWorking();
                if (oldWorking && !newWorking) {
                    pauseFailureClock(s, t);
                }
                s.state = newState;
                s.stateSince = t;
                if (!oldWorking && newWorking) {
                    armFailureClock(s, idx, t);
                }
            }
            if (logs(SimEvent.MACHINE_STATE, newState.json)) {
                log.add(new SimEvent(t, SimEvent.MACHINE_STATE, s.id, SimEvent.ENTITY_MACHINE, newState.json,
                        orderId, productId, null, reason == null ? null : data("reason", reason)));
            }
        }

        private void pauseFailureClock(StationState s, double t) {
            if (s.failureToken != 0L) {
                s.ttfRemaining -= (t - s.ttfActiveSince);
                if (s.ttfRemaining < 0.0) {
                    s.ttfRemaining = 0.0;
                }
                s.failureToken++;
            }
        }

        private void armFailureClock(StationState s, int idx, double t) {
            if (s.mtbf == null) {
                return;
            }
            if (s.ttfRemaining == null) {
                double ttf = DistributionSampler.sample(new ExponentialDistribution(s.mtbf),
                        DeterministicRng.forStream(scenarioId, seed, "failure|" + s.id + "|" + s.failureEpoch));
                if (!(ttf >= 0.0)) {
                    ttf = 0.0;
                }
                s.ttfRemaining = ttf;
            }
            s.ttfActiveSince = t;
            s.failureToken++;
            schedule(t + s.ttfRemaining, EV_FAILURE, idx, s.failureToken);
        }

        // ------------------------------------------------------------------ buffers & transport

        private void emitBuffer(String type, StationState s, String which, Job job, double t) {
            if (!logs(type, null)) {
                return;
            }
            boolean input = "in".equals(which);
            int occupancy = input ? s.inQueue.size() : s.outQueue.size();
            int capacity = input ? s.inCap : s.outCap;
            log.add(new SimEvent(t, type, s.id + "." + which, SimEvent.ENTITY_BUFFER, null,
                    job.orderId, job.productId, s.id,
                    data("jobId", job.id, "occupancy", occupancy, "capacity", capacity)));
        }

        private boolean canAccept(StationState target, double t) {
            if (target.down || !isOn(t)) {
                return false;
            }
            if (target.inCap > 0) {
                return target.inQueue.size() < target.inCap;
            }
            return target.jobInMachine == null && target.heldJob == null;
        }

        private void deliver(Job job, StationState target, int targetIdx, double t) {
            if (target.inCap > 0) {
                target.inQueue.add(job);
                emitBuffer(SimEvent.BUFFER_PUSH, target, "in", job, t);
                dirty.add(targetIdx);
            } else {
                startJob(target, targetIdx, job, t);
            }
        }

        private void notifyPredecessors(int idx) {
            for (int p : predecessors[idx]) {
                StationState pred = stations[p];
                if (pred.heldJob != null || !pred.outQueue.isEmpty()) {
                    dirty.add(p);
                }
            }
        }

        private void pump(double t) {
            while (!dirty.isEmpty()) {
                int i = dirty.pollFirst();
                act(stations[i], i, t);
            }
        }

        private void act(StationState s, int idx, double t) {
            if (!isOn(t) || s.down) {
                return;
            }
            if (s.phasePaused && s.jobInMachine != null && s.phase != Phase.NONE) {
                resumePhase(s, idx, t, "resume");
                return;
            }
            boolean freedDirect = false;
            while (true) {
                boolean changed = false;
                // A. top up the input buffer from this station's order release backlog
                if (s.inCap > 0) {
                    while (s.inQueue.size() < s.inCap && !s.releaseBacklog.isEmpty()) {
                        Job job = s.releaseBacklog.poll();
                        s.inQueue.add(job);
                        emitBuffer(SimEvent.BUFFER_PUSH, s, "in", job, t);
                        changed = true;
                    }
                }
                // B. free machine: take the next job or settle into starved / idle
                if (s.jobInMachine == null && s.heldJob == null) {
                    Job next = null;
                    if (!s.inQueue.isEmpty()) {
                        next = s.inQueue.poll();
                        emitBuffer(SimEvent.BUFFER_POP, s, "in", next, t);
                        changed = true;
                        notifyPredecessors(idx);
                    } else if (s.inCap == 0 && !s.releaseBacklog.isEmpty()) {
                        next = s.releaseBacklog.poll();
                    }
                    if (next != null) {
                        startJob(s, idx, next, t);
                    } else {
                        MachineState target = remainingVisits[idx] > 0 ? MachineState.STARVED : MachineState.IDLE;
                        if (s.state != target) {
                            setState(s, idx, target, t, null, null, null);
                        }
                    }
                }
                // C. finished job held by the machine because the output side is full / unbuffered
                if (s.heldJob != null) {
                    Job job = s.heldJob;
                    int nextIdx = job.order.route[job.routePos];
                    StationState next = stations[nextIdx];
                    if (s.outCap > 0 && s.outQueue.size() < s.outCap) {
                        s.heldJob = null;
                        s.outQueue.add(job);
                        emitBuffer(SimEvent.BUFFER_PUSH, s, "out", job, t);
                        changed = true;
                    } else if (s.outCap == 0 && job.readyAt <= t + EPS && canAccept(next, t)) {
                        s.heldJob = null;
                        deliver(job, next, nextIdx, t);
                        changed = true;
                        freedDirect = true;
                    } else if (s.state != MachineState.BLOCKED) {
                        setState(s, idx, MachineState.BLOCKED, t, job.orderId, job.productId, "output_blocked");
                    }
                }
                // D. hand jobs waiting in the output buffer to the next station (also while a
                // finished job is still held by the machine: draining frees space for it)
                while (!s.outQueue.isEmpty()) {
                    Job job = s.outQueue.peek();
                    if (job.readyAt > t + EPS) {
                        break;
                    }
                    int nextIdx = job.order.route[job.routePos];
                    StationState next = stations[nextIdx];
                    if (!canAccept(next, t)) {
                        break;
                    }
                    s.outQueue.poll();
                    emitBuffer(SimEvent.BUFFER_POP, s, "out", job, t);
                    deliver(job, next, nextIdx, t);
                    changed = true;
                }
                if (!changed) {
                    break;
                }
            }
            if (freedDirect && s.inCap == 0 && s.jobInMachine == null && s.heldJob == null) {
                notifyPredecessors(idx);
            }
        }

        // ------------------------------------------------------------------ results

        private SimulationResult finish() {
            for (int i = 0; i < stationCount; i++) {
                accrue(stations[i], horizon);
            }

            List<StationKpi> stationKpis = new ArrayList<>(stationCount);
            double utilizationSum = 0.0;
            double utilizationMax = 0.0;
            int totalScrap = 0;
            Integer[] order = new Integer[stationCount];
            for (int i = 0; i < stationCount; i++) {
                StationState s = stations[i];
                order[i] = i;
                double available = availableWindow;
                double processing = s.stateTime[MachineState.PROCESSING.ordinal()];
                double setup = s.stateTime[MachineState.SETUP.ordinal()];
                double blocked = s.stateTime[MachineState.BLOCKED.ordinal()];
                double starved = s.stateTime[MachineState.STARVED.ordinal()];
                double down = s.stateTime[MachineState.DOWN.ordinal()];
                double idle = s.stateTime[MachineState.IDLE.ordinal()];
                double processingFraction = fraction(processing, available);
                double setupFraction = fraction(setup, available);
                double blockedFraction = fraction(blocked, available);
                double starvedFraction = fraction(starved, available);
                double downFraction = fraction(down, available);
                double idleFraction = fraction(idle, available);
                double utilization = processingFraction + setupFraction;
                double availability = available > 0.0 ? clamp01(1.0 - downFraction) : 0.0;
                int processedUnits = s.completedUnits + s.scrapUnits;
                double quality = processedUnits > 0 ? (double) s.completedUnits / processedUnits : 0.0;
                double operating = available - down;
                double meanCycle = DistributionSampler.mean(s.cycleTime);
                double performance = operating > 0.0 ? meanCycle * processedUnits / operating : 0.0;
                double oee = availability * performance * quality;
                stationKpis.add(new StationKpi(
                        s.id, available, processing, setup, blocked, starved, down, idle,
                        utilization, processingFraction, setupFraction, blockedFraction, starvedFraction,
                        downFraction, idleFraction, s.completedUnits, s.scrapUnits,
                        availability, performance, quality, oee));
                utilizationSum += utilization;
                utilizationMax = Math.max(utilizationMax, utilization);
                totalScrap += s.scrapUnits;
            }

            Arrays.sort(order, (a, b) -> {
                StationKpi ka = stationKpis.get(a);
                StationKpi kb = stationKpis.get(b);
                int c = Double.compare(kb.utilization(), ka.utilization());
                if (c != 0) {
                    return c;
                }
                return ka.stationId().compareTo(kb.stationId());
            });
            List<BottleneckRank> bottlenecks = new ArrayList<>(stationCount);
            for (int rank = 0; rank < stationCount; rank++) {
                StationKpi kpi = stationKpis.get(order[rank]);
                bottlenecks.add(new BottleneckRank(rank + 1, kpi.stationId(), kpi.utilization(),
                        kpi.blockedFraction(), kpi.starvedFraction()));
            }

            double leadTimeAvg = 0.0;
            double leadTimeP95 = 0.0;
            if (leadTimeCount > 0) {
                double[] samples = Arrays.copyOf(leadTimes, leadTimeCount);
                Arrays.sort(samples);
                for (double sample : samples) {
                    leadTimeSum += sample;
                }
                leadTimeAvg = leadTimeSum / leadTimeCount;
                int p95Index = (int) Math.ceil(0.95 * leadTimeCount) - 1;
                if (p95Index < 0) {
                    p95Index = 0;
                }
                if (p95Index >= leadTimeCount) {
                    p95Index = leadTimeCount - 1;
                }
                leadTimeP95 = samples[p95Index];
            }
            double onTimeRate = ordersCompleted > 0 ? (double) ordersOnTime / ordersCompleted : 1.0;
            double averageUtilization = stationCount > 0 ? utilizationSum / stationCount : 0.0;

            SimKpi kpi = new SimKpi(
                    scenarioId, seed, detail, horizon, warmup,
                    throughputUnits, leadTimeAvg, leadTimeP95, onTimeRate,
                    ordersCompleted, ordersOnTime, totalScrap,
                    averageUtilization, utilizationMax,
                    stationKpis, bottlenecks, List.copyOf(warningSet), log.size());
            return new SimulationResult(kpi, log);
        }

        private static double fraction(double seconds, double available) {
            return available > 0.0 ? seconds / available : 0.0;
        }

        private static double clamp01(double value) {
            return Math.max(0.0, Math.min(1.0, value));
        }
    }
}
