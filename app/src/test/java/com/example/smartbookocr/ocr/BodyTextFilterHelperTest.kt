package com.example.smartbookocr.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BodyTextFilterHelperTest {

    @Test
    fun `caption like block is removed using width and context`() {
        val bodyTop = paragraphBlock(top = 180)
        val bodyBottom = paragraphBlock(top = 920)
        val captionBlock = OcrTextBlock(
            lines = listOf(
                OcrTextLine("실험 장치 구성", 280, 700, 560, 730)
            )
        )

        val result = BodyTextFilterHelper.filter(
            blocks = listOf(bodyTop, captionBlock, bodyBottom),
            pageWidth = 1000,
            pageHeight = 1600,
            rawText = listOf(bodyTop.text, captionBlock.text, bodyBottom.text).joinToString("\n\n")
        )

        assertTrue(result.filteredText.contains("본문처럼 이어지는"))
        assertFalse(result.filteredText.contains("실험 장치 구성"))
        assertTrue(result.debugInfo.removedBlocks.any { it.reasons.contains("centered_short_block_with_whitespace_context") })
    }

    @Test
    fun `bottom footnote is removed using line height and bottom position`() {
        val body = paragraphBlock(top = 220)
        val footnote = OcrTextBlock(
            lines = listOf(
                OcrTextLine("* 주: 추가 설명", 120, 1320, 300, 1342),
                OcrTextLine("자료 보충", 125, 1350, 230, 1370)
            )
        )

        val result = BodyTextFilterHelper.filter(
            blocks = listOf(body, footnote),
            pageWidth = 1000,
            pageHeight = 1500,
            rawText = "${body.text}\n\n${footnote.text}"
        )

        assertTrue(result.filteredText.contains("읽기 흐름"))
        assertFalse(result.filteredText.contains("추가 설명"))
        assertTrue(result.debugInfo.removedBlocks.any { it.reasons.contains("bottom_with_small_line_height") })
    }

    @Test
    fun `narrow fragments are removed by body cluster comparison`() {
        val body = paragraphBlock(top = 200)
        val fragment = OcrTextBlock(
            lines = listOf(
                OcrTextLine("1)", 60, 760, 100, 786),
                OcrTextLine("가", 64, 792, 84, 816)
            )
        )

        val result = BodyTextFilterHelper.filter(
            blocks = listOf(body, fragment),
            pageWidth = 1000,
            pageHeight = 1500,
            rawText = "${body.text}\n\n${fragment.text}"
        )

        assertTrue(result.filteredText.contains("본문처럼 이어지는"))
        assertFalse(result.filteredText.contains("1)"))
        assertTrue(result.debugInfo.removedBlocks.any { it.reasons.contains("fragment_deviates_from_main_body_structure") })
    }

    @Test
    fun `real body block is kept even when slightly narrower than average`() {
        val wideParagraph = paragraphBlock(top = 180)
        val narrowerBody = OcrTextBlock(
            lines = listOf(
                OcrTextLine("두 번째 문단도 실제 본문이라서 유지되어야 합니다.", 120, 620, 760, 654),
                OcrTextLine("줄 길이가 조금 짧아도 읽기 흐름은 충분히 자연스럽습니다.", 124, 664, 772, 698),
                OcrTextLine("본문 군집과 비슷한 줄 수와 행간을 유지합니다.", 122, 708, 730, 742)
            )
        )

        val result = BodyTextFilterHelper.filter(
            blocks = listOf(wideParagraph, narrowerBody),
            pageWidth = 1000,
            pageHeight = 1500,
            rawText = "${wideParagraph.text}\n\n${narrowerBody.text}"
        )

        assertTrue(result.filteredText.contains("두 번째 문단도 실제 본문"))
        assertTrue(result.debugInfo.keptBlocks.any { it.textPreview.contains("두 번째 문단도 실제 본문") })
    }

    @Test
    fun `mixed content page keeps body and removes caption note and fragment`() {
        val body1 = paragraphBlock(top = 160)
        val body2 = paragraphBlock(top = 960)
        val caption = OcrTextBlock(
            lines = listOf(
                OcrTextLine("그림 2. 실험 결과 비교", 250, 760, 560, 790)
            )
        )
        val footnote = OcrTextBlock(
            lines = listOf(
                OcrTextLine("※ 주: 세부 수치는 부록 참고", 130, 1360, 360, 1384)
            )
        )
        val fragment = OcrTextBlock(
            lines = listOf(
                OcrTextLine("3)", 40, 520, 88, 548)
            )
        )

        val result = BodyTextFilterHelper.filter(
            blocks = listOf(body1, caption, fragment, body2, footnote),
            pageWidth = 1000,
            pageHeight = 1600,
            rawText = listOf(body1.text, caption.text, fragment.text, body2.text, footnote.text).joinToString("\n\n")
        )

        assertTrue(result.filteredText.contains("본문처럼 이어지는"))
        assertTrue(result.filteredText.contains("세 번째 줄에서도"))
        assertFalse(result.filteredText.contains("그림 2."))
        assertFalse(result.filteredText.contains("부록 참고"))
        assertFalse(result.filteredText.contains("3)"))
        assertTrue(result.wasApplied)
        assertEquals("strong_filter", result.debugInfo.filterMode)
    }

    private fun paragraphBlock(top: Int): OcrTextBlock {
        return OcrTextBlock(
            lines = listOf(
                OcrTextLine("이 문장은 본문처럼 이어지는 첫 번째 줄입니다.", 90, top, 900, top + 34),
                OcrTextLine("두 번째 줄도 비슷한 폭과 줄 길이를 유지합니다.", 94, top + 44, 896, top + 78),
                OcrTextLine("세 번째 줄에서도 읽기 흐름이 자연스럽게 이어집니다.", 92, top + 88, 888, top + 122)
            )
        )
    }
}
