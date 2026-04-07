package com.example.smartbookocr.ocr

import com.google.mlkit.vision.text.Text
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class OrientationSource {
    ORIGINAL,
    ROTATED
}

enum class LineOrderMode {
    AS_IS,
    REVERSED
}

data class OcrOrientationConfig(
    val minDecisionGap: Double = 3.0,
    val weakEvidenceBaseScore: Double = 24.0,
    val minPageBottomRatio: Double = 0.80,
    val maxPageTopRatio: Double = 0.20,
    val maxPageNumberDigits: Int = 4,
    val maxPageNumberTextLength: Int = 12,
    val maxPageNumberWidthRatio: Double = 0.22,
    val pageNumberCenterToleranceRatio: Double = 0.18,
    val pageNumberEdgeToleranceRatio: Double = 0.20,
    val minReliablePageNumberRawScore: Double = 2.6,
    val charBoundaryContextLength: Int = 8,
    val tokenBoundaryContextTokenCount: Int = 2,
    val charNgramEnabled: Boolean = true,
    val tokenNgramEnabled: Boolean = true,
    val pagePresentBaseWeight: Double = 0.25,
    val pagePresentFlowWeight: Double = 0.10,
    val pagePresentWeight: Double = 0.65,
    val noPageBaseWeight: Double = 0.50,
    val noPageFlowWeight: Double = 0.50,
    val noPageWeight: Double = 0.0
)

data class OcrLineInput(
    val text: String,
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
    val blockIndex: Int = 0,
    val blockLineCount: Int = 1,
    val confidence: Double? = null
) {
    val width: Int
        get() = max(1, right - left)

    val height: Int
        get() = max(1, bottom - top)

    fun centerY(): Double = (top + bottom) / 2.0

    fun centerX(): Double = (left + right) / 2.0
}

data class PageNumberCandidate(
    val text: String,
    val normalizedDigits: String,
    val normalizedCenterX: Double,
    val normalizedCenterY: Double,
    val rawScore: Double,
    val confidence: Double,
    val isNearBottom: Boolean,
    val isNearTop: Boolean,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val reasons: List<String>
)

data class PageNumberInspection(
    val text: String,
    val normalizedDigits: String,
    val confidence: Double,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val edgePosition: String,
    val accepted: Boolean,
    val reasons: List<String>
)

data class CandidateWeights(
    val baseWeight: Double,
    val flowWeight: Double,
    val pageWeight: Double,
    val pageNumberPresent: Boolean
)

data class BaseOcrQualityBreakdown(
    val totalCharacterCount: Int,
    val hangulRatio: Double,
    val alphanumericRatio: Double,
    val weirdSymbolRatio: Double,
    val averageConfidence: Double,
    val shortLinePenaltyCount: Int,
    val characterCountScore: Double,
    val hangulScore: Double,
    val alphanumericScore: Double,
    val weirdSymbolScore: Double,
    val confidenceScore: Double,
    val shortLineScore: Double,
    val finalScore: Double
)

data class LineTransitionScore(
    val score: Double,
    val heuristicScore: Double,
    val charNgramScore: Double,
    val tokenNgramScore: Double,
    val suffixLengthUsed: Int,
    val prefixLengthUsed: Int,
    val currentTokenWindow: List<String>,
    val nextTokenWindow: List<String>,
    val charNgramActive: Boolean,
    val tokenNgramActive: Boolean,
    val reasons: List<String>
)

data class ParagraphFlowScore(
    val score: Double,
    val transitionScores: List<LineTransitionScore>
)

data class OcrCandidateScore(
    val source: OrientationSource,
    val lineOrderMode: LineOrderMode,
    val orderedLines: List<OcrLineInput>,
    val orderedText: String,
    val baseOcrQuality: Double,
    val baseOcrQualityBreakdown: BaseOcrQualityBreakdown,
    val flowScore: Double,
    val paragraphFlowScore: ParagraphFlowScore,
    val pageNumberScore: Double,
    val finalScore: Double,
    val weights: CandidateWeights,
    val pageNumberCandidate: PageNumberCandidate?,
    val pageNumberInspections: List<PageNumberInspection>
)

data class OrientationResolutionResult(
    val selectedCandidate: OcrCandidateScore,
    val candidates: List<OcrCandidateScore>,
    val orientationDecision: OrientationDecision,
    val reason: String
)

object OcrOrientationResolver {

    private val sentenceEndRegex =
        Regex("""(니다|했다|하였다|된다|있다|없다|이다|였다|습니다|다|요|죠|까)[.!?]?$""")
    private val continuationEndRegex =
        Regex("""(고|며|면서|는데|지만|거나|및|또는|에서|으로|에게|대한|위한|하는|되는|한|중인|처럼|때문에|관한|의)$""")
    private val awkwardStartPrefixes = listOf(
        "을", "를", "이", "가", "은", "는", "의", "에", "와", "과", "로", "으로", "도", "만", "보다", "부터", "까지"
    )
    private val naturalSentenceStarters = listOf(
        "그리고", "또한", "그러나", "하지만", "따라서", "한편", "먼저", "다음으로", "마지막으로", "이때", "예를", "즉"
    )
    private val sequenceMarkerOrder = listOf(
        1 to listOf("먼저", "우선", "첫째", "첫째로"),
        2 to listOf("다음으로", "이어서", "둘째", "둘째로"),
        3 to listOf("마지막으로", "끝으로", "셋째", "셋째로")
    )
    private val positiveBoundaryNgrams = listOf(
        "그리고", "그러나", "따라서", "다음으로", "마지막으로", "먼저", "때문에", "위하여", "위한", "대한", "하는", "되는", "에서", "으로"
    )
    private val negativeBoundaryNgrams = listOf(
        "다 을", "다 를", "다 이", "다 가", "다 은", "다 는", "요 을", "요 를", "니다 을", "니다 를", "했다 을", "된다 를"
    )
    private val positiveTokenPairs = setOf(
        "먼저 다음으로",
        "다음으로 마지막으로",
        "할 수",
        "수 있다",
        "대한 설명",
        "위한 방법",
        "예를 들어",
        "설명합니다 다음으로"
    )
    private val negativeTokenPairs = setOf(
        "마지막으로 먼저",
        "다음으로 먼저",
        "를 그리고",
        "을 그러나",
        "가 또한"
    )
    private val weirdSymbolRegex = Regex("""[^\p{L}\p{N}\s.,!?:;()\[\]\-'"“”‘’]""")
    private val pageNumberRegex = Regex("""^[\[\(\-–—]?\s*\d{1,4}\s*[\]\)\-–—]?$""")

    fun chooseBestOrientation(
        originalText: Text,
        rotatedText: Text,
        originalPageWidth: Int,
        originalPageHeight: Int,
        rotatedPageWidth: Int,
        rotatedPageHeight: Int,
        config: OcrOrientationConfig = OcrOrientationConfig()
    ): OrientationResolutionResult {
        val originalLines = extractLines(originalText)
        val rotatedLines = extractLines(rotatedText)

        val candidates = listOf(
            scoreOcrResult(originalLines, originalPageWidth, originalPageHeight, OrientationSource.ORIGINAL, LineOrderMode.AS_IS, config),
            scoreOcrResult(originalLines, originalPageWidth, originalPageHeight, OrientationSource.ORIGINAL, LineOrderMode.REVERSED, config),
            scoreOcrResult(rotatedLines, rotatedPageWidth, rotatedPageHeight, OrientationSource.ROTATED, LineOrderMode.AS_IS, config),
            scoreOcrResult(rotatedLines, rotatedPageWidth, rotatedPageHeight, OrientationSource.ROTATED, LineOrderMode.REVERSED, config)
        ).sortedByDescending { it.finalScore }

        val best = candidates.first()
        val second = candidates.getOrNull(1)
        val scoreGap = if (second != null) best.finalScore - second.finalScore else best.finalScore

        if (best.baseOcrQuality < config.weakEvidenceBaseScore || scoreGap < config.minDecisionGap) {
            val safeOriginal = candidates.firstOrNull {
                it.source == OrientationSource.ORIGINAL && it.lineOrderMode == LineOrderMode.AS_IS
            } ?: best
            return OrientationResolutionResult(
                selectedCandidate = safeOriginal,
                candidates = candidates,
                orientationDecision = OrientationDecision.UNCERTAIN,
                reason = if (best.baseOcrQuality < config.weakEvidenceBaseScore) {
                    "base_ocr_quality_too_weak"
                } else {
                    "candidate_score_gap_too_small"
                }
            )
        }

        return OrientationResolutionResult(
            selectedCandidate = best,
            candidates = candidates,
            orientationDecision = decisionFromCandidate(best),
            reason = "best_candidate_selected"
        )
    }

    fun scoreOcrResult(
        lines: List<String>,
        config: OcrOrientationConfig = OcrOrientationConfig()
    ): OcrCandidateScore {
        val syntheticLines = lines.mapIndexed { index, line ->
            OcrLineInput(text = line, top = index * 40, bottom = index * 40 + 24)
        }
        return scoreOcrResult(
            lines = syntheticLines,
            pageWidth = 1,
            pageHeight = max(1, syntheticLines.size * 40),
            source = OrientationSource.ORIGINAL,
            lineOrderMode = LineOrderMode.AS_IS,
            config = config
        )
    }

    fun scoreOcrResult(
        lines: List<OcrLineInput>,
        pageWidth: Int,
        pageHeight: Int,
        source: OrientationSource,
        lineOrderMode: LineOrderMode,
        config: OcrOrientationConfig = OcrOrientationConfig()
    ): OcrCandidateScore {
        val orderedLines = buildOrderedLines(lines, lineOrderMode)
        val orderedText = orderedLines.joinToString(separator = "\n") { it.text.trim() }.trim()
        val baseOcrQualityBreakdown = computeBaseOcrQualityBreakdown(orderedLines)
        val flowDiagnostics = computeParagraphFlowScore(orderedLines, config)
        val inspections = inspectPageNumberCandidates(orderedLines, pageWidth, pageHeight, config)
        val pageCandidate = inspections.firstOrNull { it.accepted }?.toCandidate(pageWidth, pageHeight)
        val pageNumberScore = computePageNumberScore(pageCandidate)
        val weights = chooseWeights(pageCandidate != null, config)

        val finalScore =
            baseOcrQualityBreakdown.finalScore * weights.baseWeight +
                flowDiagnostics.score * weights.flowWeight +
                pageNumberScore * weights.pageWeight

        return OcrCandidateScore(
            source = source,
            lineOrderMode = lineOrderMode,
            orderedLines = orderedLines,
            orderedText = orderedText,
            baseOcrQuality = baseOcrQualityBreakdown.finalScore,
            baseOcrQualityBreakdown = baseOcrQualityBreakdown,
            flowScore = flowDiagnostics.score,
            paragraphFlowScore = flowDiagnostics,
            pageNumberScore = pageNumberScore,
            finalScore = finalScore,
            weights = weights,
            pageNumberCandidate = pageCandidate,
            pageNumberInspections = inspections
        )
    }

    fun computeBaseOcrQuality(lines: List<OcrLineInput>): Double {
        return computeBaseOcrQualityBreakdown(lines).finalScore
    }

    fun computeBaseOcrQualityBreakdown(lines: List<OcrLineInput>): BaseOcrQualityBreakdown {
        val joined = lines.joinToString(separator = "\n") { it.text.trim() }.trim()
        if (joined.isBlank()) {
            return BaseOcrQualityBreakdown(0, 0.0, 0.0, 0.0, 0.0, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        }

        val chars = joined.filterNot { it.isWhitespace() }
        val totalCharacterCount = chars.length.coerceAtLeast(1)
        val hangulCount = chars.count { it in '\uAC00'..'\uD7A3' }
        val alphanumericCount = chars.count { it.isLetterOrDigit() }
        val weirdSymbolCount = weirdSymbolRegex.findAll(chars).count()
        val hangulRatio = hangulCount.toDouble() / totalCharacterCount
        val alphanumericRatio = alphanumericCount.toDouble() / totalCharacterCount
        val weirdRatio = weirdSymbolCount.toDouble() / totalCharacterCount
        val averageConfidence = lines.mapNotNull { it.confidence }.averageOrNull() ?: 0.58
        val shortLinePenalty = lines.count { normalizeLine(it.text).length in 1..5 }

        val characterCountScore = when {
            totalCharacterCount >= 120 -> 1.0
            totalCharacterCount >= 60 -> 0.82
            totalCharacterCount >= 24 -> 0.64
            totalCharacterCount >= 12 -> 0.46
            else -> 0.28
        }
        val hangulScore = clamp01(hangulRatio / 0.55)
        val alphaNumericScore = clamp01(alphanumericRatio / 0.92)
        val weirdPenalty = min(1.0, weirdRatio * 2.2)
        val confidenceScore = clamp01((averageConfidence - 0.25) / 0.75)
        val shortLineScore = clamp01(1.0 - (shortLinePenalty / max(1.0, lines.size.toDouble())))

        val normalized =
            characterCountScore * 0.24 +
                hangulScore * 0.24 +
                alphaNumericScore * 0.18 +
                (1.0 - weirdPenalty) * 0.18 +
                confidenceScore * 0.08 +
                shortLineScore * 0.08

        return BaseOcrQualityBreakdown(
            totalCharacterCount = totalCharacterCount,
            hangulRatio = hangulRatio,
            alphanumericRatio = alphanumericRatio,
            weirdSymbolRatio = weirdRatio,
            averageConfidence = averageConfidence,
            shortLinePenaltyCount = shortLinePenalty,
            characterCountScore = characterCountScore * 100.0,
            hangulScore = hangulScore * 100.0,
            alphanumericScore = alphaNumericScore * 100.0,
            weirdSymbolScore = (1.0 - weirdPenalty) * 100.0,
            confidenceScore = confidenceScore * 100.0,
            shortLineScore = shortLineScore * 100.0,
            finalScore = clampScore(normalized * 100.0)
        )
    }

    fun computeLineTransitionScore(
        currentLine: String,
        nextLine: String,
        config: OcrOrientationConfig = OcrOrientationConfig()
    ): LineTransitionScore {
        val current = currentLine.trim()
        val next = nextLine.trim()
        val suffixLength = min(config.charBoundaryContextLength, current.length)
        val prefixLength = min(config.charBoundaryContextLength, next.length)
        val currentTokens = current.tokenize().takeLast(config.tokenBoundaryContextTokenCount)
        val nextTokens = next.tokenize().take(config.tokenBoundaryContextTokenCount)

        if (current.isBlank() || next.isBlank()) {
            return LineTransitionScore(
                score = 0.0,
                heuristicScore = 0.0,
                charNgramScore = 0.0,
                tokenNgramScore = 0.0,
                suffixLengthUsed = suffixLength,
                prefixLengthUsed = prefixLength,
                currentTokenWindow = currentTokens,
                nextTokenWindow = nextTokens,
                charNgramActive = config.charNgramEnabled,
                tokenNgramActive = config.tokenNgramEnabled,
                reasons = listOf("missing_line_text")
            )
        }

        var heuristicScore = 0.0
        val reasons = mutableListOf<String>()

        if (current.endsWithContinuation()) {
            heuristicScore += 1.8
            reasons += "continuation_ending"
            if (!next.startsWithAwkwardFragment()) {
                heuristicScore += 0.6
                reasons += "next_line_fits_continuation"
            }
        }

        if (current.endsWithSentence()) {
            heuristicScore += 0.8
            reasons += "sentence_ending"
            if (next.startsWithNaturalSentence()) {
                heuristicScore += 1.0
                reasons += "natural_next_sentence_start"
            }
            if (next.startsWithAwkwardFragment()) {
                heuristicScore -= 2.2
                reasons += "awkward_fragment_after_sentence_end"
            }
        } else if (next.startsWithAwkwardFragment()) {
            heuristicScore -= 1.1
            reasons += "fragment_start_without_support"
        }

        if (current.endsWithOpenBracketOrQuote() && !next.startsWithCloseBracketOrQuote()) {
            heuristicScore += 0.5
            reasons += "open_bracket_continues"
        }
        if (next.startsWithCloseBracketOrQuote() && !current.endsWithOpenBracketOrQuote()) {
            heuristicScore -= 0.8
            reasons += "unexpected_closing_symbol"
        }

        val currentSequence = current.sequenceOrderMarker()
        val nextSequence = next.sequenceOrderMarker()
        if (currentSequence != null && nextSequence != null) {
            when {
                currentSequence < nextSequence -> {
                    heuristicScore += 2.0
                    reasons += "sequence_markers_progress_naturally"
                }
                currentSequence > nextSequence -> {
                    heuristicScore -= 2.4
                    reasons += "sequence_markers_look_reversed"
                }
            }
        }

        val charNgramScore = if (config.charNgramEnabled) {
            computeCharacterNgramScore(current, next, config, reasons)
        } else {
            reasons += "char_ngram_disabled"
            0.0
        }
        val tokenNgramScore = if (config.tokenNgramEnabled) {
            computeTokenNgramScore(current, next, config, reasons)
        } else {
            reasons += "token_ngram_disabled"
            0.0
        }
        val totalScore = heuristicScore + charNgramScore + tokenNgramScore

        return LineTransitionScore(
            score = totalScore,
            heuristicScore = heuristicScore,
            charNgramScore = charNgramScore,
            tokenNgramScore = tokenNgramScore,
            suffixLengthUsed = suffixLength,
            prefixLengthUsed = prefixLength,
            currentTokenWindow = currentTokens,
            nextTokenWindow = nextTokens,
            charNgramActive = config.charNgramEnabled,
            tokenNgramActive = config.tokenNgramEnabled,
            reasons = reasons.ifEmpty { listOf("neutral_transition") }
        )
    }

    @JvmName("computeParagraphFlowScoreFromStringLines")
    fun computeParagraphFlowScore(lines: List<String>): ParagraphFlowScore {
        val lineInputs = lines.mapIndexed { index, line ->
            OcrLineInput(text = line, top = index * 40, bottom = index * 40 + 24)
        }
        return computeParagraphFlowScore(lineInputs, OcrOrientationConfig())
    }

    fun computeParagraphFlowScore(
        lines: List<OcrLineInput>,
        config: OcrOrientationConfig = OcrOrientationConfig()
    ): ParagraphFlowScore {
        val normalizedLines = lines.map { it.text.trim() }.filter { it.isNotBlank() }
        if (normalizedLines.size < 2) {
            return ParagraphFlowScore(score = 50.0, transitionScores = emptyList())
        }

        val transitions = normalizedLines.zipWithNext().map { (current, next) ->
            computeLineTransitionScore(current, next, config)
        }
        val averageTransition = transitions.map { it.score }.average()
        val positiveRatio = transitions.count { it.score > 0.0 }.toDouble() / transitions.size.toDouble()
        val negativeRatio = transitions.count { it.score < 0.0 }.toDouble() / transitions.size.toDouble()
        val score = clampScore(50.0 + averageTransition * 10.0 + positiveRatio * 10.0 - negativeRatio * 8.0)

        return ParagraphFlowScore(score = score, transitionScores = transitions)
    }

    fun computeReversedOrderAdvantage(lines: List<String>): Double {
        val current = computeParagraphFlowScore(lines).score
        val reversed = computeParagraphFlowScore(lines.reversed()).score
        return reversed - current
    }

    fun computePageNumberScore(candidate: PageNumberCandidate?): Double {
        if (candidate == null) {
            return 0.0
        }
        return when {
            candidate.isNearBottom -> 100.0
            candidate.isNearTop -> -100.0
            else -> 0.0
        }
    }

    fun detectPageNumberCandidates(
        lines: List<OcrLineInput>,
        pageWidth: Int,
        pageHeight: Int,
        config: OcrOrientationConfig = OcrOrientationConfig()
    ): List<PageNumberCandidate> {
        return inspectPageNumberCandidates(lines, pageWidth, pageHeight, config)
            .filter { it.accepted }
            .map { it.toCandidate(pageWidth, pageHeight) }
    }

    fun inspectPageNumberCandidates(
        lines: List<OcrLineInput>,
        pageWidth: Int,
        pageHeight: Int,
        config: OcrOrientationConfig = OcrOrientationConfig()
    ): List<PageNumberInspection> {
        if (pageWidth <= 0 || pageHeight <= 0) {
            return emptyList()
        }

        val candidateIndices = setOf(0, lines.lastIndex)

        return lines.mapIndexed { index, line ->
            val trimmed = line.text.trim()
            val normalizedDigits = trimmed.replace(Regex("""[\[\]\(\)\-–—·•\s]"""), "")
            val reasons = mutableListOf<String>()
            var rawScore = 0.0
            var accepted = true
            val edgePosition = when (index) {
                0 -> "first"
                lines.lastIndex -> "last"
                else -> "middle"
            }

            if (trimmed.isBlank()) {
                accepted = false
                reasons += "blank_text"
            }
            if (!candidateIndices.contains(index)) {
                accepted = false
                reasons += "not_first_or_last_line"
            } else {
                rawScore += 1.2
                reasons += "text_edge_position:$edgePosition"
            }
            if (trimmed.length > config.maxPageNumberTextLength) {
                accepted = false
                reasons += "text_too_long"
            }
            if (!pageNumberRegex.matches(trimmed)) {
                accepted = false
                reasons += "pattern_not_page_number_like"
            } else {
                rawScore += 1.0
                reasons += "page_number_pattern_match"
            }
            if (!normalizedDigits.matches(Regex("""\d{1,${config.maxPageNumberDigits}}"""))) {
                accepted = false
                reasons += "digits_not_in_range"
            } else {
                rawScore += 1.2
                reasons += "digit_count_valid"
            }
            if (line.blockLineCount != 1) {
                accepted = false
                reasons += "not_isolated_single_line_block"
            } else {
                rawScore += 0.6
                reasons += "single_line_block"
            }

            val normalizedCenterY = line.centerY() / pageHeight.toDouble()
            val normalizedCenterX = line.centerX() / pageWidth.toDouble()
            val widthRatio = line.width.toDouble() / pageWidth.toDouble()
            val isNearBottom = normalizedCenterY >= config.minPageBottomRatio
            val isNearTop = normalizedCenterY <= config.maxPageTopRatio

            if (!isNearBottom && !isNearTop) {
                accepted = false
                reasons += "not_near_top_or_bottom"
            } else {
                rawScore += 0.8
                reasons += if (isNearBottom) "near_page_bottom" else "near_page_top"
            }

            if (widthRatio > config.maxPageNumberWidthRatio) {
                accepted = false
                reasons += "too_wide_for_page_number"
            } else {
                rawScore += 0.5
                reasons += "narrow_width"
            }

            val alignmentBonus = when {
                abs(normalizedCenterX - 0.5) <= config.pageNumberCenterToleranceRatio -> {
                    reasons += "bottom_or_top_center_alignment"
                    0.7
                }
                normalizedCenterX <= config.pageNumberEdgeToleranceRatio -> {
                    reasons += "bottom_or_top_left_alignment"
                    0.5
                }
                normalizedCenterX >= 1.0 - config.pageNumberEdgeToleranceRatio -> {
                    reasons += "bottom_or_top_right_alignment"
                    0.5
                }
                else -> 0.0
            }
            rawScore += alignmentBonus

            if (trimmed.any { it == '-' || it == '[' || it == '(' }) {
                rawScore += 0.2
                reasons += "light_wrapping_punctuation"
            }

            if (normalizedDigits.length == 1 && line.width > pageWidth * 0.08) {
                accepted = false
                reasons += "single_digit_too_wide"
            }

            val confidence = clamp01(rawScore / 4.5)
            if (confidence < (config.minReliablePageNumberRawScore / 4.5)) {
                accepted = false
                reasons += "reliability_below_threshold"
            }

            PageNumberInspection(
                text = trimmed,
                normalizedDigits = normalizedDigits,
                confidence = confidence,
                left = line.left,
                top = line.top,
                right = line.right,
                bottom = line.bottom,
                edgePosition = edgePosition,
                accepted = accepted,
                reasons = reasons
            )
        }.sortedByDescending { it.confidence }
    }

    fun extractLines(text: Text): List<OcrLineInput> {
        val sortedBlocks = text.textBlocks.sortedWith(
            compareBy<Text.TextBlock> { it.boundingBox?.top ?: Int.MAX_VALUE }
                .thenBy { it.boundingBox?.left ?: Int.MAX_VALUE }
        )

        return sortedBlocks.flatMapIndexed { blockIndex, block ->
            val sortedLines = block.lines.sortedWith(
                compareBy<Text.Line> { it.boundingBox?.top ?: Int.MAX_VALUE }
                    .thenBy { it.boundingBox?.left ?: Int.MAX_VALUE }
            )
            sortedLines.mapNotNull { line ->
                val box = line.boundingBox ?: return@mapNotNull null
                val trimmed = line.text.trim()
                if (trimmed.isBlank()) {
                    return@mapNotNull null
                }

                OcrLineInput(
                    text = trimmed,
                    left = box.left,
                    top = box.top,
                    right = box.right,
                    bottom = box.bottom,
                    blockIndex = blockIndex,
                    blockLineCount = sortedLines.size,
                    confidence = null
                )
            }
        }
    }

    private fun buildOrderedLines(
        lines: List<OcrLineInput>,
        lineOrderMode: LineOrderMode
    ): List<OcrLineInput> {
        val groupedBlocks = lines.groupBy { it.blockIndex }
            .toSortedMap()
            .values
            .map { blockLines ->
                blockLines.sortedWith(compareBy<OcrLineInput> { it.top }.thenBy { it.left })
            }

        return if (lineOrderMode == LineOrderMode.AS_IS) {
            groupedBlocks.flatten()
        } else {
            groupedBlocks.reversed().flatMap { it.reversed() }
        }
    }

    private fun computeCharacterNgramScore(
        current: String,
        next: String,
        config: OcrOrientationConfig,
        reasons: MutableList<String>
    ): Double {
        val suffix = normalizeBoundary(current.takeLast(config.charBoundaryContextLength))
        val prefix = normalizeBoundary(next.take(config.charBoundaryContextLength))
        val boundary = "$suffix $prefix"
        var score = 0.0

        positiveBoundaryNgrams.forEach { ngram ->
            if (boundary.contains(ngram)) {
                score += 0.5
                reasons += "positive_char_ngram:$ngram"
            }
        }
        negativeBoundaryNgrams.forEach { ngram ->
            if (boundary.contains(ngram)) {
                score -= 0.8
                reasons += "negative_char_ngram:$ngram"
            }
        }

        if (weirdSymbolRegex.containsMatchIn(boundary)) {
            score -= 0.5
            reasons += "boundary_has_ocr_junk"
        }

        return score
    }

    private fun computeTokenNgramScore(
        current: String,
        next: String,
        config: OcrOrientationConfig,
        reasons: MutableList<String>
    ): Double {
        val currentWindow = current.tokenize().takeLast(config.tokenBoundaryContextTokenCount)
        val nextWindow = next.tokenize().take(config.tokenBoundaryContextTokenCount)
        if (currentWindow.isEmpty() || nextWindow.isEmpty()) {
            return 0.0
        }

        val pairs = buildList {
            currentWindow.forEach { left ->
                nextWindow.forEach { right ->
                    add("$left $right")
                }
            }
        }

        var score = 0.0
        pairs.forEach { pair ->
            when {
                positiveTokenPairs.contains(pair) -> {
                    score += 0.8
                    reasons += "positive_token_ngram:$pair"
                }
                negativeTokenPairs.contains(pair) -> {
                    score -= 1.0
                    reasons += "negative_token_ngram:$pair"
                }
            }
        }
        return score
    }

    private fun chooseWeights(hasReliablePageNumber: Boolean, config: OcrOrientationConfig): CandidateWeights {
        return if (hasReliablePageNumber) {
            CandidateWeights(
                baseWeight = config.pagePresentBaseWeight,
                flowWeight = config.pagePresentFlowWeight,
                pageWeight = config.pagePresentWeight,
                pageNumberPresent = true
            )
        } else {
            CandidateWeights(
                baseWeight = config.noPageBaseWeight,
                flowWeight = config.noPageFlowWeight,
                pageWeight = config.noPageWeight,
                pageNumberPresent = false
            )
        }
    }

    private fun PageNumberInspection.toCandidate(pageWidth: Int, pageHeight: Int): PageNumberCandidate {
        val normalizedCenterX = ((left + right) / 2.0) / pageWidth.toDouble()
        val normalizedCenterY = ((top + bottom) / 2.0) / pageHeight.toDouble()
        return PageNumberCandidate(
            text = text,
            normalizedDigits = normalizedDigits,
            normalizedCenterX = normalizedCenterX,
            normalizedCenterY = normalizedCenterY,
            rawScore = confidence * 4.5,
            confidence = confidence,
            isNearBottom = normalizedCenterY >= 0.80,
            isNearTop = normalizedCenterY <= 0.20,
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            reasons = reasons
        )
    }

    private fun decisionFromCandidate(candidate: OcrCandidateScore): OrientationDecision {
        val upsideDownLike =
            (candidate.source == OrientationSource.ORIGINAL && candidate.lineOrderMode == LineOrderMode.REVERSED) ||
                (candidate.source == OrientationSource.ROTATED && candidate.lineOrderMode == LineOrderMode.AS_IS)

        return if (upsideDownLike) OrientationDecision.UPSIDE_DOWN else OrientationDecision.NORMAL
    }

    private fun String.endsWithSentence(): Boolean {
        val trimmed = trim()
        return trimmed.endsWith(".") || trimmed.endsWith("!") || trimmed.endsWith("?") ||
            sentenceEndRegex.containsMatchIn(trimmed)
    }

    private fun String.endsWithContinuation(): Boolean {
        val trimmed = trim()
        return trimmed.endsWith(",") || trimmed.endsWith(":") || trimmed.endsWith("·") ||
            continuationEndRegex.containsMatchIn(trimmed)
    }

    private fun String.startsWithAwkwardFragment(): Boolean {
        val trimmed = trimStart()
        return awkwardStartPrefixes.any { trimmed.startsWith(it) } ||
            trimmed.startsWith(")") ||
            trimmed.startsWith("]") ||
            trimmed.startsWith("}") ||
            trimmed.startsWith("”")
    }

    private fun String.startsWithNaturalSentence(): Boolean {
        val trimmed = trimStart()
        if (trimmed.isBlank()) {
            return false
        }

        return naturalSentenceStarters.any { trimmed.startsWith(it) } || !startsWithAwkwardFragment()
    }

    private fun String.endsWithOpenBracketOrQuote(): Boolean {
        val trimmed = trimEnd()
        return trimmed.endsWith("(") || trimmed.endsWith("[") || trimmed.endsWith("{") || trimmed.endsWith("“")
    }

    private fun String.startsWithCloseBracketOrQuote(): Boolean {
        val trimmed = trimStart()
        return trimmed.startsWith(")") || trimmed.startsWith("]") || trimmed.startsWith("}") || trimmed.startsWith("”")
    }

    private fun String.sequenceOrderMarker(): Int? {
        val trimmed = trimStart()
        return sequenceMarkerOrder.firstNotNullOfOrNull { (order, markers) ->
            if (markers.any { trimmed.startsWith(it) }) order else null
        }
    }

    private fun normalizeBoundary(value: String): String {
        return value.lowercase().replace(Regex("""\s+"""), " ")
    }

    private fun normalizeLine(value: String): String {
        return value.filterNot { it.isWhitespace() }
    }

    private fun String.tokenize(): List<String> {
        return trim().split(Regex("""\s+""")).filter { it.isNotBlank() }
    }

    private fun clamp01(value: Double): Double {
        return value.coerceIn(0.0, 1.0)
    }

    private fun clampScore(value: Double): Double {
        return value.coerceIn(-100.0, 100.0)
    }

    private fun List<Double>.averageOrNull(): Double? {
        return if (isEmpty()) null else average()
    }
}
