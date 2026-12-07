package com.scanbook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
 * 보정 단계: 원하는 페이지만 골라서 옵션을 정하고 실행. 결과는 fixed/ 에 같은 파일명으로 저장되고
 * 원본(raw/)은 그대로 유지되므로 언제든 다른 옵션으로 다시 보정할 수 있다.
 */
@Composable
fun FixScreen(book: Book, onBack: () -> Unit) {
    var pages by remember { mutableStateOf(book.pages()) }
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    var crop by remember { mutableStateOf(true) }
    var perspective by remember { mutableStateOf(true) }
    var bw by remember { mutableStateOf(true) }
    var cool by remember { mutableStateOf(true) }

    var job by remember { mutableStateOf<Job?>(null) }
    var done by remember { mutableStateOf(0) }
    var total by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val running = job?.isActive == true

    fun run(targets: List<Page>) {
        if (targets.isEmpty()) return
        val opts = PageProcessor.Options(crop = crop, perspective = perspective, blackWhite = bw)
        done = 0; total = targets.size; status = ""
        view.keepScreenOn = true
        job = scope.launch {
            var notFound = 0
            var failed = 0
            try {
                withContext(Dispatchers.Default) {
                    for (p in targets) {
                        ensureActive()
                        try {
                            if (PageProcessor.process(p.raw, book.fixedFileFor(p), opts) == PageProcessor.Result.PAGE_NOT_FOUND)
                                notFound++
                        } catch (e: Exception) {
                            failed++
                        }
                        done++
                        if (cool) delay(300) // 페이지 사이 짧은 휴식 → 발열 억제
                    }
                }
            } finally {
                view.keepScreenOn = false
                pages = book.pages()
                status = "완료 $done/$total" +
                    (if (notFound > 0) " · 페이지 윤곽 못 찾음 $notFound (전체 이미지로 저장)" else "") +
                    (if (failed > 0) " · 실패 $failed" else "")
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, enabled = !running) { Text("← 뒤로") }
            Text("${book.name} 보정", style = MaterialTheme.typography.titleMedium)
        }

        OptionRow("자동 크롭 (페이지 영역 자르기)", crop, !running) { crop = it }
        OptionRow("원근 보정 (기울어진 사각형 펴기)", perspective, !running) { perspective = it }
        OptionRow("흑백 처리 (글자 선명 + 용량 감소)", bw, !running) { bw = it }
        OptionRow("곡면 왜곡 보정 — 준비 중", false, false) {}
        OptionRow("발열 억제 (페이지 사이 휴식)", cool, !running) { cool = it }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { pages.forEach { selected[it.name] = true } }, enabled = !running) { Text("전체 선택") }
            TextButton(onClick = { selected.clear() }, enabled = !running) { Text("선택 해제") }
            Text("${selected.count { it.value }}장 선택")
        }

        if (running || total > 0) {
            LinearProgressIndicator(progress = { if (total == 0) 0f else done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
            Text(if (running) "보정 중 $done/$total" else status, style = MaterialTheme.typography.bodySmall)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (running) {
                OutlinedButton(onClick = { job?.cancel() }) { Text("중지") }
            } else {
                Button(onClick = { run(pages.filter { selected[it.name] == true }) },
                    enabled = selected.any { it.value }) { Text("선택 보정") }
                OutlinedButton(onClick = { run(pages) }) { Text("전체 보정") }
                TextButton(
                    onClick = {
                        pages.filter { selected[it.name] == true }.forEach { book.deleteFixed(it) }
                        pages = book.pages()
                    },
                    enabled = selected.any { it.value },
                ) { Text("보정 취소") }
            }
        }

        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(pages, key = { it.name }) { p ->
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !running) { selected[p.name] = selected[p.name] != true },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = selected[p.name] == true, onCheckedChange = { selected[p.name] = it }, enabled = !running)
                    Thumb(p.best, Modifier.size(56.dp))
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(p.name)
                        Text(if (p.isFixed) "보정됨" else "원본", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
