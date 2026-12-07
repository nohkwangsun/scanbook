package com.scanbook.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.core.content.FileProvider
import com.scanbook.core.JpegInfoReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/** 작은 썸네일만 디코딩(inSampleSize)하므로 가볍다. LazyColumn 에서 보이는 항목만 로드된다. */
@Composable
fun Thumb(file: File, modifier: Modifier) {
    val bmp by produceState<ImageBitmap?>(null, file.path, file.lastModified()) {
        value = withContext(Dispatchers.IO) { runCatching { decodeImage(file, 160) }.getOrNull() }
    }
    val b = bmp
    if (b != null) Image(b, null, modifier, contentScale = ContentScale.Crop)
    else Box(modifier.background(Color.LightGray))
}

/** 긴 변이 target 근처가 되도록 줄여 디코딩(inSampleSize) + EXIF 회전 반영. */
fun decodeImage(f: File, target: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, bounds)
    var s = 1
    while (max(bounds.outWidth, bounds.outHeight) / (s * 2) >= target) s *= 2
    val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
    val rot = runCatching { JpegInfoReader.read(f).rotation }.getOrDefault(0)
    val out = if (rot == 0) bmp
    else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
    return out.asImageBitmap()
}

/** 다른 앱(PDF 뷰어)으로 열기. */
fun openPdf(ctx: Context, pdf: File) {
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", pdf)
    val i = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/pdf")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { ctx.startActivity(i) }
}
