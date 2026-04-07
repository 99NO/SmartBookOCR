package com.example.smartbookocr.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextOrientationHelperTest {

    @Test
    fun `clear normal paragraph order gets better current flow than reversed`() {
        val result = TextOrientationHelper.scoreOcrResult(
            text = """
                먼저 이 방법은 여러 조건을 정리한 다음
                다음으로 실제 예시에 적용해 결과를 비교합니다.
                마지막으로 핵심 차이를 다시 설명합니다.
            """.trimIndent(),
            blocks = paragraphBlocks(startTop = 120),
            pageWidth = 1000,
            pageHeight = 1400
        )

        assertTrue(result.currentOrderParagraphFlowScore > result.reversedOrderParagraphFlowScore)
        assertTrue(result.reversedOrderAdvantage < 0.0)
    }

    @Test
    fun `reversed line order case is penalized even when each line is readable`() {
        val reversedLinesText = """
            마지막으로 핵심 차이를 다시 설명합니다.
            다음으로 실제 예시에 적용해 결과를 비교합니다.
            먼저 이 방법은 여러 조건을 정리한 다음
        """.trimIndent()

        val result = TextOrientationHelper.scoreOcrResult(
            text = reversedLinesText,
            blocks = reversedParagraphBlocks(startTop = 120),
            pageWidth = 1000,
            pageHeight = 1400
        )

        assertTrue(result.reversedOrderParagraphFlowScore > result.currentOrderParagraphFlowScore)
        assertTrue(result.reversedOrderAdvantage > 0.0)
        assertTrue(result.layoutFlowContribution < 0.0)
    }

    @Test
    fun `ambiguous low text case still resolves to a concrete direction`() {
        val original = TextOrientationHelper.scoreOcrResult(
            text = "제1장",
            blocks = listOf(
                OcrTextBlock(
                    lines = listOf(
                        OcrTextLine("제1장", 220, 220, 320, 256)
                    )
                )
            ),
            pageWidth = 1000,
            pageHeight = 1400
        )
        val rotated = TextOrientationHelper.scoreOcrResult(
            text = "1장",
            blocks = listOf(
                OcrTextBlock(
                    lines = listOf(
                        OcrTextLine("1장", 230, 225, 310, 260)
                    )
                )
            ),
            pageWidth = 1000,
            pageHeight = 1400
        )

        val decision = TextOrientationHelper.chooseBestOrientation(original, rotated)

        assertTrue(
            decision.decision == OrientationDecision.NORMAL ||
                decision.decision == OrientationDecision.UPSIDE_DOWN
        )
    }

    @Test
    fun `similar character quality but better paragraph flow reveals correct orientation`() {
        val original = TextOrientationHelper.scoreOcrResult(
            text = """
                마지막으로 핵심 차이를 다시 설명합니다.
                다음으로 실제 예시에 적용해 결과를 비교합니다.
                먼저 이 방법은 여러 조건을 정리한 다음
            """.trimIndent(),
            blocks = reversedParagraphBlocks(startTop = 140),
            pageWidth = 1000,
            pageHeight = 1400
        )
        val rotated = TextOrientationHelper.scoreOcrResult(
            text = """
                먼저 이 방법은 여러 조건을 정리한 다음
                다음으로 실제 예시에 적용해 결과를 비교합니다.
                마지막으로 핵심 차이를 다시 설명합니다.
            """.trimIndent(),
            blocks = paragraphBlocks(startTop = 140),
            pageWidth = 1000,
            pageHeight = 1400
        )

        assertTrue(absDiff(original.baseOcrQuality(), rotated.baseOcrQuality()) < 10.0)
        assertTrue(rotated.currentOrderParagraphFlowScore > original.currentOrderParagraphFlowScore)

        val decision = TextOrientationHelper.chooseBestOrientation(original, rotated)

        assertEquals(OrientationDecision.UPSIDE_DOWN, decision.decision)
        assertTrue(decision.strongRuleTriggered || decision.weakRuleTriggered)
    }

    @Test
    fun `reversed order advantage penalizes otherwise readable candidate`() {
        val candidate = TextOrientationHelper.scoreOcrResult(
            text = """
                결과를 정리해 보면
                다음으로 실제 예시는 다음과 같습니다.
                먼저 이 분석은 여러 조건을 바탕으로
            """.trimIndent(),
            blocks = reversedParagraphBlocks(startTop = 180),
            pageWidth = 1000,
            pageHeight = 1400
        )

        assertTrue(candidate.baseOcrQuality() > 35.0)
        assertTrue(candidate.reversedOrderAdvantage > 0.0)
        assertTrue(candidate.layoutFlowContribution < 0.0)
    }

    @Test
    fun `debug breakdown exposes transition diagnostics`() {
        val result = TextOrientationHelper.scoreOcrResult(
            text = """
                먼저 이 방법은 여러 조건을 정리한 다음
                다음으로 실제 예시에 적용해 결과를 비교합니다.
                마지막으로 핵심 차이를 다시 설명합니다.
            """.trimIndent(),
            blocks = paragraphBlocks(startTop = 120),
            pageWidth = 1000,
            pageHeight = 1400
        )

        assertNotNull(result.breakdown)
        assertTrue(result.breakdown!!.tokenBreakdowns.isNotEmpty())
        assertTrue(result.breakdown!!.lineBreakdowns.isNotEmpty())
        assertTrue(result.breakdown!!.paragraphFlowDiagnostics!!.currentOrderTransitions.isNotEmpty())
    }

    private fun paragraphBlocks(startTop: Int): List<OcrTextBlock> {
        return listOf(
            OcrTextBlock(
                lines = listOf(
                    OcrTextLine("먼저 이 방법은 여러 조건을 정리한 다음", 96, startTop, 904, startTop + 34),
                    OcrTextLine("다음으로 실제 예시에 적용해 결과를 비교합니다.", 98, startTop + 44, 900, startTop + 78),
                    OcrTextLine("마지막으로 핵심 차이를 다시 설명합니다.", 100, startTop + 88, 890, startTop + 122)
                )
            )
        )
    }

    private fun reversedParagraphBlocks(startTop: Int): List<OcrTextBlock> {
        return listOf(
            OcrTextBlock(
                lines = listOf(
                    OcrTextLine("마지막으로 핵심 차이를 다시 설명합니다.", 100, startTop, 890, startTop + 34),
                    OcrTextLine("다음으로 실제 예시에 적용해 결과를 비교합니다.", 98, startTop + 44, 900, startTop + 78),
                    OcrTextLine("먼저 이 방법은 여러 조건을 정리한 다음", 96, startTop + 88, 904, startTop + 122)
                )
            )
        )
    }

    private fun TextQualityResult.baseOcrQuality(): Double {
        return textScore
    }

    private fun absDiff(a: Double, b: Double): Double {
        return kotlin.math.abs(a - b)
    }
}
