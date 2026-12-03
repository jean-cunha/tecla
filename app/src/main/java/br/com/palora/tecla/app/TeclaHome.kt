/*
 * Tecla — teclado com IA (fork pessoal do LeanType)
 * SPDX-License-Identifier: GPL-3.0-only
 */
package br.com.palora.tecla.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import br.com.palora.tecla.core.Providers
import br.com.palora.tecla.core.TeclaAction
import br.com.palora.tecla.core.TeclaIcons
import br.com.palora.tecla.keyboard.KeyboardPrefs
import br.com.palora.tecla.panel.TeclaAiPanelView
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.R

sealed interface TestState {
    data object Idle : TestState
    data object Running : TestState
    data class Ok(val ms: Long, val reply: String) : TestState
    data class Fail(val message: String) : TestState
}

data class SessionInfo(val id: String, val name: String, val count: Int, val updated: Long)

/** Estado da instalação da digitação deslizando. */
sealed interface GlideState {
    data object NotInstalled : GlideState
    data class Downloading(val percent: Int) : GlideState
    data object Restarting : GlideState
    data object Installed : GlideState
    data object Unavailable : GlideState
    data class Failed(val message: String) : GlideState
}

enum class HomeTab(val label: String) { IA("IA"), SESSOES("Sessões"), TECLADO("Teclado") }

data class HomeState(
    val imeEnabled: Boolean,
    val imeCurrent: Boolean,
    val providerId: String,
    val apiKey: String,
    val model: String,
    val baseUrl: String,
    val reasoning: String,
    val models: List<String> = emptyList(),
    val loadingModels: Boolean = false,
    val modelsError: String? = null,
    val test: TestState = TestState.Idle,
    val actions: List<TeclaAction>,
    val personal: String,
    val historyEnabled: Boolean,
    val historyCount: Int,
    val preferClipboard: Boolean,
    val version: String,
    val sessions: List<SessionInfo> = emptyList(),
    val activeSessionId: String? = null,
    val barEnabled: List<ToolbarKey> = emptyList(),
    val barPinned: List<ToolbarKey> = emptyList(),
    val toggles: Map<String, Boolean> = emptyMap(),
    val glide: GlideState = GlideState.NotInstalled,
    val glideEnabled: Boolean = true,
    val voiceEnabled: Boolean = false,
    val clipboardMax: Int = helium314.keyboard.latin.settings.Defaults.PREF_CLIPBOARD_HISTORY_MAX_ITEMS,
) {
    val provider get() = Providers.byId(providerId)
    val aiReady get() = baseUrl.isNotBlank() && model.isNotBlank() && (apiKey.isNotBlank() || !provider.needsKey)
    val allReady get() = imeEnabled && imeCurrent && aiReady
}

class HomeActions(
    val enableIme: () -> Unit = {},
    val chooseIme: () -> Unit = {},
    val selectProvider: (String) -> Unit = {},
    val setApiKey: (String) -> Unit = {},
    val setModel: (String) -> Unit = {},
    val loadModels: () -> Unit = {},
    val setBaseUrl: (String) -> Unit = {},
    val setReasoning: (String) -> Unit = {},
    val testConnection: () -> Unit = {},
    val openUrl: (String) -> Unit = {},
    val saveActions: (List<TeclaAction>) -> Unit = {},
    val resetActions: () -> Unit = {},
    val setPersonal: (String) -> Unit = {},
    val setHistoryEnabled: (Boolean) -> Unit = {},
    val clearHistory: () -> Unit = {},
    val setPreferClipboard: (Boolean) -> Unit = {},
    /** Abre uma tela das configurações do teclado (null = a principal). */
    val openKeyboardScreen: (String?) -> Unit = {},
    val selectSession: (String?) -> Unit = {},
    val createSession: (String) -> Unit = {},
    val renameSession: (String, String) -> Unit = { _, _ -> },
    val deleteSession: (String) -> Unit = {},
    val setBar: (List<ToolbarKey>, List<ToolbarKey>) -> Unit = { _, _ -> },
    val applyPreset: (KeyboardPrefs.Preset) -> Unit = {},
    val setToggle: (String, Boolean) -> Unit = { _, _ -> },
    val installGlide: () -> Unit = {},
    val setGlideEnabled: (Boolean) -> Unit = {},
    val setVoice: (Boolean) -> Unit = {},
    val setClipboardMax: (Int) -> Unit = {},
)

@Composable
fun TeclaHome(
    state: HomeState,
    actions: HomeActions,
    initialTab: HomeTab = HomeTab.IA,
    initialModelPicker: Boolean = false,
    initialEditAction: Int? = null,
) {
    val c = LocalTecla.current
    var tab by remember { mutableStateOf(initialTab) }
    var showModels by remember { mutableStateOf(initialModelPicker) }
    var editing by remember { mutableStateOf(initialEditAction) }

    Box(Modifier.fillMaxSize().background(c.background)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 18.dp)
                .padding(top = 12.dp, bottom = 36.dp)
        ) {
            Hero()
            Spacer(Modifier.height(14.dp))
            if (state.allReady) ReadyBanner() else SetupCard(state, actions)
            Spacer(Modifier.height(20.dp))
            Tabs(tab) { tab = it }

            when (tab) {
                HomeTab.IA -> {
                    SectionTitle("Inteligência artificial")
                    AiCard(state, actions, openModels = { showModels = true; if (state.models.isEmpty()) actions.loadModels() })

                    SectionTitle("Ações rápidas")
                    ActionsCard(state.actions, onEdit = { editing = it }, onAdd = { editing = -1 }, onMove = { from, to ->
                        val list = state.actions.toMutableList()
                        if (to in list.indices) {
                            val item = list.removeAt(from)
                            list.add(to, item)
                            actions.saveActions(list)
                        }
                    }, onReset = actions.resetActions)

                    SectionTitle("Sobre você")
                    PersonalCard(state.personal, actions.setPersonal)

                    SectionTitle("Experimente")
                    TryCard()

                    SectionTitle("Privacidade")
                    PrivacyCard(state, actions)
                }
                HomeTab.SESSOES -> {
                    SectionTitle("Sessões")
                    SessionsCard(state, actions)
                }
                HomeTab.TECLADO -> {
                    SectionTitle("Barra do teclado")
                    BarCard(state, actions)

                    SectionTitle("Digitar deslizando")
                    GlideCard(state, actions)

                    SectionTitle("Falar em vez de digitar")
                    VoiceCard(state, actions)

                    SectionTitle("Digitação")
                    Card(padding = 12.dp) {
                        KeyboardPrefs.toggles.forEach { t ->
                            ToggleRow(t.label, t.description, state.toggles[t.pref] ?: t.default) { actions.setToggle(t.pref, it) }
                        }
                    }

                    SectionTitle("Histórico da área de transferência")
                    ClipboardCard(state, actions)

                    SectionTitle("Mais opções")
                    Card(padding = 12.dp) {
                        LinkRow(R.drawable.tecla_ic_translate, "Idiomas e dicionários", "Português, outros idiomas e o arquivo .dict", onClick = { actions.openKeyboardScreen("languages") })
                        LinkRow(R.drawable.tecla_ic_tune, "Aparência", "Tema, cores, altura e formato das teclas", onClick = { actions.openKeyboardScreen("appearance") })
                        LinkRow(R.drawable.tecla_ic_keyboard, "Todas as configurações", "Tudo o que o teclado tem, para quem quer mexer em detalhe", onClick = { actions.openKeyboardScreen(null) })
                    }
                }
            }

            Text(
                "Tecla ${state.version} · feito a partir do LeanType e do HeliBoard (GPL-3.0). " +
                    "Fontes Inter e Space Grotesk (SIL OFL 1.1).",
                style = TeclaType.small, color = c.muted,
                modifier = Modifier.padding(top = 28.dp, start = 4.dp, end = 4.dp),
            )
        }
    }

    if (showModels) {
        ModelPicker(state, actions, onDismiss = { showModels = false })
    }
    editing?.let { index ->
        val existing = state.actions.getOrNull(index)
        ActionEditor(
            initial = existing,
            onDismiss = { editing = null },
            onSave = { a ->
                val list = state.actions.toMutableList()
                if (existing != null) list[index] = a else list += a
                actions.saveActions(list)
                editing = null
            },
            onDelete = if (existing != null) {
                {
                    actions.saveActions(state.actions.filterIndexed { i, _ -> i != index })
                    editing = null
                }
            } else null,
        )
    }
}

@Composable
private fun Tabs(selected: HomeTab, onSelect: (HomeTab) -> Unit) {
    val c = LocalTecla.current
    Row(
        Modifier.fillMaxWidth().clip(CircleShape).background(c.surface).border(1.dp, c.outline, CircleShape).padding(4.dp)
            .selectableGroup(),
    ) {
        HomeTab.entries.forEach { t ->
            val on = t == selected
            // Role.Tab: o TalkBack lê "IA, aba, 1 de 3, selecionada".
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(CircleShape).background(if (on) c.accent else Color.Transparent)
                    .selectable(selected = on, role = Role.Tab, onClick = { onSelect(t) }).padding(vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(t.label, style = TeclaType.label, color = if (on) c.onAccent else c.muted)
            }
        }
    }
}

// ------------------------------------------------------------------------- topo

@Composable
private fun Hero() {
    val c = LocalTecla.current
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(30.dp))
            .background(Brush.linearGradient(listOf(c.accent.copy(alpha = if (c.isDark) 0.34f else 0.20f), c.surface, c.surface)))
            .border(1.dp, c.outline, RoundedCornerShape(30.dp))
            .padding(horizontal = 22.dp, vertical = 24.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.Top) {
                Text("Tecla", style = TeclaType.hero, color = c.text, modifier = Modifier.semantics { heading() })
                Icon(
                    painterResource(R.drawable.tecla_ic_spark), contentDescription = null, tint = c.spark,
                    modifier = Modifier.padding(start = 6.dp, top = 2.dp).size(26.dp),
                )
            }
            Text(
                "Responde, traduz e corrige com IA, direto na barra do teclado, em qualquer aplicativo.",
                style = TeclaType.body, color = c.muted, modifier = Modifier.padding(top = 8.dp, end = 12.dp),
            )
            // Os chips daqui são só ilustração (não fazem nada): o leitor de tela lê tudo de uma vez.
            Row(
                Modifier.padding(top = 18.dp).horizontalScroll(rememberScrollState())
                    .clearAndSetSemantics { contentDescription = "Exemplos de ações: Responder, Traduzir, Corrigir e Resumir" },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MockChip("Responder", "answer")
                MockChip("Traduzir", "translate")
                MockChip("Corrigir", "check")
                MockChip("Resumir", "list")
            }
        }
    }
}

@Composable
private fun MockChip(label: String, icon: String) {
    val c = LocalTecla.current
    Row(
        Modifier.clip(CircleShape).background(c.background.copy(alpha = 0.55f)).border(1.dp, c.outline, CircleShape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(TeclaAiPanelView.actionIcon(icon)), null, tint = c.accentText, modifier = Modifier.size(16.dp))
        Text(label, style = TeclaType.label, color = c.text, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun ReadyBanner() {
    val c = LocalTecla.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.success.copy(alpha = 0.12f))
            .padding(horizontal = 16.dp, vertical = 14.dp)
            // Ao concluir o último passo, o leitor de tela avisa sem a pessoa ter de procurar.
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(c.success), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.tecla_ic_check), null, tint = c.onSuccess, modifier = Modifier.size(18.dp))
        }
        Text(
            "Tudo pronto. Em qualquer campo de texto, toque no ✦ da barra do teclado.",
            style = TeclaType.bodyStrong, color = c.text,
            modifier = Modifier.padding(start = 12.dp).semantics {
                contentDescription = "Tudo pronto. Em qualquer campo de texto, toque no botão Tecla IA, a estrela da barra do teclado."
            },
        )
    }
}

@Composable
private fun SetupCard(state: HomeState, actions: HomeActions) {
    val c = LocalTecla.current
    Card {
        Text("Falta pouco", style = TeclaType.title, color = c.text, modifier = Modifier.semantics { heading() })
        Text("Três passos e o Tecla já funciona em qualquer app.", style = TeclaType.small, color = c.muted, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
        Step(1, "Ativar o Tecla", "Ligue o Tecla na lista de teclados do Android.", state.imeEnabled, "Ativar", actions.enableIme)
        Step(2, "Usar como teclado", "Escolha o Tecla como teclado atual.", state.imeEnabled && state.imeCurrent, "Escolher",
            if (state.imeEnabled) actions.chooseIme else null)
        Step(3, "Conectar a IA", "Escolha o provedor e cole a chave da API, logo abaixo.", state.aiReady, null, null, last = true)
    }
}

@Composable
private fun Step(n: Int, title: String, subtitle: String, done: Boolean, button: String?, onClick: (() -> Unit)?, last: Boolean = false) {
    val c = LocalTecla.current
    // Uma parada só no leitor de tela: "Passo 1, Ativar o Tecla, Ligue o Tecla…, concluído". O botão fica separado.
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp)
            .semantics(mergeDescendants = true) { stateDescription = if (done) "concluído" else "pendente" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(30.dp).clip(CircleShape).background(if (done) c.success else c.surfaceHigh)
                .clearAndSetSemantics { contentDescription = "Passo $n" },
            contentAlignment = Alignment.Center,
        ) {
            if (done) Icon(painterResource(R.drawable.tecla_ic_check), null, tint = c.onSuccess, modifier = Modifier.size(18.dp))
            else Text("$n", style = TeclaType.label, color = c.text)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
            Text(title, style = TeclaType.bodyStrong, color = if (done) c.muted else c.text)
            Text(subtitle, style = TeclaType.small, color = c.muted)
        }
        if (!done && button != null && onClick != null) {
            PillButton(button, primary = true, onClick = onClick)
        }
    }
    if (!last) Box(Modifier.padding(start = 14.dp).width(2.dp).height(6.dp).background(c.outline))
}

// ------------------------------------------------------------------------- IA

@Composable
private fun AiCard(state: HomeState, actions: HomeActions, openModels: () -> Unit) {
    val c = LocalTecla.current
    var advanced by remember { mutableStateOf(false) }
    var showKey by remember { mutableStateOf(false) }
    Card {
        FieldLabel("Provedor")
        Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Providers.all.forEach { p ->
                ChoiceChip(p.label, p.id == state.providerId) { actions.selectProvider(p.id) }
            }
        }

        val p = state.provider
        if (p.needsKey || p.id == Providers.CUSTOM.id) {
            FieldLabel("Chave da API", top = 18.dp)
            TeclaField(
                value = state.apiKey,
                onChange = actions.setApiKey,
                placeholder = p.keyHint,
                mono = true,
                visual = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardType = KeyboardType.Password,
                trailing = {
                    TextLink(
                        if (showKey) "Ocultar" else "Mostrar",
                        description = if (showKey) "Ocultar a chave" else "Mostrar a chave",
                        onClick = { showKey = !showKey },
                    )
                },
            )
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.tecla_ic_shield), null, tint = c.muted, modifier = Modifier.size(15.dp))
                Text("Fica cifrada no aparelho.", style = TeclaType.small, color = c.muted, modifier = Modifier.padding(start = 6.dp))
                Spacer(Modifier.weight(1f))
                p.keyUrl?.let { url ->
                    TextLink("Criar chave", description = "Criar chave no site da ${p.label}", onClick = { actions.openUrl(url) })
                }
            }
        }

        FieldLabel("Modelo", top = 18.dp)
        // A linha inteira é um botão só para o leitor de tela ("Modelo: gpt-…, botão, toque duas vezes para trocar").
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceHigh)
                .clickable(onClickLabel = "trocar o modelo", role = Role.Button, onClick = openModels)
                .semantics { contentDescription = "Modelo: " + state.model.ifBlank { "nenhum escolhido" } }
                .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                state.model.ifBlank { "Nenhum escolhido" },
                style = TeclaType.mono, color = if (state.model.isBlank()) c.muted else c.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 10.dp),
            )
            Box(Modifier.clearAndSetSemantics { }) {
                PillButton("Trocar", primary = false, onClick = openModels)
            }
        }

        Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            PillButton(
                if (state.test is TestState.Running) "Testando…" else "Testar conexão",
                primary = true,
                enabled = state.aiReady && state.test !is TestState.Running,
                onClick = actions.testConnection,
            )
            Spacer(Modifier.width(12.dp))
            // O resultado do teste é anunciado pelo leitor de tela assim que chega.
            Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                when (val t = state.test) {
                    is TestState.Ok -> StatusDot(c.success, "Funcionou · ${"%.1f".format(t.ms / 1000.0).replace('.', ',')} s")
                    is TestState.Fail -> StatusDot(c.error, "Não funcionou")
                    is TestState.Running -> CircularProgressIndicator(
                        Modifier.size(18.dp).semantics { contentDescription = "Testando a conexão" },
                        color = c.accentText, strokeWidth = 2.dp,
                    )
                    TestState.Idle -> if (!state.aiReady) Text("Preencha a chave e o modelo.", style = TeclaType.small, color = c.muted)
                }
            }
        }
        (state.test as? TestState.Fail)?.let {
            Text(
                it.message, style = TeclaType.small, color = c.error,
                modifier = Modifier.padding(top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        Row(
            Modifier.padding(top = 14.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button) { advanced = !advanced }
                .semantics { stateDescription = if (advanced) "aberto" else "fechado" }
                .padding(vertical = 6.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.tecla_ic_tune), null, tint = c.muted, modifier = Modifier.size(18.dp))
            Text(if (advanced) "Ocultar avançado" else "Avançado", style = TeclaType.label, color = c.muted, modifier = Modifier.padding(start = 8.dp))
        }
        AnimatedVisibility(advanced) {
            Column {
                FieldLabel("URL base", top = 10.dp)
                TeclaField(value = state.baseUrl, onChange = actions.setBaseUrl, placeholder = "https://…/v1", mono = true, keyboardType = KeyboardType.Uri)
                FieldLabel("Raciocínio (reasoning_effort)", top = 16.dp)
                Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Providers.reasoningOptions.forEach { (value, label) ->
                        ChoiceChip(label, value == state.reasoning, soft = true) { actions.setReasoning(value) }
                    }
                }
                Text(
                    "Menos raciocínio = resposta mais rápida. Se o provedor reclamar desse campo, use \"Não enviar\".",
                    style = TeclaType.small, color = c.muted, modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun StatusDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(text, style = TeclaType.label, color = color, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun ModelPicker(state: HomeState, actions: HomeActions, onDismiss: () -> Unit) {
    val c = LocalTecla.current
    var query by remember { mutableStateOf("") }
    val recommended = Providers.recommend(state.provider, state.models)
    val filtered = state.models.filter { it.contains(query.trim(), ignoreCase = true) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surface)
                .border(1.dp, c.outline, RoundedCornerShape(28.dp)).padding(20.dp)
        ) {
            Text("Escolher modelo", style = TeclaType.title, color = c.text, modifier = Modifier.semantics { heading() })
            Text(state.provider.label, style = TeclaType.small, color = c.muted, modifier = Modifier.padding(top = 2.dp, bottom = 12.dp))
            TeclaField(value = query, onChange = { query = it }, placeholder = "Buscar ou digitar o nome…", mono = true)
            Spacer(Modifier.height(10.dp))
            when {
                state.loadingModels -> Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator(
                        Modifier.size(24.dp).semantics { contentDescription = "Buscando os modelos" },
                        color = c.accentText, strokeWidth = 2.5.dp,
                    )
                }
                state.modelsError != null -> Text(
                    state.modelsError, style = TeclaType.small, color = c.error,
                    modifier = Modifier.padding(vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
                state.models.isEmpty() -> Text("Toque em Atualizar para buscar os modelos da sua conta.", style = TeclaType.small, color = c.muted, modifier = Modifier.padding(vertical = 10.dp))
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).selectableGroup()) {
                items(filtered, key = { it }) { m ->
                    val selected = m == state.model
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (selected) c.accentSoft else Color.Transparent)
                            .selectable(selected = selected, role = Role.RadioButton, onClick = { actions.setModel(m); onDismiss() })
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(m, style = TeclaType.mono, color = if (selected) c.onAccentSoft else c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (m == recommended) {
                            Text(
                                "rápido", style = TeclaType.small, color = c.sparkText,
                                modifier = Modifier.clip(CircleShape).background(c.spark.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 2.dp)
                                    .semantics { contentDescription = "recomendado, rápido" },
                            )
                        }
                        if (selected) Icon(painterResource(R.drawable.tecla_ic_check), null, tint = c.onAccentSoft, modifier = Modifier.padding(start = 8.dp).size(18.dp))
                    }
                }
            }
            val typed = query.trim()
            if (typed.isNotEmpty() && typed !in state.models) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(c.surfaceHigh)
                        .clickable(role = Role.Button) { actions.setModel(typed); onDismiss() }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.tecla_ic_add), null, tint = c.accentText, modifier = Modifier.size(18.dp))
                    Text("Usar \"$typed\"", style = TeclaType.label, color = c.text, modifier = Modifier.padding(start = 8.dp))
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.End) {
                PillButton("Atualizar", primary = false, enabled = !state.loadingModels, onClick = actions.loadModels)
                Spacer(Modifier.width(8.dp))
                PillButton("Fechar", primary = true, onClick = onDismiss)
            }
        }
    }
}

// ------------------------------------------------------------------------- ações

@Composable
private fun ActionsCard(
    list: List<TeclaAction>,
    onEdit: (Int) -> Unit,
    onAdd: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onReset: () -> Unit,
) {
    val c = LocalTecla.current
    Card(padding = 8.dp) {
        Text(
            "Aparecem como atalhos no painel, nesta ordem. Toque para editar a instrução.",
            style = TeclaType.small, color = c.muted, modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 6.dp),
        )
        list.forEachIndexed { i, a ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .clickable(onClickLabel = "editar a ação", role = Role.Button) { onEdit(i) }
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(38.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
                    Icon(painterResource(TeclaAiPanelView.actionIcon(a.icon)), null, tint = c.onAccentSoft, modifier = Modifier.size(19.dp))
                }
                Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp)) {
                    Text(a.label, style = TeclaType.bodyStrong, color = c.text)
                    Text(a.instruction, style = TeclaType.small, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                SmallIcon(R.drawable.tecla_ic_arrow_up_small, "Subir ${a.label}", enabled = i > 0) { onMove(i, i - 1) }
                SmallIcon(R.drawable.tecla_ic_chevron_down, "Descer ${a.label}", enabled = i < list.lastIndex) { onMove(i, i + 1) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PillButton("Nova ação", primary = false, icon = R.drawable.tecla_ic_add, onClick = onAdd)
            Spacer(Modifier.weight(1f))
            TextLink("Restaurar padrão", color = c.muted, onClick = onReset)
        }
    }
}

@Composable
private fun SmallIcon(res: Int, desc: String, enabled: Boolean, onClick: () -> Unit) {
    val c = LocalTecla.current
    // 36 dp de desenho, 48 dp de área de toque.
    Box(
        Modifier.minimumInteractiveComponentSize().size(36.dp).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(res), desc, tint = if (enabled) c.muted else c.outline, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun ActionEditor(initial: TeclaAction?, onDismiss: () -> Unit, onSave: (TeclaAction) -> Unit, onDelete: (() -> Unit)?) {
    val c = LocalTecla.current
    var label by remember { mutableStateOf(initial?.label.orEmpty()) }
    var instruction by remember { mutableStateOf(initial?.instruction.orEmpty()) }
    var icon by remember { mutableStateOf(initial?.icon ?: "spark") }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surface)
                .border(1.dp, c.outline, RoundedCornerShape(28.dp)).padding(20.dp)
        ) {
            Text(if (initial == null) "Nova ação" else "Editar ação", style = TeclaType.title, color = c.text, modifier = Modifier.semantics { heading() })
            FieldLabel("Nome no botão", top = 14.dp)
            TeclaField(value = label, onChange = { label = it.take(24) }, placeholder = "Ex.: Emoji")
            FieldLabel("Instrução para a IA", top = 14.dp)
            TeclaField(
                value = instruction, onChange = { instruction = it }, singleLine = false, minLines = 4,
                placeholder = "Ex.: Reescreva o texto com emojis que combinem, sem exagero.",
            )
            FieldLabel("Ícone", top = 14.dp)
            Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TeclaIcons.names.forEach { name ->
                    val selected = name == icon
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(if (selected) c.accent else c.surfaceHigh)
                            .selectable(selected = selected, role = Role.RadioButton, onClick = { icon = name }),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(TeclaAiPanelView.actionIcon(name)), TeclaIcons.label(name),
                            tint = if (selected) c.onAccent else c.muted, modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null) {
                    TextLink("Excluir", color = c.error, description = "Excluir a ação", onClick = onDelete)
                }
                Spacer(Modifier.weight(1f))
                PillButton("Cancelar", primary = false, onClick = onDismiss)
                Spacer(Modifier.width(8.dp))
                PillButton("Salvar", primary = true, enabled = label.isNotBlank() && instruction.isNotBlank()) {
                    onSave(TeclaAction(initial?.id ?: ("a" + System.currentTimeMillis()), label.trim(), instruction.trim(), icon))
                }
            }
        }
    }
}

// ------------------------------------------------------------------------- outras seções

@Composable
private fun SessionsCard(state: HomeState, actions: HomeActions) {
    val c = LocalTecla.current
    var newName by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<SessionInfo?>(null) }
    var deleting by remember { mutableStateOf<SessionInfo?>(null) }
    Card(padding = 12.dp) {
        Text(
            "Cada sessão é uma conversa salva: você pergunta X, depois Y, depois Z, e quando volta nela a IA " +
                "já sabe o contexto. Só a IA lê as trocas antigas. Nada é criado nem apagado sozinho.",
            style = TeclaType.small, color = c.muted, modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 10.dp),
        )
        Column(Modifier.selectableGroup()) {
            SessionRow(null, "Sem sessão", "Cada pedido começa do zero", state.activeSessionId == null, actions, {}, {})
            state.sessions.forEach { s ->
                val trocas = when (s.count) { 0 -> "nenhuma troca"; 1 -> "1 troca"; else -> "${s.count} trocas" }
                val dia = br.com.palora.tecla.core.TeclaSessions.whenLabel(s.updated)
                SessionRow(s, s.name, "$trocas · $dia", s.id == state.activeSessionId, actions, { renaming = s }, { deleting = s })
            }
        }
        FieldLabel("Nova sessão", top = 16.dp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TeclaField(
                    value = newName,
                    onChange = { newName = it.take(br.com.palora.tecla.core.TeclaSessions.MAX_NAME) },
                    placeholder = "Ex.: Viagem Chile",
                    trailing = {
                        Text("${newName.length}/${br.com.palora.tecla.core.TeclaSessions.MAX_NAME}", style = TeclaType.small, color = c.muted, modifier = Modifier.padding(end = 10.dp))
                    },
                )
            }
            Spacer(Modifier.width(8.dp))
            PillButton("Criar", primary = true, icon = R.drawable.tecla_ic_add) {
                actions.createSession(newName)
                newName = ""
            }
        }
        Text(
            "Vão junto as trocas mais recentes da sessão, até cerca de 20 mil caracteres por pedido. " +
                "No teclado, o botão de balões abre esta mesma lista.",
            style = TeclaType.small, color = c.muted, modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 10.dp),
        )
    }
    renaming?.let { s ->
        NameDialog(
            title = "Renomear sessão", initial = s.name,
            onDismiss = { renaming = null },
            onSave = { actions.renameSession(s.id, it); renaming = null },
        )
    }
    deleting?.let { s ->
        Dialog(onDismissRequest = { deleting = null }) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surface)
                    .border(1.dp, c.outline, RoundedCornerShape(28.dp)).padding(20.dp)
            ) {
                Text("Apagar \"${s.name}\"?", style = TeclaType.title, color = c.text, modifier = Modifier.semantics { heading() })
                Text(
                    "As ${s.count} trocas dela somem e a IA esquece esse contexto. Não dá para desfazer.",
                    style = TeclaType.small, color = c.muted, modifier = Modifier.padding(top = 6.dp),
                )
                Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.End) {
                    PillButton("Cancelar", primary = false) { deleting = null }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Apagar", style = TeclaType.label, color = c.onError,
                        modifier = Modifier.minimumInteractiveComponentSize().clip(CircleShape).background(c.error)
                            .clickable(role = Role.Button) { actions.deleteSession(s.id); deleting = null }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionRow(
    s: SessionInfo?,
    title: String,
    subtitle: String,
    selected: Boolean,
    actions: HomeActions,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = LocalTecla.current
    val fg = if (selected) c.onAccentSoft else c.text
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp))
            .background(if (selected) c.accentSoft else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = { actions.selectSession(s?.id) })
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Marcador desenhado com a cor de texto do fundo suave (o roxo cheio sumia sobre ele).
        Box(
            Modifier.size(20.dp).clip(CircleShape).border(2.dp, if (selected) c.onAccentSoft else c.muted, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(c.onAccentSoft))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = TeclaType.bodyStrong, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = TeclaType.small, color = if (selected) c.onAccentSoft else c.muted)
        }
        if (s != null) {
            SmallIcon(R.drawable.tecla_ic_pencil, "Renomear ${s.name}", enabled = true, onClick = onRename)
            SmallIcon(R.drawable.tecla_ic_delete, "Apagar ${s.name}", enabled = true, onClick = onDelete)
        }
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val c = LocalTecla.current
    var name by remember { mutableStateOf(initial) }
    val max = br.com.palora.tecla.core.TeclaSessions.MAX_NAME
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surface)
                .border(1.dp, c.outline, RoundedCornerShape(28.dp)).padding(20.dp)
        ) {
            Text(title, style = TeclaType.title, color = c.text, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(14.dp))
            TeclaField(
                value = name, onChange = { name = it.take(max) }, placeholder = "Nome",
                trailing = { Text("${name.length}/$max", style = TeclaType.small, color = c.muted, modifier = Modifier.padding(end = 10.dp)) },
            )
            Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.End) {
                PillButton("Cancelar", primary = false, onClick = onDismiss)
                Spacer(Modifier.width(8.dp))
                PillButton("Salvar", primary = true) { onSave(name) }
            }
        }
    }
}

@Composable
private fun BarCard(state: HomeState, actions: HomeActions) {
    val c = LocalTecla.current
    Card(padding = 12.dp) {
        Text(
            "Escolha o que aparece na barra em cima do teclado. Os marcados com o alfinete ficam sempre à vista " +
                "(até ${KeyboardPrefs.MAX_PINNED}); os outros aparecem ao tocar na seta da barra.",
            style = TeclaType.small, color = c.muted, modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 10.dp),
        )
        Row(Modifier.padding(horizontal = 6.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyboardPrefs.Preset.entries.forEach { p ->
                ChoiceChip(p.label, state.barEnabled.toSet() == p.keys.toSet()) { actions.applyPreset(p) }
            }
        }
        Text(
            "${state.barEnabled.size} botões na barra · ${state.barPinned.size} sempre à vista",
            style = TeclaType.label, color = c.text, modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 4.dp),
        )
        KeyboardPrefs.catalog.forEach { item ->
            val on = item.key in state.barEnabled
            val pinned = item.key in state.barPinned
            // A linha inteira é o interruptor (uma parada só no leitor de tela); o alfinete fica separado.
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .toggleable(value = on, role = Role.Switch) { checked ->
                        val enabled = if (checked) state.barEnabled + item.key else state.barEnabled - item.key
                        actions.setBar(enabled, state.barPinned.filter { it in enabled })
                    }
                    .padding(start = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(if (on) c.accentSoft else c.surfaceHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(item.icon), null, tint = if (on) c.onAccentSoft else c.muted, modifier = Modifier.size(19.dp))
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(item.label, style = TeclaType.bodyStrong, color = if (on) c.text else c.muted)
                    Text(item.description, style = TeclaType.small, color = c.muted)
                }
                if (on) {
                    val canPin = pinned || state.barPinned.size < KeyboardPrefs.MAX_PINNED
                    Box(
                        Modifier.minimumInteractiveComponentSize().size(36.dp).clip(CircleShape)
                            .background(if (pinned) c.accent else Color.Transparent)
                            .toggleable(value = pinned, enabled = canPin, role = Role.Checkbox) { pin ->
                                val pins = if (pin) state.barPinned + item.key else state.barPinned - item.key
                                actions.setBar(state.barEnabled, pins)
                            }
                            .semantics {
                                contentDescription = "${item.label} sempre à vista" +
                                    if (!canPin) " (limite de ${KeyboardPrefs.MAX_PINNED} atingido)" else ""
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.tecla_ic_pin), null,
                            tint = when { pinned -> c.onAccent; canPin -> c.muted; else -> c.outline },
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
                TeclaSwitch(checked = on, modifier = Modifier.padding(start = 4.dp, end = 4.dp))
            }
        }
    }
}

@Composable
private fun GlideCard(state: HomeState, actions: HomeActions) {
    val c = LocalTecla.current
    Card {
        val installed = state.glide == GlideState.Installed
        Row(
            if (installed) {
                Modifier.clip(RoundedCornerShape(14.dp))
                    .toggleable(value = state.glideEnabled, role = Role.Switch, onValueChange = actions.setGlideEnabled)
            } else {
                Modifier.semantics(mergeDescendants = true) { }
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.tecla_ic_swipe), null, tint = c.onAccentSoft, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Deslizar o dedo para formar palavras", style = TeclaType.bodyStrong, color = c.text)
                Text(
                    when (val g = state.glide) {
                        GlideState.Installed -> if (state.glideEnabled) "Ligado" else "Desligado"
                        GlideState.NotInstalled -> "Precisa baixar um arquivo de 1 a 3 MB, uma vez só"
                        is GlideState.Downloading -> "Baixando… ${g.percent}%"
                        GlideState.Restarting -> "Pronto! O teclado vai reiniciar"
                        GlideState.Unavailable -> "Não disponível para o processador deste celular"
                        is GlideState.Failed -> "Não deu: ${g.message}"
                    },
                    style = TeclaType.small, color = if (state.glide is GlideState.Failed) c.error else c.muted,
                    // Avisa o fim (pronto ou erro); a porcentagem não, para não falar a cada número.
                    modifier = Modifier.semantics {
                        if (state.glide !is GlideState.Downloading) liveRegion = LiveRegionMode.Polite
                    },
                )
            }
            when (state.glide) {
                GlideState.Installed -> TeclaSwitch(checked = state.glideEnabled)
                GlideState.NotInstalled, is GlideState.Failed -> PillButton("Ativar", primary = true, onClick = actions.installGlide)
                is GlideState.Downloading, GlideState.Restarting -> CircularProgressIndicator(
                    Modifier.size(22.dp).semantics { contentDescription = "Baixando" },
                    color = c.accentText, strokeWidth = 2.5.dp,
                )
                GlideState.Unavailable -> Unit
            }
        }
        if (state.glide == GlideState.NotInstalled || state.glide is GlideState.Failed) {
            Text(
                "O deslizar usa a biblioteca de gestos do Google, que não pode vir dentro do app. O Tecla baixa a mesma " +
                    "que o LeanType usa e confere se o arquivo é o certo antes de instalar.",
                style = TeclaType.small, color = c.muted, modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

@Composable
private fun VoiceCard(state: HomeState, actions: HomeActions) {
    val c = LocalTecla.current
    val supported = KeyboardPrefs.voiceSupported(state.providerId)
    Card {
        val canToggle = supported && state.apiKey.isNotBlank()
        Row(
            Modifier.clip(RoundedCornerShape(14.dp))
                .toggleable(value = state.voiceEnabled, enabled = canToggle, role = Role.Switch, onValueChange = actions.setVoice),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.sym_keyboard_voice_rounded), null, tint = c.onAccentSoft, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Digitar falando", style = TeclaType.bodyStrong, color = c.text)
                Text(
                    when {
                        !supported -> "Funciona com OpenAI, Gemini ou Groq (troque na aba IA)"
                        state.apiKey.isBlank() -> "Coloque a chave da API na aba IA primeiro"
                        state.voiceEnabled -> "Ligado · usa a mesma chave da IA"
                        else -> "Usa a mesma chave da IA, sem plugin"
                    },
                    style = TeclaType.small, color = c.muted,
                )
            }
            TeclaSwitch(checked = state.voiceEnabled, enabled = canToggle)
        }
        Text(
            "Toque no microfone da barra, fale e toque de novo: o áudio vai para o provedor e volta como texto. " +
                "Na primeira vez o Android pede permissão do microfone.",
            style = TeclaType.small, color = c.muted, modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
private fun PersonalCard(value: String, onChange: (String) -> Unit) {
    val c = LocalTecla.current
    Card {
        Text(
            "Vai junto em todo pedido, para a IA escrever do seu jeito. Não coloque senhas nem dados sensíveis.",
            style = TeclaType.small, color = c.muted, modifier = Modifier.padding(bottom = 10.dp),
        )
        TeclaField(
            value = value, onChange = onChange, singleLine = false, minLines = 3,
            placeholder = "Ex.: Me chamo Ana. Escrevo de um jeito informal, sem emoji, e trabalho com vendas.",
        )
    }
}

@Composable
private fun TryCard() {
    val c = LocalTecla.current
    var text by remember { mutableStateOf("") }
    Card {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 10.dp)) {
            Icon(painterResource(R.drawable.tecla_ic_spark), null, tint = c.spark, modifier = Modifier.size(18.dp))
            Text(
                "Toque no campo e use o ✦ na barra do teclado.", style = TeclaType.small, color = c.muted,
                modifier = Modifier.padding(start = 8.dp).semantics {
                    contentDescription = "Toque no campo e use o botão Tecla IA, a estrela da barra do teclado."
                },
            )
        }
        TeclaField(value = text, onChange = { text = it }, singleLine = false, minLines = 3, placeholder = "Escreva algo aqui para testar…")
    }
}

@Composable
private fun ClipboardCard(state: HomeState, actions: HomeActions) {
    val c = LocalTecla.current
    Card(padding = 12.dp) {
        Text(
            "O histórico guarda no máximo ${state.clipboardMax} itens copiados (os fixados não contam). " +
                "Quando passa disso, os mais antigos saem sozinhos.",
            style = TeclaType.small, color = c.muted, modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 10.dp),
        )
        Row(
            Modifier.padding(horizontal = 6.dp).horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            KeyboardPrefs.clipboardLimits.forEach { n ->
                ChoiceChip("$n", state.clipboardMax == n, description = "$n itens") { actions.setClipboardMax(n) }
            }
        }
        Text(
            "Limite atual: ${state.clipboardMax} itens",
            style = TeclaType.label, color = c.text, modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 4.dp),
        )
    }
}

@Composable
private fun PrivacyCard(state: HomeState, actions: HomeActions) {
    val c = LocalTecla.current
    Card {
        ToggleRow("Guardar histórico", "As últimas ${br.com.palora.tecla.core.TeclaHistory.MAX} respostas, só neste celular.", state.historyEnabled, actions.setHistoryEnabled)
        ToggleRow("Começar pelo texto copiado", "Abre o painel já usando o que você copiou (se for recente).", state.preferClipboard, actions.setPreferClipboard)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (state.historyCount == 0) "Histórico vazio" else "${state.historyCount} no histórico",
                style = TeclaType.small, color = c.muted, modifier = Modifier.weight(1f),
            )
            if (state.historyCount > 0) PillButton("Apagar histórico", primary = false, icon = R.drawable.tecla_ic_delete, onClick = actions.clearHistory)
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 14.dp).height(1.dp).background(c.outline))
        Text(
            "O texto só sai do celular quando você toca numa ação ou envia um pedido, e vai direto para o provedor escolhido. " +
                "A IA fica desligada em campos de senha.",
            style = TeclaType.small, color = c.muted,
        )
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalTecla.current
    // Linha inteira = interruptor: o TalkBack lê título, descrição e "ativado/desativado" numa parada só.
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = TeclaType.bodyStrong, color = c.text)
            Text(subtitle, style = TeclaType.small, color = c.muted)
        }
        TeclaSwitch(checked = checked)
    }
}

@Composable
private fun LinkRow(icon: Int, title: String, subtitle: String, onClick: () -> Unit) {
    val c = LocalTecla.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp))
            .clickable(onClickLabel = "abrir", role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(c.surfaceHigh), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, tint = c.text, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = TeclaType.bodyStrong, color = c.text)
            Text(subtitle, style = TeclaType.small, color = c.muted)
        }
        Icon(painterResource(R.drawable.tecla_ic_open), null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

// ------------------------------------------------------------------------- peças

@Composable
private fun SectionTitle(text: String) {
    val c = LocalTecla.current
    // Título de seção: o TalkBack permite pular de um para outro. Lido em caixa normal (em maiúsculas ele soletra siglas).
    Text(
        text.uppercase(), style = TeclaType.section, color = c.muted,
        modifier = Modifier.padding(start = 6.dp, top = 26.dp, bottom = 10.dp).semantics {
            heading()
            contentDescription = text
        },
    )
}

@Composable
private fun Card(padding: Dp = 18.dp, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalTecla.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surface)
            .border(BorderStroke(1.dp, c.outline), RoundedCornerShape(24.dp)).padding(padding),
        content = content,
    )
}

@Composable
private fun FieldLabel(text: String, top: Dp = 0.dp) {
    val c = LocalTecla.current
    Text(text, style = TeclaType.label, color = c.text, modifier = Modifier.padding(top = top, bottom = 8.dp))
}

@Composable
private fun PillButton(label: String, primary: Boolean, enabled: Boolean = true, icon: Int? = null, onClick: () -> Unit) {
    val c = LocalTecla.current
    val bg = when {
        !enabled -> c.surfaceHigh
        primary -> c.accent
        else -> c.surfaceHigh
    }
    val fg = when {
        !enabled -> c.muted
        primary -> c.onAccent
        else -> c.text
    }
    // Desenho de 40 dp como os botões do Material, com 48 dp de área de toque.
    Row(
        Modifier.minimumInteractiveComponentSize().clip(CircleShape).background(bg)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(painterResource(icon), null, tint = fg, modifier = Modifier.padding(end = 6.dp).size(17.dp))
        Text(label, style = TeclaType.label, color = fg)
    }
}

@Composable
private fun TeclaField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    singleLine: Boolean = true,
    minLines: Int = 1,
    mono: Boolean = false,
    visual: VisualTransformation = VisualTransformation.None,
    keyboardType: KeyboardType = KeyboardType.Text,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = LocalTecla.current
    val style: TextStyle = (if (mono) TeclaType.mono else TeclaType.body).copy(color = c.text)
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = singleLine,
        minLines = minLines,
        textStyle = style,
        cursorBrush = SolidColor(c.accentText),
        visualTransformation = visual,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, autoCorrectEnabled = !mono),
        decorationBox = { inner ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceHigh)
                    .padding(start = 16.dp, end = if (trailing != null) 6.dp else 16.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
            ) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(placeholder, style = style.copy(color = c.muted))
                    inner()
                }
                trailing?.invoke()
            }
        },
    )
}

/** Chip de escolha única (provedor, raciocínio, predefinição, limite): o TalkBack lê "OpenAI, selecionado". */
@Composable
private fun ChoiceChip(label: String, selected: Boolean, soft: Boolean = false, description: String? = null, onClick: () -> Unit) {
    val c = LocalTecla.current
    val bg = when {
        !selected -> c.surfaceHigh
        soft -> c.accentSoft
        else -> c.accent
    }
    val fg = when {
        !selected -> if (soft) c.muted else c.text
        soft -> c.onAccentSoft
        else -> c.onAccent
    }
    Text(
        label,
        style = TeclaType.label,
        color = fg,
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .heightIn(min = 40.dp)
            .wrapContentHeight(Alignment.CenterVertically)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    )
}

/** Texto que é botão ("Mostrar", "Criar chave", "Excluir"): papel de botão e 48 dp de área de toque. */
@Composable
private fun TextLink(label: String, color: Color = LocalTecla.current.accentText, description: String? = null, onClick: () -> Unit) {
    Text(
        label, style = TeclaType.label, color = color,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

/**
 * Interruptor só de desenho: quem recebe o toque e fala com o leitor de tela é a linha inteira (toggleable).
 * Assim o rótulo e o estado são lidos juntos, sem um interruptor solto sem nome.
 */
@Composable
private fun TeclaSwitch(checked: Boolean, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val c = LocalTecla.current
    Switch(
        checked = checked,
        onCheckedChange = null,
        enabled = enabled,
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = c.onAccent, checkedTrackColor = c.accent, checkedBorderColor = c.accent,
            uncheckedThumbColor = c.muted, uncheckedTrackColor = c.surfaceHigh, uncheckedBorderColor = c.outline,
        ),
    )
}
