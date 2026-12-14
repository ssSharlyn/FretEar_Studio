package com.example

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.components.BottomStudioControlBar
import com.example.ui.components.RealisticFretboard
import com.example.ui.components.StatsSummaryDialog
import com.example.ui.components.TopStudioControlBar
import com.example.ui.theme.FretEarTheme
import com.example.ui.theme.StudioCharcoal
import com.example.viewmodel.FretEarViewModel

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configureImmersiveLandscapeWindow()

        setContent {
            FretEarTheme {
                FretEarStudioScreen()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
        }
    }

    private fun configureImmersiveLandscapeWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        hideSystemBars()
    }

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}

@Composable
fun FretEarStudioScreen(
    viewModel: FretEarViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // Respect display cutout (punch-hole / notch) and nav bar insets so 0-fret open string zone is never blocked
    val safeHorizontalInsets = WindowInsets.displayCutout.union(WindowInsets.navigationBars)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioCharcoal)
            .windowInsetsPadding(safeHorizontalInsets)
    ) {
        // 1. Compact Top Studio Control Bar (<= 44dp)
        TopStudioControlBar(
            state = uiState,
            onSelectMode = viewModel::selectMode,
            onSelectPosition = viewModel::selectPosition,
            onToggleScaleMode = viewModel::toggleScaleMode,
            onCycleLabelMode = viewModel::cycleLabelMode,
            onToggleHeatmap = viewModel::toggleHeatmap,
            onOpenStats = { viewModel.setStatsDialogVisible(true) }
        )

        // 2. Center Full-Width Realistic Rosewood Interactive Fretboard (0..15 frets, 6 strings)
        RealisticFretboard(
            state = uiState.toVisualState(),
            onFretPressed = viewModel::onFretPressed,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )

        // 3. Compact Dynamic Bottom Control / Answer Bar (<= 56dp)
        BottomStudioControlBar(
            state = uiState,
            onSelectPosition = viewModel::selectPosition,
            onSelectChord = viewModel::selectChordOverlay,
            onToggleScalePlay = viewModel::toggleScaleAutoPlay,
            onCycleBpm = viewModel::cycleBpm,
            onSubmitNoteId = viewModel::submitNoteIdAnswer,
            onNextQuestion = viewModel::requestNextQuestionNow,
            onToggleFindScope = viewModel::toggleFindScope,
            onToggleEarRef = viewModel::toggleEarReferenceMode,
            onToggleEarOctave = viewModel::toggleEarExactOctave,
            onReplayReference = viewModel::replayEarReference,
            onReplayTarget = viewModel::replayTargetNote
        )
    }

    if (uiState.showStatsDialog) {
        StatsSummaryDialog(
            state = uiState,
            onDismiss = { viewModel.setStatsDialogVisible(false) },
            onResetStats = viewModel::resetAllStats
        )
    }
}
