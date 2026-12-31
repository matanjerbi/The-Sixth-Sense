package com.matan.sixthsense

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.matan.sixthsense.ui.*

class MainActivity : ComponentActivity() {
    lateinit var sensors: Sensors
    private val mode = mutableIntStateOf(0)
    val resumed = mutableIntStateOf(0)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sensors = Sensors(this)
        mode.intValue = (b?.getInt("mode") ?: intent.getIntExtra("mode", 0)).coerceIn(0, 4)
        setContent { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { App() } }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.hasExtra("mode")) mode.intValue = i.getIntExtra("mode", 0).coerceIn(0, 4)
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("mode", mode.intValue) }
    override fun onResume() { super.onResume(); sensors.start(); resumed.intValue++ }
    override fun onPause() { sensors.stop(); super.onPause() }

    private fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    @Composable
    private fun App() {
        val m = Sense.values()[mode.intValue]
        var asked by remember { mutableStateOf(setOf<Sense>()) }
        var tick by remember { mutableIntStateOf(0) }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
        val need = remember(m) {
            when (m) {
                Sense.SOUND -> listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                Sense.WIFI, Sense.SKY -> listOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                else -> listOf(Manifest.permission.CAMERA)
            }
        }
        val missing = remember(m, tick, resumed.intValue) { need.filter { !has(it) && it != Manifest.permission.ACCESS_COARSE_LOCATION } }
        // The sky can also work from the last known place
        val blocked = missing.any { it != Manifest.permission.ACCESS_FINE_LOCATION || m == Sense.WIFI }
        LaunchedEffect(m) { if (missing.isNotEmpty() && m !in asked) { asked = asked + m; ask.launch(need.toTypedArray()) } }
        Box(Modifier.fillMaxSize().background(Ink)) {
            if (blocked) Blocked(m, missing) {
                val again = missing.any { shouldShowRequestPermissionRationale(it) }
                if (again) ask.launch(need.toTypedArray())
                else startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            } else key(m) {
                when (m) {
                    Sense.MOTION -> MotionScreen(this@MainActivity)
                    Sense.MAGNET -> MagnetScreen(this@MainActivity)
                    Sense.WIFI -> WifiScreen(this@MainActivity)
                    Sense.SOUND -> SoundScreen(this@MainActivity)
                    Sense.SKY -> SkyScreen(this@MainActivity)
                }
            }
            Dial(m, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 8.dp)) { mode.intValue = it.ordinal }
        }
    }
}
