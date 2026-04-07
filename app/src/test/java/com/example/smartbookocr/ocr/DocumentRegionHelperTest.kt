package com.example.smartbookocr.ocr

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentRegionHelperTest {

    @Test
    fun `warns strongly when multiple lines touch the bottom edge`() {
        val blocks = listOf(
            OcrTextBlock(
                lines = listOf(
                    OcrTextLine("본문의 마지막 줄이 아래쪽 끝에 가깝습니다.", 80, 900, 880, 972),
                    OcrTextLine("다음 줄도 거의 하단 끝에 붙어 있습니다.", 82, 976, 876, 996)
                )
            )
        )

        val warning = DocumentRegionHelper.detectIncompletePageWarningDebug(
            blocks = blocks,
            pageWidth = 1000,
            pageHeight = 1000
        )

        assertTrue(warning.triggered)
        assertEquals("strong", warning.severity)
        assertTrue(warning.rules.contains("ocr_bottom_text_edge_strong"))
        assertTrue(warning.retakeGuidance.any { it.contains("아래쪽") || it.contains("아래") })
    }

    @Test
    fun `warns for side cut off when text hits left and right edges`() {
        val blocks = listOf(
            OcrTextBlock(
                lines = listOf(
                    OcrTextLine("왼쪽 가장자리에 가까운 줄입니다.", 6, 300, 420, 340),
                    OcrTextLine("오른쪽 가장자리에 가까운 줄입니다.", 620, 360, 996, 400)
                )
            )
        )

        val warning = DocumentRegionHelper.detectIncompletePageWarningDebug(
            blocks = blocks,
            pageWidth = 1000,
            pageHeight = 1400
        )

        assertTrue(warning.triggered)
        assertEquals("mild", warning.severity)
        assertTrue(warning.rules.contains("ocr_side_text_edge"))
        assertTrue(warning.retakeGuidance.any { it.contains("좌우") })
    }

    @Test
    fun `does not warn for safely centered body text`() {
        val blocks = listOf(
            OcrTextBlock(
                lines = listOf(
                    OcrTextLine("페이지 중앙에 놓인 첫 번째 본문 줄입니다.", 120, 240, 860, 280),
                    OcrTextLine("두 번째 줄도 가장자리에서 충분히 떨어져 있습니다.", 124, 288, 856, 328)
                )
            )
        )

        val warning = DocumentRegionHelper.detectIncompletePageWarning(
            blocks = blocks,
            pageWidth = 1000,
            pageHeight = 1400
        )

        assertNull(warning)
    }

    @Test
    fun `combined crop prefers conservative union when density and edge crops agree`() {
        val densityRect = Rect(120, 90, 880, 1320)
        val edgeRect = Rect(140, 110, 860, 1300)

        val combined = DocumentRegionHelper.combineCropCandidates(
            densityCropRect = densityRect,
            edgeCropRect = edgeRect,
            imageWidth = 1000,
            imageHeight = 1400
        )

        assertRectEquals(expected = Rect(120, 90, 880, 1320), actual = combined)
    }

    @Test
    fun `combined crop can use edge based crop when it is clearly safer`() {
        val densityRect = Rect(220, 160, 760, 1180)
        val edgeRect = Rect(120, 100, 900, 1320)

        val combined = DocumentRegionHelper.combineCropCandidates(
            densityCropRect = densityRect,
            edgeCropRect = edgeRect,
            imageWidth = 1000,
            imageHeight = 1400
        )

        assertRectEquals(expected = Rect(120, 100, 900, 1320), actual = combined)
    }

    @Test
    fun `mild corner risk combines bottom and side rules`() {
        val blocks = listOf(
            OcrTextBlock(
                lines = listOf(
                    OcrTextLine("하단과 오른쪽 가장자리에 동시에 가까운 줄입니다.", 700, 960, 995, 998)
                )
            )
        )

        val warning = DocumentRegionHelper.detectIncompletePageWarningDebug(
            blocks = blocks,
            pageWidth = 1000,
            pageHeight = 1000
        )

        assertTrue(warning.triggered)
        assertTrue(warning.rules.contains("ocr_bottom_text_edge_mild"))
        assertTrue(warning.rules.contains("ocr_corner_cut_off_risk"))
        assertFalse(warning.retakeGuidance.isEmpty())
    }

    private fun assertRectEquals(expected: Rect, actual: Rect?) {
        requireNotNull(actual)
        assertEquals(expected.left, actual.left)
        assertEquals(expected.top, actual.top)
        assertEquals(expected.right, actual.right)
        assertEquals(expected.bottom, actual.bottom)
    }
}
