package com.gamefrog.rubikscube

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gamefrog.rubikscube.ui.theme.RubiksCubeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repository = BestTimeRepository(applicationContext)
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                GameViewModel(repository) as T
        }
        setContent {
            RubiksCubeTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val gameViewModel: GameViewModel = viewModel(factory = factory)
                    CubeScreen(viewModel = gameViewModel)
                }
            }
        }
    }
}
