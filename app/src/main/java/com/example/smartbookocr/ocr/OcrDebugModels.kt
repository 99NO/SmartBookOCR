package com.example.smartbookocr.ocr

data class DebugRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

data class BodyTextFilterBlockDebug(
    val textPreview: String,
    val lineCount: Int,
    val totalCharacters: Int,
    val averageLineLength: Double,
    val widthRatio: Double,
    val centerYRatio: Double,
    val score: Double,
    val kept: Boolean,
    val reasons: List<String>
)

data class BodyTextFilterDebugInfo(
    val wasFallbackToRawText: Boolean,
    val filterMode: String,
    val keptBlocks: List<BodyTextFilterBlockDebug>,
    val removedBlocks: List<BodyTextFilterBlockDebug>
)

data class CutOffWarningDebugInfo(
    val triggered: Boolean,
    val severity: String,
    val rules: List<String>,
    val message: String?,
    val retakeGuidance: List<String>
)

data class DocumentRegionDebugInfo(
    val cropApplied: Boolean,
    val cropRect: DebugRect?,
    val cropDecision: String,
    val imageWarning: CutOffWarningDebugInfo
)

data class OrientationTokenScoreDebug(
    val token: String,
    val score: Double,
    val reasons: List<String>
)

data class OrientationLineScoreDebug(
    val line: String,
    val score: Double,
    val tokenCount: Int,
    val repeatedShortLinePenalty: Double,
    val reasons: List<String>
)

data class LineTransitionDiagnostics(
    val previousLine: String,
    val nextLine: String,
    val score: Double,
    val reasons: List<String>
)

data class ParagraphFlowDiagnostics(
    val currentOrderScore: Double,
    val reversedOrderScore: Double,
    val reversedOrderAdvantage: Double,
    val currentOrderTransitions: List<LineTransitionDiagnostics>,
    val reversedOrderTransitions: List<LineTransitionDiagnostics>
)

data class OrientationScoreBreakdown(
    val baseOcrQuality: Double,
    val characterSetQuality: Double,
    val punctuationQuality: Double,
    val hangulCompositionQuality: Double,
    val tokenQuality: Double,
    val evidenceQuality: Double,
    val currentOrderParagraphFlowScore: Double,
    val reversedOrderParagraphFlowScore: Double,
    val reversedOrderAdvantage: Double,
    val layoutStructureScore: Double,
    val layoutFlowContribution: Double,
    val tokenBreakdowns: List<OrientationTokenScoreDebug>,
    val lineBreakdowns: List<OrientationLineScoreDebug>,
    val paragraphFlowDiagnostics: ParagraphFlowDiagnostics?
)

data class OcrPathDebugInfo(
    val rawText: String,
    val filteredText: String,
    val finalCombinedScore: Double,
    val baseOcrQualityScore: Double,
    val currentOrderParagraphFlowScore: Double,
    val reversedOrderParagraphFlowScore: Double,
    val reversedOrderAdvantage: Double,
    val layoutStructureScore: Double,
    val finalLayoutFlowContribution: Double,
    val totalCharacterCount: Int,
    val lineCount: Int,
    val blockCount: Int,
    val orientationBreakdown: OrientationScoreBreakdown?,
    val bodyTextFilterApplied: Boolean,
    val bodyTextFilterDebug: BodyTextFilterDebugInfo,
    val cutOffWarning: CutOffWarningDebugInfo
)

data class OcrDebugInfo(
    val original: OcrPathDebugInfo,
    val rotated: OcrPathDebugInfo,
    val orientationDecision: OrientationDecision,
    val rotatedSelected: Boolean,
    val adaptiveThreshold: Double,
    val scoreDifference: Double,
    val strongRuleTriggered: Boolean,
    val weakRuleTriggered: Boolean,
    val decisionReason: String,
    val documentRegion: DocumentRegionDebugInfo
)
