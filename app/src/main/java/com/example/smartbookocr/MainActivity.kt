package com.example.smartbookocr

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.example.smartbookocr.ui.screen.OcrAppScreen
import com.example.smartbookocr.ui.theme.SmartBookOCRTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SmartBookOCRTheme {
                OcrAppScreen()
            }
        }
    }
}
