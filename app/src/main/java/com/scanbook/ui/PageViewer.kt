package com.scanbook.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.scanbook.core.Page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 전체 화면 한 장씩 보기. 좌우로 넘기기, 더블탭 확대, 원본/보정본 전환, 선택/삭제. */
@Composable
fun PageViewer(
    pages: List<Page>,
    start: Int,
    selected: List<String>,
    onToggle: (String) -> Unit,
    onDelete: (Page) -> Unit,
    onClose: () -> Unit,
) {
    if (pages.isEmpty()) return
    val pager = rememberPagerState(initialPage = start) { pages.size }
    var zoomed by remember { mutableStateOf(false) }
    var showRaw by remember { mutableStateOf(false) }
    LaunchedEffect(pager.currentPage) { zoomed = false }
    val page = pages[pager.currentPage.coerceIn(0, pages.lastIndex)]

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onClose) { Text("닫기", color = Color.White) }
                Text(
                    "${pager.currentPage + 1} / ${pages.size}  ${page.raw.nameWithoutExtension}" +
                        if (page.isFixed && !showRaw) " (보정본)" else if (page.isFixed) " (원본)" else "",
                    color = Color.White, modifier = Modifier.weight(1f),
                )
                if (page.isFixed) TextButton(onClick = { showRaw = !showRaw }) { Text(if (showRaw) "보정본 보기" else "원본 보기", color = Color.White) }
            }
            HorizontalPager(
                state = pager,
                modifier = Modifier.weight(1f),
                userScrollEnabled = !zoomed,
                beyondViewportPageCount = 0,
                key = { pages[it].name },
            ) { i ->
                val p = pages[i]
                ZoomableImage(if (showRaw) p.raw else p.best, onZoomChange = { zoomed = it })
            }
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val sel = page.name in selected
                TextButton(onClick = { onToggle(page.name) }) {
                    Text(if (sel) "☑ 선택됨 (해제)" else "☐ 이 페이지 선택", color = Color.White)
                }
                Box(Modifier.weight(1f))
                TextButton(onClick = { onDelete(page) }) { Text("이 페이지 삭제", color = Color(0xFFFF8A80)) }
            }
        }
    }
}

@Composable
private fun ZoomableImage(file: File, onZoomChange: (Boolean) -> Unit) {
    val bmp by produceState<ImageBitmap?>(null, file.path, file.lastModified()) {
        value = withContext(Dispatchers.IO) { runCatching { decodeImage(file, 2400) }.getOrNull() }
    }
    var scale by remember(file.path) { mutableFloatStateOf(1f) }
    var offset by remember(file.path) { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }

    fun clamp(o: Offset, s: Float): Offset {
        val mx = size.width * (s - 1f) / 2f
        val my = size.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }

    Box(
        Modifier.fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(file.path) {
                detectTapGestures(onDoubleTap = {
                    if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                    onZoomChange(scale > 1f)
                })
            }
            // 확대 중일 때만 한 손가락 이동/핀치를 가로채서 페이지 넘김과 충돌하지 않게 한다
            .then(
                if (scale > 1f) Modifier.pointerInput(file.path) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        offset = clamp(offset + pan * scale, scale)
                        if (scale <= 1f) { offset = Offset.Zero; onZoomChange(false) }
                    }
                } else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b == null) Text("불러오는 중…", color = Color.White)
        else Image(
            b, null,
            Modifier.fillMaxSize().graphicsLayer(
                scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y,
            ),
            contentScale = ContentScale.Fit,
        )
    }
}
