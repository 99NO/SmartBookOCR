package com.example.smartbookocr.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrOrientationResolverTest {

    @Test
    fun `paragraph flow prefers natural line order over reversed order`() {
        val normalLines = listOf(
            "먼저 이 방법의 전체 흐름을 간단히 정리한 다음",
            "다음으로 실제 예시에 적용해 결과를 비교합니다.",
            "마지막으로 핵심 차이를 다시 설명합니다."
        )

        val normalScore = OcrOrientationResolver.computeParagraphFlowScore(normalLines).score
        val reversedScore = OcrOrientationResolver.computeParagraphFlowScore(normalLines.reversed()).score

        assertTrue(normalScore > reversedScore)
        assertTrue(OcrOrientationResolver.computeReversedOrderAdvantage(normalLines) < 0.0)
    }

    @Test
    fun `page number near bottom gives positive orientation clue`() {
        val candidates = OcrOrientationResolver.detectPageNumberCandidates(
            lines = listOf(
                OcrLineInput(
                    text = "12",
                    left = 430,
                    top = 1330,
                    right = 490,
                    bottom = 1364,
                    blockIndex = 3,
                    blockLineCount = 1
                )
            ),
            pageWidth = 1000,
            pageHeight = 1400
        )

        val best = candidates.maxByOrNull { it.rawScore }

        assertTrue(best != null)
        assertTrue(best!!.isNearBottom)
        assertEquals(100.0, OcrOrientationResolver.computePageNumberScore(best), 0.001)
    }

    @Test
    fun `page number near top gives upside down clue`() {
        val candidates = OcrOrientationResolver.detectPageNumberCandidates(
            lines = listOf(
                OcrLineInput(
                    text = "[12]",
                    left = 430,
                    top = 24,
                    right = 500,
                    bottom = 58,
                    blockIndex = 0,
                    blockLineCount = 1
                )
            ),
            pageWidth = 1000,
            pageHeight = 1400
        )

        val best = candidates.maxByOrNull { it.rawScore }

        assertTrue(best != null)
        assertTrue(best!!.isNearTop)
        assertEquals(-100.0, OcrOrientationResolver.computePageNumberScore(best), 0.001)
    }

    @Test
    fun `score with fake line boxes supports plain test usage`() {
        val candidate = OcrOrientationResolver.scoreOcrResult(
            lines = listOf(
                OcrLineInput("먼저 전체 조건을 정리한 다음", 80, 120, 900, 154, 0, 3),
                OcrLineInput("다음으로 예시에 적용해 비교합니다.", 82, 166, 894, 200, 0, 3),
                OcrLineInput("마지막으로 차이를 다시 설명합니다.", 84, 212, 888, 246, 0, 3),
                OcrLineInput("12", 450, 1324, 500, 1354, 1, 1)
            ),
            pageWidth = 1000,
            pageHeight = 1400,
            source = OrientationSource.ORIGINAL,
            lineOrderMode = LineOrderMode.AS_IS
        )

        assertTrue(candidate.baseOcrQuality > 20.0)
        assertTrue(candidate.flowScore > 50.0)
        assertEquals(100.0, candidate.pageNumberScore, 0.001)
        assertTrue(candidate.weights.pageNumberPresent)
    }

    @Test
    fun `best candidate can become rotated as is when original page number is at top`() {
        val config = OcrOrientationConfig(minDecisionGap = 0.5)
        val originalLines = listOf(
            OcrLineInput("12", 450, 24, 500, 58, 0, 1),
            OcrLineInput("마지막으로 핵심 차이를 다시 설명합니다.", 84, 240, 888, 274, 1, 3),
            OcrLineInput("다음으로 실제 예시에 적용해 결과를 비교합니다.", 82, 286, 894, 320, 1, 3),
            OcrLineInput("먼저 이 방법의 전체 흐름을 간단히 정리한 다음", 80, 332, 900, 366, 1, 3)
        )
        val rotatedLines = listOf(
            OcrLineInput("먼저 이 방법의 전체 흐름을 간단히 정리한 다음", 80, 120, 900, 154, 0, 3),
            OcrLineInput("다음으로 실제 예시에 적용해 결과를 비교합니다.", 82, 166, 894, 200, 0, 3),
            OcrLineInput("마지막으로 핵심 차이를 다시 설명합니다.", 84, 212, 888, 246, 0, 3),
            OcrLineInput("12", 450, 1324, 500, 1354, 1, 1)
        )

        val originalAsIs = OcrOrientationResolver.scoreOcrResult(
            lines = originalLines,
            pageWidth = 1000,
            pageHeight = 1400,
            source = OrientationSource.ORIGINAL,
            lineOrderMode = LineOrderMode.AS_IS,
            config = config
        )
        val rotatedAsIs = OcrOrientationResolver.scoreOcrResult(
            lines = rotatedLines,
            pageWidth = 1000,
            pageHeight = 1400,
            source = OrientationSource.ROTATED,
            lineOrderMode = LineOrderMode.AS_IS,
            config = config
        )

        assertTrue(rotatedAsIs.finalScore > originalAsIs.finalScore)
        assertEquals(OrientationDecision.UPSIDE_DOWN, inferDecision(rotatedAsIs))
    }

    @Test
    fun `no reliable page number means zero page score and zero page weight`() {
        val candidate = OcrOrientationResolver.scoreOcrResult(
            lines = listOf(
                OcrLineInput("본문 첫 줄입니다.", 80, 120, 900, 154, 0, 2),
                OcrLineInput("본문 둘째 줄입니다.", 82, 166, 894, 200, 0, 2),
                OcrLineInput("그림 12", 120, 1240, 260, 1274, 1, 1)
            ),
            pageWidth = 1000,
            pageHeight = 1400,
            source = OrientationSource.ORIGINAL,
            lineOrderMode = LineOrderMode.AS_IS
        )

        assertEquals(0.0, candidate.pageNumberScore, 0.001)
        assertEquals(0.0, candidate.weights.pageWeight, 0.001)
        assertTrue(candidate.pageNumberCandidate == null)
    }

    private fun inferDecision(candidate: OcrCandidateScore): OrientationDecision {
        val upsideDownLike =
            (candidate.source == OrientationSource.ORIGINAL && candidate.lineOrderMode == LineOrderMode.REVERSED) ||
                (candidate.source == OrientationSource.ROTATED && candidate.lineOrderMode == LineOrderMode.AS_IS)
        return if (upsideDownLike) OrientationDecision.UPSIDE_DOWN else OrientationDecision.NORMAL
    }
}
