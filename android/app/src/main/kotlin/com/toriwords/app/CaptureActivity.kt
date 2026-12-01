package com.toriwords.app

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.toriwords.designsystem.ToriTheme

/**
 * Text selection (`PROCESS_TEXT`) and Share (`SEND text/plain`) capture: a sheet over the source app, in the app
 * process. It never returns replaced text; Save and dismiss finish back to the source app.
 */
class CaptureActivity : AppCompatActivity() {
    private val app get() = application as ToriApp

    private val vm: CaptureViewModel by viewModels {
        viewModelFactory {
            initializer {
                CaptureViewModel(
                    app.store,
                    request(intent),
                    createSavedStateHandle(),
                    app.dictionary,
                    app.translator,
                    app.captureSticky,
                    ready = { app.ready.await() },
                    fillPending = app.enrichmentTriggers::fillPending,
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)
        setContent {
            ToriTheme {
                CompositionLocalProvider(LocalTagChoices provides app.tagChoices.collectAsStateWithLifecycle().value) {
                    CaptureSheet(vm, vm.ui.collectAsStateWithLifecycle().value, onClose = ::finish)
                }
            }
        }
    }

    private fun request(intent: Intent): CaptureRequest {
        val app = sourceApp(callingPackage, referrer, packageName, ::label)
        return if (intent.action == Intent.ACTION_PROCESS_TEXT) {
            CaptureRequest("text_selection", intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty(), app = app)
        } else {
            val split = SendSplit.of(
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
                intent.getStringExtra(Intent.EXTRA_SUBJECT),
                intent.getCharSequenceExtra(Intent.EXTRA_TITLE)?.toString(),
            )
            CaptureRequest("shared", split.text, split.url, split.title, app)
        }
    }

    private fun label(pkg: String): String? = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
}
