package com.example.photopdf

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.FloatBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                ScannerScreen(activity = this)
            }
        }
    }
}

@Composable
fun ScannerScreen(activity: ComponentActivity) {
    val scope = rememberCoroutineScope()
    var pdfUri by remember { mutableStateOf<Uri?>(null) }
    var pageCount by remember { mutableIntStateOf(0) }
    var fileName by remember { mutableStateOf("") }
    var flattenOn by remember { mutableStateOf(true) }   // 곡면 보정 스위치
    var working by remember { mutableStateOf("") }       // 진행 상황 글자 ("" = 작업 없음)
    var flatUri by remember { mutableStateOf<Uri?>(null) }       // 곡면 보정본 PDF
    var originalUri by remember { mutableStateOf<Uri?>(null) }   // 보정 전 원본 PDF (되돌리기용)
    var showOriginal by remember { mutableStateOf(false) }       // true = 지금 원본을 보는 중

    // 스캐너 설정
    val scanner = remember {
        GmsDocumentScanning.getClient(
            GmsDocumentScannerOptions.Builder()
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL) // 자르기·보정·필터 포함
                .setGalleryImportAllowed(true)                               // 갤러리 사진 불러오기 허용
                .setPageLimit(50)                                            // 최대 페이지 수
                .setResultFormats(
                    GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,  // 곡면 보정에 쓸 페이지 사진
                    GmsDocumentScannerOptions.RESULT_FORMAT_PDF    // 원본 PDF (보정을 끌 때, 되돌릴 때 사용)
                )
                .build()
        )
    }

    // 스캔 결과 받기
    val scanLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val scan = if (result.resultCode == Activity.RESULT_OK)
            GmsDocumentScanningResult.fromActivityResultIntent(result.data) else null
        val mlkitPdf = scan?.pdf
        val images = scan?.pages?.map { it.imageUri }.orEmpty()
        val name = "scan_${timestamp()}.pdf"

        if (scan != null) {
            // 새로 찍었으면 예전 되돌리기 정보는 지움
            flatUri = null
            originalUri = null
            showOriginal = false
        }

        if (!flattenOn || images.isEmpty()) {
            // 곡면 보정 끔: 스캐너가 만든 PDF를 그대로 사용
            mlkitPdf?.let { pdf ->
                pdfUri = pdf.uri
                pageCount = pdf.pageCount
                fileName = name
            }
        } else {
            // 곡면 보정 켬: 페이지마다 펴서 PDF를 새로 만듦
            scope.launch {
                working = "곡면 보정 준비 중…"
                val made = withContext(Dispatchers.Default) {
                    runCatching {
                        makeFlatPdf(activity, images) { done ->
                            working = "곡면 보정 중… $done / ${images.size}"
                        }
                    }
                }
                working = ""
                val file = made.getOrNull()
                if (file != null) {
                    flatUri = Uri.fromFile(file)
                    originalUri = mlkitPdf?.uri      // 원본도 버리지 않고 보관
                    showOriginal = false
                    pdfUri = flatUri
                    pageCount = images.size
                    fileName = name
                } else {
                    toast(activity, "곡면 보정 실패(${made.exceptionOrNull()?.message}) - 보정 없이 만들었습니다")
                    mlkitPdf?.let { pdf ->
                        pdfUri = pdf.uri
                        pageCount = pdf.pageCount
                        fileName = name
                    }
                }
            }
        }
    }

    // 저장 위치 선택 → 복사
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { dest ->
        val src = pdfUri
        if (dest != null && src != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) { copyUri(activity, src, dest) }
                toast(activity, if (ok) "PDF를 저장했습니다" else "저장에 실패했습니다")
            }
        }
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("사진 → PDF", fontSize = 30.sp)
            Spacer(Modifier.height(8.dp))
            Text("문서를 찍으면 PDF로 만들어 드려요", fontSize = 15.sp)
            Spacer(Modifier.height(32.dp))

            // 곡면 보정 켜기/끄기
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("📖 곡면 보정", fontSize = 17.sp)
                    Text("책처럼 휜 페이지를 평평하게 펴 줘요", fontSize = 13.sp)
                }
                Switch(checked = flattenOn, onCheckedChange = { flattenOn = it })
            }
            Spacer(Modifier.height(20.dp))

            Button(
                enabled = working.isEmpty(),
                onClick = {
                    scanner.getStartScanIntent(activity)
                        .addOnSuccessListener { sender ->
                            scanLauncher.launch(IntentSenderRequest.Builder(sender).build())
                        }
                        .addOnFailureListener { e ->
                            toast(activity, "스캐너를 열 수 없습니다: ${e.message}")
                        }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
            ) {
                Text("📷  촬영해서 PDF 만들기", fontSize = 17.sp)
            }

            if (working.isNotEmpty()) {
                Spacer(Modifier.height(28.dp))
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text(working, fontSize = 15.sp)
            }

            pdfUri?.let { uri ->
                val canSwitch = flatUri != null && originalUri != null   // 보정본과 원본이 둘 다 있을 때만 바꾸기 가능
                Spacer(Modifier.height(36.dp))
                Text("✅ ${pageCount}페이지 PDF 완성", fontSize = 18.sp)
                Spacer(Modifier.height(4.dp))
                Text(fileName, fontSize = 13.sp)
                if (canSwitch) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (showOriginal) "지금: 원본 (보정 전)" else "지금: 곡면 보정본",
                        fontSize = 14.sp
                    )
                }
                Spacer(Modifier.height(16.dp))

                // 열어 보기 · 원본/보정본 바꾸기
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val viewName = if (showOriginal) "original_$fileName" else fileName
                            scope.launch { viewPdf(activity, uri, viewName) }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("👀 열어 보기") }

                    if (canSwitch) {
                        OutlinedButton(
                            onClick = {
                                showOriginal = !showOriginal
                                pdfUri = if (showOriginal) originalUri else flatUri
                                toast(activity, if (showOriginal) "원본으로 바꿨습니다" else "보정본으로 바꿨습니다")
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text(if (showOriginal) "📖 보정본으로" else "↩️ 원본으로") }
                    }
                }
                Spacer(Modifier.height(12.dp))

                // 저장 · 공유 (지금 표시된 쪽 PDF로)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { saveLauncher.launch(fileName) },
                        modifier = Modifier.weight(1f)
                    ) { Text("💾 저장") }

                    OutlinedButton(
                        onClick = { scope.launch { sharePdf(activity, uri, fileName) } },
                        modifier = Modifier.weight(1f)
                    ) { Text("📤 공유") }
                }
            }
        }
    }
}

// ---------- 곡면 보정 (UVDoc AI 모델) ----------

object Dewarper {
    private const val MAX_SIDE = 1600   // 보정할 때 쓰는 사진 크기(긴 쪽 픽셀). 앱이 꺼지면 1200으로 줄이기
    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private var session: OrtSession? = null

    @Synchronized
    private fun session(context: Context): OrtSession =
        session ?: env.createSession(
            context.assets.open("uvdoc.onnx").use { it.readBytes() },
            OrtSession.SessionOptions()
        ).also { session = it }

    fun flatten(context: Context, src: Bitmap): Bitmap {
        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(src.width, src.height))
        val w = maxOf(32, (src.width * scale).toInt() / 32 * 32)    // 32의 배수로 맞춤
        val h = maxOf(32, (src.height * scale).toInt() / 32 * 32)
        val img = Bitmap.createScaledBitmap(src, w, h, true)

        // 사진 → 숫자 배열 [1, 3, 높이, 너비] (0~1)
        val n = w * h
        val px = IntArray(n)
        img.getPixels(px, 0, w, 0, 0, w, h)
        if (img !== src) img.recycle()
        val input = FloatArray(3 * n)
        for (i in 0 until n) {
            val c = px[i]
            input[i] = ((c shr 16) and 0xFF) / 255f
            input[n + i] = ((c shr 8) and 0xFF) / 255f
            input[2 * n + i] = (c and 0xFF) / 255f
        }

        val s = session(context)
        val shape = longArrayOf(1, 3, h.toLong(), w.toLong())
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
            s.run(mapOf(s.inputNames.first() to tensor)).use { result ->
                val out = result.get(0) as OnnxTensor
                val outShape = (out.info as TensorInfo).shape   // [1, 3, 높이, 너비]
                val oh = outShape[2].toInt()
                val ow = outShape[3].toInt()
                val on = ow * oh
                val fb = out.floatBuffer
                val pixels = IntArray(on)
                for (i in 0 until on) {
                    val r = (fb.get(i) * 255f).toInt().coerceIn(0, 255)
                    val g = (fb.get(on + i) * 255f).toInt().coerceIn(0, 255)
                    val b = (fb.get(2 * on + i) * 255f).toInt().coerceIn(0, 255)
                    pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                Bitmap.createBitmap(pixels, ow, oh, Bitmap.Config.ARGB_8888)
            }
        }
    }
}

// 사진을 메모리에 맞는 크기로 불러오기
private fun loadBitmap(context: Context, uri: Uri, maxSide: Int): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts)!! }
}

// 페이지마다 곡면 보정 → PDF 하나로 묶기
private fun makeFlatPdf(context: Context, images: List<Uri>, onProgress: (Int) -> Unit): File {
    val pages = images.mapIndexed { i, uri ->
        onProgress(i + 1)
        val photo = loadBitmap(context, uri, 1600)
        val flat = Dewarper.flatten(context, photo)
        photo.recycle()
        val jpeg = ByteArrayOutputStream().use { buf ->
            flat.compress(Bitmap.CompressFormat.JPEG, 85, buf)
            buf.toByteArray()
        }
        JpegPage(jpeg, flat.width, flat.height).also { flat.recycle() }
    }
    val dir = File(context.cacheDir, "flat").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }   // 예전 임시 파일 정리
    return File(dir, "flat_${System.currentTimeMillis()}.pdf").also { f ->
        f.outputStream().use { writeJpegPdf(it, pages) }
    }
}

private class JpegPage(val jpeg: ByteArray, val width: Int, val height: Int)

// JPEG 사진들을 PDF 하나로 묶기 (사진을 다시 압축하지 않아 파일이 작음)
private fun writeJpegPdf(output: OutputStream, pages: List<JpegPage>) {
    val out = output.buffered()
    val offsets = mutableListOf<Long>()
    var pos = 0L
    fun writeBytes(b: ByteArray) { out.write(b); pos += b.size }
    fun writeText(t: String) = writeBytes(t.toByteArray(Charsets.ISO_8859_1))
    fun startObj() { offsets.add(pos); writeText("${offsets.size} 0 obj\n") }

    writeText("%PDF-1.4\n")
    startObj(); writeText("<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
    val kids = pages.indices.joinToString(" ") { "${3 + it * 3} 0 R" }
    startObj(); writeText("<< /Type /Pages /Kids [$kids] /Count ${pages.size} >>\nendobj\n")
    pages.forEachIndexed { i, p ->
        val w = "%.2f".format(Locale.US, 595f)                         // A4 너비
        val h = "%.2f".format(Locale.US, 595f * p.height / p.width)    // 사진 비율대로 높이
        startObj()
        writeText("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $w $h] /Resources << /XObject << /Im0 ${4 + i * 3} 0 R >> >> /Contents ${5 + i * 3} 0 R >>\nendobj\n")
        startObj()
        writeText("<< /Type /XObject /Subtype /Image /Width ${p.width} /Height ${p.height} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${p.jpeg.size} >>\nstream\n")
        writeBytes(p.jpeg)
        writeText("\nendstream\nendobj\n")
        val content = "q $w 0 0 $h 0 0 cm /Im0 Do Q"
        startObj()
        writeText("<< /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\n")
    }
    val xref = pos
    writeText("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
    offsets.forEach { writeText("%010d 00000 n \n".format(it)) }
    writeText("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
    out.flush()
}

// ---------- 도우미 함수 ----------

private fun copyUri(context: Context, src: Uri, dest: Uri): Boolean = runCatching {
    context.contentResolver.openInputStream(src)!!.use { input ->
        context.contentResolver.openOutputStream(dest)!!.use { output ->
            input.copyTo(output)
        }
    }
}.isSuccess

private suspend fun sharePdf(context: Context, src: Uri, name: String) {
    val file = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        File(dir, name).also { f ->
            context.contentResolver.openInputStream(src)!!.use { input ->
                f.outputStream().use { input.copyTo(it) }
            }
        }
    }
    val shareUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, shareUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "PDF 공유"))
}

// 지금 PDF를 휴대폰의 PDF 보기 앱으로 열기 (원본·보정본 비교용)
private suspend fun viewPdf(context: Context, src: Uri, name: String) {
    val file = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        File(dir, "view_$name").also { f ->
            context.contentResolver.openInputStream(src)!!.use { input ->
                f.outputStream().use { input.copyTo(it) }
            }
        }
    }
    val viewUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(viewUri, "application/pdf")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(intent) }
        .onFailure { toast(context, "PDF를 열 앱이 없습니다. Google Drive 앱을 설치해 보세요") }
}

private fun timestamp(): String =
    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())

private fun toast(context: Context, msg: String) =
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
