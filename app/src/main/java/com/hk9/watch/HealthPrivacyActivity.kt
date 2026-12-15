package com.hk9.watch

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier

/** Opened from Health Connect's permission screen: says what the app does with health data. */
class HealthPrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
                    Column {
                        PageTitle("Your health data", onBack = { finish() })
                        Section {
                            Text("HK9 Watch copies your steps, heart rate, blood oxygen, blood pressure and sleep from the watch to Health Connect, only if you turn it on.")
                            Text("It does not read other apps' health data, and it does not send your health data to the internet, unless you send a log or test result yourself. Other apps can see the copied data only if you allow them in Health Connect.")
                            Text("You can stop at any time: Settings → Data → Share with Health Connect.")
                        }
                    }
                }
            }
        }
    }
}
