
package com.wildguard.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.wildguard.app.ui.navigation.WildGuardNavigation
import com.wildguard.app.ui.theme.WildGuardTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setWildGuardContent {

            var darkTheme by rememberSaveable {
                mutableStateOf(true)
            }

            SideEffect {
                val barStyle = if (darkTheme) {
                    SystemBarStyle.dark(
                        android.graphics.Color.TRANSPARENT
                    )
                } else {
                    SystemBarStyle.light(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    )
                }

                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle
                )
            }

            WildGuardTheme(
                darkTheme = darkTheme
            ) {
                WildGuardNavigation(
                    darkTheme = darkTheme,
                    onThemeChange = {
                        darkTheme = it
                    }
                )
            }
        }
    }
}

// Batch 3: leave the existing app theme and navigation in the original content lambda.
private fun androidx.activity.ComponentActivity.setWildGuardContent(
    content: @androidx.compose.runtime.Composable () -> Unit
) {
    setContent {
        com.wildguard.app.account.AccountHost(content)
    }
}
