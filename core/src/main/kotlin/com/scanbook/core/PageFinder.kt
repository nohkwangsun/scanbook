package com.scanbook.core

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min

/**
 * 사진에서 책/페이지의 네 모서리를 찾는다. 배경과의 밝기 대소에 의존하지 않는다
 * (어두운 표지 + 흰 책상, 흰 페이지 + 어두운 배경, 손에 든 책 등).
 *
 *  1) 작은 이미지(긴 변 320px)에서 Canny 윤곽을 '벽'으로 보고, 이미지 바깥에서 닿을 수 없는 닫힌 영역을 찾는다 (= 책 윤곽 안쪽)
 *  2) 그 영역을 씨앗으로 GrabCut(색 기반)을 돌려 경계를 다듬는다 — 윤곽이 약한 쪽(흰 표지 띠 등)도 포함
 *  3) 결과의 볼록 껍질을 4각형으로 근사
 * 실패하면 null (호출 측은 전체 이미지를 유지).
 */
object PageFinder {

    private const val WORK = 320.0

    /** @param img BGR 8UC3. 반환: 좌상, 우상, 우하, 좌하 (img 픽셀 좌표). */
    fun find(img: Mat): Array<Point>? {
        val scale = min(1.0, WORK / max(img.cols(), img.rows()))
        val sm = Mat()
        try {
            Imgproc.resize(img, sm, Size(), scale, scale, Imgproc.INTER_AREA)
            val quad = findSmall(sm) ?: return null
            return Array(4) { Point(quad[it].x / scale, quad[it].y / scale) }
        } finally {
            sm.release()
        }
    }

    internal fun findSmall(sm: Mat): Array<Point>? {
        val w = sm.cols()
        val h = sm.rows()
        val enclosed = enclosedRegion(sm) ?: return null
        val seedQuad = quadOf(enclosed, w, h)
        val seedArea = polyArea(seedQuad)
        if (seedArea < 0.12 * w * h) { enclosed.release(); return null }

        val refined = runCatching { grabCut(sm, enclosed) }.getOrNull()
        enclosed.release()
        val q = refined?.let { quadOf(it, w, h) }
        refined?.release()
        // GrabCut 결과가 씨앗과 크게 다르면(폭주/붕괴) 씨앗 사각형을 쓴다
        val a = q?.let { polyArea(it) } ?: 0.0
        val chosen = if (q != null && a in seedArea * 0.6..seedArea * 2.5 && a < 0.995 * w * h) q else seedQuad
        return order(chosen)
    }

    /** 윤곽선 벽으로 둘러싸여 바깥에서 닿을 수 없는 영역(CV_8UC1 마스크). 없으면 null. */
    private fun enclosedRegion(sm: Mat): Mat? {
        val w = sm.cols()
        val h = sm.rows()
        val gray = Mat(); val edges = Mat(); val walls = Mat(); val free = Mat(); val labels = Mat()
        try {
            Imgproc.cvtColor(sm, gray, Imgproc.COLOR_BGR2GRAY)
            Imgproc.GaussianBlur(gray, gray, Size(5.0, 5.0), 0.0)
            Imgproc.Canny(gray, edges, 25.0, 75.0)
            val wallK = rect(5)
            Imgproc.dilate(edges, walls, wallK)
            Core.compare(walls, Scalar(0.0), free, Core.CMP_EQ) // 벽이 아닌 곳 = 255
            val n = Imgproc.connectedComponents(free, labels, 4, CvType.CV_32S)
            val lab = IntArray(w * h)
            labels.get(0, 0, lab)
            val outside = BooleanArray(n)
            for (x in 0 until w) { outside[lab[x]] = true; outside[lab[(h - 1) * w + x]] = true }
            for (y in 0 until h) { outside[lab[y * w]] = true; outside[lab[y * w + w - 1]] = true }
            val enc = ByteArray(w * h)
            var any = false
            for (i in lab.indices) {
                val l = lab[i]
                if (l != 0 && !outside[l]) { enc[i] = -1; any = true } // label 0 = 벽
            }
            if (!any) return null
            val out = Mat(h, w, CvType.CV_8UC1)
            out.put(0, 0, enc)
            // 벽 두께만큼 되돌리고, 글자/표 선 때문에 생긴 구멍을 메운다
            Imgproc.dilate(out, out, rect(7))
            val k = max(5, min(w, h) / 25)
            Imgproc.morphologyEx(out, out, Imgproc.MORPH_CLOSE, rect(k))
            wallK.release()
            return out
        } finally {
            gray.release(); edges.release(); walls.release(); free.release(); labels.release()
        }
    }

    private fun grabCut(sm: Mat, seed: Mat): Mat {
        val w = sm.cols()
        val h = sm.rows()
        val r = max(3, min(w, h) / 40)
        val mask = Mat(h, w, CvType.CV_8UC1, Scalar(Imgproc.GC_BGD.toDouble()))
        val probBg = Mat(); val certain = Mat()
        val ellipse = { n: Int -> Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(n.toDouble(), n.toDouble())) }
        val kBig = ellipse(6 * r); val kSmall = ellipse(4 * r)
        Imgproc.dilate(seed, probBg, kBig)
        Imgproc.erode(seed, certain, kSmall)
        mask.setTo(Scalar(Imgproc.GC_PR_BGD.toDouble()), probBg)
        mask.setTo(Scalar(Imgproc.GC_PR_FGD.toDouble()), seed)
        mask.setTo(Scalar(Imgproc.GC_FGD.toDouble()), certain)
        val bgModel = Mat(); val fgModel = Mat()
        Imgproc.grabCut(sm, mask, Rect(), bgModel, fgModel, 4, Imgproc.GC_INIT_WITH_MASK)

        val a = Mat(); val b = Mat(); val fg = Mat()
        Core.compare(mask, Scalar(Imgproc.GC_FGD.toDouble()), a, Core.CMP_EQ)
        Core.compare(mask, Scalar(Imgproc.GC_PR_FGD.toDouble()), b, Core.CMP_EQ)
        Core.bitwise_or(a, b, fg)
        val kOpen = ellipse(r); val kClose = ellipse(3 * r)
        Imgproc.morphologyEx(fg, fg, Imgproc.MORPH_OPEN, kOpen)
        Imgproc.morphologyEx(fg, fg, Imgproc.MORPH_CLOSE, kClose)
        listOf(mask, probBg, certain, bgModel, fgModel, a, b, kBig, kSmall, kOpen, kClose).forEach { it.release() }
        return fg
    }

    /** 마스크의 가장 큰 덩어리 → 볼록 껍질 → 4각형. */
    private fun quadOf(mask: Mat, w: Int, h: Int): Array<Point> {
        val contours = ArrayList<MatOfPoint>()
        val src = mask.clone()
        val hier = Mat()
        Imgproc.findContours(src, contours, hier, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        src.release(); hier.release()
        val c = contours.maxByOrNull { Imgproc.contourArea(it) }
            ?: return arrayOf(Point(0.0, 0.0), Point(w - 1.0, 0.0), Point(w - 1.0, h - 1.0), Point(0.0, h - 1.0))
        val idx = MatOfInt()
        Imgproc.convexHull(c, idx)
        val pts = c.toArray()
        val hull = idx.toArray().map { pts[it] }
        idx.release()
        val hull2f = MatOfPoint2f(*hull.toTypedArray())
        val per = Imgproc.arcLength(hull2f, true)
        var result: Array<Point>? = null
        for (eps in doubleArrayOf(0.015, 0.02, 0.03, 0.04, 0.06, 0.08)) {
            val approx = MatOfPoint2f()
            Imgproc.approxPolyDP(hull2f, approx, eps * per, true)
            if (approx.total() == 4L) result = approx.toArray()
            approx.release()
            if (result != null) break
        }
        if (result == null) {
            val box = Imgproc.minAreaRect(hull2f)
            val p = Array(4) { Point() }
            box.points(p)
            result = p
        }
        hull2f.release(); contours.forEach { it.release() }
        return result
    }

    private fun order(p: Array<Point>): Array<Point> {
        val tl = p.minBy { it.x + it.y }
        val br = p.maxBy { it.x + it.y }
        val tr = p.maxBy { it.x - it.y }
        val bl = p.minBy { it.x - it.y }
        return arrayOf(tl, tr, br, bl)
    }

    private fun polyArea(p: Array<Point>): Double {
        var a = 0.0
        for (i in p.indices) { val j = (i + 1) % p.size; a += p[i].x * p[j].y - p[j].x * p[i].y }
        return kotlin.math.abs(a) / 2
    }

    private fun rect(n: Int) = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(n.toDouble(), n.toDouble()))
}
