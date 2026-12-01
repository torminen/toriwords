package com.toriwords.designsystem

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil

/**
 * The header's gust of wind (architecture.md §11, port of iOS `SwayModel`): the crown (branch and leaf) swings about the
 * stem top on a damped spring, the leaf hangs off it on a looser spring driven by the crown's acceleration (so it lags
 * and overshoots), and the W grass leans on a spring of its own. Angles in degrees, positive clockwise; mass is 1.
 * Kicks add to the current speed, so a tap mid-swing pushes further rather than restarting.
 */
class SwayModel {
    var crown = 0.0
        private set
    var crownSpeed = 0.0
        private set
    var leaf = 0.0
        private set
    var leafSpeed = 0.0
        private set
    var grass = 0.0
        private set
    var grassSpeed = 0.0
        private set

    /** One tap: each part gets the speed that, from rest, would peak at about its `peak` without damping. */
    fun kick() {
        crownSpeed += PEAK * CROWN.omega
        grassSpeed += GRASS_PEAK * GRASS.omega
    }

    /** Advances by [dt] seconds in substeps of at most 1/240 s (semi-implicit Euler). */
    fun step(dt: Double) {
        if (dt <= 0) return
        val n = ceil(dt * 240).toInt()
        val h = dt / n
        repeat(n) {
            val crownAcc = CROWN.acceleration(crown, crownSpeed)
            crownSpeed += crownAcc * h
            crown = (crown + crownSpeed * h).coerceIn(-CROWN_LIMIT, CROWN_LIMIT)
            leafSpeed += (LEAF.acceleration(leaf, leafSpeed) - LEAF_COUPLING * crownAcc) * h
            leaf = (leaf + leafSpeed * h).coerceIn(-LEAF_LIMIT, LEAF_LIMIT)
            grassSpeed += GRASS.acceleration(grass, grassSpeed) * h
            grass = (grass + grassSpeed * h).coerceIn(-GRASS_LIMIT, GRASS_LIMIT)
        }
    }

    val isSettled: Boolean
        get() = abs(crown) + abs(crownSpeed) / 20 + abs(leaf) + abs(leafSpeed) / 20 + abs(grass) + abs(grassSpeed) / 20 < 0.01

    fun reset() {
        crown = 0.0
        crownSpeed = 0.0
        leaf = 0.0
        leafSpeed = 0.0
        grass = 0.0
        grassSpeed = 0.0
    }

    val pose: LogoPose get() = LogoPose(crown.toFloat(), leaf.toFloat(), grass.toFloat())

    /** `response` is the period in seconds and `damping` the damping fraction, as in SwiftUI's spring. */
    private class Spring(response: Double, damping: Double) {
        val omega = 2 * PI / response
        private val k = omega * omega
        private val c = 2 * damping * omega
        fun acceleration(x: Double, v: Double) = -k * x - c * v
    }

    companion object {
        const val PEAK = 6.0
        const val GRASS_PEAK = 3.0
        const val CROWN_LIMIT = 12.0
        const val LEAF_LIMIT = 25.0
        const val GRASS_LIMIT = 8.0

        /** How hard the crown's acceleration drives the leaf. */
        private const val LEAF_COUPLING = 1.2
        private val CROWN = Spring(0.55, 0.35)
        private val LEAF = Spring(0.55 * 0.8, 0.25)
        private val GRASS = Spring(0.4, 0.45)
    }
}
