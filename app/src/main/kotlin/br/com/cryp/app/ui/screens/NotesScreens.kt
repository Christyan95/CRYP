package br.com.cryp.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.cryp.app.ui.components.ChromeHairlineDivider
import br.com.cryp.app.ui.components.ChromeIconButton
import br.com.cryp.app.ui.components.ChromePrimaryButton
import br.com.cryp.app.ui.components.ClipboardProgressBanner
import br.com.cryp.app.ui.components.CrypChromeEmblem
import br.com.cryp.app.ui.components.CrypErrorStrip
import br.com.cryp.app.ui.components.CrypIcons
import br.com.cryp.app.ui.components.ObsidianActionButton
import br.com.cryp.app.ui.theme.CrypTokens
import br.com.cryp.core.domain.model.NoteListItem
import br.com.cryp.core.domain.model.VaultPreferences
import br.com.cryp.core.domain.model.VaultScreenState
import br.com.cryp.core.keyboard.SecureKeyboardSink
import br.com.cryp.core.keyboard.SecureKeyboardView
import br.com.cryp.core.session.VaultSessionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Lista Protegida (RN-15): exibe EXCLUSIVAMENTE titulos e metadado temporal discreto
 * (zero preview de conteudo), com busca via teclado proprio e CTA cromado na zona do polegar.
 */
@Composable
fun NotesListScreen(
    state: VaultScreenState.UnlockedList,
    clipboardCountdown: Int,
    controller: VaultSessionController,
    actionScope: CoroutineScope,
) {
    var searchKeyboardOpen by remember { mutableStateOf(false) }
    var searchCursor by remember { mutableIntStateOf(state.searchQuery.length) }

    BackHandler(enabled = searchKeyboardOpen || state.searchQuery.isNotEmpty()) {
        if (searchKeyboardOpen) {
            searchKeyboardOpen = false
        } else {
            searchCursor = 0
            actionScope.launch { controller.updateSearchQuery("") }
        }
    }

    val searchSink = remember(state.searchQuery, searchCursor) {
        object : SecureKeyboardSink {
            override fun onChar(ch: Char) {
                val pos = searchCursor.coerceIn(0, state.searchQuery.length)
                val next = state.searchQuery.substring(0, pos) + ch + state.searchQuery.substring(pos)
                searchCursor = pos + 1
                actionScope.launch { controller.updateSearchQuery(next) }
            }

            override fun onBackspace() {
                val pos = searchCursor.coerceIn(0, state.searchQuery.length)
                if (pos > 0) {
                    val next = state.searchQuery.removeRange(pos - 1, pos)
                    searchCursor = pos - 1
                    actionScope.launch { controller.updateSearchQuery(next) }
                }
            }

            override fun onNewLine() {
                searchKeyboardOpen = false
            }

            override fun onCursorLeft() {
                if (searchCursor > 0) searchCursor--
            }

            override fun onCursorRight() {
                if (searchCursor < state.searchQuery.length) searchCursor++
            }

            override fun onSubmit() {
                searchKeyboardOpen = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // TopBar Arquitetural
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CrypTokens.ObsidianVoid)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CrypChromeEmblem(size = 30.dp)
                Column {
                    Text(
                        text = "CRYP",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        letterSpacing = 2.6.sp,
                        color = CrypTokens.ChromeSpecular,
                    )
                    Text(
                        text = "${state.items.size.toString().padStart(2, '0')} REGISTROS",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        letterSpacing = 1.0.sp,
                        color = CrypTokens.TextTitanium,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ChromeIconButton(
                    icon = CrypIcons.Settings,
                    contentDescription = "Configuracoes",
                    onClick = {
                        searchKeyboardOpen = false
                        actionScope.launch { controller.openSettings() }
                    },
                )
                ChromeIconButton(
                    icon = CrypIcons.Key,
                    contentDescription = "Trocar Senha",
                    onClick = {
                        searchKeyboardOpen = false
                        actionScope.launch { controller.openRekeyScreen() }
                    },
                )
                ChromeIconButton(
                    icon = CrypIcons.Lock,
                    contentDescription = "Trancar Cofre",
                    highlighted = true,
                    tint = CrypTokens.ChromeSpecular,
                    onClick = {
                        searchKeyboardOpen = false
                        actionScope.launch { controller.lockNow() }
                    },
                )
            }
        }

        ChromeHairlineDivider(metallic = true)

        if (clipboardCountdown > 0) {
            ClipboardProgressBanner(
                secondsRemaining = clipboardCountdown,
                onClearNow = { controller.clearClipboardNow() },
            )
        }

        // Barra de busca acionada exclusivamente pelo teclado proprio (RN-10 / RN-16)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .height(44.dp)
                .clip(CrypTokens.SharpShape)
                .background(CrypTokens.CarbonSurface)
                .then(
                    if (searchKeyboardOpen) {
                        Modifier.border(1.dp, CrypTokens.ChromeBorderBrush, CrypTokens.SharpShape)
                    } else {
                        Modifier.border(1.dp, CrypTokens.HairlineMuted, CrypTokens.SharpShape)
                    },
                )
                .clickable { searchKeyboardOpen = !searchKeyboardOpen }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = CrypIcons.Search,
                contentDescription = null,
                tint = if (searchKeyboardOpen) CrypTokens.ChromeSpecular else CrypTokens.TextMuted,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = if (state.searchQuery.isEmpty() && !searchKeyboardOpen) {
                    "Buscar por titulo ou conteudo..."
                } else {
                    renderWithCursor(state.searchQuery, searchCursor, searchKeyboardOpen)
                },
                modifier = Modifier.weight(1f),
                fontSize = 13.sp,
                color = if (state.searchQuery.isEmpty() && !searchKeyboardOpen) {
                    CrypTokens.TextMuted
                } else {
                    CrypTokens.TextPlatinum
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.searchQuery.isNotEmpty()) {
                Icon(
                    imageVector = CrypIcons.Close,
                    contentDescription = "Limpar busca",
                    tint = CrypTokens.TextTitanium,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable {
                            searchCursor = 0
                            actionScope.launch { controller.updateSearchQuery("") }
                        },
                )
            }
        }

        // Lista de titulos ou Empty State
        if (state.items.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CrypChromeEmblem(size = 48.dp)
                    Text(
                        text = if (state.searchQuery.isEmpty()) "Nenhuma nota" else "Sem resultados",
                        fontSize = 14.sp,
                        color = CrypTokens.TextTitanium,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.items, key = { it.id }) { item ->
                    ChromeNoteCard(
                        item = item,
                        onClick = {
                            searchKeyboardOpen = false
                            actionScope.launch { controller.openNoteReadOnly(item.id) }
                        },
                    )
                }
                item { Spacer(modifier = Modifier.height(8.dp)) }
            }
        }

        if (!searchKeyboardOpen) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CrypTokens.ObsidianVoid)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                ChromePrimaryButton(
                    text = "Nova Nota",
                    icon = CrypIcons.Plus,
                    onClick = { actionScope.launch { controller.startNewNote() } },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            SecureKeyboardView(
                sink = searchSink,
                allowNewLine = false,
                submitLabel = "OK",
            )
        }
    }
}

@Composable
private fun ChromeNoteCard(
    item: NoteListItem,
    onClick: () -> Unit,
) {
    val formattedDate = remember(item.updatedAtEpochMs) { formatCompactTimestamp(item.updatedAtEpochMs) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(CrypTokens.SharpShape)
            .background(CrypTokens.CarbonSurface)
            .border(
                width = 1.dp,
                color = if (item.pinned) CrypTokens.HairlineStrong else CrypTokens.HairlineMuted,
                shape = CrypTokens.SharpShape,
            )
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Filete lateral cromado vertical para notas fixadas
        Box(
            modifier = Modifier
                .width(if (item.pinned) 3.dp else 2.dp)
                .fillMaxHeight()
                .background(
                    brush = if (item.pinned) CrypTokens.ChromePinAccentBrush else CrypTokens.ChromeSubtleSurfaceBrush,
                ),
        )

        Row(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (item.pinned) {
                        Icon(
                            imageVector = CrypIcons.Pin,
                            contentDescription = "Fixada",
                            tint = CrypTokens.ChromeSpecular,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    Text(
                        text = item.title,
                        fontWeight = if (item.pinned) FontWeight.SemiBold else FontWeight.Medium,
                        fontSize = 15.sp,
                        color = CrypTokens.TextPlatinum,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = formattedDate,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    letterSpacing = 0.6.sp,
                    color = CrypTokens.TextMuted,
                )
            }

            Icon(
                imageVector = CrypIcons.ChevronRight,
                contentDescription = null,
                tint = CrypTokens.TextMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * Leitura Isolada (RN-15 / RN-14 / RN-16): teclado recolhido, painel monoespacado de alto contraste,
 * icone de copia discreto por linha e barra de acoes inferior ergonomica para uso com 1 mao.
 */
@Composable
fun ReadOnlyNoteScreen(
    state: VaultScreenState.ViewingNote,
    preferences: VaultPreferences,
    clipboardCountdown: Int,
    controller: VaultSessionController,
    actionScope: CoroutineScope,
) {
    var deleteStep by remember { mutableIntStateOf(0) }
    val formattedDate = remember(state.note.updatedAtEpochMs) { formatCompactTimestamp(state.note.updatedAtEpochMs) }

    BackHandler {
        if (deleteStep > 0) {
            deleteStep = 0
        } else {
            actionScope.launch { controller.backToList() }
        }
    }

    if (deleteStep > 0) {
        AlertDialog(
            onDismissRequest = { deleteStep = 0 },
            containerColor = CrypTokens.GunmetalSurface,
            shape = CrypTokens.PanelShape,
            title = {
                Text(
                    text = if (deleteStep == 1) "EXCLUIR NOTA?" else "CONFIRMACAO DEFINITIVA",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    letterSpacing = 1.0.sp,
                    color = CrypTokens.CrimsonDanger,
                )
            },
            text = {
                Text(
                    text = if (deleteStep == 1) {
                        "Deseja excluir '${state.note.title}'? Nao existe lixeira persistente no CRYP."
                    } else {
                        "Os bytes desta nota serao sobrescritos imediatamente em vault.bin. Confirmar exclusao irreversivel?"
                    },
                    color = CrypTokens.TextTitanium,
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                ObsidianActionButton(
                    text = if (deleteStep == 1) "Continuar" else "Excluir",
                    danger = true,
                    onClick = {
                        if (deleteStep == 1) {
                            deleteStep = 2
                        } else {
                            deleteStep = 0
                            actionScope.launch { controller.deleteNoteConfirmed(state.note.id) }
                        }
                    },
                )
            },
            dismissButton = {
                ObsidianActionButton(
                    text = "Cancelar",
                    onClick = { deleteStep = 0 },
                )
            },
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // TopBar Leitura
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ChromeIconButton(
                    icon = CrypIcons.Back,
                    contentDescription = "Voltar",
                    onClick = { actionScope.launch { controller.backToList() } },
                )
                Column {
                    Text(
                        text = "MODO LEITURA",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        letterSpacing = 1.2.sp,
                        color = CrypTokens.TextTitanium,
                    )
                    Text(
                        text = formattedDate,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = CrypTokens.TextMuted,
                    )
                }
            }

            ChromeIconButton(
                icon = CrypIcons.Lock,
                contentDescription = "Trancar Cofre",
                highlighted = true,
                onClick = { actionScope.launch { controller.lockNow() } },
            )
        }

        ChromeHairlineDivider(metallic = true)

        if (clipboardCountdown > 0) {
            ClipboardProgressBanner(
                secondsRemaining = clipboardCountdown,
                onClearNow = { controller.clearClipboardNow() },
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.note.pinned) {
                    Icon(
                        imageVector = CrypIcons.Pin,
                        contentDescription = null,
                        tint = CrypTokens.ChromeSpecular,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = state.note.title,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CrypTokens.ChromeSpecular,
                )
            }

            // Painel de conteudo monoespacado linha-a-linha sem selecao padrao Android (RN-14)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CrypTokens.SharpShape)
                    .background(CrypTokens.CarbonSurface)
                    .border(1.dp, CrypTokens.HairlineMuted, CrypTokens.SharpShape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val lines = remember(state.note.content) { state.note.content.split('\n') }
                lines.forEach { line ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = line.ifEmpty { " " },
                            modifier = Modifier.weight(1f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 14.sp,
                            lineHeight = 21.sp,
                            color = CrypTokens.TextPlatinum,
                        )
                        if (preferences.clipboardCopyEnabled && line.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .size(30.dp)
                                    .clip(CrypTokens.SharpShape)
                                    .background(CrypTokens.GunmetalSurface)
                                    .border(1.dp, CrypTokens.HairlineMuted, CrypTokens.SharpShape)
                                    .clickable { controller.copySensitiveSnippet(line) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = CrypIcons.Copy,
                                    contentDescription = "Copiar linha",
                                    tint = CrypTokens.ChromeMid,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Barra inferior ergonomica (alcance facil com 1 mao)
        ChromeHairlineDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CrypTokens.ObsidianVoid)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ObsidianActionButton(
                text = if (state.note.pinned) "Desafixar" else "Fixar",
                icon = CrypIcons.Pin,
                accentBorder = state.note.pinned,
                modifier = Modifier.weight(1f),
                onClick = { actionScope.launch { controller.togglePin(state.note.id) } },
            )
            ChromePrimaryButton(
                text = "Editar",
                icon = CrypIcons.Edit,
                modifier = Modifier.weight(1.15f),
                onClick = { actionScope.launch { controller.startEditCurrentNote() } },
            )
            ObsidianActionButton(
                text = "Excluir",
                icon = CrypIcons.Trash,
                danger = true,
                modifier = Modifier.weight(1f),
                onClick = { deleteStep = 1 },
            )
        }
    }
}

/**
 * Editor de Nota com teclado proprio (RN-10 / RN-11), indicador de alteracoes nao salvas,
 * toggle de pin e confirmacao ao descartar rascunho sujo.
 */
@Composable
fun EditNoteScreen(
    state: VaultScreenState.EditingNote,
    controller: VaultSessionController,
    actionScope: CoroutineScope,
) {
    var activeField by remember { mutableIntStateOf(0) }
    var titleCursor by remember(state.noteId) { mutableIntStateOf(state.title.length) }
    var contentCursor by remember(state.noteId) { mutableIntStateOf(state.content.length) }
    var confirmDiscard by remember { mutableStateOf(false) }

    BackHandler {
        when {
            confirmDiscard -> confirmDiscard = false
            state.isDirty -> confirmDiscard = true
            else -> actionScope.launch { controller.backToList() }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            containerColor = CrypTokens.GunmetalSurface,
            shape = CrypTokens.PanelShape,
            title = {
                Text(
                    text = "DESCARTAR ALTERACOES?",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = CrypTokens.ChromeSpecular,
                )
            },
            text = {
                Text(
                    text = "Existem edicoes nao salvas neste rascunho. Deseja sair sem gravar em vault.bin?",
                    color = CrypTokens.TextTitanium,
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                ObsidianActionButton(
                    text = "Descartar",
                    danger = true,
                    onClick = {
                        confirmDiscard = false
                        actionScope.launch { controller.backToList() }
                    },
                )
            },
            dismissButton = {
                ChromePrimaryButton(
                    text = "Continuar",
                    onClick = { confirmDiscard = false },
                )
            },
        )
    }

    val sink = remember(state, activeField, titleCursor, contentCursor) {
        object : SecureKeyboardSink {
            override fun onChar(ch: Char) {
                if (activeField == 0) {
                    val pos = titleCursor.coerceIn(0, state.title.length)
                    val next = state.title.substring(0, pos) + ch + state.title.substring(pos)
                    titleCursor = pos + 1
                    actionScope.launch { controller.updateDraft(next, state.content, state.pinned) }
                } else {
                    val pos = contentCursor.coerceIn(0, state.content.length)
                    val next = state.content.substring(0, pos) + ch + state.content.substring(pos)
                    contentCursor = pos + 1
                    actionScope.launch { controller.updateDraft(state.title, next, state.pinned) }
                }
            }

            override fun onBackspace() {
                if (activeField == 0) {
                    val pos = titleCursor.coerceIn(0, state.title.length)
                    if (pos > 0) {
                        val next = state.title.removeRange(pos - 1, pos)
                        titleCursor = pos - 1
                        actionScope.launch { controller.updateDraft(next, state.content, state.pinned) }
                    }
                } else {
                    val pos = contentCursor.coerceIn(0, state.content.length)
                    if (pos > 0) {
                        val next = state.content.removeRange(pos - 1, pos)
                        contentCursor = pos - 1
                        actionScope.launch { controller.updateDraft(state.title, next, state.pinned) }
                    }
                }
            }

            override fun onNewLine() {
                if (activeField == 0) activeField = 1 else onChar('\n')
            }

            override fun onCursorLeft() {
                if (activeField == 0 && titleCursor > 0) titleCursor--
                else if (activeField == 1 && contentCursor > 0) contentCursor--
            }

            override fun onCursorRight() {
                if (activeField == 0 && titleCursor < state.title.length) titleCursor++
                else if (activeField == 1 && contentCursor < state.content.length) contentCursor++
            }

            override fun onSubmit() {
                actionScope.launch { controller.saveCurrentDraft() }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ChromeIconButton(
                    icon = CrypIcons.Back,
                    contentDescription = "Voltar",
                    onClick = {
                        if (state.isDirty) confirmDiscard = true
                        else actionScope.launch { controller.backToList() }
                    },
                )
                Column {
                    Text(
                        text = if (state.noteId == null) "NOVA NOTA" else "EDITAR NOTA",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        letterSpacing = 1.2.sp,
                        color = CrypTokens.ChromeSpecular,
                    )
                    Text(
                        text = if (state.isDirty) "ALTERACOES NAO SALVAS" else "SINCRONIZADO",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = if (state.isDirty) CrypTokens.AmberWarn else CrypTokens.TextMuted,
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChromeIconButton(
                    icon = CrypIcons.Pin,
                    contentDescription = "Fixar nota",
                    highlighted = state.pinned,
                    tint = if (state.pinned) CrypTokens.ChromeSpecular else CrypTokens.TextMuted,
                    onClick = {
                        actionScope.launch {
                            controller.updateDraft(state.title, state.content, !state.pinned)
                        }
                    },
                )
                ChromePrimaryButton(
                    text = "Salvar",
                    onClick = { actionScope.launch { controller.saveCurrentDraft() } },
                    modifier = Modifier.height(38.dp),
                )
            }
        }

        ChromeHairlineDivider(metallic = true)

        state.error?.let { err ->
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                CrypErrorStrip(message = formatVaultError(err))
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "01 // TITULO",
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                letterSpacing = 1.0.sp,
                color = if (activeField == 0) CrypTokens.ChromeBright else CrypTokens.TextMuted,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CrypTokens.SharpShape)
                    .background(CrypTokens.CarbonSurface)
                    .then(
                        if (activeField == 0) {
                            Modifier.border(1.dp, CrypTokens.ChromeBorderBrush, CrypTokens.SharpShape)
                        } else {
                            Modifier.border(1.dp, CrypTokens.HairlineMuted, CrypTokens.SharpShape)
                        },
                    )
                    .clickable { activeField = 0 }
                    .padding(12.dp),
            ) {
                Text(
                    text = renderWithCursor(state.title, titleCursor, activeField == 0),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    color = CrypTokens.TextPlatinum,
                )
            }

            Text(
                text = "02 // CONTEUDO (TEXTO PURO)",
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                letterSpacing = 1.0.sp,
                color = if (activeField == 1) CrypTokens.ChromeBright else CrypTokens.TextMuted,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CrypTokens.SharpShape)
                    .background(CrypTokens.CarbonSurface)
                    .then(
                        if (activeField == 1) {
                            Modifier.border(1.dp, CrypTokens.ChromeBorderBrush, CrypTokens.SharpShape)
                        } else {
                            Modifier.border(1.dp, CrypTokens.HairlineMuted, CrypTokens.SharpShape)
                        },
                    )
                    .clickable { activeField = 1 }
                    .padding(12.dp),
            ) {
                Text(
                    text = renderWithCursor(state.content, contentCursor, activeField == 1),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    color = CrypTokens.TextPlatinum,
                )
            }
        }

        SecureKeyboardView(
            sink = sink,
            allowNewLine = activeField == 1,
            submitLabel = "SALVAR",
        )
    }
}

private fun renderWithCursor(text: String, cursor: Int, showCursor: Boolean): String {
    if (!showCursor) return text.ifEmpty { " " }
    val safe = cursor.coerceIn(0, text.length)
    return text.substring(0, safe) + "│" + text.substring(safe)
}

private val COMPACT_TIMESTAMP_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd/MM/yyyy • HH:mm")

private fun formatCompactTimestamp(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs)
        .atZone(ZoneId.systemDefault())
        .format(COMPACT_TIMESTAMP_FORMATTER)
