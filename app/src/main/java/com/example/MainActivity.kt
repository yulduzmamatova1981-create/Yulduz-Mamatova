package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.ui.AiFolderScreen
import com.example.ui.MainViewModel
import com.example.ui.theme.AiFolderTheme
import com.example.widget.AiFolderWidgetProvider

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var openPickerOnLaunch by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        openPickerOnLaunch = intent?.getBooleanExtra(AiFolderWidgetProvider.EXTRA_OPEN_PICKER, false) == true

        setContent {
            AiFolderTheme {
                AiFolderScreen(
                    viewModel = viewModel,
                    initialOpenPicker = openPickerOnLaunch
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(AiFolderWidgetProvider.EXTRA_OPEN_PICKER, false)) {
            openPickerOnLaunch = true
        }
    }
}
