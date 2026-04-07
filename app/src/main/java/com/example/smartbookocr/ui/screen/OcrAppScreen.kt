package com.example.smartbookocr.ui.screen

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.widget.ImageView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.smartbookocr.R
import com.example.smartbookocr.ocr.OrientationDecision
import com.example.smartbookocr.ocr.TextRecognitionHelper
import com.example.smartbookocr.ui.camera.CameraCaptureScreen

@Composable
fun OcrAppScreen() {
    val context = LocalContext.current
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var ocrText by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf("아직 OCR을 실행하지 않았습니다.") }
    var orientationMessage by remember { mutableStateOf("") }
    var filterMessage by remember { mutableStateOf("") }
    var documentMessage by remember { mutableStateOf("") }
    var pageWarningMessage by remember { mutableStateOf("") }
    var debugSummary by remember { mutableStateOf("") }
    var debugLog by remember { mutableStateOf("") }
    var showDebugInfo by remember { mutableStateOf(false) }
    var showCameraScreen by remember { mutableStateOf(false) }
    var isProcessing by remember { mutableStateOf(false) }

    fun runOcr(uri: Uri) {
        isProcessing = true
        statusMessage = "원본/180도 회전 OCR 결과를 줄 흐름과 페이지 번호 위치 기준으로 비교하는 중입니다."
        orientationMessage = ""
        filterMessage = ""
        documentMessage = ""
        pageWarningMessage = ""
        debugSummary = ""
        debugLog = ""
        ocrText = ""
        previewBitmap = null

        TextRecognitionHelper.recognizeBestOrientation(
            context = context,
            imageUri = uri,
            onSuccess = { result ->
                isProcessing = false
                previewBitmap = result.displayBitmap
                ocrText = result.finalText
                debugSummary = result.debugSummary
                debugLog = result.debugLog
                orientationMessage = when (result.orientationDecision) {
                    OrientationDecision.NORMAL -> ""
                    OrientationDecision.UPSIDE_DOWN -> result.statusMessage
                    OrientationDecision.UNCERTAIN -> result.statusMessage
                }
                filterMessage = result.filterStatusMessage
                documentMessage = result.documentStatusMessage
                pageWarningMessage = result.pageWarningMessage
                statusMessage = if (result.finalText.isBlank()) {
                    context.getString(R.string.ocr_empty)
                } else {
                    result.statusMessage
                }
            },
            onError = { message ->
                isProcessing = false
                ocrText = ""
                previewBitmap = null
                debugSummary = ""
                debugLog = ""
                orientationMessage = ""
                filterMessage = ""
                documentMessage = ""
                pageWarningMessage = ""
                statusMessage = message
            }
        )
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let(::runOcr)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            showCameraScreen = true
        } else {
            statusMessage = context.getString(R.string.camera_permission_denied)
        }
    }

    if (showCameraScreen) {
        CameraCaptureScreen(
            onImageCaptured = { uri ->
                showCameraScreen = false
                runOcr(uri)
            },
            onError = { message ->
                showCameraScreen = false
                statusMessage = message
            },
            onClose = { showCameraScreen = false }
        )
        return
    }

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "SmartBookOCR 1차 버전",
                style = MaterialTheme.typography.headlineSmall
            )

            Text(
                text = stringResource(R.string.guide_text),
                style = MaterialTheme.typography.bodyLarge
            )

            Button(
                onClick = {
                    val permissionState = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.CAMERA
                    )
                    if (permissionState == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        showCameraScreen = true
                    } else {
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = stringResource(R.string.camera_open))
            }

            Button(
                onClick = { galleryLauncher.launch("image/*") },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = stringResource(R.string.gallery_open))
            }

            StatusCard(
                title = "상태",
                message = statusMessage
            )

            if (orientationMessage.isNotBlank()) {
                StatusCard(
                    title = "방향 감지",
                    message = orientationMessage
                )
            }

            if (filterMessage.isNotBlank()) {
                StatusCard(
                    title = stringResource(R.string.filter_result_title),
                    message = filterMessage
                )
            }

            if (documentMessage.isNotBlank()) {
                StatusCard(
                    title = stringResource(R.string.document_region_title),
                    message = documentMessage
                )
            }

            if (pageWarningMessage.isNotBlank()) {
                StatusCard(
                    title = stringResource(R.string.page_warning_title),
                    message = pageWarningMessage
                )
            }

            DebugToggleRow(
                checked = showDebugInfo,
                onCheckedChange = { showDebugInfo = it }
            )

            if (showDebugInfo) {
                DebugInfoCard(
                    debugSummary = debugSummary,
                    debugLog = debugLog
                )
            }

            previewBitmap?.let { bitmap ->
                PreviewCard(bitmap = bitmap)
            }

            StatusCard(
                title = stringResource(R.string.ocr_result),
                message = if (isProcessing) {
                    "ML Kit OCR 결과에서 줄 흐름 점수와 페이지 번호 위치를 분석하고 있습니다."
                } else {
                    ocrText.ifBlank { "여기에 OCR 결과가 표시됩니다." }
                }
            )
        }
    }
}

@Composable
private fun DebugToggleRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.show_debug_info),
                style = MaterialTheme.typography.titleMedium
            )
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange
            )
        }
    }
}

@Composable
private fun DebugInfoCard(
    debugSummary: String,
    debugLog: String
) {
    val context = LocalContext.current
    val resolvedSummary = debugSummary.ifBlank {
        "아직 표시할 디버그 정보가 없습니다."
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.debug_info_title),
                style = MaterialTheme.typography.titleMedium
            )
            Button(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val text = debugLog.ifBlank { resolvedSummary }
                    clipboard.setPrimaryClip(ClipData.newPlainText("SmartBookOCR Debug Log", text))
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = stringResource(R.string.copy_debug_log))
            }
            Text(
                text = resolvedSummary,
                style = MaterialTheme.typography.bodyLarge
            )
        }
    }
}

@Composable
private fun PreviewCard(bitmap: Bitmap) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.preview_title),
                style = MaterialTheme.typography.titleMedium
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                AndroidView(
                    factory = { viewContext ->
                        ImageView(viewContext).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                        }
                    },
                    update = { imageView -> imageView.setImageBitmap(bitmap) },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun StatusCard(title: String, message: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge
            )
        }
    }
}
