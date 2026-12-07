package com.scanbook.core

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Random
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private fun tmpDir(): File = Files.createTempDirectory("scanbook").toFile()

/** ImageIO 로 JPEG 생성. exifOrientation 이 있으면 APP1(Exif) 세그먼트를 SOI 직후에 삽입. */
private fun jpeg(file: File, w: Int, h: Int, gray: Boolean = false, exifOrientation: Int? = null): File {
    val img = BufferedImage(w, h, if (gray) BufferedImage.TYPE_BYTE_GRAY else BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics(); g.fillRect(0, 0, w, h); g.dispose()
    val bos = ByteArrayOutputStream()
    ImageIO.write(img, "jpg", bos)
    var bytes = bos.toByteArray()
    if (exifOrientation != null) {
        // TIFF(리틀엔디안): 헤더 8B + IFD0(엔트리 1개)
        val tiff = byteArrayOf(
            'I'.code.toByte(), 'I'.code.toByte(), 42, 0, 8, 0, 0, 0,
            1, 0,
            0x12, 0x01, 3, 0, 1, 0, 0, 0, exifOrientation.toByte(), 0, 0, 0,
            0, 0, 0, 0,
        )
        val payload = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + tiff
        val len = payload.size + 2
        val seg = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), len.toByte()) + payload
        bytes = bytes.copyOfRange(0, 2) + seg + bytes.copyOfRange(2, bytes.size)
    }
    file.writeBytes(bytes)
    return file
}

class JpegInfoTest {
    @Test fun readsSizeAndComponents() {
        val d = tmpDir()
        val c = JpegInfoReader.read(jpeg(File(d, "c.jpg"), 40, 30))
        assertEquals(JpegInfo(40, 30, 3, 0), c)
        assertEquals(1, JpegInfoReader.read(jpeg(File(d, "g.jpg"), 40, 30, gray = true)).components)
    }

    @Test fun readsExifRotation() {
        val d = tmpDir()
        assertEquals(90, JpegInfoReader.read(jpeg(File(d, "a.jpg"), 40, 30, exifOrientation = 6)).rotation)
        assertEquals(270, JpegInfoReader.read(jpeg(File(d, "b.jpg"), 40, 30, exifOrientation = 8)).rotation)
        assertEquals(180, JpegInfoReader.read(jpeg(File(d, "c.jpg"), 40, 30, exifOrientation = 3)).rotation)
        assertEquals(0, JpegInfoReader.read(jpeg(File(d, "d.jpg"), 40, 30, exifOrientation = 1)).rotation)
    }
}

class JpegPdfWriterTest {
    @Test fun producesValidPdfWithAllPages() {
        val d = tmpDir()
        val imgs = listOf(
            jpeg(File(d, "1.jpg"), 200, 300),
            jpeg(File(d, "2.jpg"), 300, 200, gray = true),
            jpeg(File(d, "3.jpg"), 200, 300, exifOrientation = 6),
        )
        val out = File(d, "out.pdf")
        val progress = mutableListOf<Int>()
        JpegPdfWriter.write(imgs, out) { done, _ -> progress += done }
        assertEquals(listOf(1, 2, 3), progress)
        assertFalse(File(d, "out.pdf.tmp").exists())

        val head = out.readBytes().copyOfRange(0, 8).toString(Charsets.ISO_8859_1)
        assertTrue(head.startsWith("%PDF-1.4"))

        // 외부 도구가 있으면 구조 검증
        val pdfinfo = File("/usr/bin/pdfinfo")
        if (pdfinfo.exists()) {
            val p = ProcessBuilder(pdfinfo.path, out.path).redirectErrorStream(true).start()
            val text = p.inputStream.bufferedReader().readText()
            assertEquals(0, p.waitFor(), text)
            assertTrue(Regex("Pages:\\s+3").containsMatchIn(text), text)
            assertFalse(text.contains("Error", ignoreCase = true), text)
        }
    }

    @Test fun embedsOriginalJpegBytesUnchanged() {
        val d = tmpDir()
        val img = jpeg(File(d, "1.jpg"), 64, 64)
        val out = File(d, "o.pdf")
        JpegPdfWriter.write(listOf(img), out)
        val pdf = out.readBytes().toString(Charsets.ISO_8859_1)
        assertTrue(pdf.contains(img.readBytes().toString(Charsets.ISO_8859_1)))
    }
}

class StabilityDetectorTest {
    private val w = 64
    private val h = 48
    private fun noise(seed: Long) = ByteArray(w * h).also { Random(seed).nextBytes(it) }

    @Test fun firesWhenStableAndSharpOnlyOnce() {
        val d = StabilityDetector()
        val page = noise(1)
        val fired = (1..10).map { d.onFrame(page.copyOf(), w, h) }
        assertEquals(1, fired.count { it })
        assertEquals(3, fired.indexOfFirst { it }) // 4번째 프레임: prev 없음 + 안정 3프레임
    }

    @Test fun doesNotFireWhileMoving() {
        val d = StabilityDetector()
        val fired = (1L..20L).map { d.onFrame(noise(it), w, h) }
        assertFalse(fired.any { it })
    }

    @Test fun firesAgainAfterPageChanges() {
        val d = StabilityDetector()
        repeat(6) { d.onFrame(noise(1).copyOf(), w, h) }
        d.onFrame(noise(2), w, h) // 넘기는 중(움직임)
        val fired = (1..6).map { d.onFrame(noise(3).copyOf(), w, h) }
        assertEquals(1, fired.count { it })
    }

    @Test fun ignoresBlurryFrames() {
        val d = StabilityDetector()
        val flat = ByteArray(w * h) { 128.toByte() }
        assertFalse((1..10).any { d.onFrame(flat.copyOf(), w, h) })
    }
}

class BookRepoTest {
    @Test fun createCaptureFixAndExport() {
        val repo = BookRepo(File(tmpDir(), "books"))
        val book = repo.create("  내 책: 1/2 ")
        assertEquals("내 책_ 1_2", book.name)

        repeat(3) { jpeg(book.nextRawFile(), 100, 150) }
        assertEquals(listOf("0001.jpg", "0002.jpg", "0003.jpg"), book.pages().map { it.name })
        assertEquals(3, repo.list().single().pageCount())

        // 2번 페이지만 보정 → fixed/v1 에 같은 파일명으로 연관
        val v = book.newVersion()
        assertEquals(1, v)
        val p2 = book.pages()[1]
        jpeg(book.versionFile(v, p2), 90, 140, gray = true)
        val pages = book.pages()
        assertFalse(pages[0].isFixed)
        assertTrue(pages[1].isFixed)
        assertEquals("v1", pages[1].label)
        assertEquals(File(book.fixedDir, "v1"), pages[1].best.parentFile)
        assertEquals(book.rawDir, pages[0].best.parentFile)

        assertEquals(3, book.exportPdf())
        assertTrue(book.pdfFile.length() > 0)

        // 마지막 삭제 후 번호 재사용
        assertTrue(book.deleteLastPage())
        assertEquals("0003.jpg", book.nextRawFile().name)
        assertNotNull(repo.open(book.name))
    }

    @Test fun partialExportAndDeletePage() {
        val book = BookRepo(File(tmpDir(), "books")).create("b")
        repeat(5) { jpeg(book.nextRawFile(), 100, 150) }
        val sel = book.pages().subList(1, 4)
        val out = book.partialPdfFile(sel)
        assertEquals("b_p0002-0004.pdf", out.name)
        assertEquals(3, book.exportPdf(sel, out))
        assertTrue(out.exists())
        assertEquals(listOf("b_p0002-0004.pdf"), book.pdfFiles().map { it.name })

        book.deletePage(book.pages()[0])
        assertEquals(4, book.pageCount())
        assertEquals("0006.jpg", book.nextRawFile().name)
    }
}

class VersionTest {
    private fun newBook(n: Int): Book {
        val book = BookRepo(File(tmpDir(), "books")).create("v")
        repeat(n) { jpeg(book.nextRawFile(), 100, 150) }
        return book
    }

    @Test fun eachFixRunMakesNewVersionAndKeepsOriginal() {
        val book = newBook(3)
        val v1 = book.newVersion()
        book.pages().forEach { jpeg(book.versionFile(v1, it), 80, 120, gray = true) }
        val v2 = book.newVersion()
        // 2회차는 1번 페이지만 보정
        jpeg(book.versionFile(v2, book.pages()[0]), 70, 100, gray = true)

        assertEquals(listOf(1, 2), listOf(v1, v2))
        val pages = book.pages()
        assertEquals(setOf(1, 2), pages[0].versions.keys)
        assertEquals(setOf(1), pages[1].versions.keys)
        assertEquals(2, pages[0].used) // 기본 = 최신
        assertEquals(1, pages[1].used) // 보정 안 된 회차는 이전 버전 유지
        assertTrue(pages.all { it.raw.exists() }) // 원본 보존
    }

    @Test fun useVersionChoosesFileForPdfAndOriginal() {
        val book = newBook(2)
        val v1 = book.newVersion()
        book.pages().forEach { jpeg(book.versionFile(v1, it), 80, 120, gray = true) }
        val v2 = book.newVersion()
        book.pages().forEach { jpeg(book.versionFile(v2, it), 60, 90, gray = true) }

        val p = book.pages()[0]
        book.useVersion(p, 1)
        assertEquals(book.versionFile(1, p), book.pages()[0].best)
        book.useVersion(p, 0)
        assertEquals(p.raw, book.pages()[0].best)
        assertEquals("원본", book.pages()[0].label)
        assertEquals(2, book.pages()[1].used)

        // PDF 에 선택한 버전이 들어간다 (원본 / v2)
        val out = File(book.dir, "t.pdf")
        book.exportPdf(out = out)
        val pdf = out.readBytes().toString(Charsets.ISO_8859_1)
        assertTrue(pdf.contains(book.pages()[0].raw.readBytes().toString(Charsets.ISO_8859_1)))
        assertTrue(pdf.contains(book.versionFile(2, book.pages()[1]).readBytes().toString(Charsets.ISO_8859_1)))
    }

    @Test fun stampChangesWhenFileChanges() {
        val book = newBook(1)
        val v = book.newVersion()
        val f = book.versionFile(v, book.pages()[0])
        jpeg(f, 50, 50)
        f.setLastModified(1_000_000L)
        val a = book.pages()[0]
        f.setLastModified(2_000_000L)
        val b = book.pages()[0]
        assertTrue(a != b) // 같은 경로라도 Page 가 달라져 화면이 갱신된다
    }

    @Test fun migratesLegacyFixedFolder() {
        val book = newBook(2)
        book.fixedDir.mkdirs()
        jpeg(File(book.fixedDir, "0001.jpg"), 80, 120)
        val b2 = Book(book.dir) // 다시 열면 마이그레이션
        assertTrue(File(b2.fixedDir, "v1/0001.jpg").exists())
        assertFalse(File(b2.fixedDir, "0001.jpg").exists())
        assertEquals(1, b2.pages()[0].used)
    }

    @Test fun deletePageRemovesAllVersionsAndPruneRemovesEmpty() {
        val book = newBook(2)
        val v1 = book.newVersion()
        jpeg(book.versionFile(v1, book.pages()[0]), 50, 50)
        book.newVersion() // 아무 것도 안 만든 회차
        book.pruneEmptyVersions()
        assertFalse(File(book.fixedDir, "v2").exists())
        book.deletePage(book.pages()[0])
        assertEquals(1, book.pageCount())
        assertFalse(File(book.fixedDir, "v1/0001.jpg").exists())
    }
}

class PageFinderTest {
    companion object {
        init { nu.pattern.OpenCV.loadLocally() }
    }

    private fun scene(bg: Scalar, page: Scalar, ink: Scalar, quad: Array<Point>): Mat {
        val img = Mat(1200, 800, CvType.CV_8UC3, bg)
        Imgproc.fillConvexPoly(img, MatOfPoint(*quad), page)
        // 페이지 안의 글자 줄 (사각형 안쪽에만)
        val cx = quad.map { it.x }.average(); val cy = quad.map { it.y }.average()
        for (i in -5..5) {
            val y = cy + i * 40
            Imgproc.line(img, Point(cx - 120, y), Point(cx + 120, y), ink, 6)
        }
        // 약간의 노이즈
        val noise = Mat(img.size(), img.type())
        Core.randn(noise, 0.0, 4.0)
        Core.add(img, noise, img)
        return img
    }

    private fun check(q: Array<Point>?, want: Array<Point>, tol: Double = 45.0) {
        assertNotNull(q, "페이지를 찾지 못함")
        for (i in 0 until 4) {
            val d = kotlin.math.hypot(q[i].x - want[i].x, q[i].y - want[i].y)
            assertTrue(d < tol, "corner $i: got (${q[i].x}, ${q[i].y}) want (${want[i].x}, ${want[i].y}) d=$d")
        }
    }

    private val tilted = arrayOf(Point(150.0, 140.0), Point(650.0, 100.0), Point(690.0, 1060.0), Point(110.0, 1100.0))

    @Test fun brightPageOnDarkBackground() {
        val q = PageFinder.find(scene(Scalar(60.0, 60.0, 60.0), Scalar(225.0, 225.0, 225.0), Scalar(40.0, 40.0, 40.0), tilted))
        check(q, tilted)
    }

    @Test fun darkPurpleCoverOnWhiteTable() {
        // 페이지가 배경보다 어두운 경우 (사용자 샘플 1: 보라 표지 + 흰 책상)
        val q = PageFinder.find(scene(Scalar(235.0, 235.0, 235.0), Scalar(170.0, 70.0, 120.0), Scalar(250.0, 250.0, 250.0), tilted))
        check(q, tilted)
    }

    @Test fun flatImageDoesNotCrash() {
        PageFinder.find(Mat(600, 400, CvType.CV_8UC3, Scalar(128.0, 128.0, 128.0)))
    }
}
