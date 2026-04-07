package com.example.smartbookocr.ocr

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class DocumentRegionConfig(
    val maxAnalysisSide: Int = 960,
    val cornerSampleRatio: Double = 0.06,
    val backgroundDiffThreshold: Int = 18,
    val localContrastThreshold: Int = 22,
    val edgeGradientThreshold: Int = 18,
    val minRowDensity: Double = 0.025,
    val minColumnDensity: Double = 0.025,
    val minEdgeRowDensity: Double = 0.020,
    val minEdgeColumnDensity: Double = 0.020,
    val cropPaddingRatio: Double = 0.08,
    val minCropAreaRatio: Double = 0.40,
    val minMarginReductionRatio: Double = 0.05,
    val cropIntersectionMinRatio: Double = 0.55,
    val edgeTouchRatio: Double = 0.018,
    val edgeStripRatio: Double = 0.06,
    val cutOffStripDensityThreshold: Double = 0.050,
    val strongCutOffDensityThreshold: Double = 0.085,
    val bottomTextWarningRatio: Double = 0.965,
    val horizontalTextWarningRatio: Double = 0.020,
    val deskewAngleThresholdDegrees: Double = 2.8,
    val deskewMaxDegrees: Double = 8.0,
    val deskewConfidenceThreshold: Double = 0.60
)

data class DocumentRegionResult(
    val processedBitmap: Bitmap,
    val wasCropped: Boolean,
    val documentStatusMessage: String,
    val warningMessage: String?,
    val cropRect: DebugRect?,
    val debugInfo: DocumentRegionDebugInfo
)

object DocumentRegionHelper {

    private val defaultConfig = DocumentRegionConfig()

    fun improveForOcr(
        bitmap: Bitmap,
        config: DocumentRegionConfig = defaultConfig
    ): DocumentRegionResult {
        val analysisBitmap = bitmap.scaledForAnalysis(config.maxAnalysisSide)
        val analysis = analyzeBitmap(analysisBitmap, config)
        val deskewedBitmap = applyDeskewIfNeeded(bitmap, analysis)
        val cropRect = analysis.combinedCropRect?.toOriginalRect(
            analysisWidth = analysisBitmap.width,
            analysisHeight = analysisBitmap.height,
            originalWidth = deskewedBitmap.width,
            originalHeight = deskewedBitmap.height
        )

        val shouldCrop = cropRect != null && shouldCrop(deskewedBitmap.width, deskewedBitmap.height, cropRect, config)
        val processedBitmap = if (shouldCrop) {
            Bitmap.createBitmap(deskewedBitmap, cropRect!!.left, cropRect.top, cropRect.safeWidth(), cropRect.safeHeight())
        } else {
            deskewedBitmap
        }

        val documentStatusMessage = buildDocumentStatusMessage(
            cropApplied = shouldCrop,
            deskewApplied = analysis.deskewInfo.applied
        )

        val imageWarning = analysis.toImageWarningDebug()

        return DocumentRegionResult(
            processedBitmap = processedBitmap,
            wasCropped = shouldCrop,
            documentStatusMessage = documentStatusMessage,
            warningMessage = imageWarning.message,
            cropRect = cropRect?.toDebugRect(),
            debugInfo = DocumentRegionDebugInfo(
                cropApplied = shouldCrop,
                cropRect = cropRect?.toDebugRect(),
                cropDecision = buildCropDecision(analysis, shouldCrop),
                imageWarning = imageWarning
            )
        )
    }

    fun detectIncompletePageWarning(
        blocks: List<OcrTextBlock>,
        pageWidth: Int,
        pageHeight: Int,
        config: DocumentRegionConfig = defaultConfig
    ): String? {
        return detectIncompletePageWarningDebug(blocks, pageWidth, pageHeight, config).message
    }

    fun detectIncompletePageWarningDebug(
        blocks: List<OcrTextBlock>,
        pageWidth: Int,
        pageHeight: Int,
        config: DocumentRegionConfig = defaultConfig
    ): CutOffWarningDebugInfo {
        if (blocks.isEmpty() || pageWidth <= 0 || pageHeight <= 0) {
            return CutOffWarningDebugInfo(
                triggered = false,
                severity = "none",
                rules = emptyList(),
                message = null,
                retakeGuidance = emptyList()
            )
        }

        val allLines = blocks.flatMap { it.lines }
        val bottomTouchingLines = allLines.count { line ->
            line.bottom.toDouble() / pageHeight >= config.bottomTextWarningRatio &&
                line.text.trim().length >= 6
        }
        val leftTouchingLines = allLines.count { line ->
            line.left.toDouble() / pageWidth <= config.horizontalTextWarningRatio &&
                line.text.trim().length >= 4
        }
        val rightTouchingLines = allLines.count { line ->
            line.right.toDouble() / pageWidth >= (1.0 - config.horizontalTextWarningRatio) &&
                line.text.trim().length >= 4
        }

        val rules = buildList {
            if (bottomTouchingLines >= 2) add("ocr_bottom_text_edge_strong")
            else if (bottomTouchingLines == 1) add("ocr_bottom_text_edge_mild")
            if (leftTouchingLines + rightTouchingLines >= 2 || leftTouchingLines >= 2 || rightTouchingLines >= 2) {
                add("ocr_side_text_edge")
            }
            if (bottomTouchingLines >= 1 && (leftTouchingLines >= 1 || rightTouchingLines >= 1)) {
                add("ocr_corner_cut_off_risk")
            }
        }

        return buildWarningFromRules(rules)
    }

    fun combineCropCandidates(
        densityCropRect: Rect?,
        edgeCropRect: Rect?,
        imageWidth: Int,
        imageHeight: Int,
        config: DocumentRegionConfig = defaultConfig
    ): Rect? {
        if (densityCropRect == null) return edgeCropRect
        if (edgeCropRect == null) return densityCropRect

        val intersection = Rect(
            max(densityCropRect.left, edgeCropRect.left),
            max(densityCropRect.top, edgeCropRect.top),
            min(densityCropRect.right, edgeCropRect.right),
            min(densityCropRect.bottom, edgeCropRect.bottom)
        )
        val intersectionArea = intersection.safeArea()
        val smallerArea = min(densityCropRect.safeArea(), edgeCropRect.safeArea()).coerceAtLeast(1)
        val overlapRatio = intersectionArea.toDouble() / smallerArea.toDouble()

        return if (intersection.safeWidth() > 0 &&
            intersection.safeHeight() > 0 &&
            overlapRatio >= config.cropIntersectionMinRatio
        ) {
            Rect(
                min(densityCropRect.left, edgeCropRect.left),
                min(densityCropRect.top, edgeCropRect.top),
                max(densityCropRect.right, edgeCropRect.right),
                max(densityCropRect.bottom, edgeCropRect.bottom)
            )
        } else {
            chooseSaferCropRect(densityCropRect, edgeCropRect, imageWidth, imageHeight)
        }
    }

    private fun analyzeBitmap(
        bitmap: Bitmap,
        config: DocumentRegionConfig
    ): AnalysisResult {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val luma = IntArray(pixels.size) { index ->
            val pixel = pixels[index]
            ((Color.red(pixel) * 299) + (Color.green(pixel) * 587) + (Color.blue(pixel) * 114)) / 1000
        }

        val backgroundLuma = estimateBackgroundLuma(luma, width, height, config)
        val rowForegroundCounts = IntArray(height)
        val columnForegroundCounts = IntArray(width)
        val rowEdgeCounts = IntArray(height)
        val columnEdgeCounts = IntArray(width)
        val rowEdgeCenters = IntArray(height) { -1 }

        for (y in 0 until height) {
            var edgePositionSum = 0
            var edgePositionCount = 0

            for (x in 0 until width) {
                val index = y * width + x
                val current = luma[index]
                val right = if (x + 1 < width) luma[index + 1] else current
                val down = if (y + 1 < height) luma[index + width] else current
                val backgroundDiff = abs(current - backgroundLuma)
                val localContrast = max(abs(current - right), abs(current - down))
                val horizontalGradient = abs(current - right)
                val verticalGradient = abs(current - down)
                val gradientMagnitude = max(horizontalGradient, verticalGradient)
                val isForegroundLike =
                    backgroundDiff >= config.backgroundDiffThreshold ||
                        localContrast >= config.localContrastThreshold
                val isEdgeLike = gradientMagnitude >= config.edgeGradientThreshold

                if (isForegroundLike) {
                    rowForegroundCounts[y] += 1
                    columnForegroundCounts[x] += 1
                }
                if (isEdgeLike) {
                    rowEdgeCounts[y] += 1
                    columnEdgeCounts[x] += 1
                    edgePositionSum += x
                    edgePositionCount += 1
                }
            }

            if (edgePositionCount > 0) {
                rowEdgeCenters[y] = edgePositionSum / edgePositionCount
            }
        }

        val rowDensities = rowForegroundCounts.map { it.toDouble() / width }
        val columnDensities = columnForegroundCounts.map { it.toDouble() / height }
        val rowEdgeDensities = rowEdgeCounts.map { it.toDouble() / width }
        val columnEdgeDensities = columnEdgeCounts.map { it.toDouble() / height }

        val densityCropRect = cropRectFromDensity(
            rowDensities = rowDensities,
            columnDensities = columnDensities,
            width = width,
            height = height,
            config = config
        )
        val edgeCropRect = cropRectFromDensity(
            rowDensities = rowEdgeDensities,
            columnDensities = columnEdgeDensities,
            width = width,
            height = height,
            config = config,
            rowThreshold = config.minEdgeRowDensity,
            columnThreshold = config.minEdgeColumnDensity
        )
        val combinedCropRect = combineCropCandidates(
            densityCropRect = densityCropRect,
            edgeCropRect = edgeCropRect,
            imageWidth = width,
            imageHeight = height,
            config = config
        )
        val deskewInfo = estimateDeskew(rowEdgeCenters, width, height, config)

        val edgeMarginX = (width * config.edgeTouchRatio).roundToInt().coerceAtLeast(6)
        val edgeMarginY = (height * config.edgeTouchRatio).roundToInt().coerceAtLeast(6)
        val bottomStripHeight = (height * config.edgeStripRatio).roundToInt().coerceAtLeast(12)
        val sideStripWidth = (width * config.edgeStripRatio).roundToInt().coerceAtLeast(12)
        val bottomStripDensity = rowDensities.takeLast(bottomStripHeight).averageOrZero()
        val leftStripDensity = columnDensities.take(sideStripWidth).averageOrZero()
        val rightStripDensity = columnDensities.takeLast(sideStripWidth).averageOrZero()
        val bottomEdgeDensity = rowEdgeDensities.takeLast(bottomStripHeight).averageOrZero()
        val leftEdgeDensity = columnEdgeDensities.take(sideStripWidth).averageOrZero()
        val rightEdgeDensity = columnEdgeDensities.takeLast(sideStripWidth).averageOrZero()

        val touchesBottom = combinedCropRect?.bottom?.let { it >= height - edgeMarginY } == true
        val touchesLeft = combinedCropRect?.left?.let { it <= edgeMarginX } == true
        val touchesRight = combinedCropRect?.right?.let { it >= width - edgeMarginX } == true

        val cutOffRules = buildList {
            if (touchesBottom && bottomStripDensity >= config.strongCutOffDensityThreshold) add("image_bottom_cut_off_strong")
            else if (touchesBottom && (bottomStripDensity >= config.cutOffStripDensityThreshold || bottomEdgeDensity >= config.minEdgeRowDensity * 1.6)) {
                add("image_bottom_cut_off_mild")
            }
            if (touchesLeft && (leftStripDensity >= config.cutOffStripDensityThreshold * 1.1 || leftEdgeDensity >= config.minEdgeColumnDensity * 1.6)) {
                add("image_left_cut_off")
            }
            if (touchesRight && (rightStripDensity >= config.cutOffStripDensityThreshold * 1.1 || rightEdgeDensity >= config.minEdgeColumnDensity * 1.6)) {
                add("image_right_cut_off")
            }
            if (touchesBottom && (touchesLeft || touchesRight) && bottomStripDensity >= config.cutOffStripDensityThreshold) {
                add("image_corner_cut_off")
            }
            if (deskewInfo.applied) {
                add("deskew_applied")
            }
        }

        return AnalysisResult(
            densityCropRect = densityCropRect,
            edgeCropRect = edgeCropRect,
            combinedCropRect = combinedCropRect,
            cutOffRules = cutOffRules,
            deskewInfo = deskewInfo
        )
    }

    private fun cropRectFromDensity(
        rowDensities: List<Double>,
        columnDensities: List<Double>,
        width: Int,
        height: Int,
        config: DocumentRegionConfig,
        rowThreshold: Double = config.minRowDensity,
        columnThreshold: Double = config.minColumnDensity
    ): Rect? {
        val top = rowDensities.indexOfFirst { it >= rowThreshold }
        val bottom = rowDensities.indexOfLast { it >= rowThreshold }
        val left = columnDensities.indexOfFirst { it >= columnThreshold }
        val right = columnDensities.indexOfLast { it >= columnThreshold }

        return if (top >= 0 && bottom > top && left >= 0 && right > left) {
            val paddingX = (width * config.cropPaddingRatio).roundToInt().coerceAtLeast(12)
            val paddingY = (height * config.cropPaddingRatio).roundToInt().coerceAtLeast(12)
            Rect(
                max(0, left - paddingX),
                max(0, top - paddingY),
                min(width, right + paddingX + 1),
                min(height, bottom + paddingY + 1)
            )
        } else {
            null
        }
    }

    private fun estimateDeskew(
        rowEdgeCenters: IntArray,
        width: Int,
        height: Int,
        config: DocumentRegionConfig
    ): DeskewInfo {
        val points = buildList<Pair<Int, Int>> {
            rowEdgeCenters.forEachIndexed { row, centerX ->
                if (centerX >= 0) {
                    add(row to centerX)
                }
            }
        }
        if (points.size < max(12, height / 10)) {
            return DeskewInfo(applied = false, angleDegrees = 0.0, confidence = 0.0)
        }

        val first = points.first()
        val last = points.last()
        val deltaX = (last.second - first.second).toDouble()
        val deltaY = (last.first - first.first).toDouble().coerceAtLeast(1.0)
        val angleDegrees = Math.toDegrees(atan(deltaX / deltaY))
        val horizontalDriftRatio = abs(deltaX) / width.toDouble().coerceAtLeast(1.0)
        val confidence = min(1.0, horizontalDriftRatio * 4.0)
        val shouldApply =
            confidence >= config.deskewConfidenceThreshold &&
                abs(angleDegrees) in config.deskewAngleThresholdDegrees..config.deskewMaxDegrees

        return DeskewInfo(
            applied = shouldApply,
            angleDegrees = if (shouldApply) angleDegrees else 0.0,
            confidence = confidence
        )
    }

    private fun applyDeskewIfNeeded(
        bitmap: Bitmap,
        analysis: AnalysisResult
    ): Bitmap {
        if (!analysis.deskewInfo.applied) {
            return bitmap
        }

        val matrix = Matrix().apply {
            postRotate((-analysis.deskewInfo.angleDegrees).toFloat())
        }

        return Bitmap.createBitmap(
            bitmap,
            0,
            0,
            bitmap.width,
            bitmap.height,
            matrix,
            true
        )
    }

    private fun estimateBackgroundLuma(
        luma: IntArray,
        width: Int,
        height: Int,
        config: DocumentRegionConfig
    ): Int {
        val sampleWidth = (width * config.cornerSampleRatio).roundToInt().coerceAtLeast(8)
        val sampleHeight = (height * config.cornerSampleRatio).roundToInt().coerceAtLeast(8)
        val samples = buildList {
            add(sampleCorner(luma, width, 0, 0, sampleWidth, sampleHeight))
            add(sampleCorner(luma, width, width - sampleWidth, 0, sampleWidth, sampleHeight))
            add(sampleCorner(luma, width, 0, height - sampleHeight, sampleWidth, sampleHeight))
            add(sampleCorner(luma, width, width - sampleWidth, height - sampleHeight, sampleWidth, sampleHeight))
        }.sorted()

        return samples[samples.size / 2]
    }

    private fun sampleCorner(
        luma: IntArray,
        width: Int,
        startX: Int,
        startY: Int,
        sampleWidth: Int,
        sampleHeight: Int
    ): Int {
        var sum = 0L
        var count = 0

        for (y in startY until startY + sampleHeight) {
            for (x in startX until startX + sampleWidth) {
                sum += luma[y * width + x]
                count += 1
            }
        }

        return if (count == 0) 255 else (sum / count).toInt()
    }

    private fun shouldCrop(
        originalWidth: Int,
        originalHeight: Int,
        cropRect: Rect,
        config: DocumentRegionConfig
    ): Boolean {
        val cropAreaRatio =
            (cropRect.safeWidth().toDouble() * cropRect.safeHeight().toDouble()) /
                (originalWidth.toDouble() * originalHeight.toDouble())
        val marginReductionRatio =
            ((cropRect.left + cropRect.top + (originalWidth - cropRect.right) + (originalHeight - cropRect.bottom)).toDouble()) /
                (originalWidth + originalHeight).toDouble()

        return cropAreaRatio >= config.minCropAreaRatio &&
            marginReductionRatio >= config.minMarginReductionRatio &&
            cropRect.safeWidth() in 1 until originalWidth &&
            cropRect.safeHeight() in 1 until originalHeight
    }

    private fun chooseSaferCropRect(
        densityCropRect: Rect,
        edgeCropRect: Rect,
        imageWidth: Int,
        imageHeight: Int
    ): Rect {
        val densityMargin = marginReductionRatio(densityCropRect, imageWidth, imageHeight)
        val edgeMargin = marginReductionRatio(edgeCropRect, imageWidth, imageHeight)

        return if (densityMargin >= edgeMargin) densityCropRect else edgeCropRect
    }

    private fun marginReductionRatio(rect: Rect, imageWidth: Int, imageHeight: Int): Double {
        return ((rect.left + rect.top + (imageWidth - rect.right) + (imageHeight - rect.bottom)).toDouble()) /
            (imageWidth + imageHeight).toDouble()
    }

    private fun buildDocumentStatusMessage(cropApplied: Boolean, deskewApplied: Boolean): String {
        return when {
            cropApplied && deskewApplied -> "문서 영역을 정리하고 기울기를 보정한 뒤 OCR을 진행했습니다."
            cropApplied -> "문서 영역을 추정해 OCR 전에 가장자리 여백을 정리했습니다."
            deskewApplied -> "문서 기울기가 커 보여 가볍게 보정한 뒤 OCR을 진행했습니다."
            else -> "문서 영역 보정을 시도했지만 원본 이미지를 그대로 사용했습니다."
        }
    }

    private fun buildCropDecision(analysis: AnalysisResult, cropApplied: Boolean): String {
        return when {
            cropApplied && analysis.densityCropRect != null && analysis.edgeCropRect != null -> "combined_density_and_edge_crop_applied"
            cropApplied && analysis.densityCropRect != null -> "density_crop_applied"
            cropApplied && analysis.edgeCropRect != null -> "edge_crop_applied"
            analysis.deskewInfo.applied -> "deskew_only"
            else -> "original_retained"
        }
    }

    private fun buildWarningFromRules(rules: List<String>): CutOffWarningDebugInfo {
        val severity = when {
            "image_bottom_cut_off_strong" in rules || "ocr_bottom_text_edge_strong" in rules || "image_corner_cut_off" in rules -> "strong"
            rules.isNotEmpty() -> "mild"
            else -> "none"
        }
        val retakeGuidance = buildList {
            if (rules.any { it.contains("bottom") }) add("프레임에 페이지 아래쪽을 더 포함해 보세요.")
            if (rules.any { it.contains("left") || it.contains("right") || it.contains("side") }) add("좌우 여백을 조금 더 남기고 촬영해 보세요.")
            if ("image_corner_cut_off" in rules || "ocr_corner_cut_off_risk" in rules) add("페이지를 프레임 중앙으로 옮기고 한 걸음 물러서 보세요.")
        }.distinct()

        val message = when {
            severity == "strong" && rules.any { it.contains("bottom") } ->
                "페이지 하단이 강하게 잘린 것으로 보입니다. 페이지를 조금 위로 올리고 아래 여백을 더 포함해 다시 촬영해 보세요."
            severity == "strong" && rules.any { it.contains("left") || it.contains("right") || it.contains("side") } ->
                "페이지 좌우가 강하게 잘린 것으로 보입니다. 좌우 여백을 더 남기고 다시 촬영해 보세요."
            severity == "mild" && rules.any { it.contains("bottom") } ->
                "페이지 아래쪽이 일부 잘렸을 수 있습니다. 아래 영역을 조금 더 포함해 보세요."
            severity == "mild" && rules.any { it.contains("left") || it.contains("right") || it.contains("side") } ->
                "페이지 좌우 가장자리가 가까워 보입니다. 좌우 여백을 조금 더 남기면 더 안정적입니다."
            else -> null
        }

        return CutOffWarningDebugInfo(
            triggered = rules.isNotEmpty(),
            severity = severity,
            rules = rules,
            message = message,
            retakeGuidance = retakeGuidance
        )
    }

    private fun Bitmap.scaledForAnalysis(maxSide: Int): Bitmap {
        val currentMaxSide = max(width, height)
        if (currentMaxSide <= maxSide) {
            return this
        }

        val scale = maxSide.toDouble() / currentMaxSide.toDouble()
        val scaledWidth = max(1, (width * scale).roundToInt())
        val scaledHeight = max(1, (height * scale).roundToInt())
        return Bitmap.createScaledBitmap(this, scaledWidth, scaledHeight, true)
    }

    private fun Rect.toOriginalRect(
        analysisWidth: Int,
        analysisHeight: Int,
        originalWidth: Int,
        originalHeight: Int
    ): Rect {
        val scaleX = originalWidth.toDouble() / analysisWidth.toDouble()
        val scaleY = originalHeight.toDouble() / analysisHeight.toDouble()

        return Rect(
            (left * scaleX).roundToInt().coerceIn(0, originalWidth - 1),
            (top * scaleY).roundToInt().coerceIn(0, originalHeight - 1),
            (right * scaleX).roundToInt().coerceIn(1, originalWidth),
            (bottom * scaleY).roundToInt().coerceIn(1, originalHeight)
        )
    }

    private fun List<Double>.averageOrZero(): Double {
        return if (isEmpty()) 0.0 else average()
    }

    private fun Rect.toDebugRect(): DebugRect {
        return DebugRect(
            left = left,
            top = top,
            right = right,
            bottom = bottom
        )
    }

    private fun Rect.safeArea(): Int {
        return if (safeWidth() <= 0 || safeHeight() <= 0) 0 else safeWidth() * safeHeight()
    }

    private fun Rect.safeWidth(): Int {
        return right - left
    }

    private fun Rect.safeHeight(): Int {
        return bottom - top
    }

    private data class DeskewInfo(
        val applied: Boolean,
        val angleDegrees: Double,
        val confidence: Double
    )

    private data class AnalysisResult(
        val densityCropRect: Rect?,
        val edgeCropRect: Rect?,
        val combinedCropRect: Rect?,
        val cutOffRules: List<String>,
        val deskewInfo: DeskewInfo
    ) {
        fun toImageWarningDebug(): CutOffWarningDebugInfo {
            return buildWarningFromRules(cutOffRules.filterNot { it == "deskew_applied" })
        }
    }
}
