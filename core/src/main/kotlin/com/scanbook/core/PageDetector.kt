package com.scanbook.core

import kotlin.math.max
import kotlin.math.min

/**
 * 저해상도 그레이 이미지에서 책 페이지(밝은 사각형)의 네 모서리를 찾는다. OpenCV 없이 순수 Kotlin.
 *
 * 1) 큰 반경 박스 블러로 글자를 뭉갠다  2) Otsu 임계값으로 밝은 영역 분리  3) 닫힘(close)으로 남은 글자 구멍 메움
 * 4) 가장 큰 연결 영역 선택  5) x±y 극점으로 4 모서리 추정(원근으로 기울어진 사각형에 강함)
 * 페이지는 배경보다 밝다고 가정한다(책 사진의 일반적인 경우).
 */
object PageDetector {

    /** 좌상, 우상, 우하, 좌하. 좌표는 입력 이미지 크기에 대한 0..1 비율. */
    data class Quad(val x: DoubleArray, val y: DoubleArray) {
        fun area(): Double {
            var a = 0.0
            for (i in 0 until 4) { val j = (i + 1) % 4; a += x[i] * y[j] - x[j] * y[i] }
            return kotlin.math.abs(a) / 2
        }
    }

    fun detect(gray: ByteArray, w: Int, h: Int): Quad? {
        if (w < 16 || h < 16) return null
        val blurR = max(2, min(w, h) / 50)
        val blurred = boxBlur(boxBlur(gray, w, h, blurR), w, h, blurR)
        val t = otsu(blurred)
        val mask = BooleanArray(w * h) { (blurred[it].toInt() and 0xFF) > t } // 페이지 = 배경보다 밝음
        val closed = close(mask, w, h, max(2, min(w, h) / 40))
        val comp = largestComponent(closed, w, h) ?: return null
        val total = w.toDouble() * h
        if (comp.area < total * 0.15) return null
        val quad = corners(comp, w, h)
        // 모서리 사각형이 영역을 충분히 설명하지 못하면(= 사각형이 아닌 덩어리) 외접 사각형으로 대체
        val qa = quad.area() * total
        return if (qa > 0 && comp.area / qa >= 0.6) quad else boundingQuad(comp, w, h)
    }

    // ---- 내부 구현 ---------------------------------------------------------------------------

    private class Component(val area: Int, val minX: Int, val maxX: Int, val minY: Int, val maxY: Int,
                            val tl: IntArray, val tr: IntArray, val br: IntArray, val bl: IntArray)

    private fun corners(c: Component, w: Int, h: Int): Quad {
        fun nx(p: IntArray) = (p[0] + 0.5) / w
        fun ny(p: IntArray) = (p[1] + 0.5) / h
        return Quad(
            doubleArrayOf(nx(c.tl), nx(c.tr), nx(c.br), nx(c.bl)),
            doubleArrayOf(ny(c.tl), ny(c.tr), ny(c.br), ny(c.bl)),
        )
    }

    private fun boundingQuad(c: Component, w: Int, h: Int): Quad {
        val x0 = c.minX.toDouble() / w; val x1 = (c.maxX + 1.0) / w
        val y0 = c.minY.toDouble() / h; val y1 = (c.maxY + 1.0) / h
        return Quad(doubleArrayOf(x0, x1, x1, x0), doubleArrayOf(y0, y0, y1, y1))
    }

    private fun largestComponent(m: BooleanArray, w: Int, h: Int): Component? {
        val seen = BooleanArray(m.size)
        val queue = IntArray(m.size)
        var best: Component? = null
        for (start in m.indices) {
            if (!m[start] || seen[start]) continue
            var head = 0; var tail = 0
            queue[tail++] = start; seen[start] = true
            var minX = w; var maxX = -1; var minY = h; var maxY = -1
            var sMin = Int.MAX_VALUE; var sMax = Int.MIN_VALUE; var dMin = Int.MAX_VALUE; var dMax = Int.MIN_VALUE
            val tl = IntArray(2); val br = IntArray(2); val tr = IntArray(2); val bl = IntArray(2)
            while (head < tail) {
                val p = queue[head++]
                val x = p % w; val y = p / w
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (y < minY) minY = y; if (y > maxY) maxY = y
                val s = x + y; val d = x - y
                if (s < sMin) { sMin = s; tl[0] = x; tl[1] = y }
                if (s > sMax) { sMax = s; br[0] = x; br[1] = y }
                if (d > dMax) { dMax = d; tr[0] = x; tr[1] = y }
                if (d < dMin) { dMin = d; bl[0] = x; bl[1] = y }
                if (x > 0 && m[p - 1] && !seen[p - 1]) { seen[p - 1] = true; queue[tail++] = p - 1 }
                if (x < w - 1 && m[p + 1] && !seen[p + 1]) { seen[p + 1] = true; queue[tail++] = p + 1 }
                if (y > 0 && m[p - w] && !seen[p - w]) { seen[p - w] = true; queue[tail++] = p - w }
                if (y < h - 1 && m[p + w] && !seen[p + w]) { seen[p + w] = true; queue[tail++] = p + w }
            }
            if (best == null || tail > best.area) best = Component(tail, minX, maxX, minY, maxY, tl, tr, br, bl)
        }
        return best
    }

    private fun otsu(g: ByteArray): Int {
        val hist = IntArray(256)
        for (b in g) hist[b.toInt() and 0xFF]++
        val total = g.size.toDouble()
        var sum = 0.0
        for (i in 0 until 256) sum += i * hist[i]
        var wB = 0.0; var sumB = 0.0; var best = 0.0; var thr = 128
        for (i in 0 until 256) {
            wB += hist[i]; if (wB == 0.0) continue
            val wF = total - wB; if (wF == 0.0) break
            sumB += i * hist[i]
            val mB = sumB / wB; val mF = (sum - sumB) / wF
            val between = wB * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; thr = i }
        }
        return thr
    }

    /** 분리형 박스 블러 (가장자리는 복제). */
    private fun boxBlur(src: ByteArray, w: Int, h: Int, r: Int): ByteArray {
        val tmp = IntArray(w * h)
        val win = 2 * r + 1
        for (y in 0 until h) {
            var acc = 0
            for (k in -r..r) acc += src[y * w + k.coerceIn(0, w - 1)].toInt() and 0xFF
            for (x in 0 until w) {
                tmp[y * w + x] = acc / win
                acc += (src[y * w + (x + r + 1).coerceAtMost(w - 1)].toInt() and 0xFF) -
                    (src[y * w + (x - r).coerceAtLeast(0)].toInt() and 0xFF)
            }
        }
        val out = ByteArray(w * h)
        for (x in 0 until w) {
            var acc = 0
            for (k in -r..r) acc += tmp[k.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                out[y * w + x] = (acc / win).toByte()
                acc += tmp[(y + r + 1).coerceAtMost(h - 1) * w + x] - tmp[(y - r).coerceAtLeast(0) * w + x]
            }
        }
        return out
    }

    private fun close(m: BooleanArray, w: Int, h: Int, r: Int) = erode(dilate(m, w, h, r), w, h, r)

    private fun dilate(m: BooleanArray, w: Int, h: Int, r: Int) = morph(m, w, h, r, true)
    private fun erode(m: BooleanArray, w: Int, h: Int, r: Int) = morph(m, w, h, r, false)

    /** 정사각 커널의 분리형 팽창/침식. 이미지 밖은 침식 시 true, 팽창 시 false 로 취급(가장자리 보존). */
    private fun morph(m: BooleanArray, w: Int, h: Int, r: Int, dilate: Boolean): BooleanArray {
        fun pass(src: BooleanArray, horizontal: Boolean): BooleanArray {
            val out = BooleanArray(src.size)
            val len = if (horizontal) w else h
            val lines = if (horizontal) h else w
            // 슬라이딩 카운트: 창 안의 true 개수
            for (l in 0 until lines) {
                fun at(i: Int): Boolean {
                    if (i < 0 || i >= len) return !dilate
                    return if (horizontal) src[l * w + i] else src[i * w + l]
                }
                var cnt = 0
                for (k in -r..r) if (at(k)) cnt++
                for (i in 0 until len) {
                    val v = if (dilate) cnt > 0 else cnt == 2 * r + 1
                    if (horizontal) out[l * w + i] = v else out[i * w + l] = v
                    if (at(i + r + 1)) cnt++
                    if (at(i - r)) cnt--
                }
            }
            return out
        }
        return pass(pass(m, true), false)
    }
}
