package com.scanbook.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.scanbook.core.Book
import com.scanbook.core.Page
import com.scanbook.process.PageProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 책(디렉토리) 화면: 페이지를 썸네일로 보고, 탭하면 한 장씩 크게 본다.
 * 체크한 페이지만 ① 보정(OpenCV) ② PDF 내보내기 ③ 삭제 할 수 있다. (아무것도 안 고르면 전체 대상)
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookScreen(book: Book, onCapture: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    var pages by remember { mutableStateOf(book.pages()) }
    val selected = remember { mutableStateListOf<String>() }
    var viewerAt by remember { mutableStateOf<Int?>(null) }
    var showFixOptions by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    var job by remember { mutableStateOf<Job?>(null) }
    var busyLabel by remember { mutableStateOf("") }
    var done by remember { mutableStateOf(0) }
    var total by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf("") }
    var pdfs by remember { mutableStateOf(book.pdfFiles()) }
    val busy = job?.isActive == true

    fun refresh() {
        pages = book.pages()
        pdfs = book.pdfFiles()
        selected.removeAll { n -> pages.none { it.name == n } }
    }

    /** 선택된 페이지. 선택이 없으면 전체. */
    fun targets(): List<Page> = if (selected.isEmpty()) pages else pages.filter { it.name in selected }

    fun runFix(targets: List<Page>, opts: PageProcessor.Options, cool: Boolean) {
        busyLabel = "보정 중"; done = 0; total = targets.size; message = ""
        view.keepScreenOn = true
        val version = book.newVersion() // 보정 실행 1회 = 새 버전 폴더 (원본과 이전 버전은 그대로)
        job = scope.launch {
            var notFound = 0
            var failed = 0
            try {
                withContext(Dispatchers.Default) {
                    for (p in targets) {
                        ensureActive()
                        try {
                            val r = PageProcessor.process(p.raw, book.versionFile(version, p), opts)
                            if (r == PageProcessor.Result.PAGE_NOT_FOUND) notFound++
                            book.useVersion(p, version) // 새 버전을 사용 버전으로
                        } catch (e: Exception) {
                            failed++
                        }
                        done++
                        withContext(Dispatchers.Main) { refresh() } // 진행 중에도 썸네일이 바로 바뀐다
                        if (cool) delay(300) // 페이지 사이 짧은 휴식 → 발열 억제
                    }
                }
            } finally {
                view.keepScreenOn = false
                book.pruneEmptyVersions()
                refresh()
                message = "보정 v$version 완료 $done/$total" +
                    (if (notFound > 0) " · 페이지 윤곽 못 찾음 $notFound (전체 이미지로 저장)" else "") +
                    (if (failed > 0) " · 실패 $failed" else "")
            }
        }
    }

    fun runExport(targets: List<Page>) {
        if (targets.isEmpty()) return
        val whole = targets.size == pages.size
        val out = if (whole) book.pdfFile else book.partialPdfFile(targets)
        busyLabel = "PDF 변환 중"; done = 0; total = targets.size; message = ""
        view.keepScreenOn = true
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    book.exportPdf(targets, out) { d, _ -> done = d }
                }
                message = "PDF 완료: ${out.name} (${targets.size}쪽)"
            } catch (e: Exception) {
                message = "PDF 실패: ${e.message}"
            } finally {
                view.keepScreenOn = false
                refresh()
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, enabled = !busy) { Text("← 목록") }
            Text(book.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onCapture, enabled = !busy) { Text("촬영 이어서") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { selected.clear(); selected.addAll(pages.map { it.name }) }, enabled = !busy) { Text("전체 선택") }
            TextButton(onClick = { selected.clear() }, enabled = !busy) { Text("해제") }
            Text(
                if (selected.isEmpty()) "${pages.size}장 (선택 없음 → 전체 대상)" else "${selected.size}/${pages.size}장 선택",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { showFixOptions = true }, enabled = !busy && pages.isNotEmpty()) { Text("보정") }
            Button(onClick = { runExport(targets()) }, enabled = !busy && pages.isNotEmpty()) { Text("PDF 내보내기") }
            DeleteButton(onClick = { confirmDelete = true }, enabled = !busy && selected.isNotEmpty(), label = "선택 삭제")
        }

        if (busy) {
            Text("$busyLabel $done/$total", style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(progress = { if (total == 0) 0f else done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
            if (busyLabel == "보정 중") OutlinedButton(onClick = { job?.cancel() }) { Text("중지") }
        }
        if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        for (pdf in pdfs) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("📄 ${pdf.name} (${pdf.length() / 1024 / 1024}MB)", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { openPdf(ctx, pdf) }, enabled = !busy) { Text("열기") }
                DeleteButton(onClick = { pdf.delete(); refresh() }, enabled = !busy)
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(96.dp),
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(pages.size, key = { pages[it].name }) { i ->
                val p = pages[i]
                val sel = p.name in selected
                Box(
                    Modifier.aspectRatio(0.75f)
                        .border(if (sel) 3.dp else 0.dp, if (sel) MaterialTheme.colorScheme.primary else Color.Transparent)
                        // 탭: 크게 보기 / 길게 누르기: 선택
                        .combinedClickable(
                            enabled = !busy,
                            onClick = { if (selected.isNotEmpty()) toggle(selected, p.name) else viewerAt = i },
                            onLongClick = { toggle(selected, p.name) },
                        ),
                ) {
                    Thumb(p.best, Modifier.fillMaxSize())
                    Text(
                        "${p.raw.nameWithoutExtension}${if (p.isFixed) " · ${p.label}" else ""}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.align(Alignment.BottomStart).background(Color(0x99000000)).padding(horizontal = 4.dp),
                    )
                    if (sel) Text("✔", color = Color.White, modifier = Modifier.align(Alignment.TopEnd)
                        .background(MaterialTheme.colorScheme.primary).padding(horizontal = 6.dp))
                }
            }
        }
        Text("탭: 크게 보기 · 길게 누르기: 선택 (선택 후엔 탭으로 추가/해제)", style = MaterialTheme.typography.labelSmall)
    }

    viewerAt?.let { start ->
        PageViewer(
            pages = pages,
            start = start.coerceIn(0, pages.lastIndex.coerceAtLeast(0)),
            selected = selected,
            onToggle = { toggle(selected, it) },
            onUse = { p, v -> book.useVersion(p, v); refresh() },
            onDelete = { book.deletePage(it); refresh(); if (pages.isEmpty()) viewerAt = null },
            onClose = { viewerAt = null },
        )
    }

    if (showFixOptions) FixOptionsDialog(
        count = targets().size,
        onDismiss = { showFixOptions = false },
        onRun = { opts, cool -> showFixOptions = false; runFix(targets(), opts, cool) },
    )

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("선택한 ${selected.size}장 삭제") },
        text = { Text("원본과 모든 보정 버전이 삭제됩니다.") },
        confirmButton = {
            DeleteButton(onClick = {
                pages.filter { it.name in selected }.forEach { book.deletePage(it) }
                selected.clear(); refresh(); confirmDelete = false
            })
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("취소") } },
    )
}

private fun toggle(list: MutableList<String>, name: String) {
    if (!list.remove(name)) list.add(name)
}

@Composable
private fun FixOptionsDialog(count: Int, onDismiss: () -> Unit, onRun: (PageProcessor.Options, Boolean) -> Unit) {
    var crop by remember { mutableStateOf(true) }
    var perspective by remember { mutableStateOf(true) }
    var bw by remember { mutableStateOf(true) }
    var cool by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${count}장 보정") },
        text = {
            Column {
                OptRow("자동 크롭 (페이지 영역 자르기)", crop) { crop = it }
                OptRow("원근 보정 (기울어진 사각형 펴기)", perspective) { perspective = it }
                OptRow("흑백 처리 (글자 선명 + 용량 감소)", bw) { bw = it }
                OptRow("곡면 왜곡 보정 — 준비 중", false, enabled = false) {}
                OptRow("발열 억제 (페이지 사이 휴식)", cool) { cool = it }
                Text("원본은 그대로 두고, 실행할 때마다 새 버전(v1, v2 …)으로 저장합니다.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = { onRun(PageProcessor.Options(crop = crop, perspective = perspective, blackWhite = bw), cool) }) { Text("보정 시작") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
private fun OptRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
