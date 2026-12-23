package com.houseconsole.wear

import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.wear.input.RemoteInputIntentHelper
import com.houseconsole.wear.ui.WearHouseRoot
import com.houseconsole.wear.ui.WearHouseTheme

class WearMainActivity : ComponentActivity() {
    private val initialRoute = mutableStateOf<String?>(null)
    private var pendingVoiceCallback: ((String) -> Unit)? = null
    private var pendingTextCallback: ((String) -> Unit)? = null

    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        val cb = pendingVoiceCallback
        pendingVoiceCallback = null
        if (!spoken.isNullOrBlank()) cb?.invoke(spoken)
    }

    private val remoteInputLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val bundle = res.data?.let { RemoteInput.getResultsFromIntent(it) }
        val text = bundle?.getCharSequence(REMOTE_INPUT_KEY)?.toString()?.trim()
        val cb = pendingTextCallback
        pendingTextCallback = null
        if (!text.isNullOrBlank()) cb?.invoke(text)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initialRoute.value = intent?.getStringExtra(EXTRA_ROUTE)
        val app = applicationContext.wearApp
        if (app.store.hasCredentials() && app.store.currentConfig.hasHaUrl) {
            app.ha.start()
        }
        setContent {
            WearHouseTheme {
                WearHouseRoot(
                    app = app,
                    initialRoute = initialRoute.value,
                    onConsumeInitialRoute = { initialRoute.value = null },
                    onLaunchVoiceInput = { prompt, onResult -> launchVoiceInput(prompt, onResult) },
                    onLaunchTextInput = { prompt, initial, onResult -> launchTextInput(prompt, initial, onResult) },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_ROUTE)?.let { initialRoute.value = it }
    }

    private fun launchVoiceInput(prompt: String, onResult: (String) -> Unit) {
        pendingVoiceCallback = onResult
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
        }
        runCatching { voiceLauncher.launch(intent) }.onFailure { pendingVoiceCallback = null }
    }

    private fun launchTextInput(prompt: String, initial: String, onResult: (String) -> Unit) {
        pendingTextCallback = onResult
        val input = RemoteInput.Builder(REMOTE_INPUT_KEY)
            .setLabel(prompt)
            .setAllowFreeFormInput(true)
            .build()
        val intent = RemoteInputIntentHelper.createActionRemoteInputIntent().apply {
            RemoteInputIntentHelper.putRemoteInputsExtra(this, listOf(input))
            RemoteInputIntentHelper.putTitleExtra(this, prompt)
        }
        runCatching { remoteInputLauncher.launch(intent) }.onFailure { pendingTextCallback = null }
    }

    companion object {
        const val EXTRA_ROUTE = "wear_route"
        private const val REMOTE_INPUT_KEY = "wear_text_input"
    }
}
