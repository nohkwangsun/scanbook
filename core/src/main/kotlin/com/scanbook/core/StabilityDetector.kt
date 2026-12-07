package com.scanbook.core

import kotlin.math.abs

/**
 * 자동 촬영 판정기. 저해상도 그레이 프레임(수 fps)만 받아 계산한다.
 *
 * 셔터 조건 (모두 만족):
 *  1. 프레임 간 평균 차이(손떨림/움직임)가 [Config.stillThreshold] 이하인 상태가 [Config.stableFrames] 프레임 연속
 *  2. 라플라시안 분산(선명도)이 [Config.sharpThreshold] 이상 (초점이 맞음)
 *  3. 직전에 촬영한 프레임과 [Config.changeThreshold] 이상 다름 (페이지가 넘어감 → 같은 페이지 중복 촬영 방지)
 *
 * 프레임 배열은 호출 후 보관(참조)되므로 호출마다 새 배열을 넘겨야 한다.
 */
class StabilityDetector(var config: Config = Config()) {

    data class Config(
        val stillThreshold: Double = 2.0,
        val changeThreshold: Double = 8.0,
        val sharpThreshold: Double = 30.0,
        val stableFrames: Int = 3,
    )

    var lastMotion = 0.0
        private set
    var lastSharpness = 0.0
        private set

    private var prev: ByteArray? = null
    private var reference: ByteArray? = null
    private var stable = 0

    fun reset() {
        prev = null
        reference = null
        stable = 0
    }

    /** 이 프레임에서 셔터를 눌러야 하면 true. */
    fun onFrame(gray: ByteArray, width: Int, height: Int): Boolean {
        require(gray.size >= width * height) { "프레임 크기 불일치" }
        val p = prev
        prev = gray
        if (p == null || p.size != gray.size) {
            stable = 0
            return false
        }
        lastMotion = meanAbsDiff(p, gray)
        stable = if (lastMotion <= config.stillThreshold) stable + 1 else 0
        if (stable < config.stableFrames) return false

        lastSharpness = laplacianVariance(gray, width, height)
        if (lastSharpness < config.sharpThreshold) return false

        val ref = reference
        if (ref != null && ref.size == gray.size && meanAbsDiff(ref, gray) < config.changeThreshold) return false

        reference = gray
        stable = 0
        return true
    }

    companion object {
        fun meanAbsDiff(a: ByteArray, b: ByteArray): Double {
            val n = minOf(a.size, b.size)
            if (n == 0) return 0.0
            var sum = 0L
            for (i in 0 until n) sum += abs((a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF))
            return sum.toDouble() / n
        }

        /** 4-이웃 라플라시안의 분산. 클수록 선명. */
        fun laplacianVariance(g: ByteArray, w: Int, h: Int): Double {
            if (w < 3 || h < 3) return 0.0
            var sum = 0.0
            var sumSq = 0.0
            var cnt = 0
            for (y in 1 until h - 1) {
                val row = y * w
                for (x in 1 until w - 1) {
                    val c = g[row + x].toInt() and 0xFF
                    val l = 4 * c -
                        (g[row + x - 1].toInt() and 0xFF) - (g[row + x + 1].toInt() and 0xFF) -
                        (g[row - w + x].toInt() and 0xFF) - (g[row + w + x].toInt() and 0xFF)
                    sum += l
                    sumSq += l.toDouble() * l
                    cnt++
                }
            }
            val mean = sum / cnt
            return sumSq / cnt - mean * mean
        }
    }
}
