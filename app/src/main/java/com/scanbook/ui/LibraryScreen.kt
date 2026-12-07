package com.scanbook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.scanbook.core.Book
import com.scanbook.core.BookRepo

@Composable
fun LibraryScreen(
    repo: BookRepo,
    onCapture: (String) -> Unit,
    onOpen: (String) -> Unit,
    onExport: () -> Unit,
) {
    var books by remember { mutableStateOf(repo.list()) }
    var showNew by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Book?>(null) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("스캔북", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onExport) { Text("PDF 변환") }
            Spacer(Modifier.padding(4.dp))
            Button(onClick = { showNew = true }) { Text("새 책") }
        }
        Spacer(Modifier.height(12.dp))

        if (books.isEmpty()) {
            Text("책이 없습니다. '새 책'으로 촬영을 시작하세요.")
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(books, key = { it.name }) { b ->
                val pages = b.pages()
                Card(Modifier.fillMaxWidth().clickable { onOpen(b.name) }) {
                    Column(Modifier.padding(12.dp)) {
                        Text(b.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${pages.size}장 · 보정 ${pages.count { it.isFixed }}장" +
                                if (b.pdfFile.exists()) " · PDF 있음" else "",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onCapture(b.name) }) { Text("촬영") }
                            Spacer(Modifier.weight(1f))
                            // 카드와 떨어뜨려 놓아 실수로 누르지 않게 한다
                            DeleteButton(onClick = { deleting = b })
                        }
                    }
                }
            }
        }
    }

    if (showNew) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNew = false },
            title = { Text("새 책 (또는 이어서 촬영)") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("책 이름") }) },
            confirmButton = {
                TextButton(
                    enabled = BookRepo.sanitize(name).isNotEmpty(),
                    onClick = {
                        val b = repo.create(name)
                        books = repo.list()
                        showNew = false
                        onCapture(b.name)
                    },
                ) { Text("촬영 시작") }
            },
            dismissButton = { TextButton(onClick = { showNew = false }) { Text("취소") } },
        )
    }

    deleting?.let { b ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("'${b.name}' 삭제") },
            text = { Text("원본, 보정본, PDF 가 모두 삭제됩니다.") },
            confirmButton = {
                DeleteButton(onClick = { b.delete(); books = repo.list(); deleting = null })
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("취소") } },
        )
    }
}
