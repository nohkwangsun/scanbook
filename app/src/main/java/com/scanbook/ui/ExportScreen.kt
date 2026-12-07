package com.scanbook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.scanbook.core.Book
import com.scanbook.core.BookRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 일괄 변환 단계: 체크한 책 디렉토리만 PDF 로 변환. 페이지마다 보정본(fixed/)이 있으면 그것을, 없으면 원본(raw/)을 사용.
 * JPEG 를 재인코딩하지 않고 그대로 PDF 에 넣기 때문에 빠르고 발열이 거의 없다.
 */
@Composable
fun ExportScreen(repo: BookRepo, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    var books by remember { mutableStateOf(repo.list().filter { it.pageCount() > 0 }) }
    val checked = remember { mutableStateMapOf<String, Boolean>() }
    var running by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(0f) }
    val results = remember { mutableStateMapOf<String, String>() }

    fun run(targets: List<Book>) {
        running = true
        view.keepScreenOn = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    for (b in targets) {
                        current = b.name
                        progress = 0f
                        results[b.name] = try {
                            val n = b.exportPdf { d, t -> progress = d / t.toFloat() }
                            "PDF ${n}쪽 완료"
                        } catch (e: Exception) {
                            "실패: ${e.message}"
                        }
                    }
                }
            } finally {
                running = false
                current = ""
                view.keepScreenOn = false
                books = repo.list().filter { it.pageCount() > 0 }
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, enabled = !running) { Text("← 뒤로") }
            Text("PDF 일괄 변환", style = MaterialTheme.typography.titleMedium)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { books.forEach { checked[it.name] = true } }, enabled = !running) { Text("전체 선택") }
            TextButton(onClick = { checked.clear() }, enabled = !running) { Text("선택 해제") }
            Button(
                onClick = { run(books.filter { checked[it.name] == true }) },
                enabled = !running && checked.any { it.value },
            ) { Text("선택한 책 변환") }
        }
        if (running) {
            Text("변환 중: $current")
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }

        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(books, key = { it.name }) { b ->
                val pages = b.pages()
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !running) { checked[b.name] = checked[b.name] != true },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = checked[b.name] == true, onCheckedChange = { checked[b.name] = it }, enabled = !running)
                    Column(Modifier.weight(1f)) {
                        Text(b.name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${pages.size}장 (보정본 ${pages.count { it.isFixed }}장 사용)" +
                                (results[b.name]?.let { " · $it" } ?: if (b.pdfFile.exists()) " · 이전 PDF 있음" else ""),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (b.pdfFile.exists()) TextButton(onClick = { openPdf(ctx, b.pdfFile) }, enabled = !running) { Text("열기") }
                }
            }
        }
    }
}
