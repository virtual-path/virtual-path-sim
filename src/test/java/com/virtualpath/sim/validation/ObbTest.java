package com.virtualpath.sim.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ObbTest {

    @Test
    void axisAlignedRectanglesOverlap() {
        Obb a = Obb.of(0, 0, 100, 100, 0);
        Obb b = Obb.of(50, 0, 100, 100, 0);
        assertTrue(a.overlaps(b));
        assertTrue(b.overlaps(a));
        assertEquals(0.0, a.distance(b), 1e-9);
    }

    @Test
    void touchingRectanglesDoNotOverlap() {
        Obb a = Obb.of(0, 0, 100, 100, 0);
        Obb b = Obb.of(100, 0, 100, 100, 0);
        assertFalse(a.overlaps(b));
        assertEquals(0.0, a.distance(b), 1e-9);
    }

    @Test
    void axisAlignedGapIsMeasuredEdgeToEdge() {
        Obb a = Obb.of(2000, 5000, 3000, 900, 0);
        Obb b = Obb.of(5600, 5000, 1200, 1200, 0);
        assertFalse(a.overlaps(b));
        assertEquals(1500.0, a.distance(b), 1e-6);
    }

    @Test
    void diagonalGapBetweenCorners() {
        Obb a = Obb.of(0, 0, 100, 100, 0);
        Obb b = Obb.of(200, 200, 100, 100, 0);
        assertFalse(a.overlaps(b));
        assertEquals(Math.sqrt(100.0 * 100.0 + 100.0 * 100.0), a.distance(b), 1e-6);
    }

    @Test
    void rotatedSquareDistanceUsesRotatedExtent() {
        Obb a = Obb.of(0, 0, 100, 100, 0);
        Obb b = Obb.of(200, 0, 100, 100, 45);
        assertFalse(a.overlaps(b));
        // b's leftmost corner lies at x = 200 - 50*sqrt(2); a's right edge is at x = 50.
        assertEquals(150.0 - 50.0 * Math.sqrt(2.0), a.distance(b), 1e-6);
        assertEquals(a.distance(b), b.distance(a), 1e-9);
    }

    @Test
    void rotationChangesOverlapOutcome() {
        Obb b = Obb.of(0, 1200, 1000, 1000, 0);

        Obb flat = Obb.of(0, 0, 3000, 900, 0);
        assertFalse(flat.overlaps(b));
        assertEquals(250.0, flat.distance(b), 1e-6);

        // Rotating by 90 degrees turns the 3000 mm side along Z, so it reaches b.
        Obb rotated = Obb.of(0, 0, 3000, 900, 90);
        assertTrue(rotated.overlaps(b));
    }

    @Test
    void fortyFiveDegreeRotationCreatesOverlapNotPresentWhenAxisAligned() {
        Obb other = Obb.of(2000, 6500, 1200, 1200, 0);

        Obb rotated = Obb.of(2000, 5000, 3000, 900, 45);
        assertTrue(rotated.overlaps(other));

        Obb flat = Obb.of(2000, 5000, 3000, 900, 0);
        assertFalse(flat.overlaps(other));
        assertEquals(450.0, flat.distance(other), 1e-6);
    }
}
