package io.github.debguin452.seepdf

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object PagerMath {
    fun limits(pos: Float, last: Int): Pair<Float, Float> {
        if (abs(pos - pos.roundToInt()) < 0.002f) {
            val page = pos.roundToInt()
            return max(0, page - 1).toFloat() to min(last, page + 1).toFloat()
        }
        return floor(pos) to min(last.toFloat(), floor(pos) + 1f)
    }

    fun release(pos: Float, start: Float, velocity: Float, cancelled: Boolean, last: Int): Int {
        val home = start.roundToInt().coerceIn(0, max(0, last))
        if (cancelled || last <= 0) return home
        val side = when {
            pos > home + 0.002f -> 1
            pos < home - 0.002f -> -1
            velocity > 0.9f -> 1
            velocity < -0.9f -> -1
            else -> 0
        }
        val other = home + side
        if (side == 0 || other !in 0..last) return home
        val toward = velocity * side
        return when {
            toward > 0.9f -> other
            toward < -0.9f -> home
            abs(pos - home) > 0.35f -> other
            else -> home
        }
    }

    fun step(pos: Float, direction: Int, last: Int): Int {
        val whole = abs(pos - pos.roundToInt()) < 0.002f
        val target = when {
            whole -> pos.roundToInt() + direction
            direction > 0 -> ceil(pos).toInt()
            else -> floor(pos).toInt()
        }
        return target.coerceIn(0, max(0, last))
    }

    fun settleMs(distance: Float): Long = (320 + 140 * distance.coerceIn(0f, 1f)).toLong().coerceIn(320L, 460L)
}
