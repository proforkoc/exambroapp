package com.example

import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.ui.entry.ExamEntryScreen
import com.example.ui.entry.ExamEntryViewModel
import com.example.ui.exam.ExamActivity
import com.example.ui.theme.ExambroProTheme

class MainActivity : ComponentActivity() {

    private val entryViewModel: ExamEntryViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        setContent {
            ExambroProTheme {
                ExamEntryScreen(
                    viewModel = entryViewModel,
                    onEnterExamRoom = { verifiedSession ->
                        val intent = ExamActivity.createIntent(this, verifiedSession)
                        startActivity(intent)
                    }
                )
            }
        }
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        entryViewModel.refreshIntegrity(this)
    }
}
