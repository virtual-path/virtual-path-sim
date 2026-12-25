package com.virtualpath.sim.support;

import java.util.ArrayList;
import java.util.List;

import com.virtualpath.sim.scenario.Aisle;
import com.virtualpath.sim.scenario.Buffer;
import com.virtualpath.sim.scenario.BufferCapacity;
import com.virtualpath.sim.scenario.Connection;
import com.virtualpath.sim.scenario.ConstantDistribution;
import com.virtualpath.sim.scenario.Distribution;
import com.virtualpath.sim.scenario.EmpiricalDistribution;
import com.virtualpath.sim.scenario.ExponentialDistribution;
import com.virtualpath.sim.scenario.Footprint;
import com.virtualpath.sim.scenario.Line;
import com.virtualpath.sim.scenario.LognormalDistribution;
import com.virtualpath.sim.scenario.NormalDistribution;
import com.virtualpath.sim.scenario.Order;
import com.virtualpath.sim.scenario.Process;
import com.virtualpath.sim.scenario.Product;
import com.virtualpath.sim.scenario.Scenario;
import com.virtualpath.sim.scenario.Shift;
import com.virtualpath.sim.scenario.ShiftBreak;
import com.virtualpath.sim.scenario.SimulationDetail;
import com.virtualpath.sim.scenario.SimulationSettings;
import com.virtualpath.sim.scenario.Station;
import com.virtualpath.sim.scenario.Transform;
import com.virtualpath.sim.scenario.TriangularDistribution;
import com.virtualpath.sim.scenario.UniformDistribution;
import com.virtualpath.sim.scenario.Units;
import com.virtualpath.sim.scenario.Zone;

/**
 * Programmatic builder for test scenarios (no JSON round trip). Stations are laid out along +X
 * with spacing large enough to avoid footprint overlap and clearance violations, so built
 * scenarios also pass {@code ScenarioValidator} unless mutated on purpose.
 */
public final class TestScenarios {

    private TestScenarios() {
    }

    public static ScenarioBuilder line(String scenarioId) {
        return new ScenarioBuilder(scenarioId);
    }

    // ------------------------------------------------------------------ distribution helpers

    public static Distribution constant(double value) {
        return new ConstantDistribution(value);
    }

    public static Distribution uniform(double min, double max) {
        return new UniformDistribution(min, max);
    }

    public static Distribution triangular(double min, double mode, double max) {
        return new TriangularDistribution(min, mode, max);
    }

    public static Distribution normal(double mean, double stdDev) {
        return new NormalDistribution(mean, stdDev, null, null);
    }

    public static Distribution normal(double mean, double stdDev, Double min, Double max) {
        return new NormalDistribution(mean, stdDev, min, max);
    }

    public static Distribution lognormal(double mu, double sigma) {
        return new LognormalDistribution(mu, sigma);
    }

    public static Distribution exponential(double mean) {
        return new ExponentialDistribution(mean);
    }

    public static Distribution empirical(double... samples) {
        List<Double> values = new ArrayList<>();
        for (double sample : samples) {
            values.add(sample);
        }
        return new EmpiricalDistribution(values);
    }

    // ------------------------------------------------------------------ station builder

    public static StationBuilder station(String id) {
        return new StationBuilder(id);
    }

    public static final class StationBuilder {
        private final String id;
        private Distribution cycleTime = constant(5);
        private Double setup;
        private Double mtbf;
        private Double mttr;
        private Double scrapRate;
        private Integer inCapacity;
        private Integer outCapacity;
        private final List<String> tags = new ArrayList<>();

        private StationBuilder(String id) {
            this.id = id;
        }

        public StationBuilder cycle(Distribution cycleTime) {
            this.cycleTime = cycleTime;
            return this;
        }

        public StationBuilder setup(Double setup) {
            this.setup = setup;
            return this;
        }

        public StationBuilder mtbf(Double mtbf) {
            this.mtbf = mtbf;
            return this;
        }

        public StationBuilder mttr(Double mttr) {
            this.mttr = mttr;
            return this;
        }

        public StationBuilder scrap(Double scrapRate) {
            this.scrapRate = scrapRate;
            return this;
        }

        public StationBuilder in(int capacity) {
            this.inCapacity = capacity;
            return this;
        }

        public StationBuilder out(int capacity) {
            this.outCapacity = capacity;
            return this;
        }

        public StationBuilder tag(String tag) {
            this.tags.add(tag);
            return this;
        }

        public Station build(int index) {
            Buffer buffer = null;
            if (inCapacity != null || outCapacity != null) {
                buffer = new Buffer(
                        inCapacity == null ? null : new BufferCapacity(inCapacity),
                        outCapacity == null ? null : new BufferCapacity(outCapacity));
            }
            return new Station(
                    id,
                    id,
                    "eq.test." + id + "@1.0.0",
                    new Transform(List.of(2000.0 + index * 4000.0, 0.0, 5000.0), 0.0, 1.0),
                    new Footprint(List.of(1000.0, 1000.0), 300.0),
                    new Process(cycleTime, setup, mtbf, mttr, scrapRate),
                    buffer,
                    tags.isEmpty() ? null : tags);
        }
    }

    // ------------------------------------------------------------------ scenario builder

    public static final class ScenarioBuilder {
        private final String scenarioId;
        private String name = "Programmatic test scenario";
        private double horizon = 1000.0;
        private Double warmup;
        private List<Integer> seeds = List.of(1);
        private SimulationDetail detail;
        private final List<StationBuilder> stations = new ArrayList<>();
        private final List<Product> products = new ArrayList<>();
        private final List<Order> orders = new ArrayList<>();
        private List<Shift> shifts;
        private List<Aisle> aisles;
        private List<Connection> connections;
        private boolean connectionsExplicit;

        private ScenarioBuilder(String scenarioId) {
            this.scenarioId = scenarioId;
        }

        public ScenarioBuilder name(String name) {
            this.name = name;
            return this;
        }

        public ScenarioBuilder horizon(double horizon) {
            this.horizon = horizon;
            return this;
        }

        public ScenarioBuilder warmup(double warmup) {
            this.warmup = warmup;
            return this;
        }

        public ScenarioBuilder seeds(Integer... seeds) {
            this.seeds = List.of(seeds);
            return this;
        }

        public ScenarioBuilder detail(SimulationDetail detail) {
            this.detail = detail;
            return this;
        }

        public ScenarioBuilder station(StationBuilder station) {
            this.stations.add(station);
            return this;
        }

        public ScenarioBuilder product(String id, String... route) {
            this.products.add(new Product(id, id, List.of(route), List.of("mat_1")));
            return this;
        }

        public ScenarioBuilder productWithBom(String id, List<String> bom, String... route) {
            this.products.add(new Product(id, id, List.of(route), bom));
            return this;
        }

        public ScenarioBuilder order(String id, String productId, int qty) {
            return order(id, productId, qty, null, null, null);
        }

        public ScenarioBuilder order(String id, String productId, int qty, Double releaseAt, Double dueAt,
                Integer priority) {
            this.orders.add(new Order(id, productId, qty, releaseAt, dueAt, priority));
            return this;
        }

        public ScenarioBuilder shifts(Shift... shifts) {
            this.shifts = List.of(shifts);
            return this;
        }

        public ScenarioBuilder shift(String id, double start, double end, ShiftBreak... breaks) {
            this.shifts = List.of(new Shift(id, id, start, end, breaks.length == 0 ? null : List.of(breaks)));
            return this;
        }

        public ScenarioBuilder aisles(Aisle... aisles) {
            this.aisles = List.of(aisles);
            return this;
        }

        /**
         * Omitted connections (implicit zero-time links between consecutive route stations).
         */
        public ScenarioBuilder omitConnections() {
            this.connections = null;
            this.connectionsExplicit = false;
            return this;
        }

        /**
         * Explicit connections; passing none creates an explicit empty connection list.
         */
        public ScenarioBuilder connections(Connection... connections) {
            this.connections = List.of(connections);
            this.connectionsExplicit = true;
            return this;
        }

        public Scenario build() {
            List<Station> builtStations = new ArrayList<>();
            for (int i = 0; i < stations.size(); i++) {
                builtStations.add(stations.get(i).build(i));
            }
            List<Shift> shiftList = shifts != null ? shifts
                    : List.of(new Shift("shift_1", "Shift 1", 0.0, horizon, null));
            SimulationSettings settings = new SimulationSettings(horizon, warmup, seeds, detail);
            return new Scenario(
                    "1.0",
                    scenarioId,
                    name,
                    null,
                    new Units("mm", "s", "Y"),
                    List.of(new Zone("zone_1", "Zone 1",
                            List.of(new Line("line_1", "Line 1", builtStations)))),
                    products,
                    orders,
                    shiftList,
                    aisles,
                    connectionsExplicit ? connections : null,
                    settings,
                    null);
        }
    }
}
