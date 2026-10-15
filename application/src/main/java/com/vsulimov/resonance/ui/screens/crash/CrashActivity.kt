package com.vsulimov.resonance.ui.screens.crash

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.vsulimov.resonance.MainActivity
import com.vsulimov.resonance.ui.theme.ResonanceTheme

/**
 * Isolated activity displayed when an uncaught exception crashes the application.
 * Shows formatted error details and options to copy the crash log, restart, or exit.
 */
class CrashActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val crashLog = intent?.getStringExtra(EXTRA_CRASH_LOG).orEmpty()
        var isActionHandled = false

        setContent {
            ResonanceTheme {
                CrashScreen(
                    crashLog = crashLog,
                    onRestartClick = {
                        if (isActionHandled || isFinishing || isDestroyed) {
                            return@CrashScreen
                        }
                        isActionHandled = true
                        val restartIntent = Intent(this@CrashActivity, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        }
                        startActivity(restartIntent)
                        finishAndRemoveTask()
                    },
                    onCloseClick = {
                        if (isActionHandled || isFinishing || isDestroyed) {
                            return@CrashScreen
                        }
                        isActionHandled = true
                        finishAndRemoveTask()
                    }
                )
            }
        }
    }

    companion object {
        /** Intent extra key containing the formatted crash log string. */
        const val EXTRA_CRASH_LOG = "extra_crash_log"
    }
}
