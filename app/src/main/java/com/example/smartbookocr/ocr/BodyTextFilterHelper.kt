package com.example.smartbookocr.ocr

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class OcrTextLine(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int
        get() = max(1, right - left)

    val height: Int
        get() = max(1, bottom - top)
}

data class OcrTextBlock(
    val lines: List<OcrTextLine>
) {
    val text: String
        get() = lines.joinToString(separator = "\n") { it.text.trim() }.trim()

    val lineCount: Int
        get() = lines.size

    val left: Int
        get() = lines.minOfOrNull { it.left } ?: 0

    val top: Int
        get() = lines.minOfOrNull { it.top } ?: 0

    val right: Int
        get() = lines.maxOfOrNull { it.right } ?: 0

    val bottom: Int
        get() = lines.maxOfOrNull { it.bottom } ?: 0

    val width: Int
        get() = max(1, right - left)

    val height: Int
        get() = max(1, bottom - top)
}

data class BodyTextFilterConfig(
    val captionKeywords: Set<String> = setOf(
        "그림", "도표", "표", "fig", "figure", "table", "caption"
    ),
    val notePrefixes: Set<String> = setOf("*", "※", "주:", "주 :", "note", "notes", "[주]"),
    val initialBodyWidthRatio: Double = 0.22,
    val initialBodyAverageLineLength: Double = 12.0,
    val strongKeepThreshold: Double = 13.0,
    val weakKeepThreshold: Double = 8.5,
    val minStrongBodyCharacterRatio: Double = 0.32,
    val minStrongKeptBlockCount: Int = 1,
    val minWeakBodyCharacterRatio: Double = 0.18,
    val bottomRegionStartRatio: Double = 0.82,
    val centeredToleranceRatio: Double = 0.10,
    val narrowComparedToBodyRatio: Double = 0.72,
    val smallLineHeightRatio: Double = 0.86,
    val largeGapRatio: Double = 0.075
)

data class BodyTextFilterResult(
    val filteredText: String,
    val wasApplied: Boolean,
    val removedBlockCount: Int,
    val keptBlockCount: Int,
    val statusMessage: String,
    val debugInfo: BodyTextFilterDebugInfo,
    val keptBlocks: List<OcrTextBlock>
)

object BodyTextFilterHelper {

    private val defaultConfig = BodyTextFilterConfig()

    fun filter(
        blocks: List<OcrTextBlock>,
        pageWidth: Int,
        pageHeight: Int,
        rawText: String,
        config: BodyTextFilterConfig = defaultConfig
    ): BodyTextFilterResult {
        val normalizedBlocks = blocks.filter { it.text.isNotBlank() }
        if (normalizedBlocks.isEmpty()) {
            return BodyTextFilterResult(
                filteredText = rawText.trim(),
                wasApplied = false,
                removedBlockCount = 0,
                keptBlockCount = 0,
                statusMessage = "본문 필터를 적용할 블록 정보가 없어 원본 OCR 결과를 표시합니다.",
                debugInfo = BodyTextFilterDebugInfo(
                    wasFallbackToRawText = true,
                    filterMode = "raw_fallback_no_blocks",
                    keptBlocks = emptyList(),
                    removedBlocks = emptyList()
                ),
                keptBlocks = emptyList()
            )
        }

        val sortedBlocks = normalizedBlocks.sortedWith(compareBy<OcrTextBlock> { it.top }.thenBy { it.left })
        val pageStats = computePageStats(sortedBlocks, pageWidth, pageHeight, config)
        val analyzedBlocks = sortedBlocks.mapIndexed { index, block ->
            analyzeBlock(
                block = block,
                blockIndex = index,
                sortedBlocks = sortedBlocks,
                pageWidth = pageWidth,
                pageHeight = pageHeight,
                pageStats = pageStats,
                config = config
            )
        }

        val strongResult = buildFilteredCandidate(
            analyzedBlocks = analyzedBlocks,
            rawText = rawText,
            keepThreshold = config.strongKeepThreshold,
            minimumKeptBlockCount = config.minStrongKeptBlockCount,
            minimumBodyCharacterRatio = config.minStrongBodyCharacterRatio,
            mode = "strong_filter"
        )

        if (strongResult != null) {
            return strongResult
        }

        val weakResult = buildFilteredCandidate(
            analyzedBlocks = analyzedBlocks,
            rawText = rawText,
            keepThreshold = config.weakKeepThreshold,
            minimumKeptBlockCount = 1,
            minimumBodyCharacterRatio = config.minWeakBodyCharacterRatio,
            mode = "weak_filter"
        )

        if (weakResult != null) {
            return weakResult
        }

        return BodyTextFilterResult(
            filteredText = rawText.trim(),
            wasApplied = false,
            removedBlockCount = 0,
            keptBlockCount = normalizedBlocks.size,
            statusMessage = "강한 필터와 약한 필터 모두 확신이 부족해 전체 OCR 결과를 표시합니다.",
            debugInfo = BodyTextFilterDebugInfo(
                wasFallbackToRawText = true,
                filterMode = "raw_fallback_after_strong_and_weak",
                keptBlocks = analyzedBlocks.map { it.toDebugBlock(kept = true) },
                removedBlocks = emptyList()
            ),
            keptBlocks = normalizedBlocks
        )
    }

    private fun buildFilteredCandidate(
        analyzedBlocks: List<BlockAnalysis>,
        rawText: String,
        keepThreshold: Double,
        minimumKeptBlockCount: Int,
        minimumBodyCharacterRatio: Double,
        mode: String
    ): BodyTextFilterResult? {
        val keptBlocks = analyzedBlocks.filter { it.score >= keepThreshold }
        if (keptBlocks.size < minimumKeptBlockCount) {
            return null
        }

        val totalCharacters = analyzedBlocks.sumOf { it.totalCharacters }.coerceAtLeast(1)
        val keptCharacters = keptBlocks.sumOf { it.totalCharacters }
        val keptCharacterRatio = keptCharacters.toDouble() / totalCharacters
        if (keptCharacterRatio < minimumBodyCharacterRatio) {
            return null
        }

        val filteredText = keptBlocks
            .sortedWith(compareBy<BlockAnalysis> { it.block.top }.thenBy { it.block.left })
            .joinToString(separator = "\n\n") { analysis ->
                analysis.block.lines.joinToString(separator = "\n") { it.text.trim() }
            }
            .trim()

        if (filteredText.isBlank()) {
            return null
        }

        val removedBlocks = analyzedBlocks.filterNot { it in keptBlocks }
        val statusMessage = when {
            removedBlocks.isEmpty() -> "본문 중심 필터가 페이지 구조를 분석했지만 제외할 블록이 거의 없었습니다."
            mode == "strong_filter" -> "본문 중심 강한 필터를 적용해 ${removedBlocks.size}개 블록을 제외했습니다."
            else -> "강한 필터는 과도해 보여 약한 필터를 적용했고 ${removedBlocks.size}개 블록을 제외했습니다."
        }

        return BodyTextFilterResult(
            filteredText = filteredText.ifBlank { rawText.trim() },
            wasApplied = removedBlocks.isNotEmpty(),
            removedBlockCount = removedBlocks.size,
            keptBlockCount = keptBlocks.size,
            statusMessage = statusMessage,
            debugInfo = BodyTextFilterDebugInfo(
                wasFallbackToRawText = false,
                filterMode = mode,
                keptBlocks = keptBlocks.map { it.toDebugBlock(kept = true) },
                removedBlocks = removedBlocks.map { it.toDebugBlock(kept = false) }
            ),
            keptBlocks = keptBlocks.map { it.block }
        )
    }

    private fun analyzeBlock(
        block: OcrTextBlock,
        blockIndex: Int,
        sortedBlocks: List<OcrTextBlock>,
        pageWidth: Int,
        pageHeight: Int,
        pageStats: PageStats,
        config: BodyTextFilterConfig
    ): BlockAnalysis {
        val cleanedLines = block.lines.map { normalizeText(it.text) }.filter { it.isNotBlank() }
        val totalCharacters = cleanedLines.sumOf { it.length }
        val averageLineLength = if (cleanedLines.isEmpty()) 0.0 else totalCharacters.toDouble() / cleanedLines.size
        val widthRatio = block.width.toDouble() / max(1, pageWidth)
        val heightRatio = block.height.toDouble() / max(1, pageHeight)
        val centerYRatio = ((block.top + block.bottom) / 2.0) / max(1, pageHeight)
        val averageLineHeight = if (block.lines.isEmpty()) 0.0 else block.lines.map { it.height }.average()
        val normalizedBlockText = cleanedLines.joinToString(separator = " ").lowercase()
        val centerXRatio = ((block.left + block.right) / 2.0) / max(1, pageWidth)
        val horizontalCenterDistance = abs(centerXRatio - 0.5)
        val previousBlock = sortedBlocks.getOrNull(blockIndex - 1)
        val nextBlock = sortedBlocks.getOrNull(blockIndex + 1)
        val gapAboveRatio = previousBlock?.let { max(0, block.top - it.bottom).toDouble() / max(1, pageHeight) } ?: 0.0
        val gapBelowRatio = nextBlock?.let { max(0, nextBlock.top - block.bottom).toDouble() / max(1, pageHeight) } ?: 0.0
        val dominantWidthRatio = pageStats.dominantWidthRatio.coerceAtLeast(0.01)
        val dominantLineCount = pageStats.dominantLineCount.coerceAtLeast(1.0)
        val dominantAverageLineLength = pageStats.dominantAverageLineLength.coerceAtLeast(1.0)
        val dominantLineHeight = pageStats.dominantLineHeight.coerceAtLeast(1.0)

        val widthSimilarity = 1.0 - min(1.0, abs(widthRatio - dominantWidthRatio) / dominantWidthRatio)
        val lineCountSimilarity = 1.0 - min(1.0, abs(block.lineCount - dominantLineCount) / dominantLineCount)
        val lineLengthSimilarity =
            1.0 - min(1.0, abs(averageLineLength - dominantAverageLineLength) / dominantAverageLineLength)
        val lineHeightSimilarity =
            1.0 - min(1.0, abs(averageLineHeight - dominantLineHeight) / dominantLineHeight)

        val isNarrowComparedToBody = widthRatio < dominantWidthRatio * config.narrowComparedToBodyRatio
        val isSmallLineHeight = averageLineHeight < dominantLineHeight * config.smallLineHeightRatio
        val isCenteredShortBlock =
            horizontalCenterDistance <= config.centeredToleranceRatio &&
                widthRatio < dominantWidthRatio * 0.78 &&
                totalCharacters < dominantAverageLineLength * 2.4
        val hasLargeWhitespaceContext = gapAboveRatio >= config.largeGapRatio || gapBelowRatio >= config.largeGapRatio
        val hasCaptionKeyword = config.captionKeywords.any { normalizedBlockText.contains(it.lowercase()) }
        val hasNotePrefix = config.notePrefixes.any { normalizedBlockText.startsWith(it.lowercase()) }
        val isBottomPositioned = centerYRatio >= config.bottomRegionStartRatio
        val isShortStructuredNote =
            totalCharacters <= dominantAverageLineLength * 2.0 &&
                (hasNotePrefix || cleanedLines.any { it.startsWith("*") || it.startsWith("※") })
        val isFragmentCandidate =
            widthSimilarity < 0.28 &&
                lineLengthSimilarity < 0.30 &&
                totalCharacters < dominantAverageLineLength * 1.5 &&
                block.lineCount <= 2

        var score = 0.0
        val reasons = mutableListOf<String>()

        score += widthSimilarity * 9.0
        score += lineCountSimilarity * 5.5
        score += lineLengthSimilarity * 6.0
        score += lineHeightSimilarity * 4.5

        if (block.lineCount >= 2) {
            score += 2.0
            reasons += "multi_line_block"
        }
        if (widthRatio >= pageStats.dominantWidthRatio * 0.90) {
            score += 2.0
            reasons += "width_matches_body_cluster"
        }
        if (lineLengthSimilarity >= 0.72) {
            reasons += "line_length_matches_body_cluster"
        }
        if (lineHeightSimilarity >= 0.72) {
            reasons += "line_height_matches_body_cluster"
        }
        if (pageStats.bodyClusterCount >= 2 && widthSimilarity >= 0.65 && lineLengthSimilarity >= 0.65) {
            score += 4.0
            reasons += "dominant_body_cluster_match"
        }
        if (heightRatio > 0.02 && block.lineCount >= dominantLineCount) {
            score += 1.2
        }

        if (isNarrowComparedToBody) {
            score -= 6.0
            reasons += "narrow_relative_to_body_cluster"
        }
        if (isCenteredShortBlock && hasLargeWhitespaceContext) {
            score -= 6.5
            reasons += "centered_short_block_with_whitespace_context"
        }
        if (hasCaptionKeyword) {
            score -= 10.0
            reasons += "caption_keyword_detected"
        }
        if (hasCaptionKeyword && isNarrowComparedToBody) {
            score -= 4.0
            reasons += "caption_keyword_and_narrow"
        }
        if (isBottomPositioned && isNarrowComparedToBody) {
            score -= 5.0
            reasons += "bottom_and_narrow"
        }
        if (isBottomPositioned && isSmallLineHeight) {
            score -= 4.5
            reasons += "bottom_with_small_line_height"
        }
        if (isShortStructuredNote) {
            score -= 5.5
            reasons += "note_like_structure"
        }
        if (isFragmentCandidate) {
            score -= 6.5
            reasons += "fragment_deviates_from_main_body_structure"
        }
        if (totalCharacters < dominantAverageLineLength && block.lineCount == 1) {
            score -= 2.0
            reasons += "single_short_block"
        }
        if (centerYRatio in 0.10..0.78) {
            score += 1.0
            reasons += "middle_page_position"
        }

        return BlockAnalysis(
            block = block,
            totalCharacters = totalCharacters,
            averageLineLength = averageLineLength,
            widthRatio = widthRatio,
            centerYRatio = centerYRatio,
            score = score,
            reasons = reasons.distinct()
        )
    }

    private fun computePageStats(
        sortedBlocks: List<OcrTextBlock>,
        pageWidth: Int,
        pageHeight: Int,
        config: BodyTextFilterConfig
    ): PageStats {
        val initialBodyCandidates = sortedBlocks.filter { block ->
            val cleanedLines = block.lines.map { normalizeText(it.text) }.filter { it.isNotBlank() }
            val avgLineLength = if (cleanedLines.isEmpty()) 0.0 else cleanedLines.sumOf { it.length }.toDouble() / cleanedLines.size
            val widthRatio = block.width.toDouble() / max(1, pageWidth)
            val centerYRatio = ((block.top + block.bottom) / 2.0) / max(1, pageHeight)
            block.lineCount >= 2 &&
                widthRatio >= config.initialBodyWidthRatio &&
                avgLineLength >= config.initialBodyAverageLineLength &&
                centerYRatio < 0.90
        }.ifEmpty {
            sortedBlocks.filter { it.lineCount >= 2 }.ifEmpty { sortedBlocks }
        }

        val dominantWidthRatio = initialBodyCandidates.map { it.width.toDouble() / max(1, pageWidth) }.average()
        val dominantLineCount = initialBodyCandidates.map { it.lineCount.toDouble() }.average()
        val dominantAverageLineLength = initialBodyCandidates.map { block ->
            val cleanedLines = block.lines.map { normalizeText(it.text) }.filter { it.isNotBlank() }
            if (cleanedLines.isEmpty()) 0.0 else cleanedLines.sumOf { it.length }.toDouble() / cleanedLines.size
        }.average()
        val dominantLineHeight = initialBodyCandidates
            .flatMap { it.lines }
            .map { it.height.toDouble() }
            .average()

        return PageStats(
            dominantWidthRatio = if (dominantWidthRatio.isFinite()) dominantWidthRatio else 0.0,
            dominantLineCount = if (dominantLineCount.isFinite()) dominantLineCount else 1.0,
            dominantAverageLineLength = if (dominantAverageLineLength.isFinite()) dominantAverageLineLength else 1.0,
            dominantLineHeight = if (dominantLineHeight.isFinite()) dominantLineHeight else 1.0,
            bodyClusterCount = initialBodyCandidates.size
        )
    }

    private fun normalizeText(text: String): String {
        return text.replace(Regex("\\s+"), " ").trim()
    }

    private data class PageStats(
        val dominantWidthRatio: Double,
        val dominantLineCount: Double,
        val dominantAverageLineLength: Double,
        val dominantLineHeight: Double,
        val bodyClusterCount: Int
    )

    private data class BlockAnalysis(
        val block: OcrTextBlock,
        val totalCharacters: Int,
        val averageLineLength: Double,
        val widthRatio: Double,
        val centerYRatio: Double,
        val score: Double,
        val reasons: List<String>
    ) {
        fun toDebugBlock(kept: Boolean): BodyTextFilterBlockDebug {
            return BodyTextFilterBlockDebug(
                textPreview = block.text.take(160),
                lineCount = block.lineCount,
                totalCharacters = totalCharacters,
                averageLineLength = averageLineLength,
                widthRatio = widthRatio,
                centerYRatio = centerYRatio,
                score = score,
                kept = kept,
                reasons = reasons + if (kept) listOf("kept_after_filter_stage") else listOf("removed_after_filter_stage")
            )
        }
    }
}
