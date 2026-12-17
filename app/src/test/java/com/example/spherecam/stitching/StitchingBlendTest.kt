package com.example.spherecam.stitching

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StitchingBlendTest {

    @Test
    fun narrowSeamWeights_winnerTakesAllOutsideNarrowVoronoiBand() {
        val scores = doubleArrayOf(0.82, 0.45, 0.15)
        val weights = DoubleArray(3)
        EquirectangularStitcher.computeNarrowSeamWeights(scores, 3, weights)

        assertEquals(1.0, weights[0], 1e-9)
        assertEquals(0.0, weights[1], 1e-9)
        assertEquals(0.0, weights[2], 1e-9)
    }

    @Test
    fun narrowSeamWeights_blendsSmoothlyInsideVoronoiBoundary() {
        // Two frames nearly equidistant from their centers (difference = 0.02 < 0.055)
        val scores = doubleArrayOf(0.50, 0.48)
        val weights = DoubleArray(2)
        EquirectangularStitcher.computeNarrowSeamWeights(scores, 2, weights)

        assertEquals(1.0, weights[0], 1e-9)
        assertTrue(weights[1] > 0.0 && weights[1] < 1.0)
    }

    @Test
    fun narrowSeamWeights_singleFrameAtEdgeRetainsFullWeight() {
        val scores = doubleArrayOf(0.01)
        val weights = DoubleArray(1)
        EquirectangularStitcher.computeNarrowSeamWeights(scores, 1, weights)

        assertEquals(1.0, weights[0], 1e-9)
    }
}
