package br.com.cryp.core.session

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import br.com.cryp.core.domain.port.SecureClipboardPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Gerenciador de clipboard no escopo do Application (RN-14 / CRITIC-7 Achado #6).
 * Sobrevive ao encerramento da Activity quando o usuario alterna para outro app para colar,
 * garantindo sobrescrita + `clearPrimaryClip()` apos 15 segundos.
 */
class ClipboardAutoClearManager(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : SecureClipboardPort {

    private val clipboardManager: ClipboardManager =
        context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private val _countdownSeconds = MutableStateFlow(0)
    val countdownSeconds: StateFlow<Int> = _countdownSeconds.asStateFlow()

    private var wipeJob: Job? = null

    override fun copySensitive(text: String, ttlSeconds: Int) {
        val clip = ClipData.newPlainText(SENSITIVE_CLIP_LABEL, text)
        clip.description.extras = PersistableBundle().apply {
            val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ClipDescription.EXTRA_IS_SENSITIVE
            } else {
                LEGACY_EXTRA_IS_SENSITIVE
            }
            putBoolean(key, true)
        }
        clipboardManager.setPrimaryClip(clip)

        wipeJob?.cancel()
        val safeTtl = ttlSeconds.coerceIn(5, 60)
        _countdownSeconds.value = safeTtl

        wipeJob = scope.launch {
            var remaining = safeTtl
            while (remaining > 0) {
                delay(1_000L)
                remaining--
                _countdownSeconds.value = remaining
            }
            performWipe()
        }
    }

    override fun clearImmediately() {
        wipeJob?.cancel()
        wipeJob = null
        _countdownSeconds.value = 0
        performWipe()
    }

    override fun remainingSeconds(): Int = _countdownSeconds.value

    private fun performWipe() {
        try {
            // Defesa em profundidade: sobrescreve por vazio + invoca clearPrimaryClip() (API 28+)
            clipboardManager.setPrimaryClip(ClipData.newPlainText("", ""))
            clipboardManager.clearPrimaryClip()
        } catch (_: Exception) {
            // Silencioso para jamais derrubar processo em background
        }
    }

    companion object {
        private const val SENSITIVE_CLIP_LABEL: String = "cryp_sensitive"
        private const val LEGACY_EXTRA_IS_SENSITIVE: String = "android.content.extra.IS_SENSITIVE"
    }
}
