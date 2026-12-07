package com.scanbook.core

import java.io.File

/**
 * books/<이름>/{raw,fixed}/NNNN.jpg + <이름>.pdf
 * raw 와 fixed 는 같은 파일명으로 1:1 연관된다. PDF 는 페이지마다 fixed 가 있으면 fixed, 없으면 raw 를 쓴다.
 */
class BookRepo(val root: File) {

    init { root.mkdirs() }

    fun list(): List<Book> =
        root.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name.lowercase() }.map { Book(it) }

    fun open(name: String): Book? = File(root, name).takeIf { it.isDirectory }?.let { Book(it) }

    /** 이미 있으면 기존 책을 반환 (이어서 촬영). */
    fun create(rawName: String): Book {
        val name = sanitize(rawName)
        require(name.isNotEmpty()) { "책 이름이 비어 있습니다" }
        val book = Book(File(root, name))
        book.rawDir.mkdirs()
        return book
    }

    companion object {
        fun sanitize(s: String): String =
            s.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim('.', ' ').take(80)
    }
}

data class Page(val name: String, val raw: File, val fixed: File?) {
    /** PDF 에 들어갈 파일: 보정본 우선. */
    val best: File get() = fixed ?: raw
    val isFixed: Boolean get() = fixed != null
}

class Book(val dir: File) {
    val name: String get() = dir.name
    val rawDir = File(dir, "raw")
    val fixedDir = File(dir, "fixed")
    val pdfFile = File(dir, "$name.pdf")

    fun pages(): List<Page> =
        rawDir.listFiles { f -> f.isFile && f.extension.equals("jpg", true) }.orEmpty()
            .sortedBy { it.name }
            .map { raw -> Page(raw.name, raw, File(fixedDir, raw.name).takeIf { it.isFile }) }

    fun pageCount(): Int = rawDir.listFiles { f -> f.isFile && f.extension.equals("jpg", true) }?.size ?: 0

    /** 다음 촬영 파일 (아직 생성되지 않음). */
    fun nextRawFile(): File {
        rawDir.mkdirs()
        val max = rawDir.listFiles().orEmpty().mapNotNull { it.nameWithoutExtension.toIntOrNull() }.maxOrNull() ?: 0
        return File(rawDir, "%04d.jpg".format(max + 1))
    }

    fun fixedFileFor(page: Page): File {
        fixedDir.mkdirs()
        return File(fixedDir, page.name)
    }

    /** 마지막 촬영본(과 그 보정본) 삭제. 삭제했으면 true. */
    fun deleteLastPage(): Boolean {
        val last = pages().lastOrNull() ?: return false
        last.fixed?.delete()
        return last.raw.delete()
    }

    fun deleteFixed(page: Page) { page.fixed?.delete() }

    fun delete() { dir.deleteRecursively() }

    /** 선택한 페이지(기본: 전체)를 PDF 한 개로 변환. 보정본이 있으면 보정본 사용. 페이지 수 반환. */
    fun exportPdf(
        selection: List<Page> = pages(),
        out: File = pdfFile,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Int {
        val files = selection.sortedBy { it.name }.map { it.best }
        JpegPdfWriter.write(files, out, onProgress)
        return files.size
    }

    /** 일부 페이지만 내보낼 때의 PDF 파일 (예: 책_p0003-0010.pdf). */
    fun partialPdfFile(selection: List<Page>): File {
        val names = selection.map { it.raw.nameWithoutExtension }.sorted()
        return File(dir, "${name}_p${names.first()}-${names.last()}.pdf")
    }

    /** 책 디렉토리의 모든 PDF (전체본 + 부분본). */
    fun pdfFiles(): List<File> =
        dir.listFiles { f -> f.isFile && f.extension.equals("pdf", true) }.orEmpty().sortedBy { it.name }

    /** 페이지 한 장(원본+보정본) 삭제. */
    fun deletePage(page: Page) {
        page.fixed?.delete()
        page.raw.delete()
    }
}
