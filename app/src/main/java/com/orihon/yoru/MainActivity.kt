package com.orihon.yoru

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.orihon.yoru.ui.YoruApp
import com.orihon.yoru.ui.YoruTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime

class MainActivity : ComponentActivity() {
    private var motionEnabled by mutableStateOf(false)
    private var currentDate by mutableStateOf(LocalDate.now())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        window.decorView.setBackgroundColor(Color.rgb(13, 16, 24))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        val repository = (application as YoruApplication).repository
        setContent {
            YoruTheme { YoruApp(repository, motionEnabled, currentDate) }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // A foreground date can change without a new repository state.
                // Restart the clock after system changes instead of waiting for
                // the previous timezone's midnight or a future Activity resume.
                callbackFlow<Unit> {
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context?, intent: Intent?) {
                            trySend(Unit)
                        }
                    }
                    val filter = IntentFilter().apply {
                        addAction(Intent.ACTION_DATE_CHANGED)
                        addAction(Intent.ACTION_TIME_CHANGED)
                        addAction(Intent.ACTION_TIMEZONE_CHANGED)
                    }
                    ContextCompat.registerReceiver(
                        this@MainActivity, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED,
                    )
                    trySend(Unit)
                    awaitClose { unregisterReceiver(receiver) }
                }.conflate().collectLatest {
                    while (currentCoroutineContext().isActive) {
                        currentDate = LocalDate.now()
                        repository.refresh()
                        val now = ZonedDateTime.now()
                        val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
                        delay(Duration.between(now, midnight).toMillis().coerceAtLeast(100L))
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        motionEnabled = ValueAnimator.areAnimatorsEnabled()
        currentDate = LocalDate.now()
        lifecycleScope.launch { (application as YoruApplication).repository.refresh() }
    }
}
