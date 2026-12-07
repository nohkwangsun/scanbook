package com.scanbook

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.scanbook.core.BookRepo
import com.scanbook.ui.CaptureScreen
import com.scanbook.ui.ExportScreen
import com.scanbook.ui.FixScreen
import com.scanbook.ui.LibraryScreen
import java.io.File

sealed interface Screen {
    data object Library : Screen
    data class Capture(val book: String) : Screen
    data class Fix(val book: String) : Screen
    data object Export : Screen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 앱 전용 외부 저장소: 권한 불필요, 파일 관리자/USB 로 접근 가능 (Android/data/com.scanbook/files/books)
        val repo = BookRepo(File(getExternalFilesDir(null) ?: filesDir, "books"))
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { App(repo) }
            }
        }
    }
}

@Composable
fun App(repo: BookRepo) {
    var screen by remember { mutableStateOf<Screen>(Screen.Library) }
    BackHandler(enabled = screen != Screen.Library) { screen = Screen.Library }

    when (val s = screen) {
        Screen.Library -> LibraryScreen(
            repo,
            onCapture = { screen = Screen.Capture(it) },
            onFix = { screen = Screen.Fix(it) },
            onExport = { screen = Screen.Export },
        )
        is Screen.Capture -> repo.open(s.book)?.let { CaptureScreen(it) { screen = Screen.Library } }
            ?: run { screen = Screen.Library }
        is Screen.Fix -> repo.open(s.book)?.let { FixScreen(it) { screen = Screen.Library } }
            ?: run { screen = Screen.Library }
        Screen.Export -> ExportScreen(repo) { screen = Screen.Library }
    }
}
