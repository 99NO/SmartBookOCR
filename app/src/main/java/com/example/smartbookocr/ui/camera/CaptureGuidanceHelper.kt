package com.example.smartbookocr.ui.camera

data class CaptureGuidanceState(
    val title: String,
    val hints: List<String>
)

object CaptureGuidanceHelper {

    fun defaultGuidance(): CaptureGuidanceState {
        return CaptureGuidanceState(
            title = "문서를 프레임 안에 맞춘 뒤 촬영하세요.",
            hints = listOf(
                "페이지 네 변이 화면 안에 들어오도록 맞춰 보세요.",
                "아래쪽과 좌우 여백을 조금 남기면 잘림 경고를 줄일 수 있습니다."
            )
        )
    }
}
