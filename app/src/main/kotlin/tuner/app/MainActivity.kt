package tuner.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        volumeControlStream = AudioManager.STREAM_MUSIC // the volume keys are for the notes it plays
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // both hands are on the lever
        fun allowed() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        setContent {
            var allowed by remember { mutableStateOf(allowed()) }
            var refused by remember { mutableStateOf(false) }
            val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; refused = !it }
            val state by model.state.collectAsStateWithLifecycle()
            val listens = state.place.listens && !state.quiet
            // away from the screen the phone falls silent
            LifecycleResumeEffect(Unit) { onPauseOrDispose { model.playTone(null) } }
            LifecycleResumeEffect(allowed, listens) {
                allowed = allowed() // may have changed in the phone's settings
                if (allowed && listens) model.listen()
                onPauseOrDispose { model.stopListening() }
            }
            BackHandler(state.place != Place.MENU) { model.back() }
            TunerTheme {
                if (state.place.listens && !allowed) MicrophoneNeeded(refused) {
                    // after a second refusal Android no longer asks: only its settings page helps then
                    if (refused && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO))
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                    else ask.launch(Manifest.permission.RECORD_AUDIO)
                } else App(state, model)
            }
        }
    }
}
