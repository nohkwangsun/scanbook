package com.scanbook.core

import java.io.BufferedOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.Locale

/**
 * JPEG 파일을 디코딩/재인코딩 없이 DCTDecode 스트림으로 그대로 넣는 최소 PDF 작성기.
 * 메모리 사용량이 페이지 수와 무관하게 일정하고 CPU 를 거의 쓰지 않는다 → 발열 최소.
 * EXIF 방향은 페이지 /Rotate 로 반영한다.
 */
object JpegPdfWriter {

    /** 페이지 긴 변의 길이(pt). A4 ≈ 842pt. */
    private const val LONG_SIDE_PT = 842.0

    fun write(images: List<File>, out: File, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }) {
        require(images.isNotEmpty()) { "변환할 페이지가 없습니다" }
        val tmp = File(out.parentFile, out.name + ".tmp")
        try {
            Counting(BufferedOutputStream(tmp.outputStream(), 1 shl 16)).use { w ->
                writeTo(w, images, onProgress)
            }
            if (out.exists()) out.delete()
            check(tmp.renameTo(out)) { "PDF 저장 실패: ${out.path}" }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun writeTo(w: Counting, images: List<File>, onProgress: (Int, Int) -> Unit) {
        val n = images.size
        val offsets = LongArray(3 + 3 * n) // 1..(2+3n) 사용
        fun obj(id: Int, body: String) {
            offsets[id] = w.count
            w.ascii("$id 0 obj\n$body\nendobj\n")
        }

        w.ascii("%PDF-1.4\n%âãÏÓ\n")
        obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
        val kids = (0 until n).joinToString(" ") { "${3 + 3 * it} 0 R" }
        obj(2, "<< /Type /Pages /Kids [$kids] /Count $n >>")

        for ((i, file) in images.withIndex()) {
            val info = JpegInfoReader.read(file)
            val cs = when (info.components) {
                1 -> "/DeviceGray"
                3 -> "/DeviceRGB"
                else -> error("지원하지 않는 JPEG 색 구성(${info.components}ch): ${file.name}")
            }
            val scale = LONG_SIDE_PT / maxOf(info.width, info.height)
            val pw = f(info.width * scale)
            val ph = f(info.height * scale)
            val page = 3 + 3 * i
            val content = page + 1
            val image = page + 2

            obj(
                page,
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $pw $ph] /Rotate ${info.rotation} " +
                    "/Resources << /XObject << /Im0 $image 0 R >> >> /Contents $content 0 R >>"
            )
            val stream = "q $pw 0 0 $ph 0 0 cm /Im0 Do Q"
            obj(content, "<< /Length ${stream.length} >>\nstream\n$stream\nendstream")

            // 이미지: 헤더 → 원본 JPEG 바이트 → 꼬리
            offsets[image] = w.count
            w.ascii(
                "$image 0 obj\n<< /Type /XObject /Subtype /Image /Width ${info.width} /Height ${info.height} " +
                    "/ColorSpace $cs /BitsPerComponent 8 /Filter /DCTDecode /Length ${file.length()} >>\nstream\n"
            )
            file.inputStream().use { it.copyTo(w, 1 shl 16) }
            w.ascii("\nendstream\nendobj\n")
            onProgress(i + 1, n)
        }

        val xref = w.count
        val total = 3 + 3 * n
        val sb = StringBuilder("xref\n0 $total\n0000000000 65535 f \n")
        for (id in 1 until total) sb.append(String.format(Locale.ROOT, "%010d 00000 n \n", offsets[id]))
        sb.append("trailer\n<< /Size $total /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        w.ascii(sb.toString())
    }

    private fun f(v: Double) = String.format(Locale.ROOT, "%.2f", v)

    private class Counting(out: OutputStream) : FilterOutputStream(out) {
        var count = 0L
            private set

        override fun write(b: Int) { out.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
        fun ascii(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))
    }
}
