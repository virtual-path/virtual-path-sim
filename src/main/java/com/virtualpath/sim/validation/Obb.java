package com.virtualpath.sim.validation;

import com.virtualpath.sim.scenario.Footprint;
import com.virtualpath.sim.scenario.Station;
import com.virtualpath.sim.scenario.Transform;

/**
 * Oriented bounding box (rectangle) on the X/Z plane, used for footprint overlap and
 * clearance checks.
 *
 * <p>A station footprint is a rectangle of {@code size = [width, depth]} centred on
 * {@code transform.pos} (X and Z components) and rotated by {@code rotY} degrees. Overlap is
 * decided with the Separating Axis Theorem (SAT); the edge-to-edge distance of two
 * non-overlapping rectangles is the minimum point-to-segment distance between their edges,
 * which is exact for arbitrary rotation angles. Touching rectangles are not considered
 * overlapping (their distance is 0).</p>
 */
public final class Obb {

    private static final double EPSILON = 1e-9;

    private final double centerX;
    private final double centerZ;
    private final double halfWidth;
    private final double halfDepth;
    /** Unit axis of the local width (X) direction in the X/Z plane. */
    private final double axisXx;
    private final double axisXz;
    /** Unit axis of the local depth (Z) direction in the X/Z plane. */
    private final double axisZx;
    private final double axisZz;

    private Obb(double centerX, double centerZ, double halfWidth, double halfDepth, double rotationDegrees) {
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.halfWidth = halfWidth;
        this.halfDepth = halfDepth;
        double radians = Math.toRadians(rotationDegrees);
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        this.axisXx = cos;
        this.axisXz = sin;
        this.axisZx = -sin;
        this.axisZz = cos;
    }

    /**
     * Creates an OBB centred on {@code (centerX, centerZ)}.
     *
     * @param width extent along the local X direction before rotation (millimetres)
     * @param depth extent along the local Z direction before rotation (millimetres)
     * @param rotationDegrees rotation around +Y in degrees
     */
    public static Obb of(double centerX, double centerZ, double width, double depth, double rotationDegrees) {
        if (!(width > 0.0) || !(depth > 0.0)) {
            throw new IllegalArgumentException("OBB width and depth must be positive");
        }
        return new Obb(centerX, centerZ, width / 2.0, depth / 2.0, rotationDegrees);
    }

    /**
     * Creates the footprint OBB of a station from {@code transform.pos}, {@code transform.rotY}
     * and {@code footprint.size}.
     */
    public static Obb of(Station station) {
        Transform transform = station.transform();
        Footprint footprint = station.footprint();
        double centerX = transform.pos().get(0);
        double centerZ = transform.pos().get(2);
        double rotation = transform.rotY() == null ? 0.0 : transform.rotY();
        return of(centerX, centerZ, footprint.size().get(0), footprint.size().get(1), rotation);
    }

    /**
     * Returns {@code true} when the two rectangles intersect with positive area. Rectangles that
     * only touch along an edge or at a corner are not overlapping.
     */
    public boolean overlaps(Obb other) {
        return !separatedOnAxis(other, axisXx, axisXz)
                && !separatedOnAxis(other, axisZx, axisZz)
                && !separatedOnAxis(other, other.axisXx, other.axisXz)
                && !separatedOnAxis(other, other.axisZx, other.axisZz);
    }

    /**
     * Shortest edge-to-edge distance between two non-overlapping rectangles in millimetres.
     * Returns 0 when the rectangles overlap or touch.
     */
    public double distance(Obb other) {
        if (overlaps(other)) {
            return 0.0;
        }
        double[][] a = vertices();
        double[][] b = other.vertices();
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < 4; i++) {
            for (int j = 0; j < 4; j++) {
                int nextJ = (j + 1) % 4;
                // vertex of A against edges of B
                best = Math.min(best, pointToSegmentDistance(
                        a[i][0], a[i][1],
                        b[j][0], b[j][1], b[nextJ][0], b[nextJ][1]));
                // vertex of B against edges of A
                best = Math.min(best, pointToSegmentDistance(
                        b[i][0], b[i][1],
                        a[j][0], a[j][1], a[nextJ][0], a[nextJ][1]));
            }
        }
        return best;
    }

    /**
     * Four corners of the rectangle in the X/Z plane, in counter-clockwise order.
     */
    public double[][] vertices() {
        double[][] corners = new double[4][2];
        double[] signsU = {1.0, -1.0, -1.0, 1.0};
        double[] signsV = {1.0, 1.0, -1.0, -1.0};
        for (int i = 0; i < 4; i++) {
            double alongU = signsU[i] * halfWidth;
            double alongV = signsV[i] * halfDepth;
            corners[i][0] = centerX + alongU * axisXx + alongV * axisZx;
            corners[i][1] = centerZ + alongU * axisXz + alongV * axisZz;
        }
        return corners;
    }

    private boolean separatedOnAxis(Obb other, double axisX, double axisZ) {
        double centerDistance = Math.abs(
                (other.centerX - centerX) * axisX + (other.centerZ - centerZ) * axisZ);
        double radiusA = radiusOnAxis(axisX, axisZ);
        double radiusB = other.radiusOnAxis(axisX, axisZ);
        return centerDistance >= radiusA + radiusB - EPSILON;
    }

    private double radiusOnAxis(double axisX, double axisZ) {
        return halfWidth * Math.abs(axisXx * axisX + axisXz * axisZ)
                + halfDepth * Math.abs(axisZx * axisX + axisZz * axisZ);
    }

    private static double pointToSegmentDistance(
            double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax;
        double dy = by - ay;
        double lengthSquared = dx * dx + dy * dy;
        double t = lengthSquared == 0.0 ? 0.0 : ((px - ax) * dx + (py - ay) * dy) / lengthSquared;
        t = Math.max(0.0, Math.min(1.0, t));
        double closestX = ax + t * dx;
        double closestY = ay + t * dy;
        return Math.hypot(px - closestX, py - closestY);
    }
}
