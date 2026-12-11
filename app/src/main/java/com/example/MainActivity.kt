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
    private var pickerLaunchRequest by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (intent?.getBooleanExtra(AiFolderWidgetProvider.EXTRA_OPEN_PICKER, false) == true) {
            pickerLaunchRequest = 1
        }

        setContent {
            AiFolderTheme {
                AiFolderScreen(
                    viewModel = viewModel,
                    pickerLaunchRequest = pickerLaunchRequest
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(AiFolderWidgetProvider.EXTRA_OPEN_PICKER, false)) {
            pickerLaunchRequest += 1
        }
    }
}
