package com.scanbook.core

import java.io.File
import java.util.Properties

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

/**
 * 한 장의 페이지. [versions] 는 보정 회차별 파일(v1, v2 …), [used] 는 PDF/썸네일에 쓰는 버전(null = 원본).
 * [stamp] 는 사용 중인 파일의 수정시간 — 내용이 바뀌면 Page 가 달라져 화면이 반드시 다시 그려진다.
 */
data class Page(
    val name: String,
    val raw: File,
    val versions: Map<Int, File>,
    val used: Int?,
    val stamp: Long,
) {
    val fixed: File? get() = used?.let { versions[it] }

    /** PDF 에 들어갈 파일: 선택된 보정본, 없으면 원본. */
    val best: File get() = fixed ?: raw
    val isFixed: Boolean get() = fixed != null
    val label: String get() = used?.let { "v$it" } ?: "원본"
    fun fileOf(version: Int): File = if (version == 0) raw else versions[version] ?: raw
}

/**
 * books/<이름>/raw/NNNN.jpg            원본
 *            fixed/v1/NNNN.jpg …       보정 1회차, 2회차 … (보정 실행 1번 = 새 버전 폴더, 원본은 그대로)
 *            use.properties            페이지별로 PDF 에 쓸 버전 (0 = 원본). 없으면 최신 버전
 */
class Book(val dir: File) {
    val name: String get() = dir.name
    val rawDir = File(dir, "raw")
    val fixedDir = File(dir, "fixed")
    val pdfFile = File(dir, "$name.pdf")
    private val useFile = File(dir, "use.properties")

    init { migrateLegacy() }

    /** 예전 구조(fixed/NNNN.jpg)를 fixed/v1/ 로 이동. */
    private fun migrateLegacy() {
        val old = fixedDir.listFiles { f -> f.isFile && f.extension.equals("jpg", true) }.orEmpty()
        if (old.isEmpty()) return
        val v1 = File(fixedDir, "v1").also { it.mkdirs() }
        for (f in old) f.renameTo(File(v1, f.name))
    }

    private fun versionDirs(): Map<Int, File> =
        fixedDir.listFiles { f -> f.isDirectory && Regex("v\\d+").matches(f.name) }.orEmpty()
            .associateBy { it.name.substring(1).toInt() }

    private fun loadUse(): Properties = Properties().also { p ->
        if (useFile.isFile) useFile.inputStream().use { p.load(it) }
    }

    fun pages(): List<Page> {
        val dirs = versionDirs()
        val use = loadUse()
        return rawDir.listFiles { f -> f.isFile && f.extension.equals("jpg", true) }.orEmpty()
            .sortedBy { it.name }
            .map { raw ->
                val versions = dirs.mapNotNull { (v, d) -> File(d, raw.name).takeIf { it.isFile }?.let { v to it } }
                    .toMap().toSortedMap()
                val chosen = use.getProperty(raw.name)?.toIntOrNull()
                val used = when {
                    chosen == 0 -> null // 사용자가 원본을 선택
                    chosen != null && versions.containsKey(chosen) -> chosen
                    else -> versions.keys.maxOrNull() // 기본: 최신 버전
                }
                val shown = used?.let { versions[it] } ?: raw
                Page(raw.name, raw, versions, used, shown.lastModified())
            }
    }

    fun pageCount(): Int = rawDir.listFiles { f -> f.isFile && f.extension.equals("jpg", true) }?.size ?: 0

    /** 다음 촬영 파일 (아직 생성되지 않음). */
    fun nextRawFile(): File {
        rawDir.mkdirs()
        val max = rawDir.listFiles().orEmpty().mapNotNull { it.nameWithoutExtension.toIntOrNull() }.maxOrNull() ?: 0
        return File(rawDir, "%04d.jpg".format(max + 1))
    }

    /** 새 보정 회차 폴더를 만든다 (번호 = 기존 최대 + 1). */
    fun newVersion(): Int {
        val next = (versionDirs().keys.maxOrNull() ?: 0) + 1
        File(fixedDir, "v$next").mkdirs()
        return next
    }

    fun versionFile(version: Int, page: Page): File = File(File(fixedDir, "v$version"), page.name)

    /** 파일이 하나도 없는 버전 폴더 정리 (취소/전부 실패한 보정). */
    fun pruneEmptyVersions() {
        for (d in versionDirs().values) if (d.listFiles().isNullOrEmpty()) d.delete()
    }

    /** PDF/썸네일에 쓸 버전 선택. 0 = 원본. */
    @Synchronized
    fun useVersion(page: Page, version: Int) {
        val p = loadUse()
        p.setProperty(page.name, version.toString())
        saveUse(p)
    }

    private fun saveUse(p: Properties) {
        useFile.outputStream().use { p.store(it, null) }
    }

    /** 한 버전 폴더 전체 삭제. */
    fun deleteVersion(version: Int) { File(fixedDir, "v$version").deleteRecursively() }

    /** 페이지 한 장(원본 + 모든 보정 버전) 삭제. */
    @Synchronized
    fun deletePage(page: Page) {
        page.versions.values.forEach { it.delete() }
        page.raw.delete()
        val p = loadUse()
        if (p.remove(page.name) != null) saveUse(p)
    }

    /** 마지막 촬영본(과 보정본) 삭제. 삭제했으면 true. */
    fun deleteLastPage(): Boolean {
        val last = pages().lastOrNull() ?: return false
        deletePage(last)
        return !last.raw.exists()
    }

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
}
