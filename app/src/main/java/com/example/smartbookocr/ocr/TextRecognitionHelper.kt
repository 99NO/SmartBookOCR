package com.example.smartbookocr.ocr

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions

data class OcrComparisonResult(
    val displayBitmap: Bitmap,
    val finalText: String,
    val orientationDecision: OrientationDecision,
    val isRotatedRecommended: Boolean,
    val statusMessage: String,
    val filterStatusMessage: String,
    val documentStatusMessage: String,
    val pageWarningMessage: String,
    val debugSummary: String = "",
    val debugLog: String = ""
)

private data class RecognizedTextResult(
    val visionText: Text
)

object TextRecognitionHelper {

    private const val TAG = "SmartBookOCR"
    private val recognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())

    fun recognizeBestOrientation(
        context: Context,
        imageUri: Uri,
        onSuccess: (OcrComparisonResult) -> Unit,
        onError: (String) -> Unit
    ) {
        val originalBitmap = try {
            ImageBitmapHelper.loadBitmapFromUri(context, imageUri)
        } catch (error: Exception) {
            onError(error.message ?: "이미지를 불러오지 못했습니다.")
            return
        }

        // 기존 3개 후처리 기능은 계속 우회한다.
        // 1) 문서 영역 보정/크롭
        // 2) 본문 중심 필터
        // 3) 기존 점수 비교 기반 방향 선택
        val rotatedBitmap = ImageBitmapHelper.rotateBitmap(originalBitmap, 180f)

        recognizeText(
            bitmap = originalBitmap,
            onSuccess = { originalResult ->
                recognizeText(
                    bitmap = rotatedBitmap,
                    onSuccess = { rotatedResult ->
                        val resolution = OcrOrientationResolver.chooseBestOrientation(
                            originalText = originalResult.visionText,
                            rotatedText = rotatedResult.visionText,
                            originalPageWidth = originalBitmap.width,
                            originalPageHeight = originalBitmap.height,
                            rotatedPageWidth = rotatedBitmap.width,
                            rotatedPageHeight = rotatedBitmap.height
                        )

                        val selected = resolution.selectedCandidate
                        val displayBitmap = if (selected.source == OrientationSource.ROTATED) {
                            rotatedBitmap
                        } else {
                            originalBitmap
                        }
                        val statusMessage = buildStatusMessage(resolution)
                        val debugLog = resolution.toLogString()
                        val debugSummary = resolution.toDebugSummary()

                        Log.d(TAG, debugLog)

                        onSuccess(
                            OcrComparisonResult(
                                displayBitmap = displayBitmap,
                                finalText = selected.orderedText,
                                orientationDecision = resolution.orientationDecision,
                                isRotatedRecommended = selected.source == OrientationSource.ROTATED,
                                statusMessage = statusMessage,
                                filterStatusMessage = "",
                                documentStatusMessage = "",
                                pageWarningMessage = "",
                                debugSummary = debugSummary,
                                debugLog = debugLog
                            )
                        )
                    },
                    onError = onError
                )
            },
            onError = onError
        )
    }

    private fun recognizeText(
        bitmap: Bitmap,
        onSuccess: (RecognizedTextResult) -> Unit,
        onError: (String) -> Unit
    ) {
        val image = InputImage.fromBitmap(bitmap, 0)

        recognizer
            .process(image)
            .addOnSuccessListener { visionText ->
                onSuccess(RecognizedTextResult(visionText = visionText))
            }
            .addOnFailureListener { error ->
                onError(error.message ?: "OCR 처리 중 오류가 발생했습니다.")
            }
    }

    private fun buildStatusMessage(resolution: OrientationResolutionResult): String {
        val selected = resolution.selectedCandidate
        return when (resolution.orientationDecision) {
            OrientationDecision.UPSIDE_DOWN -> {
                if (selected.source == OrientationSource.ROTATED) {
                    "문서가 위아래로 뒤집힌 것으로 판단되어 180도 회전 OCR 결과를 사용합니다."
                } else {
                    "문서가 위아래로 뒤집힌 것으로 판단되어 줄 순서를 보정한 결과를 사용합니다."
                }
            }
            OrientationDecision.NORMAL -> {
                if (selected.lineOrderMode == LineOrderMode.REVERSED) {
                    "정방향 후보 중 줄 흐름 점수가 더 자연스러운 순서를 사용합니다."
                } else {
                    "정방향으로 판단되었습니다."
                }
            }
            OrientationDecision.UNCERTAIN -> "방향 증거가 약해 원본 순서를 우선 사용합니다."
        }
    }
}

private fun OrientationResolutionResult.toLogString(): String {
    return buildString {
        appendLine("orientationDecision=$orientationDecision reason=$reason")
        candidates.forEachIndexed { index, candidate ->
            appendLine(
                "[candidate ${index + 1}] source=${candidate.source} order=${candidate.lineOrderMode} " +
                    "final=${candidate.finalScore} " +
                    "flow=${candidate.flowScore} pageNumber=${candidate.pageNumberScore} " +
                    "pageNumberText=${candidate.pageNumberCandidate?.text}"
            )
            appendLine(
                "[candidate ${index + 1}] weights flow=${candidate.weights.flowWeight} " +
                    "page=${candidate.weights.pageWeight} pagePresent=${candidate.weights.pageNumberPresent} " +
                    "weightedFlow=${candidate.flowScore * candidate.weights.flowWeight} " +
                    "weightedPage=${candidate.pageNumberScore * candidate.weights.pageWeight}"
            )
            appendLine(
                "[candidate ${index + 1}] pageNumberCandidate=" +
                    candidate.pageNumberCandidate?.let {
                        "text=${it.text} digits=${it.normalizedDigits} " +
                            "x=${it.normalizedCenterX} y=${it.normalizedCenterY} " +
                            "rawScore=${it.rawScore} confidence=${it.confidence} " +
                            "box=(${it.left},${it.top})-(${it.right},${it.bottom}) " +
                            "nearBottom=${it.isNearBottom} nearTop=${it.isNearTop} reasons=${it.reasons.joinToString()}"
                    }.orEmpty().ifBlank { "none" }
            )
            candidate.pageNumberInspections.take(8).forEachIndexed { inspectIndex, inspection ->
                appendLine(
                    "[candidate ${index + 1}][pageInspect ${inspectIndex + 1}] " +
                        "text=${inspection.text} digits=${inspection.normalizedDigits} confidence=${inspection.confidence} " +
                        "box=(${inspection.left},${inspection.top})-(${inspection.right},${inspection.bottom}) " +
                        "accepted=${inspection.accepted} reasons=${inspection.reasons.joinToString()}"
                )
            }
            candidate.paragraphFlowScore.transitionScores.take(6).forEachIndexed { transitionIndex, transition ->
                appendLine(
                    "[candidate ${index + 1}][transition ${transitionIndex + 1}] total=${transition.score} " +
                        "heuristic=${transition.heuristicScore} charNgram=${transition.charNgramScore} " +
                        "tokenNgram=${transition.tokenNgramScore} suffixLen=${transition.suffixLengthUsed} " +
                        "prefixLen=${transition.prefixLengthUsed} charActive=${transition.charNgramActive} " +
                        "tokenActive=${transition.tokenNgramActive} currentTokens=${transition.currentTokenWindow.joinToString("|")} " +
                        "nextTokens=${transition.nextTokenWindow.joinToString("|")} reasons=${transition.reasons.joinToString()}"
                )
            }
        }
    }.trimEnd()
}

private fun OrientationResolutionResult.toDebugSummary(): String {
    return buildString {
        appendLine("방향 판정: $orientationDecision")
        appendLine("판정 이유: $reason")
        appendLine(
            "선택 후보: source=${selectedCandidate.source}, order=${selectedCandidate.lineOrderMode}, " +
                "final=${selectedCandidate.finalScore.round2()}"
        )
        appendLine()
        candidates.forEachIndexed { index, candidate ->
            appendLine("후보 ${index + 1}")
            appendLine("source=${candidate.source}, order=${candidate.lineOrderMode}")
            appendLine(
                "final=${candidate.finalScore.round2()} " +
                    "(flow=${candidate.flowScore.round2()}, page=${candidate.pageNumberScore.round2()})"
            )
            appendLine(
                "weights: flow=${candidate.weights.flowWeight.round2()} " +
                    "page=${candidate.weights.pageWeight.round2()} " +
                    "pagePresent=${candidate.weights.pageNumberPresent}"
            )
            appendLine(
                "weighted flow=${(candidate.flowScore * candidate.weights.flowWeight).round2()} " +
                    "page=${(candidate.pageNumberScore * candidate.weights.pageWeight).round2()}"
            )
            appendLine(
                "page number: " + candidate.pageNumberCandidate?.let {
                    "text=${it.text}, digits=${it.normalizedDigits}, " +
                        "x=${it.normalizedCenterX.round2()}, y=${it.normalizedCenterY.round2()}, " +
                        "raw=${it.rawScore.round2()}, confidence=${it.confidence.round2()}, " +
                        "bottom=${it.isNearBottom}, top=${it.isNearTop}"
                }.orEmpty().ifBlank { "없음" }
            )
            if (candidate.pageNumberInspections.isNotEmpty()) {
                appendLine("페이지 번호 후보 검사:")
                candidate.pageNumberInspections.take(6).forEachIndexed { inspectIndex, inspection ->
                    appendLine(
                        "  ${inspectIndex + 1}. accepted=${inspection.accepted} " +
                            "text=${inspection.text.ifBlank { "(blank)" }} " +
                            "confidence=${inspection.confidence.round2()} " +
                            "box=(${inspection.left},${inspection.top})-(${inspection.right},${inspection.bottom})"
                    )
                    appendLine("     reasons=${inspection.reasons.joinToString()}")
                }
            }
            if (candidate.paragraphFlowScore.transitionScores.isNotEmpty()) {
                appendLine("줄 전이 점수:")
                candidate.paragraphFlowScore.transitionScores.take(6).forEachIndexed { transitionIndex, transition ->
                    appendLine(
                        "  ${transitionIndex + 1}. total=${transition.score.round2()} " +
                            "heuristic=${transition.heuristicScore.round2()} " +
                            "charNgram=${transition.charNgramScore.round2()} " +
                            "tokenNgram=${transition.tokenNgramScore.round2()} " +
                            "suffixLen=${transition.suffixLengthUsed} prefixLen=${transition.prefixLengthUsed}"
                    )
                    appendLine(
                        "     charActive=${transition.charNgramActive} tokenActive=${transition.tokenNgramActive} " +
                            "currentTokens=${transition.currentTokenWindow.joinToString("|")} " +
                            "nextTokens=${transition.nextTokenWindow.joinToString("|")}"
                    )
                    appendLine("     reasons=${transition.reasons.joinToString()}")
                }
            }
            appendLine()
        }
    }.trimEnd()
}

private fun Double.round2(): String = String.format(java.util.Locale.US, "%.2f", this)
