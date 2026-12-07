package com.scanbook.core

import java.io.File
import java.io.RandomAccessFile

/**
 * JPEG 헤더에서 PDF 임베드에 필요한 정보만 읽는다 (디코딩 없음).
 * [rotation] 은 EXIF 방향을 시계방향 0/90/180/270 도로 환산한 값.
 */
data class JpegInfo(val width: Int, val height: Int, val components: Int, val rotation: Int)

object JpegInfoReader {

    fun read(file: File): JpegInfo = RandomAccessFile(file, "r").use { f ->
        require(f.length() > 4 && f.readUnsignedByte() == 0xFF && f.readUnsignedByte() == 0xD8) {
            "JPEG 파일이 아닙니다: ${file.name}"
        }
        var rotation = 0
        while (true) {
            // 다음 마커 찾기 (0xFF 패딩 허용)
            var b = f.read()
            while (b != -1 && b != 0xFF) b = f.read()
            if (b == -1) break
            var marker = f.read()
            while (marker == 0xFF) marker = f.read()
            if (marker == -1) break
            if (marker == 0x01 || marker in 0xD0..0xD9) continue // 길이 없는 마커
            val len = f.readUnsignedShort()
            if (len < 2) break
            val payload = len - 2
            when {
                marker == 0xE1 && payload >= 14 -> {
                    val buf = ByteArray(payload)
                    f.readFully(buf)
                    parseExifRotation(buf)?.let { rotation = it }
                }
                isSof(marker) -> {
                    f.readUnsignedByte() // precision
                    val h = f.readUnsignedShort()
                    val w = f.readUnsignedShort()
                    val comps = f.readUnsignedByte()
                    return JpegInfo(w, h, comps, rotation)
                }
                else -> f.seek(f.filePointer + payload)
            }
        }
        error("JPEG 크기 정보를 찾을 수 없습니다: ${file.name}")
    }

    private fun isSof(m: Int) = m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC

    /** APP1(Exif) 페이로드에서 Orientation(0x0112)을 읽어 회전각으로 변환. 없으면 null. */
    internal fun parseExifRotation(p: ByteArray): Int? {
        if (p.size < 14 || String(p, 0, 4, Charsets.ISO_8859_1) != "Exif") return null
        val base = 6
        val little = when (String(p, base, 2, Charsets.ISO_8859_1)) {
            "II" -> true
            "MM" -> false
            else -> return null
        }
        fun u16(o: Int): Int =
            if (o + 2 > p.size) -1
            else if (little) (p[o].toInt() and 0xFF) or ((p[o + 1].toInt() and 0xFF) shl 8)
            else ((p[o].toInt() and 0xFF) shl 8) or (p[o + 1].toInt() and 0xFF)

        fun u32(o: Int): Int =
            if (o + 4 > p.size) -1
            else if (little) u16(o) or (u16(o + 2) shl 16) else (u16(o) shl 16) or u16(o + 2)

        val ifd = base + u32(base + 4)
        if (ifd < base || ifd + 2 > p.size) return null
        val n = u16(ifd)
        for (i in 0 until n) {
            val e = ifd + 2 + i * 12
            if (u16(e) == 0x0112) {
                return when (u16(e + 8)) {
                    3, 4 -> 180
                    6, 5 -> 90
                    8, 7 -> 270
                    else -> 0
                }
            }
        }
        return null
    }
}
