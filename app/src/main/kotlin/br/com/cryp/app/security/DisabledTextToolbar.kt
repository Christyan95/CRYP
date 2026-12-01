package br.com.cryp.app.security

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus

/**
 * TextToolbar no-op que bloqueia integralmente o menu de contexto do sistema Android
 * ("Copiar", "Colar", "Traduzir", "Pesquisar na Web") em todo o app (RN-14).
 */
object DisabledTextToolbar : TextToolbar {
    override val status: TextToolbarStatus = TextToolbarStatus.Hidden

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
    ) {
        // Intencionalmente bloqueado (RN-14)
    }

    override fun hide() = Unit
}
