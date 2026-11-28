package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.app.flasher.ui.FlasherViewModel
import com.app.flasher.ui.MainScreen
import com.example.ui.theme.FordMazdaFlasherTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FordMazdaFlasherTheme(darkTheme = true) {
                val flasherViewModel: FlasherViewModel = viewModel()
                MainScreen(viewModel = flasherViewModel)
            }
        }
    }
}
