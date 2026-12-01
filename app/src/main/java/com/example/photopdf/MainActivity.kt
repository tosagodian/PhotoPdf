package com.example.photopdf

import android.app.Activity
import android.content.Context
import android.content.Intent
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
import java.io.File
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

    // 스캐너 설정
    val scanner = remember {
        GmsDocumentScanning.getClient(
            GmsDocumentScannerOptions.Builder()
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL) // 자르기·보정·필터 포함
                .setGalleryImportAllowed(true)                               // 갤러리 사진 불러오기 허용
                .setPageLimit(50)                                            // 최대 페이지 수
                .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
                .build()
        )
    }

    // 스캔 결과 받기
    val scanLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pdf?.let { pdf ->
                pdfUri = pdf.uri
                pageCount = pdf.pageCount
                fileName = "scan_${timestamp()}.pdf"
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
            Spacer(Modifier.height(40.dp))

            Button(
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

            pdfUri?.let { uri ->
                Spacer(Modifier.height(36.dp))
                Text("✅ ${pageCount}페이지 PDF 완성", fontSize = 18.sp)
                Spacer(Modifier.height(4.dp))
                Text(fileName, fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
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

private fun timestamp(): String =
    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())

private fun toast(context: Context, msg: String) =
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
