package com.example.smartbookocr.ocr

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class OrientationDecision {
    NORMAL,
    UPSIDE_DOWN,
    UNCERTAIN
}

data class TextQualityResult(
    val text: String,
    val score: Double,
    val textScore: Double,
    val layoutScore: Double,
    val totalCharacterCount: Int,
    val lineCount: Int,
    val blockCount: Int,
    val currentOrderParagraphFlowScore: Double,
    val reversedOrderParagraphFlowScore: Double,
    val reversedOrderAdvantage: Double,
    val layoutStructureScore: Double,
    val layoutFlowContribution: Double,
    val breakdown: OrientationScoreBreakdown? = null
)

data class OrientationDecisionResult(
    val decision: OrientationDecision,
    val adaptiveThreshold: Double,
    val scoreDifference: Double,
    val strongRuleTriggered: Boolean,
    val weakRuleTriggered: Boolean,
    val reason: String
)

object TextOrientationHelper {

    private val usefulPunctuation = setOf(
        '.', ',', '!', '?', ':', ';', '"', '\'', '(', ')', '[', ']', '{', '}',
        '-', '_', '/', '\\', '@', '#', '%', '&', '*', '+', '='
    )
    private val repeatedPunctuationRegex =
        Regex("""([.!?,:;'"()\[\]{}\-_/\\@#%+=])\1{2,}|[.!?,:;_\-/\\@#%+=]{4,}""")
    private val normalizedWordRegex = Regex("[가-힣A-Za-z0-9]+")
    private val strongSentenceEndRegex =
        Regex("""(니다|했다|하였다|된다|있다|없다|였다|이다|다|요|죠|까|습니다)[.!?]?$""")
    private val continuationEndingRegex =
        Regex("""(고|며|면서|거나|는데|지만|라고|하며|되어|되며|에서|으로|에게|및|또는|대한|위한|하는|되는|있던|같은|처럼|보다|때문에|관한|중인|한)$""")
    private val awkwardSentenceStartPrefixes = listOf(
        "을", "를", "이", "가", "은", "는", "의", "에", "와", "과", "로", "으로", "도", "만", "보다", "부터", "까지", "처럼"
    )
    private val continuationFriendlyStarters = listOf(
        "그리고", "또한", "또", "따라서", "그러나", "하지만", "이때", "즉", "예를 들어", "한편", "특히", "반면", "먼저"
    )
    private val sequenceMarkerOrder = listOf(
        1 to listOf("먼저", "우선", "첫째", "첫째로"),
        2 to listOf("다음으로", "이어서", "둘째", "둘째로"),
        3 to listOf("마지막으로", "끝으로", "셋째", "셋째로")
    )
    private val awkwardBoundaryPatterns = listOf(
        "다 을", "다 를", "다 이", "다 가", "다 은", "다 는", "다 의", "다 에",
        "요 을", "요 를", "니다 을", "니다 를", "했다 을", "된다 를"
    )

    fun evaluate(text: String): TextQualityResult {
        return scoreOcrResult(
            text = text,
            blocks = emptyList(),
            pageWidth = 1,
            pageHeight = 1
        )
    }

    fun evaluate(
        text: String,
        blocks: List<OcrTextBlock>,
        pageWidth: Int,
        pageHeight: Int
    ): TextQualityResult {
        return scoreOcrResult(
            text = text,
            blocks = blocks,
            pageWidth = pageWidth,
            pageHeight = pageHeight
        )
    }

    fun scoreOcrResult(
        text: String,
        blocks: List<OcrTextBlock>,
        pageWidth: Int,
        pageHeight: Int
    ): TextQualityResult {
        val trimmedText = text.trim()
        val orderedLines = orderedLines(blocks, trimmedText)
        if (trimmedText.isBlank()) {
            return TextQualityResult(
                text = text,
                score = 0.0,
                textScore = 0.0,
                layoutScore = 0.0,
                totalCharacterCount = 0,
                lineCount = orderedLines.size,
                blockCount = blocks.size,
                currentOrderParagraphFlowScore = 0.0,
                reversedOrderParagraphFlowScore = 0.0,
                reversedOrderAdvantage = 0.0,
                layoutStructureScore = 0.0,
                layoutFlowContribution = 0.0,
                breakdown = null
            )
        }

        val characters = trimmedText.filterNot { it.isWhitespace() }
        val totalCharacterCount = characters.length.coerceAtLeast(1)
        val hangulCount = characters.count { it in '\uAC00'..'\uD7A3' }
        val hangulJamoCount = characters.count { it.isHangulJamo() }
        val englishCount = characters.count { it.isLetter() && it.code < 128 }
        val digitCount = characters.count { it.isDigit() }
        val punctuationCount = characters.count { it in usefulPunctuation }
        val suspiciousCount = totalCharacterCount - hangulCount - englishCount - digitCount - punctuationCount
        val suspiciousRatio = suspiciousCount.toDouble() / totalCharacterCount
        val hangulRatio = hangulCount.toDouble() / totalCharacterCount
        val englishDigitRatio = (englishCount + digitCount).toDouble() / totalCharacterCount
        val usefulRatio = (hangulCount + englishCount + digitCount + punctuationCount).toDouble() / totalCharacterCount
        val wordLikeCount = normalizedWordRegex.findAll(trimmedText).count()
        val lineCount = orderedLines.size.coerceAtLeast(trimmedText.lines().count { it.isNotBlank() })
        val repeatedShortLinePenalty = shortLineRepeatPenalty(orderedLines)

        val baseOcrQuality = computeBaseOcrQuality(
            totalCharacterCount = totalCharacterCount,
            hangulRatio = hangulRatio,
            englishDigitRatio = englishDigitRatio,
            suspiciousRatio = suspiciousRatio,
            usefulRatio = usefulRatio,
            wordLikeCount = wordLikeCount,
            lineCount = lineCount,
            punctuationCount = punctuationCount,
            hangulCount = hangulCount,
            hangulJamoCount = hangulJamoCount,
            repeatedShortLinePenalty = repeatedShortLinePenalty,
            text = trimmedText
        )

        val paragraphFlow = computeParagraphFlowScore(orderedLines)
        val reversedOrderAdvantage = computeReversedOrderAdvantage(paragraphFlow)
        val layoutStructureScore = computeLayoutStructureScore(
            blocks = blocks,
            pageWidth = pageWidth,
            pageHeight = pageHeight
        )
        val layoutFlowContribution = computeLayoutFlowContribution(
            layoutStructureScore = layoutStructureScore,
            currentOrderFlowScore = paragraphFlow.currentOrderScore,
            reversedOrderAdvantage = reversedOrderAdvantage
        )
        val finalScore = clampScore(baseOcrQuality + layoutFlowContribution)

        return TextQualityResult(
            text = text,
            score = finalScore,
            textScore = baseOcrQuality,
            layoutScore = layoutFlowContribution,
            totalCharacterCount = totalCharacterCount,
            lineCount = lineCount,
            blockCount = blocks.size,
            currentOrderParagraphFlowScore = paragraphFlow.currentOrderScore,
            reversedOrderParagraphFlowScore = paragraphFlow.reversedOrderScore,
            reversedOrderAdvantage = reversedOrderAdvantage,
            layoutStructureScore = layoutStructureScore,
            layoutFlowContribution = layoutFlowContribution,
            breakdown = OrientationScoreBreakdown(
                baseOcrQuality = baseOcrQuality,
                characterSetQuality = computeCharacterSetQuality(
                    hangulRatio = hangulRatio,
                    englishDigitRatio = englishDigitRatio,
                    suspiciousRatio = suspiciousRatio,
                    usefulRatio = usefulRatio
                ),
                punctuationQuality = computePunctuationQuality(trimmedText, punctuationCount, totalCharacterCount),
                hangulCompositionQuality = computeHangulCompositionQuality(hangulCount, hangulJamoCount),
                tokenQuality = computeTokenQuality(wordLikeCount, totalCharacterCount, lineCount),
                evidenceQuality = computeEvidenceQuality(totalCharacterCount, lineCount),
                currentOrderParagraphFlowScore = paragraphFlow.currentOrderScore,
                reversedOrderParagraphFlowScore = paragraphFlow.reversedOrderScore,
                reversedOrderAdvantage = reversedOrderAdvantage,
                layoutStructureScore = layoutStructureScore,
                layoutFlowContribution = layoutFlowContribution,
                tokenBreakdowns = buildTokenBreakdowns(trimmedText),
                lineBreakdowns = buildLineBreakdowns(orderedLines),
                paragraphFlowDiagnostics = paragraphFlow
            )
        )
    }

    fun computeBaseOcrQuality(
        totalCharacterCount: Int,
        hangulRatio: Double,
        englishDigitRatio: Double,
        suspiciousRatio: Double,
        usefulRatio: Double,
        wordLikeCount: Int,
        lineCount: Int,
        punctuationCount: Int,
        hangulCount: Int,
        hangulJamoCount: Int,
        repeatedShortLinePenalty: Double,
        text: String
    ): Double {
        val characterSetQuality = computeCharacterSetQuality(
            hangulRatio = hangulRatio,
            englishDigitRatio = englishDigitRatio,
            suspiciousRatio = suspiciousRatio,
            usefulRatio = usefulRatio
        )
        val punctuationQuality = computePunctuationQuality(text, punctuationCount, totalCharacterCount)
        val hangulCompositionQuality = computeHangulCompositionQuality(hangulCount, hangulJamoCount)
        val tokenQuality = computeTokenQuality(wordLikeCount, totalCharacterCount, lineCount)
        val evidenceQuality = computeEvidenceQuality(totalCharacterCount, lineCount)
        val lineReadabilityQuality = computeLineReadabilityQuality(lineCount, repeatedShortLinePenalty)

        val normalizedQuality = clamp01(
            characterSetQuality * 0.30 +
                punctuationQuality * 0.10 +
                hangulCompositionQuality * 0.18 +
                tokenQuality * 0.18 +
                lineReadabilityQuality * 0.12 +
                evidenceQuality * 0.12
        )

        return 16.0 + normalizedQuality * 56.0
    }

    fun computeParagraphFlowScore(lines: List<String>): ParagraphFlowDiagnostics {
        val normalizedLines = lines.map { it.trim() }.filter { it.isNotBlank() }
        if (normalizedLines.size < 2) {
            return ParagraphFlowDiagnostics(
                currentOrderScore = 50.0,
                reversedOrderScore = 50.0,
                reversedOrderAdvantage = 0.0,
                currentOrderTransitions = emptyList(),
                reversedOrderTransitions = emptyList()
            )
        }

        val currentTransitions = normalizedLines.zipWithNext().map { (previous, next) ->
            computeLineTransitionScore(previous, next)
        }
        val reversedTransitions = normalizedLines.reversed().zipWithNext().map { (previous, next) ->
            computeLineTransitionScore(previous, next)
        }

        val currentOrderScore = paragraphFlowScoreFromTransitions(currentTransitions)
        val reversedOrderScore = paragraphFlowScoreFromTransitions(reversedTransitions)

        return ParagraphFlowDiagnostics(
            currentOrderScore = currentOrderScore,
            reversedOrderScore = reversedOrderScore,
            reversedOrderAdvantage = reversedOrderScore - currentOrderScore,
            currentOrderTransitions = currentTransitions,
            reversedOrderTransitions = reversedTransitions
        )
    }

    fun computeLineTransitionScore(
        previousLine: String,
        nextLine: String
    ): LineTransitionDiagnostics {
        val previous = previousLine.trim()
        val next = nextLine.trim()
        if (previous.isBlank() || next.isBlank()) {
            return LineTransitionDiagnostics(
                previousLine = previousLine,
                nextLine = nextLine,
                score = 0.0,
                reasons = listOf("missing_line_text")
            )
        }

        val reasons = mutableListOf<String>()
        var score = 0.0

        val previousEndsStrongSentence = previous.endsWithStrongSentence()
        val previousEndsContinuation = previous.endsWithContinuationMarker()
        val previousOpensQuoteOrBracket = previous.endsWithOpenQuoteOrBracket()
        val nextStartsAwkward = next.startsWithAwkwardSentenceStart()
        val nextStartsNaturalSentence = next.startsWithNaturalSentenceStart()
        val nextStartsCloseQuoteOrBracket = next.startsWithCloseQuoteOrBracket()
        val previousSequenceOrder = previous.sequenceOrderMarker()
        val nextSequenceOrder = next.sequenceOrderMarker()
        val crossBoundaryPattern = "${previous.takeLast(2)} ${next.take(2)}"

        if (previousEndsContinuation) {
            score += 1.6
            reasons += "previous_line_looks_continuational"
            if (!nextStartsAwkward) {
                score += 0.6
                reasons += "next_line_fits_continuation"
            }
        }

        if (previousEndsStrongSentence) {
            score += 0.9
            reasons += "previous_line_can_end_sentence"
            if (nextStartsNaturalSentence) {
                score += 1.0
                reasons += "next_line_looks_like_natural_sentence_start"
            }
            if (nextStartsAwkward) {
                score -= 2.4
                reasons += "awkward_sentence_start_after_complete_sentence"
            }
        } else if (nextStartsAwkward && !previousEndsContinuation) {
            score -= 1.4
            reasons += "continuation_like_start_without_support"
        }

        if (previousOpensQuoteOrBracket && !nextStartsCloseQuoteOrBracket) {
            score += 0.7
            reasons += "open_quote_or_bracket_continues"
        }
        if (nextStartsCloseQuoteOrBracket && !previousOpensQuoteOrBracket) {
            score -= 1.2
            reasons += "closing_symbol_without_opening_context"
        }

        if (awkwardBoundaryPatterns.any { crossBoundaryPattern.contains(it) }) {
            score -= 1.8
            reasons += "awkward_cross_boundary_pattern"
        }

        if (previousSequenceOrder != null && nextSequenceOrder != null) {
            when {
                previousSequenceOrder < nextSequenceOrder -> {
                    score += 1.8
                    reasons += "sequence_markers_progress_naturally"
                }
                previousSequenceOrder > nextSequenceOrder -> {
                    score -= 2.4
                    reasons += "sequence_markers_look_reversed"
                }
            }
        }

        if (previous.endsWith(",") || previous.endsWith(":") || previous.endsWith("·")) {
            score += 0.8
            reasons += "punctuation_suggests_continuation"
        }

        if (nextStartsNaturalSentence && !previousEndsStrongSentence && !previousEndsContinuation) {
            score -= 0.5
            reasons += "new_sentence_start_after_weak_previous_boundary"
        }

        if (next.length <= 2) {
            score -= 0.6
            reasons += "next_line_too_short_for_paragraph_flow"
        }

        return LineTransitionDiagnostics(
            previousLine = previousLine,
            nextLine = nextLine,
            score = score,
            reasons = reasons.ifEmpty { listOf("neutral_transition") }
        )
    }

    fun computeReversedOrderAdvantage(paragraphFlowDiagnostics: ParagraphFlowDiagnostics): Double {
        return paragraphFlowDiagnostics.reversedOrderAdvantage
    }

    fun chooseBestOrientation(
        original: TextQualityResult,
        rotated: TextQualityResult
    ): OrientationDecisionResult {
        return decideOrientation(original, rotated)
    }

    fun decideOrientation(
        original: TextQualityResult,
        rotated: TextQualityResult
    ): OrientationDecisionResult {
        val scoreDifference = rotated.score - original.score
        val strongestCharacterCount = max(original.totalCharacterCount, rotated.totalCharacterCount)
        val strongestLineCount = max(original.lineCount, rotated.lineCount)
        val adaptiveThreshold = adaptiveThreshold(strongestCharacterCount, strongestLineCount)
        val weakThreshold = max(2.5, adaptiveThreshold - 2.0)

        if (max(original.score, rotated.score) < weakEvidenceFloor(strongestCharacterCount, strongestLineCount)) {
            return OrientationDecisionResult(
                decision = OrientationDecision.UNCERTAIN,
                adaptiveThreshold = adaptiveThreshold,
                scoreDifference = scoreDifference,
                strongRuleTriggered = false,
                weakRuleTriggered = false,
                reason = "both_scores_too_weak"
            )
        }

        val strongRotated = scoreDifference >= adaptiveThreshold &&
            rotated.currentOrderParagraphFlowScore >= original.currentOrderParagraphFlowScore - 3.0 &&
            rotated.reversedOrderAdvantage <= original.reversedOrderAdvantage + 4.0
        val strongOriginal = -scoreDifference >= adaptiveThreshold &&
            original.currentOrderParagraphFlowScore >= rotated.currentOrderParagraphFlowScore - 3.0 &&
            original.reversedOrderAdvantage <= rotated.reversedOrderAdvantage + 4.0

        if (strongRotated) {
            return OrientationDecisionResult(
                decision = OrientationDecision.UPSIDE_DOWN,
                adaptiveThreshold = adaptiveThreshold,
                scoreDifference = scoreDifference,
                strongRuleTriggered = true,
                weakRuleTriggered = false,
                reason = "strong_rule_rotated_total_score_clear"
            )
        }
        if (strongOriginal) {
            return OrientationDecisionResult(
                decision = OrientationDecision.NORMAL,
                adaptiveThreshold = adaptiveThreshold,
                scoreDifference = scoreDifference,
                strongRuleTriggered = true,
                weakRuleTriggered = false,
                reason = "strong_rule_original_total_score_clear"
            )
        }

        val rotatedFlowAdvantage =
            (rotated.currentOrderParagraphFlowScore - original.currentOrderParagraphFlowScore) +
                (original.reversedOrderAdvantage - rotated.reversedOrderAdvantage)
        val originalFlowAdvantage =
            (original.currentOrderParagraphFlowScore - rotated.currentOrderParagraphFlowScore) +
                (rotated.reversedOrderAdvantage - original.reversedOrderAdvantage)

        val weakRotated = scoreDifference >= weakThreshold &&
            rotatedFlowAdvantage >= 8.0 &&
            rotated.totalCharacterCount >= 18
        val weakOriginal = -scoreDifference >= weakThreshold &&
            originalFlowAdvantage >= 8.0 &&
            original.totalCharacterCount >= 18

        if (weakRotated) {
            return OrientationDecisionResult(
                decision = OrientationDecision.UPSIDE_DOWN,
                adaptiveThreshold = adaptiveThreshold,
                scoreDifference = scoreDifference,
                strongRuleTriggered = false,
                weakRuleTriggered = true,
                reason = "weak_rule_rotated_flow_better"
            )
        }
        if (weakOriginal) {
            return OrientationDecisionResult(
                decision = OrientationDecision.NORMAL,
                adaptiveThreshold = adaptiveThreshold,
                scoreDifference = scoreDifference,
                strongRuleTriggered = false,
                weakRuleTriggered = true,
                reason = "weak_rule_original_flow_better"
            )
        }

        return OrientationDecisionResult(
            decision = OrientationDecision.UNCERTAIN,
            adaptiveThreshold = adaptiveThreshold,
            scoreDifference = scoreDifference,
            strongRuleTriggered = false,
            weakRuleTriggered = false,
            reason = if (abs(scoreDifference) < weakThreshold) "score_gap_too_small" else "flow_evidence_not_strong_enough"
        )
    }

    fun shouldUseRotatedText(original: TextQualityResult, rotated: TextQualityResult): Boolean {
        return decideOrientation(original, rotated).decision == OrientationDecision.UPSIDE_DOWN
    }

    private fun adaptiveThreshold(totalCharacterCount: Int, lineCount: Int): Double {
        return when {
            totalCharacterCount < 16 || lineCount <= 1 -> 9.0
            totalCharacterCount < 48 || lineCount <= 2 -> 6.5
            else -> 5.0
        }
    }

    private fun weakEvidenceFloor(totalCharacterCount: Int, lineCount: Int): Double {
        return when {
            totalCharacterCount < 8 -> 24.0
            totalCharacterCount < 24 || lineCount <= 1 -> 30.0
            else -> 36.0
        }
    }

    private fun computeLayoutStructureScore(
        blocks: List<OcrTextBlock>,
        pageWidth: Int,
        pageHeight: Int
    ): Double {
        if (blocks.isEmpty() || pageWidth <= 0 || pageHeight <= 0) {
            return 50.0
        }

        val sortedBlocks = blocks.sortedWith(compareBy<OcrTextBlock> { it.top }.thenBy { it.left })
        val paragraphLikeBlocks = sortedBlocks.filter { block ->
            block.lineCount >= 2 &&
                block.width.toDouble() / pageWidth >= 0.22
        }

        val lineLengthStability = lineLengthStabilityQuality(paragraphLikeBlocks)
        val leftAlignment = leftAlignmentConsistencyQuality(paragraphLikeBlocks, pageWidth)
        val paragraphConsistency = paragraphConsistencyQuality(paragraphLikeBlocks, sortedBlocks.size)
        val readingOrder = readingOrderCoherenceQuality(sortedBlocks, pageWidth, pageHeight)

        val layoutQuality = clamp01(
            lineLengthStability * 0.28 +
                leftAlignment * 0.24 +
                paragraphConsistency * 0.22 +
                readingOrder * 0.26
        )

        return 100.0 * layoutQuality
    }

    private fun computeLayoutFlowContribution(
        layoutStructureScore: Double,
        currentOrderFlowScore: Double,
        reversedOrderAdvantage: Double
    ): Double {
        val currentOrderAdvantage = max(0.0, -reversedOrderAdvantage)
        val reversedPenalty = max(0.0, reversedOrderAdvantage)
        val contribution =
            (layoutStructureScore - 50.0) * 0.18 +
                (currentOrderFlowScore - 50.0) * 0.26 +
                currentOrderAdvantage * 0.10 -
                reversedPenalty * 0.22

        return contribution.coerceIn(-18.0, 18.0)
    }

    private fun paragraphFlowScoreFromTransitions(transitions: List<LineTransitionDiagnostics>): Double {
        if (transitions.isEmpty()) {
            return 50.0
        }

        val averageTransitionScore = transitions.map { it.score }.average()
        val positiveCount = transitions.count { it.score > 0.0 }
        val negativeCount = transitions.count { it.score < 0.0 }
        val polarity = (positiveCount - negativeCount).toDouble() / transitions.size.toDouble()

        return clampScore(52.0 + averageTransitionScore * 11.0 + polarity * 8.0)
    }

    private fun orderedLines(blocks: List<OcrTextBlock>, fallbackText: String): List<String> {
        val orderedFromBlocks = blocks
            .sortedWith(compareBy<OcrTextBlock> { it.top }.thenBy { it.left })
            .flatMap { block ->
                block.lines
                    .sortedWith(compareBy<OcrTextLine> { it.top }.thenBy { it.left })
                    .map { it.text.trim() }
            }
            .filter { it.isNotBlank() }

        return if (orderedFromBlocks.isNotEmpty()) {
            orderedFromBlocks
        } else {
            fallbackText.lines().map { it.trim() }.filter { it.isNotBlank() }
        }
    }

    private fun computeCharacterSetQuality(
        hangulRatio: Double,
        englishDigitRatio: Double,
        suspiciousRatio: Double,
        usefulRatio: Double
    ): Double {
        return clamp01(
            hangulRatio * 0.42 +
                englishDigitRatio * 0.18 +
                usefulRatio * 0.28 +
                (1.0 - suspiciousRatio) * 0.12
        )
    }

    private fun computePunctuationQuality(
        text: String,
        punctuationCount: Int,
        totalCharacterCount: Int
    ): Double {
        val punctuationDensity = punctuationCount.toDouble() / totalCharacterCount
        val repeatedPenaltyCount = repeatedPunctuationRegex.findAll(text).count().toDouble()
        val densityQuality = when {
            punctuationDensity in 0.01..0.18 -> 1.0
            punctuationDensity in 0.0..0.28 -> 0.72
            else -> 0.28
        }
        return clamp01(densityQuality - min(0.75, repeatedPenaltyCount * 0.18))
    }

    private fun computeHangulCompositionQuality(hangulCount: Int, hangulJamoCount: Int): Double {
        val totalKoreanScriptCount = hangulCount + hangulJamoCount
        if (totalKoreanScriptCount == 0) {
            return 0.60
        }

        val syllableRatio = hangulCount.toDouble() / totalKoreanScriptCount.toDouble()
        return clamp01((syllableRatio - 0.35) / 0.65)
    }

    private fun computeTokenQuality(wordLikeCount: Int, totalCharacterCount: Int, lineCount: Int): Double {
        val expectedWords = max(1.0, min(12.0, totalCharacterCount / 8.0))
        val densityScore = min(1.0, wordLikeCount / expectedWords)
        val lineAdjustedScore = min(1.0, wordLikeCount / max(1.0, lineCount.toDouble()))
        return clamp01(densityScore * 0.62 + lineAdjustedScore * 0.38)
    }

    private fun computeEvidenceQuality(totalCharacterCount: Int, lineCount: Int): Double {
        val characterEvidence = min(1.0, totalCharacterCount / 120.0)
        val lineEvidence = min(1.0, lineCount / 5.0)
        return clamp01(characterEvidence * 0.72 + lineEvidence * 0.28)
    }

    private fun computeLineReadabilityQuality(lineCount: Int, repeatedShortLinePenalty: Double): Double {
        val lineCountQuality = min(1.0, lineCount / 4.0)
        val repeatPenalty = min(1.0, repeatedShortLinePenalty / 14.0)
        return clamp01(lineCountQuality * 0.56 + (1.0 - repeatPenalty) * 0.44)
    }

    private fun lineLengthStabilityQuality(blocks: List<OcrTextBlock>): Double {
        if (blocks.isEmpty()) {
            return 0.50
        }

        val blockQualities = blocks.map { block ->
            val lineLengths = block.lines.map { max(1, normalizeShortLine(it.text).length).toDouble() }
            if (lineLengths.size < 2) {
                0.56
            } else {
                val variation = coefficientOfVariation(lineLengths)
                when {
                    variation <= 0.20 -> 1.0
                    variation <= 0.35 -> 0.82
                    variation <= 0.55 -> 0.58
                    else -> 0.32
                }
            }
        }

        return blockQualities.average()
    }

    private fun leftAlignmentConsistencyQuality(
        blocks: List<OcrTextBlock>,
        pageWidth: Int
    ): Double {
        if (blocks.isEmpty()) {
            return 0.50
        }

        val blockQualities = blocks.map { block ->
            val leftPositions = block.lines.map { it.left.toDouble() / pageWidth }
            if (leftPositions.size < 2) {
                0.56
            } else {
                val deviation = standardDeviation(leftPositions)
                when {
                    deviation <= 0.015 -> 1.0
                    deviation <= 0.030 -> 0.82
                    deviation <= 0.060 -> 0.60
                    else -> 0.30
                }
            }
        }

        return blockQualities.average()
    }

    private fun paragraphConsistencyQuality(
        paragraphLikeBlocks: List<OcrTextBlock>,
        totalBlockCount: Int
    ): Double {
        if (totalBlockCount == 0) {
            return 0.50
        }

        val ratio = paragraphLikeBlocks.size.toDouble() / totalBlockCount.toDouble()
        return when {
            paragraphLikeBlocks.size >= 2 && ratio >= 0.45 -> 1.0
            paragraphLikeBlocks.isNotEmpty() && ratio >= 0.25 -> 0.76
            paragraphLikeBlocks.isNotEmpty() -> 0.58
            else -> 0.38
        }
    }

    private fun readingOrderCoherenceQuality(
        blocks: List<OcrTextBlock>,
        pageWidth: Int,
        pageHeight: Int
    ): Double {
        if (blocks.size < 2) {
            return 0.62
        }

        var stableTransitions = 0
        var noisyTransitions = 0

        blocks.zipWithNext().forEach { (current, next) ->
            val normalizedVerticalGap = (next.top - current.top).toDouble() / pageHeight
            val normalizedLeftShift = abs(next.left - current.left).toDouble() / pageWidth
            val verticalOverlap = min(current.bottom, next.bottom) - max(current.top, next.top)

            if (normalizedVerticalGap >= -0.01 && normalizedLeftShift <= 0.08) {
                stableTransitions += 1
            }
            if (verticalOverlap > 0 && normalizedLeftShift > 0.22) {
                noisyTransitions += 1
            }
        }

        val totalTransitions = max(1, blocks.size - 1).toDouble()
        val stableRatio = stableTransitions / totalTransitions
        val noisyRatio = noisyTransitions / totalTransitions
        return clamp01(0.56 + stableRatio * 0.30 - noisyRatio * 0.42)
    }

    private fun shortLineRepeatPenalty(lines: List<String>): Double {
        if (lines.size < 3) {
            return 0.0
        }

        val normalizedShortLines = lines
            .map(::normalizeShortLine)
            .filter { it.length in 1..6 }

        val repeatedShortLinePenalty = normalizedShortLines
            .groupingBy { it }
            .eachCount()
            .values
            .sumOf { count -> max(0, count - 2) * 2 }
            .toDouble()

        val consecutiveRepeatPenalty = normalizedShortLines
            .zipWithNext()
            .count { (current, next) -> current == next && current.isNotBlank() } * 1.5

        return min(14.0, repeatedShortLinePenalty + consecutiveRepeatPenalty)
    }

    private fun buildTokenBreakdowns(text: String): List<OrientationTokenScoreDebug> {
        return normalizedWordRegex.findAll(text)
            .take(24)
            .map { match ->
                val token = match.value
                val reasons = mutableListOf<String>()
                var score = 0.0

                if (token.any { it in '\uAC00'..'\uD7A3' }) {
                    score += 1.6
                    reasons += "contains_composed_hangul"
                }
                if (token.any { it.isDigit() }) {
                    score += 0.3
                    reasons += "contains_digit"
                }
                if (token.length >= 2) {
                    score += 0.8
                    reasons += "token_length_ge_2"
                } else {
                    score -= 0.4
                    reasons += "single_character_token"
                }
                if (token.any { it.isHangulJamo() }) {
                    score -= 1.2
                    reasons += "contains_hangul_jamo"
                }
                if (token.all { it == token.first() } && token.length >= 2) {
                    score -= 0.8
                    reasons += "repeated_same_character"
                }

                OrientationTokenScoreDebug(
                    token = token,
                    score = score,
                    reasons = reasons
                )
            }
            .toList()
    }

    private fun buildLineBreakdowns(lines: List<String>): List<OrientationLineScoreDebug> {
        if (lines.isEmpty()) {
            return emptyList()
        }

        val normalizedShortLines = lines
            .map(::normalizeShortLine)
            .filter { it.length in 1..6 }
        val shortLineCounts = normalizedShortLines.groupingBy { it }.eachCount()

        return lines.take(18).map { line ->
            val normalized = normalizeShortLine(line)
            val tokenCount = normalizedWordRegex.findAll(line).count()
            var score = 0.0
            val reasons = mutableListOf<String>()
            val repeatPenalty = if (normalized.length in 1..6) {
                max(0, (shortLineCounts[normalized] ?: 0) - 1) * 1.5
            } else {
                0.0
            }

            if (line.length >= 18) {
                score += 1.4
                reasons += "long_readable_line"
            } else if (line.length >= 8) {
                score += 0.7
                reasons += "medium_length_line"
            } else {
                score -= 0.5
                reasons += "very_short_line"
            }
            if (tokenCount >= 3) {
                score += 0.9
                reasons += "multiple_tokens"
            } else if (tokenCount == 0) {
                score -= 0.8
                reasons += "no_token_structure"
            }
            if (repeatPenalty > 0.0) {
                score -= repeatPenalty
                reasons += "repeated_short_line"
            }

            OrientationLineScoreDebug(
                line = line,
                score = score,
                tokenCount = tokenCount,
                repeatedShortLinePenalty = repeatPenalty,
                reasons = reasons
            )
        }
    }

    private fun normalizeShortLine(line: String): String {
        return normalizedWordRegex.findAll(line)
            .joinToString(separator = "") { it.value }
            .lowercase()
    }

    private fun coefficientOfVariation(values: List<Double>): Double {
        val mean = values.average()
        if (mean == 0.0) {
            return 0.0
        }

        return standardDeviation(values) / mean
    }

    private fun standardDeviation(values: List<Double>): Double {
        if (values.isEmpty()) {
            return 0.0
        }

        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / values.size
        return sqrt(variance)
    }

    private fun String.endsWithStrongSentence(): Boolean {
        val trimmed = trim()
        return trimmed.endsWith(".") ||
            trimmed.endsWith("!") ||
            trimmed.endsWith("?") ||
            strongSentenceEndRegex.containsMatchIn(trimmed)
    }

    private fun String.endsWithContinuationMarker(): Boolean {
        val trimmed = trim()
        return trimmed.endsWith(",") ||
            trimmed.endsWith(":") ||
            trimmed.endsWith("·") ||
            trimmed.endsWith("(") ||
            trimmed.endsWith("“") ||
            continuationEndingRegex.containsMatchIn(trimmed)
    }

    private fun String.startsWithAwkwardSentenceStart(): Boolean {
        val trimmed = trimStart()
        return awkwardSentenceStartPrefixes.any { trimmed.startsWith(it) } ||
            trimmed.startsWith(")") ||
            trimmed.startsWith("]") ||
            trimmed.startsWith("}") ||
            trimmed.startsWith("”")
    }

    private fun String.startsWithNaturalSentenceStart(): Boolean {
        val trimmed = trimStart()
        if (trimmed.isBlank()) {
            return false
        }

        return continuationFriendlyStarters.any { trimmed.startsWith(it) } ||
            !startsWithAwkwardSentenceStart()
    }

    private fun String.endsWithOpenQuoteOrBracket(): Boolean {
        val trimmed = trimEnd()
        return trimmed.endsWith("(") || trimmed.endsWith("[") || trimmed.endsWith("{") || trimmed.endsWith("“")
    }

    private fun String.startsWithCloseQuoteOrBracket(): Boolean {
        val trimmed = trimStart()
        return trimmed.startsWith(")") || trimmed.startsWith("]") || trimmed.startsWith("}") || trimmed.startsWith("”")
    }

    private fun String.sequenceOrderMarker(): Int? {
        val trimmed = trimStart()
        return sequenceMarkerOrder.firstNotNullOfOrNull { (order, markers) ->
            if (markers.any { trimmed.startsWith(it) }) order else null
        }
    }

    private fun clamp01(value: Double): Double {
        return value.coerceIn(0.0, 1.0)
    }

    private fun clampScore(value: Double): Double {
        return value.coerceIn(0.0, 100.0)
    }

    private fun Char.isHangulJamo(): Boolean {
        return this in '\u1100'..'\u11FF' ||
            this in '\u3130'..'\u318F' ||
            this in '\uA960'..'\uA97F' ||
            this in '\uD7B0'..'\uD7FF'
    }
}
