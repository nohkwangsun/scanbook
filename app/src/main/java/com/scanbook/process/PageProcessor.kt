package com.scanbook.process

import com.scanbook.core.JpegInfoReader
import com.scanbook.core.PageDetector
import org.opencv.android.OpenCVLoader
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 보정 단계 전용 처리기. 촬영 중에는 절대 호출되지 않는다.
 * 한 번에 한 페이지만 메모리에 올리고 즉시 해제한다.
 */
object PageProcessor {

    data class Options(
        val crop: Boolean = true,
        val perspective: Boolean = true,
        val blackWhite: Boolean = true,
        val quality: Int = 85,
    )

    enum class Result { OK, PAGE_NOT_FOUND }

    private var loaded = false

    @Synchronized
    fun ensureLoaded(): Boolean {
        if (!loaded) loaded = OpenCVLoader.initLocal()
        return loaded
    }

    /** src(JPEG) → dst(JPEG). 페이지 윤곽을 못 찾으면 전체 이미지를 유지하고 PAGE_NOT_FOUND 를 반환. */
    fun process(src: File, dst: File, o: Options): Result {
        check(ensureLoaded()) { "OpenCV 로드 실패" }
        val mats = ArrayList<Mat>()
        fun <T : Mat> T.track(): T = also { mats.add(it) }
        try {
            // imread 는 EXIF 방향을 자동 적용한다. 초대형 사진은 절반 해상도로 읽어 메모리 절약.
            val info = JpegInfoReader.read(src)
            val flag = if (info.width.toLong() * info.height > 24_000_000L)
                Imgcodecs.IMREAD_REDUCED_COLOR_2 else Imgcodecs.IMREAD_COLOR
            var img = Imgcodecs.imread(src.path, flag).track()
            require(!img.empty()) { "이미지를 읽을 수 없습니다: ${src.name}" }

            var result = Result.OK
            if (o.crop || o.perspective) {
                val quad = findPageQuad(img)
                if (quad == null) {
                    result = Result.PAGE_NOT_FOUND
                } else {
                    img = (if (o.perspective) warp(img, quad) else cropBox(img, quad)).track()
                }
            }

            val out = if (o.blackWhite) binarize(img).track() else img

            val tmp = File(dst.parentFile, ".tmp_${dst.name}") // 확장자가 jpg 여야 JPEG 로 인코딩됨
            val params = MatOfInt(Imgcodecs.IMWRITE_JPEG_QUALITY, o.quality.coerceIn(30, 100))
            check(Imgcodecs.imwrite(tmp.path, out, params)) { "저장 실패: ${dst.name}" }
            if (dst.exists()) dst.delete()
            check(tmp.renameTo(dst)) { "저장 실패: ${dst.name}" }
            return result
        } finally {
            mats.forEach { it.release() }
        }
    }

    // ---- 페이지 검출 -------------------------------------------------------------------------

    /**
     * 순서: 좌상, 우상, 우하, 좌하 (원본 이미지 좌표). 못 찾으면 null.
     * 1순위: 밝기 분할 기반 검출(core.PageDetector) — 글자가 많은 페이지에도 강함. 2순위: 윤곽선 기반.
     */
    private fun findPageQuad(img: Mat): Array<Point>? {
        val byBrightness = runCatching { findByBrightness(img) }.getOrNull()
        return byBrightness ?: findByEdges(img)
    }

    private fun findByBrightness(img: Mat): Array<Point>? {
        val small = Mat()
        val gray = Mat()
        try {
            val scale = min(1.0, 400.0 / max(img.cols(), img.rows()))
            Imgproc.resize(img, small, Size(), scale, scale, Imgproc.INTER_AREA)
            Imgproc.cvtColor(small, gray, Imgproc.COLOR_BGR2GRAY)
            val w = gray.cols()
            val h = gray.rows()
            val bytes = ByteArray(w * h)
            gray.get(0, 0, bytes)
            val q = PageDetector.detect(bytes, w, h) ?: return null
            // 가장자리의 어두운 띠가 남지 않도록 중심 쪽으로 0.7% 안쪽으로 줄인다
            val cx = q.x.average()
            val cy = q.y.average()
            val k = 0.993
            return Array(4) { i ->
                Point((cx + (q.x[i] - cx) * k) * img.cols(), (cy + (q.y[i] - cy) * k) * img.rows())
            }
        } finally {
            small.release(); gray.release()
        }
    }

    private fun findByEdges(img: Mat): Array<Point>? {
        val mats = ArrayList<Mat>()
        fun <T : Mat> T.track(): T = also { mats.add(it) }
        try {
            val scale = min(1.0, 640.0 / max(img.cols(), img.rows()))
            val small = Mat().track()
            Imgproc.resize(img, small, Size(), scale, scale, Imgproc.INTER_AREA)
            val gray = Mat().track()
            Imgproc.cvtColor(small, gray, Imgproc.COLOR_BGR2GRAY)
            Imgproc.GaussianBlur(gray, gray, Size(5.0, 5.0), 0.0)
            val edges = Mat().track()
            Imgproc.Canny(gray, edges, 40.0, 120.0)
            val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0)).track()
            Imgproc.dilate(edges, edges, kernel)

            val contours = ArrayList<MatOfPoint>()
            Imgproc.findContours(edges, contours, Mat().track(), Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)

            val total = small.cols().toDouble() * small.rows()
            var best: Array<Point>? = null
            var bestArea = 0.0
            var largest: MatOfPoint? = null
            var largestArea = 0.0
            for (c in contours) {
                val area = Imgproc.contourArea(c)
                if (area > largestArea) { largestArea = area; largest = c }
                if (area < total * 0.2 || area > total * 0.98 || area <= bestArea) continue
                val c2f = MatOfPoint2f(*c.toArray()).track()
                val peri = Imgproc.arcLength(c2f, true)
                val approx = MatOfPoint2f().track()
                Imgproc.approxPolyDP(c2f, approx, 0.02 * peri, true)
                if (approx.total() == 4L && Imgproc.isContourConvex(MatOfPoint(*approx.toArray()))) {
                    best = approx.toArray(); bestArea = area
                }
            }
            // 깔끔한 4각형이 없으면 가장 큰 윤곽의 회전 사각형으로 대체
            if (best == null && largest != null && largestArea >= total * 0.2) {
                val rect = Imgproc.minAreaRect(MatOfPoint2f(*largest.toArray()).track())
                val pts = Array(4) { Point() }
                rect.points(pts)
                best = pts
            }
            return best?.let { order(it).map { p -> Point(p.x / scale, p.y / scale) }.toTypedArray() }
        } finally {
            mats.forEach { it.release() }
        }
    }

    private fun order(p: Array<Point>): Array<Point> {
        val tl = p.minBy { it.x + it.y }
        val br = p.maxBy { it.x + it.y }
        val tr = p.maxBy { it.x - it.y }
        val bl = p.minBy { it.x - it.y }
        return arrayOf(tl, tr, br, bl)
    }

    // ---- 변형 ----------------------------------------------------------------------------------

    private fun warp(img: Mat, q: Array<Point>): Mat {
        fun d(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)
        val w = max(d(q[0], q[1]), d(q[3], q[2])).roundToInt().coerceAtLeast(1)
        val h = max(d(q[0], q[3]), d(q[1], q[2])).roundToInt().coerceAtLeast(1)
        val src = MatOfPoint2f(*q)
        val dstPts = MatOfPoint2f(Point(0.0, 0.0), Point(w - 1.0, 0.0), Point(w - 1.0, h - 1.0), Point(0.0, h - 1.0))
        val m = Imgproc.getPerspectiveTransform(src, dstPts)
        val out = Mat()
        Imgproc.warpPerspective(img, out, m, Size(w.toDouble(), h.toDouble()), Imgproc.INTER_LINEAR)
        src.release(); dstPts.release(); m.release()
        return out
    }

    private fun cropBox(img: Mat, q: Array<Point>): Mat {
        val x0 = q.minOf { it.x }.roundToInt().coerceIn(0, img.cols() - 1)
        val y0 = q.minOf { it.y }.roundToInt().coerceIn(0, img.rows() - 1)
        val x1 = q.maxOf { it.x }.roundToInt().coerceIn(x0 + 1, img.cols())
        val y1 = q.maxOf { it.y }.roundToInt().coerceIn(y0 + 1, img.rows())
        val sub = img.submat(Rect(x0, y0, x1 - x0, y1 - y0))
        val out = sub.clone()
        sub.release()
        return out
    }

    /** 적응형 임계값 흑백. 조명 불균일에 강하고 JPEG 크기가 크게 줄어든다. */
    private fun binarize(img: Mat): Mat {
        val gray = Mat()
        Imgproc.cvtColor(img, gray, Imgproc.COLOR_BGR2GRAY)
        Imgproc.GaussianBlur(gray, gray, Size(3.0, 3.0), 0.0)
        var block = (max(gray.cols(), gray.rows()) / 40).coerceAtLeast(15)
        if (block % 2 == 0) block++
        val out = Mat()
        Imgproc.adaptiveThreshold(
            gray, out, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY, block, 12.0
        )
        gray.release()
        return out
    }
}
