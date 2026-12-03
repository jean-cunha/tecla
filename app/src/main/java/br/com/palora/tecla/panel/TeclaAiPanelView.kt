/*
 * Tecla — teclado com IA (fork pessoal do LeanType)
 * SPDX-License-Identifier: GPL-3.0-only
 */
package br.com.palora.tecla.panel

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.TouchDelegate
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.core.graphics.ColorUtils
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import br.com.palora.tecla.core.ChatClient
import br.com.palora.tecla.core.ChatEvent
import br.com.palora.tecla.core.ConversationDraft
import br.com.palora.tecla.core.ConversationParser
import br.com.palora.tecla.core.ConversationState
import br.com.palora.tecla.core.Exchange
import br.com.palora.tecla.core.HistoryEntry
import br.com.palora.tecla.core.Msg
import br.com.palora.tecla.core.Prompts
import br.com.palora.tecla.core.Source
import br.com.palora.tecla.core.SourceKind
import br.com.palora.tecla.core.TeclaAction
import br.com.palora.tecla.core.TeclaException
import br.com.palora.tecla.core.TeclaHistory
import br.com.palora.tecla.core.Session
import br.com.palora.tecla.core.TeclaSessions
import br.com.palora.tecla.core.TeclaSettings
import br.com.palora.tecla.core.Turn
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.Constants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * Painel de IA que aparece no lugar da barra de sugestões, com o teclado normal embaixo.
 * As teclas digitadas enquanto ele está aberto vêm por [onHostKey] / [onHostText] e vão para o
 * campo de pedido do próprio painel (o mesmo esquema da busca de GIFs do LeanType).
 */
class TeclaAiPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    /** O que o painel precisa do teclado. */
    interface Host {
        fun inputConnection(): InputConnection?
        fun editorInfo(): EditorInfo?
        /** Muda sempre que o teclado passa para outro campo de texto. */
        fun session(): Long
        fun palette(): PanelPalette?
        fun closePanel()
        fun openApp()
        /** Últimos textos copiados (histórico de área de transferência do teclado), do mais novo ao mais antigo. Só texto. */
        fun recentClips(): List<String>
        /**
         * Sugestões do dicionário do teclado para [word]. Chamado fora da thread principal. [textBefore] é o texto
         * antes da palavra (contexto). A primeira sugestão é a própria palavra, se for válida.
         */
        fun suggestionsFor(word: String, textBefore: String): List<String>
    }

    var host: Host? = null

    private enum class Mode { COMPOSE, RESULT, HISTORY, SESSIONS, CONVERSATION }

    private val settings by lazy { TeclaSettings(context) }
    private val historyStore by lazy { TeclaHistory(context) }
    private val sessions by lazy { TeclaSessions(context) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    private var palette = PanelPalette.DARK
    private var mode = Mode.COMPOSE
    var isOpen = false
        private set

    // Origem do texto
    private var sources: List<Source> = listOf(Source.NONE)
    private var source: Source = Source.NONE

    // Pedido em andamento ou concluído
    private var runLabel = ""
    private var runIcon = "spark"
    private var runInstruction = ""
    private val turns = mutableListOf<Turn>()
    private var resultText = ""
    private var running = false
    private var thinking = false
    private var stopped = false
    private var error: TeclaException? = null
    private var startedAt = 0L
    private var elapsedMs = 0L
    private var runSession = -1L
    private var runModel = ""
    private var fromHistory = false

    // Sessão de contexto: as trocas anteriores que vão junto neste pedido (fotografadas no início,
    // para "Gerar de novo" e os ajustes não mandarem a própria troca como contexto).
    private var sessionHistory: List<Exchange> = emptyList()
    private var exchangeRecorded = false
    private var runSessionId: String? = null
    private var previewSession: Int? = null
    private var previewSessionName: String? = null
    private var previewSessions: List<Session>? = null

    // Lista de sessões: renomeando qual (null = o campo cria uma nova) e qual está pedindo confirmação para apagar.
    private var renamingId: String? = null
    private var confirmDeleteId: String? = null

    // Modo conversa: o rascunho (também guardado em arquivo, ver ConversationDraft)
    private var convMsgs = mutableListOf<Msg>()
    private var convMe: String? = null
    private var convLoaded = false
    private var convLoading = false
    private var convNeedMe = false
    private var convSpeakerMe = false
    private var convClipsOpen = false
    private var convClearConfirm = false
    private var convScroll: ScrollView? = null
    private var pendingConvScroll = -1
    private var previewConv = false
    private val mainHandler = Handler(Looper.getMainLooper())
    // Origem do Histórico, para o "voltar" retornar a ela
    private var historyFrom = Mode.COMPOSE
    private var historyFromConv = false
    // Cache da conversa reconhecida no texto de origem (não reparsear a cada render)
    private var srcConvKey: String? = null
    private var srcConvValue: List<Msg>? = null
    // Área de transferência lida uma vez ao abrir (e ao colar)
    private var clipHasText = false
    private val clearConfirmReset = Runnable {
        if (convClearConfirm) {
            convClearConfirm = false
            if (isOpen && mode == Mode.CONVERSATION) renderKeepScroll()
        }
    }

    // Pedido que veio do modo conversa: o texto da primeira mensagem do usuário e se o "voltar" retorna à conversa
    private var runPrompt: String? = null
    private var runFromConversation = false
    private var runExtra: String? = null

    // Fileira "Copiados" aberta no COMPOSE
    private var clipsOpen = false
    private var previewClips: List<String>? = null

    // Arrastar da tecla apagar
    private var deleteDragStart = -1
    private var deleteDragPos = -1

    // Views que mudam durante o streaming (o resto é refeito em render())
    private val field = CaretField(context)
    private var resultView: TextView? = null
    private var statusView: TextView? = null
    private var dotsView: DotsView? = null
    private var resultScroll: ScrollView? = null
    private var sendButton: FrameLayout? = null
    private var sendIcon: ImageView? = null
    private var sendStateKey = Int.MIN_VALUE
    private var counterView: TextView? = null
    private var suggestRow: LinearLayout? = null
    private var suggestJob: Job? = null

    private val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    init {
        orientation = VERTICAL
        // As fileiras de chips usam margem negativa para ir até a borda da tela.
        clipToPadding = false
        clipChildren = false
        field.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            maxLines = 3
            isVerticalScrollBarEnabled = false
            includeFontPadding = false
            setLineSpacing(dp(2).toFloat(), 1f)
            // Topo: com texto maior que a caixa, centralizar atrapalha a rolagem. O campo vazio fica centrado pelo
            // LayoutParams do FrameLayout em fieldRow().
            gravity = Gravity.TOP or Gravity.START
            // Recuo para o cursor caber antes da dica quando o campo está vazio.
            setPadding(dp(6), 0, 0, 0)
        }
    }

    // ---------------------------------------------------------------- ciclo de vida

    fun open() {
        isOpen = true
        mode = Mode.COMPOSE
        clipsOpen = false
        convClipsOpen = false
        convClearConfirm = false
        convNeedMe = false
        stopJob()
        resetRun()
        ensureConv()
        field.setValue("")
        host?.palette()?.let { palette = it }
        loadSources()
        render()
        field.blinking = true
        // Com TalkBack, quem não vê precisa saber que as teclas agora vão para o pedido, e não para o app.
        announce("Painel de IA aberto. O que você digitar vai para o pedido da IA.")
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        stopJob()
        suggestJob?.cancel()
        removeCallbacks(clearConfirmReset)
        convClearConfirm = false
        field.blinking = false
        deleteDragStart = -1
        deleteDragPos = -1
    }

    override fun onDetachedFromWindow() {
        close()
        scope.coroutineContext.cancelChildren()
        super.onDetachedFromWindow()
    }

    /** Só para as capturas de tela da CI: monta um estado sem rede nem campo de texto. */
    fun showPreview(
        palette: PanelPalette,
        source: Source,
        prompt: String = "",
        result: String? = null,
        label: String = "Responder",
        icon: String = "answer",
        streaming: Boolean = false,
        error: String? = null,
        history: Boolean = false,
        notReady: Boolean = false,
        sessionCount: Int? = null,
        usedContext: Boolean = false,
        sessionName: String? = null,
        sessionsList: List<Session>? = null,
        conversation: List<Msg>? = null,
        conversationMe: String? = null,
    ) {
        this.palette = palette
        previewConv = true
        convLoaded = true
        convMsgs = (conversation ?: emptyList()).toMutableList()
        convMe = conversationMe
        isOpen = true
        previewNotReady = notReady
        previewSession = sessionCount
        previewSessionName = sessionName
        previewSessions = sessionsList
        sessionHistory = if (usedContext) listOf(Exchange(0, "", "", "")) else emptyList()
        sources = listOf(source, Source.NONE).distinctBy { it.kind }
        this.source = source
        field.setValue(prompt)
        field.caretColor = palette.accent
        runLabel = label
        runIcon = icon
        resultText = result.orEmpty()
        running = streaming
        this.error = error?.let { TeclaException(it, TeclaException.Kind.KEY) }
        elapsedMs = 1400
        runModel = "gpt-6-luna"
        mode = when {
            conversation != null -> Mode.CONVERSATION
            sessionsList != null -> Mode.SESSIONS
            history -> Mode.HISTORY
            result != null || error != null || streaming -> Mode.RESULT
            else -> Mode.COMPOSE
        }
        render()
        field.blinking = true
    }

    private var previewNotReady: Boolean? = null
    private val ready: Boolean get() = previewNotReady?.not() ?: settings.isReady

    private fun resetRun() {
        turns.clear()
        resultText = ""
        running = false
        thinking = false
        stopped = false
        error = null
        fromHistory = false
        runLabel = ""
        runInstruction = ""
        sessionHistory = emptyList()
        exchangeRecorded = false
        runPrompt = null
        runFromConversation = false
        runExtra = null
    }

    // ---------------------------------------------------------------- origem do texto

    private fun loadSources() {
        val ic = host?.inputConnection()
        val selected = runCatching { ic?.getSelectedText(0)?.toString() }.getOrNull().orEmpty()
        val before = runCatching { ic?.getTextBeforeCursor(MAX_FIELD_CHARS, 0)?.toString() }.getOrNull().orEmpty()
        val after = runCatching { ic?.getTextAfterCursor(MAX_FIELD_CHARS, 0)?.toString() }.getOrNull().orEmpty()
        val fieldText = before + selected + after
        val clip = readClipboard()
        clipHasText = clip != null && clip.first.isNotBlank()

        val list = mutableListOf<Source>()
        if (selected.isNotBlank()) list += Source(SourceKind.SELECTION, selected)
        if (clip != null && clip.first.isNotBlank()) list += Source(SourceKind.CLIPBOARD, clip.first)
        if (fieldText.isNotBlank() && fieldText.trim() != selected.trim()) list += Source(SourceKind.FIELD, fieldText)
        list += Source.NONE
        sources = list

        val clipRecent = clip != null && clip.second > 0 && System.currentTimeMillis() - clip.second < RECENT_CLIP_MS
        source = when {
            selected.isNotBlank() -> list.first { it.kind == SourceKind.SELECTION }
            clip != null && clip.first.isNotBlank() && settings.preferClipboard && (fieldText.isBlank() || clipRecent) ->
                list.first { it.kind == SourceKind.CLIPBOARD }
            fieldText.isNotBlank() -> list.first { it.kind == SourceKind.FIELD }
            clip != null && clip.first.isNotBlank() -> list.first { it.kind == SourceKind.CLIPBOARD }
            else -> Source.NONE
        }
    }

    /** Texto copiado e quando foi copiado (0 se o Android não informa). */
    private fun readClipboard(): Pair<String, Long>? = try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        if (clip == null || clip.itemCount == 0) null else {
            val text = clip.getItemAt(0).text?.toString().orEmpty()
            val time = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) clip.description.timestamp else 0L
            text to time
        }
    } catch (e: Exception) {
        null
    }

    private fun cycleSource() {
        if (sources.size <= 1) return
        val i = sources.indexOfFirst { it.kind == source.kind }
        source = sources[(i + 1) % sources.size]
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        render()
        announce("Origem: ${source.kind.label}")
    }

    // ---------------------------------------------------------------- entrada vinda do teclado

    fun onHostKey(code: Int): Boolean {
        if (!isOpen || mode == Mode.HISTORY) return isOpen
        when {
            code == KeyCode.DELETE || code == -5 -> {
                deleteDragStart = -1
                field.deleteBack()
                updateSendButton()
                updateCounter()
                scheduleSuggestions()
                return true
            }
            code == Constants.CODE_ENTER || code == '\n'.code -> {
                submitField()
                return true
            }
            code == KeyCode.CLIPBOARD_PASTE -> {
                pasteIntoField()
                return true
            }
            code == KeyCode.ARROW_LEFT -> return field.moveCaret(-1).also { if (it) scheduleSuggestions() }
            code == KeyCode.ARROW_RIGHT -> return field.moveCaret(1).also { if (it) scheduleSuggestions() }
            code >= 32 -> {
                insertIntoField(String(Character.toChars(code)))
                return true
            }
            else -> return false
        }
    }

    fun onHostText(text: String): Boolean {
        if (!isOpen) return false
        if (mode == Mode.HISTORY) return true
        insertIntoField(text)
        return true
    }

    // ---------------------------------------------------------------- modo conversa

    /**
     * Carrega o rascunho fora da thread principal, pela mesma fila que grava. Até terminar, a conversa fica
     * "carregando" (chip sem contador); o que for adicionado nesse meio-tempo é preservado.
     */
    private fun ensureConv() {
        if (convLoaded || convLoading) return
        convLoading = true
        ConversationDraft.loadAsync(context) { st ->
            mainHandler.post { onConvLoaded(st) }
        }
    }

    private fun onConvLoaded(st: ConversationState) {
        if (convLoaded) return
        convLoading = false
        convLoaded = true
        val added = convMsgs.toList()
        if (added.isEmpty()) {
            convMsgs = st.msgs.toMutableList()
            if (convMe == null) convMe = st.me
        } else {
            convMsgs = (st.msgs + added).takeLast(ConversationDraft.MAX_MSGS).toMutableList()
            if (convMe == null) convMe = st.me
            persistConv()
        }
        if (isOpen && (mode == Mode.COMPOSE || mode == Mode.CONVERSATION)) {
            if (mode == Mode.CONVERSATION) pendingConvScroll = -1
            render()
        }
    }

    private fun persistConv() {
        if (previewConv) return
        ConversationDraft.saveAsync(context.applicationContext, ConversationState(convMsgs.toList(), convMe))
    }

    /** Texto de origem que parece uma conversa copiada do WhatsApp (2 ou mais mensagens com autor). */
    private fun sourceConversation(): List<Msg>? {
        if (source.kind == SourceKind.NONE || source.text.length < 20) return null
        val text = source.text
        if (text == srcConvKey) return srcConvValue
        val parsed = ConversationParser.parse(text.takeLast(MAX_SOURCE_PARSE_CHARS)).takeIf { ConversationParser.isConversation(it) }
        srcConvKey = text
        srcConvValue = parsed
        return parsed
    }

    private fun openConversation(initial: List<Msg>? = null) {
        ensureConv()
        stopJob()
        running = false
        convClipsOpen = false
        convNeedMe = false
        mode = Mode.CONVERSATION
        field.setValue("")
        if (initial != null) addMsgs(initial, rerender = false)
        pendingConvScroll = -1
        render()
    }

    /**
     * Acrescenta mensagens ao rascunho (as mais antigas saem acima de [ConversationDraft.MAX_MSGS]).
     * Com [skipRepeat], só entra o que ainda não está no rascunho ([ConversationParser.mergeNew]): colar de novo
     * uma conversa atualizada acrescenta só as mensagens novas.
     */
    private fun addMsgs(list: List<Msg>, skipRepeat: Boolean = true, rerender: Boolean = true): Boolean {
        val all = list
            .map { it.copy(text = it.text.trim().take(ConversationDraft.MAX_MSG_CHARS)) }
            .filter { it.text.isNotEmpty() }
        if (all.isEmpty()) return false
        val fresh = if (skipRepeat) ConversationParser.mergeNew(convMsgs, all) else all
        if (fresh.isEmpty()) {
            toast("Já está na conversa.")
            return false
        }
        convMsgs.addAll(fresh)
        while (convMsgs.size > ConversationDraft.MAX_MSGS) convMsgs.removeAt(0)
        pendingConvScroll = -1
        persistConv()
        if (rerender) render()
        return true
    }

    private fun renderKeepScroll() {
        pendingConvScroll = convScroll?.scrollY ?: -1
        render()
    }

    private fun toggleMsg(index: Int) {
        val m = convMsgs.getOrNull(index) ?: return
        convMsgs[index] = m.copy(fromMe = !m.fromMe)
        persistConv()
        renderKeepScroll()
    }

    private fun removeMsg(index: Int) {
        if (index !in convMsgs.indices) return
        convMsgs.removeAt(index)
        persistConv()
        renderKeepScroll()
    }

    /** Marca (ou desmarca, se já era) todas as mensagens daquele autor como minhas. */
    private fun setMe(name: String) {
        convNeedMe = false
        convMe = if (convMe == name) null else name
        convMsgs = ConversationParser.markMe(convMsgs, convMe ?: "").toMutableList()
        persistConv()
        renderKeepScroll()
    }

    /** Primeiro toque pede confirmação; o segundo (em até 3 s) apaga o rascunho. */
    private fun clearConversation() {
        if (!convClearConfirm) {
            convClearConfirm = true
            removeCallbacks(clearConfirmReset)
            postDelayed(clearConfirmReset, 3000)
            renderKeepScroll()
            announce("Toque de novo em Apagar tudo, em até 3 segundos, para apagar a conversa.")
            return
        }
        removeCallbacks(clearConfirmReset)
        convClearConfirm = false
        convMsgs.clear()
        convMe = null
        convNeedMe = false
        convClipsOpen = false
        persistConv()
        pendingConvScroll = -1
        render()
    }

    /** Cola o que está copiado: várias mensagens com autor entram todas; senão, uma mensagem de quem está falando. */
    private fun convPaste() {
        val clip = readClipboard()?.first.orEmpty().trim()
        clipHasText = clip.isNotEmpty()
        if (clip.isEmpty()) {
            toast("Não há texto copiado.")
            return
        }
        val parsed = ConversationParser.parse(clip)
        when {
            ConversationParser.isConversation(parsed) ->
                addMsgs(convMe?.let { me -> ConversationParser.markMe(parsed, me) } ?: parsed)
            parsed.size == 1 && parsed[0].author != null -> {
                val m = parsed[0]
                addMsgs(listOf(Msg(convSpeakerMe || m.author == convMe, m.text, m.author)))
            }
            else -> addMsgs(listOf(Msg(convSpeakerMe, clip)))
        }
    }

    /** Copiados recentes que ainda não estão no rascunho. */
    private fun freshClips(): List<String> {
        val have = convMsgs.map { it.text.trim() }.toSet()
        return recentClips().map { it.trim() }.filter { it.isNotEmpty() && it !in have }.distinct()
    }

    /** [extraText]: instrução extra já em mãos (ex.: o que foi digitado depois de um erro); senão, o texto do campo. */
    private fun suggestReply(extraText: String? = null) {
        if (running || convMsgs.isEmpty()) return
        // Conversa colada com 2+ autores e nenhum meu: não dá para saber quem responde. Pede para marcar "Eu sou".
        if (ConversationParser.authors(convMsgs).size >= 2 && convMsgs.none { it.fromMe }) {
            convNeedMe = true
            toast("Toque no seu nome em “Eu sou”")
            renderKeepScroll()
            return
        }
        convNeedMe = false
        val extra = (extraText ?: field.value).trim().ifEmpty { null }
        val prompt = Prompts.conversation(convMsgs.toList(), extra)
        runExtra = extra
        startRun("Conversa", "chat", extra.orEmpty(), prompt)
    }

    private fun maxConvHeight(): Int = min(dp(220), (resources.displayMetrics.heightPixels * 0.26f).toInt())

    /** As peças do modo conversa, de cima para baixo (o campo do pedido vem depois, em render()). */
    private fun conversationViews(): List<View> {
        val views = mutableListOf<View>()
        views += conversationList()
        val authors = ConversationParser.authors(convMsgs)
        if (authors.isNotEmpty()) {
            views += chipsRow(
                authors.map { a -> Chip(a, null, active = a == convMe) { setMe(a) } },
                "Eu sou:",
                highlight = convNeedMe && convMe == null,
            )
        }
        val fresh = freshClips()
        val tools = mutableListOf(
            Chip("Outra pessoa", "person", active = !convSpeakerMe) { convSpeakerMe = false; renderKeepScroll() },
            Chip("Eu", null, active = convSpeakerMe) { convSpeakerMe = true; renderKeepScroll() },
            Chip("Colar", "clipboard") { convPaste() },
        )
        if (fresh.isNotEmpty()) {
            tools += Chip("Copiados (${fresh.size})", null, active = convClipsOpen) {
                convClipsOpen = !convClipsOpen
                renderKeepScroll()
            }
        }
        views += chipsRow(tools)
        if (convClipsOpen && fresh.isNotEmpty()) {
            val clipChips = mutableListOf<Chip>()
            clipChips += Chip("Adicionar todos (${fresh.size})", null, active = true) {
                convClipsOpen = false
                // O histórico vem do mais novo para o mais antigo; na conversa entram na ordem em que foram copiados.
                addMsgs(fresh.reversed().map { Msg(convSpeakerMe, it) }, skipRepeat = false)
            }
            fresh.forEach { c -> clipChips += Chip(oneLine(c), null) { addMsgs(listOf(Msg(convSpeakerMe, c))) } }
            views += chipsRow(clipChips)
        }
        val has = convMsgs.isNotEmpty()
        val suggest = button("Sugerir resposta", primary = has, iconRes = R.drawable.tecla_ic_spark) { suggestReply() }
        suggest.layoutParams = (suggest.layoutParams as LayoutParams).apply { topMargin = dp(8) }
        suggest.isEnabled = has
        suggest.alpha = if (has) 1f else 0.45f
        views += suggest
        views += text("Com texto no campo, ele vai como instrução extra ao tocar em Sugerir resposta.", 12f, palette.muted).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(5), dp(8), 0)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        return views
    }

    private fun conversationList(): View {
        val scroll = BoundedScrollView(context, maxConvHeight()).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) }
        }
        val col = LinearLayout(context).apply { orientation = VERTICAL }
        if (convMsgs.isEmpty()) {
            val empty = card()
            empty.addView(text("Monte a conversa", 15f, palette.text, bold = true))
            empty.addView(text(
                "Cole a conversa do WhatsApp, copie as mensagens uma a uma (Instagram, Telegram…) ou digite aqui embaixo. " +
                    "Depois toque em Sugerir resposta.",
                13.5f, palette.muted,
            ).apply { setPadding(0, dp(4), 0, 0) })
            col.addView(empty)
        }
        // Só as últimas mensagens vão para a lista (o rascunho guarda até 200); as outras ficam como uma linha de aviso.
        val hidden = (convMsgs.size - MAX_SHOWN_MSGS).coerceAtLeast(0)
        if (hidden > 0) {
            col.addView(text("+$hidden mensagens anteriores", 12f, palette.muted).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(2), 0, dp(8))
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            })
        }
        convMsgs.forEachIndexed { i, m -> if (i >= hidden) col.addView(convBubble(i, m)) }
        scroll.addView(col)
        convScroll = scroll
        val target = pendingConvScroll
        pendingConvScroll = -1
        // A rolagem é ajustada antes do primeiro desenho (e o ouvinte se remove), para a lista não piscar.
        scroll.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val vto = scroll.viewTreeObserver
                if (vto.isAlive) vto.removeOnPreDrawListener(this)
                val content = scroll.getChildAt(0) ?: return true
                val max = (content.height - scroll.height).coerceAtLeast(0)
                scroll.scrollTo(0, if (target < 0) max else target.coerceAtMost(max))
                return true
            }
        })
        return scroll
    }

    /** Balão da conversa: outra pessoa à esquerda, eu à direita. Toque troca de lado; o "×" remove. */
    private fun convBubble(index: Int, m: Msg): View {
        val mine = m.fromMe
        val wrap = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = if (mine) Gravity.END else Gravity.START
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(5) }
        }
        val author = m.author.orEmpty()
        if (!mine && author.isNotBlank()) {
            wrap.addView(text(author, 11.5f, palette.muted, bold = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(10), 0, 0, dp(2))
            })
        }
        val line = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val bubble = text(m.text.trim(), 14f, if (mine) palette.onAccentSoft else palette.text).apply {
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = (resources.displayMetrics.widthPixels - dp(110)).coerceAtLeast(dp(120))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rippled(round(if (mine) palette.accentSoft else palette.surface, 16f), 16f)
            contentDescription = (if (mine) "Eu" else author.ifBlank { "Outra pessoa" }) + ": " + m.text.take(200)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                toggleMsg(index)
            }
            a11y(clickLabel = "trocar de quem é a mensagem")
        }
        val remove = FrameLayout(context).apply {
            background = rippled(null, 18f)
            contentDescription = "Remover a mensagem"
            setOnClickListener { removeMsg(index) }
            a11y()
            addView(ImageView(context).apply {
                setImageResource(R.drawable.tecla_ic_close)
                imageTintList = ColorStateList.valueOf(palette.muted)
                layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
            })
        }
        if (mine) {
            line.addView(remove, LayoutParams(dp(36), dp(36)))
            line.addView(bubble, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        } else {
            line.addView(bubble, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            line.addView(remove, LayoutParams(dp(36), dp(36)))
        }
        wrap.addView(line)
        return wrap
    }

    // ---------------------------------------------------------------- sugestões de palavras

    private fun isWordChar(c: Char) = c.isLetter() || c == '\'' || c == '’'

    /** Início e fim da palavra em que o cursor está (ou que acabou de ser digitada); start == end se não há. */
    private fun wordBounds(value: String, caret: Int): Pair<Int, Int> {
        val c = caret.coerceIn(0, value.length)
        var start = c
        while (start > 0 && isWordChar(value[start - 1])) start--
        var end = c
        while (end < value.length && isWordChar(value[end])) end++
        // aspas simples soltas nas pontas não fazem parte da palavra
        while (start < end && (value[start] == '\'' || value[start] == '’')) start++
        while (end > start && (value[end - 1] == '\'' || value[end - 1] == '’')) end--
        if (start >= c || end - start > MAX_SUGGEST_WORD) return c to c
        return start to end
    }

    /** Busca as sugestões da palavra sob o cursor fora da thread principal (espera 80 ms; a busca anterior é cancelada). */
    private fun scheduleSuggestions() {
        suggestJob?.cancel()
        val row = suggestRow ?: return
        if (mode == Mode.SESSIONS || mode == Mode.HISTORY) {
            row.visibility = GONE
            return
        }
        val value = field.value
        val caret = field.caret
        // INVISIBLE (e não GONE) reserva a altura: o painel não muda de tamanho enquanto se digita.
        row.visibility = if (value.isEmpty()) INVISIBLE else VISIBLE
        val h = host
        val (start, end) = wordBounds(value, caret)
        if (h == null || start >= end) {
            row.removeAllViews()
            return
        }
        val word = value.substring(start, end)
        val before = value.substring(maxOf(0, start - 200), start)
        suggestJob = scope.launch {
            delay(80)
            val list = try {
                withContext(Dispatchers.Default) { h.suggestionsFor(word, before) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emptyList()
            }
            // O texto pode ter mudado enquanto a busca rodava: só mostra se ainda é a mesma palavra.
            if (field.value == value && field.caret == caret) showSuggestions(list.take(3), value, start, end, word)
        }
    }

    private fun showSuggestions(list: List<String>, snapshot: String, start: Int, end: Int, word: String) {
        val row = suggestRow ?: return
        row.removeAllViews()
        list.forEachIndexed { i, s ->
            val isTyped = s == word
            row.addView(TextView(context).apply {
                text = s
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTextColor(if (isTyped) palette.muted else palette.text)
                typeface = medium
                includeFontPadding = false
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(8), dp(4), dp(8), dp(4))
                minHeight = dp(32)
                background = rippled(round(palette.surface, 16f), 16f)
                contentDescription = "Trocar por $s"
                a11y()
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(6) }
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    applySuggestion(s, snapshot, start, end)
                }
            })
        }
    }

    /**
     * Troca a palavra (do começo ao fim dela) pela sugestão e um espaço. Sem espaço extra se o próximo caractere
     * já é um espaço (que é aproveitado), outro espaço em branco ou pontuação.
     */
    private fun applySuggestion(suggestion: String, snapshot: String, start: Int, end: Int) {
        val v = field.value
        if (v != snapshot || start < 0 || start > end || end > v.length) return
        val next = if (end < v.length) v[end] else null
        val consumeSpace = next == ' '
        val to = if (consumeSpace) end + 1 else end
        val addSpace = consumeSpace || next == null || !(next.isWhitespace() || next in NO_SPACE_BEFORE)
        val replacement = if (addSpace) "$suggestion " else suggestion
        if (v.length - (to - start) + replacement.length > maxFieldChars()) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            return
        }
        field.replaceRange(start, to, replacement)
        updateSendButton()
        updateCounter()
        scheduleSuggestions()
    }

    /** Cola o que está na área de transferência no cursor do campo. */
    private fun pasteIntoField() {
        val clip = readClipboard()?.first.orEmpty()
        clipHasText = clip.isNotBlank()
        if (clip.isEmpty()) {
            toast("Não há texto copiado.")
            return
        }
        insertIntoField(clip)
    }

    private fun recentClips(): List<String> =
        previewClips ?: runCatching { host?.recentClips() }.getOrNull().orEmpty()
            .filter { it.isNotBlank() }.take(MAX_RECENT_CLIPS)

    private fun oneLine(text: String, max: Int = 30): String {
        val t = text.trim().replace(Regex("\\s+"), " ")
        return if (t.length > max) t.take(max).trimEnd() + "…" else t
    }

    /** Põe o texto no cursor do campo respeitando o limite. No limite, vibra de leve em vez de ignorar em silêncio. */
    private fun insertIntoField(raw: String) {
        val text = raw.replace("\r\n", "\n").replace('\r', '\n')
        if (text.isEmpty()) return
        val room = maxFieldChars() - field.value.length
        if (room <= 0) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            announceLimit()
            updateCounter()
            return
        }
        var piece = text.take(room)
        // Não corta um par substituto (emoji) no meio.
        if (piece.isNotEmpty() && piece.length < text.length && Character.isHighSurrogate(piece.last())) piece = piece.dropLast(1)
        if (piece.isNotEmpty()) field.insert(piece)
        if (piece.length < text.length) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            announceLimit()
        }
        updateSendButton()
        updateCounter()
        scheduleSuggestions()
    }

    fun onMoveCursor(steps: Int): Boolean = isOpen && field.moveCaret(steps).also { if (it) scheduleSuggestions() }

    fun onMoveDeletePointer(stepsX: Int, stepsY: Int) {
        if (field.isEmpty()) return
        if (deleteDragStart == -1) {
            deleteDragStart = field.caret
            deleteDragPos = field.caret
        }
        deleteDragPos = when {
            stepsY < 0 -> 0
            stepsY > 0 -> deleteDragStart
            else -> field.offsetFrom(deleteDragPos, stepsX)
        }
        field.markForDeletion(minOf(deleteDragStart, deleteDragPos), maxOf(deleteDragStart, deleteDragPos))
    }

    fun onUpWithDeletePointerActive() {
        if (deleteDragStart != -1) field.commitMarkedDeletion()
        deleteDragStart = -1
        deleteDragPos = -1
        updateSendButton()
        updateCounter()
        scheduleSuggestions()
    }

    private fun maxFieldChars() = when (mode) {
        Mode.SESSIONS -> TeclaSessions.MAX_NAME
        // O mesmo limite por mensagem que addMsgs usa: nada digitado é cortado ao entrar no rascunho.
        Mode.CONVERSATION -> ConversationDraft.MAX_MSG_CHARS
        else -> MAX_PROMPT_CHARS
    }

    private fun submitField() {
        val text = field.value.trim()
        if (mode == Mode.SESSIONS) {
            submitSessionName(text)
            return
        }
        if (mode == Mode.CONVERSATION) {
            // Enter no modo conversa adiciona a mensagem de quem está falando; a IA só é chamada em "Sugerir resposta"
            // (e o texto do campo, se houver, vai como instrução extra).
            if (text.isNotEmpty() && addMsgs(listOf(Msg(convSpeakerMe, text)), skipRepeat = false, rerender = false)) {
                field.setValue("")
                render()
            }
            return
        }
        if (running) return
        if (text.isEmpty()) return
        if (mode == Mode.RESULT && resultText.isNotBlank() && error == null) {
            refine(text)
        } else if (mode == Mode.RESULT && runFromConversation && !fromHistory && convMsgs.isNotEmpty()) {
            // Erro (ou resposta vazia) num pedido de conversa: refaz o pedido da conversa com o texto como instrução extra.
            suggestReply(text)
        } else {
            startRun(text.take(48), "spark", text)
        }
    }

    // ---------------------------------------------------------------- pedidos

    private fun startRun(label: String, icon: String, instruction: String, conversationPrompt: String? = null) {
        if (!ready) {
            host?.openApp()
            return
        }
        turns.clear()
        runPrompt = conversationPrompt
        runFromConversation = conversationPrompt != null
        runLabel = label
        runIcon = icon
        runInstruction = instruction
        fromHistory = false
        exchangeRecorded = false
        val active = activeSession()
        runSessionId = active?.id
        sessionHistory = active?.let { TeclaSessions.fit(it.exchanges) } ?: emptyList()
        request()
    }

    private fun refine(followUp: String) {
        if (resultText.isBlank() || running) return
        turns += Turn(resultText, followUp)
        request()
    }

    private fun request() {
        stopJob()
        mode = Mode.RESULT
        running = true
        thinking = false
        stopped = false
        error = null
        resultText = ""
        startedAt = SystemClock.elapsedRealtime()
        runSession = host?.session() ?: -1L
        field.setValue("")
        render()
        announce("Gerando a resposta.")

        val cfg = settings.snapshot()
        runModel = cfg.model
        val messages = Prompts.build(settings.personal, runInstruction, source, turns, sessionHistory, runPrompt)
        val buffer = StringBuilder()
        job = scope.launch {
            try {
                ChatClient.stream(cfg, messages).collect { ev ->
                    when (ev) {
                        is ChatEvent.Thinking -> {
                            thinking = true
                            updateStatus()
                        }
                        is ChatEvent.Delta -> {
                            thinking = false
                            buffer.append(ev.text)
                            resultText = buffer.toString()
                            updateStreaming()
                        }
                        is ChatEvent.Done -> Unit
                    }
                }
                resultText = Prompts.clean(buffer.toString())
                if (resultText.isBlank()) {
                    error = TeclaException("A IA não devolveu texto. Tente de novo ou escolha outro modelo.")
                } else {
                    saveHistory()
                    recordExchange()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: TeclaException) {
                error = e
            } catch (e: Exception) {
                error = TeclaException(e.message ?: "Erro inesperado.")
            }
            running = false
            thinking = false
            elapsedMs = SystemClock.elapsedRealtime() - startedAt
            render()
            // A resposta chega aos poucos; o leitor de tela fala uma vez só, no fim, com o começo dela.
            val err = error
            if (err != null) announce("Não deu certo. " + err.userMessage)
            else announce("Resposta pronta. " + resultText.take(ANNOUNCE_CHARS))
        }
    }

    /** Botão de parar: o que já chegou fica na tela e pode ser usado. */
    private fun stopRun() {
        if (!running) return
        stopJob()
        running = false
        thinking = false
        elapsedMs = SystemClock.elapsedRealtime() - startedAt
        resultText = Prompts.clean(resultText)
        if (resultText.isBlank()) {
            mode = if (runFromConversation) Mode.CONVERSATION else Mode.COMPOSE
            if (turns.isNotEmpty()) {
                resultText = turns.removeAt(turns.lastIndex).answer
                mode = Mode.RESULT
            }
        } else {
            stopped = true
        }
        render()
        announce("Parado.")
    }

    private fun stopJob() {
        job?.cancel()
        job = null
    }

    /** Guarda a troca na sessão escolhida quando o pedido começou. Ajustes e "Gerar de novo" só trocam a resposta. */
    private fun recordExchange() {
        if (fromHistory || previewSession != null) return
        val id = runSessionId ?: return
        runCatching {
            if (!exchangeRecorded) {
                val user = runPrompt?.let { Prompts.conversationForHistory(it) } ?: Prompts.userForHistory(runInstruction, source)
                sessions.add(id, Exchange(System.currentTimeMillis(), runLabel, user, resultText))
                exchangeRecorded = true
            } else {
                sessions.replaceLastAnswer(id, resultText)
            }
        }
    }

    private fun activeSession(): Session? = if (previewSession != null) null else runCatching { sessions.active() }.getOrNull()

    /** -1 = sem sessão escolhida; senão, quantas trocas ela já tem. */
    private fun sessionCount(): Int = previewSession ?: (activeSession()?.exchanges?.size ?: -1)

    private fun sessionName(): String = previewSessionName ?: activeSession()?.name ?: TeclaSessions.DEFAULT_NAME

    private fun sessionList(): List<Session> = previewSessions ?: runCatching { sessions.all() }.getOrDefault(emptyList())

    /** Abre a lista de sessões. Nada é criado aqui: criar é sempre pelo campo, com um toque. */
    private fun openSessions() {
        stopJob()
        running = false
        renamingId = null
        confirmDeleteId = null
        mode = Mode.SESSIONS
        field.setValue("")
        render()
    }

    private fun selectSession(id: String?) {
        if (previewSessions == null) sessions.select(id)
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        mode = Mode.COMPOSE
        field.setValue("")
        render()
    }

    /** Primeiro toque na lixeira pede confirmação; o segundo apaga. */
    private fun deleteSession(id: String) {
        if (confirmDeleteId != id) {
            confirmDeleteId = id
            render()
            announce("Toque em Apagar de novo para confirmar.")
            return
        }
        if (previewSessions == null) sessions.delete(id)
        confirmDeleteId = null
        if (renamingId == id) {
            renamingId = null
            field.setValue("")
        }
        render()
    }

    private fun beginRename(s: Session) {
        renamingId = s.id
        confirmDeleteId = null
        field.setValue(s.name)
        render()
    }

    private fun submitSessionName(text: String) {
        if (previewSessions != null) return
        val renaming = renamingId
        if (renaming != null) {
            sessions.rename(renaming, text)
            renamingId = null
            field.setValue("")
            render()
            return
        }
        val name = text.ifBlank { "Sessão ${sessions.all().size + 1}" }
        sessions.create(name)
        toast("Sessão \"${TeclaSessions.cleanName(name)}\" criada e escolhida.")
        mode = Mode.COMPOSE
        field.setValue("")
        render()
    }

    private fun saveHistory() {
        if (!settings.historyEnabled) return
        val entry = HistoryEntry(
            time = System.currentTimeMillis(),
            action = runLabel,
            sourceKind = if (runFromConversation) SourceKind.NONE else source.kind,
            sourcePreview = if (runFromConversation) convMsgs.takeLast(2).joinToString(" / ") { it.text }.take(200) else source.text.take(200),
            result = resultText,
            model = runModel,
        )
        scope.launch(Dispatchers.IO) { runCatching { historyStore.add(entry) } }
    }

    // ---------------------------------------------------------------- aplicar a resposta

    /** Substituir só faz sentido quando o texto veio do próprio campo. */
    private val canReplace: Boolean
        get() = !fromHistory && !runFromConversation && (source.kind == SourceKind.SELECTION || source.kind == SourceKind.FIELD)

    private fun applyResult(replace: Boolean) {
        if (!isOpen) return
        val text = resultText.trim()
        if (text.isEmpty()) return
        val h = host
        val ic = h?.inputConnection()
        if (h == null || ic == null || (runSession != -1L && h.session() != runSession && !fromHistory)) {
            copy(text)
            toast("O campo de texto mudou. A resposta foi copiada.")
            rememberReplyInDraft(text)
            h?.closePanel()
            return
        }
        ic.beginBatchEdit()
        try {
            ic.finishComposingText()
            if (replace && source.kind == SourceKind.SELECTION) {
                val sel = ic.getSelectedText(0)
                if (!sel.isNullOrEmpty()) ic.commitText(text, 1) else insertSmart(ic, text)
            } else if (replace && source.kind == SourceKind.FIELD) {
                val selected = ic.performContextMenuAction(android.R.id.selectAll)
                if (selected) {
                    ic.commitText(text, 1)
                } else {
                    val before = ic.getTextBeforeCursor(MAX_FIELD_CHARS, 0)?.length ?: 0
                    val after = ic.getTextAfterCursor(MAX_FIELD_CHARS, 0)?.length ?: 0
                    ic.deleteSurroundingText(before, after)
                    ic.commitText(text, 1)
                }
            } else {
                insertSmart(ic, text)
            }
        } finally {
            ic.endBatchEdit()
        }
        // A resposta inserida entra no rascunho como mensagem minha, para a conversa seguir de onde parou.
        rememberReplyInDraft(text)
        h.closePanel()
    }

    private fun rememberReplyInDraft(text: String) {
        if (runFromConversation && !fromHistory) addMsgs(listOf(Msg(true, text)), skipRepeat = false, rerender = false)
    }

    private fun insertSmart(ic: InputConnection, text: String) {
        val before = ic.getTextBeforeCursor(1, 0)?.toString().orEmpty()
        val needsSpace = before.isNotEmpty() && !before.last().isWhitespace() && !text.first().isWhitespace()
        ic.commitText(if (needsSpace) " $text" else text, 1)
    }

    private fun copy(text: String) {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Tecla", text))
        }
    }

    private fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    // ---------------------------------------------------------------- desenho

    private fun render() {
        removeAllViews()
        resultView = null
        statusView = null
        dotsView = null
        resultScroll = null
        setBackgroundColor(palette.background)
        setPadding(dp(10), dp(4), dp(10), dp(8))
        // Título de painel: o TalkBack anuncia quando muda (Tecla IA, Histórico, Sessões, Conversa).
        ViewCompat.setAccessibilityPaneTitle(this, panelTitle())
        field.setTextColor(palette.text)
        field.setHintTextColor(palette.muted)
        field.caretColor = palette.accent

        addView(header())
        when (mode) {
            Mode.COMPOSE -> {
                addView(if (ready) sourceCard() else setupCard())
                if (ready) {
                    val clips = recentClips()
                    val chips = mutableListOf<Chip>()
                    ensureConv()
                    val fromSource = sourceConversation()
                    if (fromSource != null) {
                        chips += Chip("Parece uma conversa — abrir no modo conversa", "chat", active = true) {
                            openConversation(convMe?.let { me -> ConversationParser.markMe(fromSource, me) } ?: fromSource)
                        }
                    }
                    chips += Chip(if (convLoaded && convMsgs.isNotEmpty()) "Conversa (${convMsgs.size})" else "Conversa", "chat") { openConversation() }
                    if (clips.isNotEmpty()) {
                        chips += Chip("Copiados (${clips.size})", "clipboard", active = clipsOpen) {
                            clipsOpen = !clipsOpen
                            render()
                        }
                    }
                    settings.actionsOrPreview().forEach { a -> chips += Chip(a.label, a.icon) { startRun(a.label, a.icon, a.instruction) } }
                    addView(chipsRow(chips))
                    if (clipsOpen && clips.isNotEmpty()) {
                        addView(chipsRow(clips.map { c -> Chip(oneLine(c), null) { insertIntoField(c) } }))
                    }
                }
            }
            Mode.RESULT -> {
                addView(resultCard())
                if (!running && error == null && resultText.isNotBlank()) {
                    addView(chipsRow(REFINE.map { (label, prompt) -> Chip(label, null) { refine(prompt) } }))
                }
            }
            Mode.HISTORY -> addView(historyList())
            Mode.SESSIONS -> addView(sessionsList())
            Mode.CONVERSATION -> conversationViews().forEach { addView(it) }
        }
        if (mode != Mode.HISTORY && ready) addView(fieldRow())
    }

    /**
     * Sobe um nível dentro do painel (o botão voltar do cabeçalho e o voltar do sistema). false = já está no nível
     * de cima (COMPOSE) e o painel não faz nada.
     */
    fun onBack(): Boolean {
        if (!isOpen || mode == Mode.COMPOSE) return false
        goBack()
        return true
    }

    private fun goBack() {
        stopJob()
        running = false
        var restore = ""
        mode = when (mode) {
            Mode.RESULT -> when {
                runFromConversation && !fromHistory -> {
                    restore = runExtra.orEmpty()
                    Mode.CONVERSATION
                }
                fromHistory -> Mode.HISTORY
                else -> Mode.COMPOSE
            }
            Mode.HISTORY -> when {
                historyFrom == Mode.RESULT && !fromHistory && (resultText.isNotBlank() || error != null) -> Mode.RESULT
                historyFromConv -> Mode.CONVERSATION
                else -> Mode.COMPOSE
            }
            else -> Mode.COMPOSE
        }
        if (mode != Mode.RESULT) field.setValue(restore)
        if (mode == Mode.CONVERSATION) pendingConvScroll = -1
        render()
    }

    private fun TeclaSettings.actionsOrPreview(): List<TeclaAction> =
        if (previewNotReady != null) br.com.palora.tecla.core.DefaultActions.list else actions

    private fun header(): View {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // Altura mínima, e não fixa: com a fonte do sistema grande o título não é cortado.
            minimumHeight = dp(44)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        val leftIcon = if (mode == Mode.COMPOSE) R.drawable.tecla_ic_chevron_down else R.drawable.tecla_ic_back
        val leftDesc = if (mode == Mode.COMPOSE) "Fechar o painel de IA" else "Voltar"
        row.addView(iconButton(leftIcon, leftDesc, palette.icon) {
            if (mode == Mode.COMPOSE) host?.closePanel() else goBack()
        })
        row.addView(ImageView(context).apply {
            setImageResource(R.drawable.tecla_ic_spark)
            imageTintList = ColorStateList.valueOf(PanelPalette.SPARK)
            layoutParams = LayoutParams(dp(18), dp(18)).apply { marginStart = dp(2); marginEnd = dp(8) }
        })
        row.addView(text(panelTitle(), 15.5f, palette.text, bold = true).apply {
            ViewCompat.setAccessibilityHeading(this, true)
        })
        if (mode == Mode.SESSIONS) return row
        row.addView(View(context), LayoutParams(0, 1, 1f))

        if (mode == Mode.CONVERSATION) {
            if (convMsgs.isNotEmpty()) {
                row.addView(
                    if (convClearConfirm) pill("Apagar tudo?", palette.error, palette.background) { clearConversation() }
                    else pill("Limpar", palette.surface, palette.muted) { clearConversation() }.apply { contentDescription = "Limpar a conversa" }
                )
            }
            return row
        }
        if (mode == Mode.HISTORY) {
            if (historyEntries().isNotEmpty()) {
                row.addView(pill("Limpar", palette.surface, palette.muted) {
                    historyStore.clear()
                    render()
                    announce("Histórico apagado.")
                }.apply { contentDescription = "Limpar o histórico" })
            }
            return row
        }
        val model = if (previewNotReady != null) runModel.ifBlank { "gpt-6-luna" } else settings.model
        val count = if (ready) sessionCount() else -1
        if (ready && model.isNotBlank()) {
            row.addView(pill(model, palette.surface, palette.muted, maxWidthDp = if (count >= 0) 88 else 140) { host?.openApp() }.apply {
                contentDescription = "Modelo: $model"
                a11y(clickLabel = "abrir as configurações")
            })
        }
        if (ready) {
            if (count >= 0) {
                row.addView(sessionPill(count))
            } else {
                row.addView(iconButton(R.drawable.tecla_ic_session, "Sessões", palette.icon) { openSessions() })
            }
        }
        row.addView(iconButton(R.drawable.tecla_ic_history, "Histórico", palette.icon) {
            if (running) stopRun()
            historyFrom = mode
            historyFromConv = mode == Mode.CONVERSATION || (mode == Mode.RESULT && runFromConversation)
            mode = Mode.HISTORY
            render()
        })
        return row
    }

    /** Selo da sessão ligada: ponto, nome e o número de trocas. Toque abre o cartão da sessão. */
    private fun sessionPill(count: Int): View = LinearLayout(context).apply {
        val name = sessionName()
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(9), dp(PILL_INSET + 4), dp(10), dp(PILL_INSET + 4))
        // Desenho de 26 dp, área de toque de 44 dp (o fundo é recuado em cima e embaixo).
        minimumHeight = dp(PILL_TOUCH)
        background = InsetDrawable(rippled(round(palette.accentSoft, 13f), 13f), 0, dp(PILL_INSET), 0, dp(PILL_INSET))
        layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(4); marginEnd = dp(2) }
        contentDescription = when (count) {
            0 -> "Sessão $name, nenhuma troca"
            1 -> "Sessão $name, 1 troca"
            else -> "Sessão $name, $count trocas"
        }
        setOnClickListener { openSessions() }
        a11y(clickLabel = "trocar, renomear ou apagar a sessão")
        addView(View(context).apply {
            background = round(palette.accent, 4f)
            layoutParams = LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) }
        })
        addView(text(name, 12f, palette.onAccentSoft, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(96)
        })
        if (count > 0) addView(text(" $count", 12f, palette.onAccentSoft))
    }

    /** Lista de sessões: escolher, renomear, apagar; o campo de baixo cria uma nova (ou renomeia). */
    private fun sessionsList(): View {
        val list = sessionList()
        val activeId = if (previewSessions != null) previewSessions?.firstOrNull()?.id else activeSession()?.id
        val scroll = BoundedScrollView(context, maxHistoryHeight()).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        val col = LinearLayout(context).apply { orientation = VERTICAL }
        col.addView(sessionRow(null, "Sem sessão", "Cada pedido começa do zero", activeId == null))
        list.forEach { item ->
            val n = item.exchanges.size
            val trocas = when (n) { 0 -> "nenhuma troca"; 1 -> "1 troca"; else -> "$n trocas" }
            col.addView(sessionRow(item, item.name, "$trocas · ${TeclaSessions.whenLabel(item.updated)}", item.id == activeId))
        }
        if (list.isEmpty()) {
            col.addView(text("Crie uma sessão para cada assunto. A IA lembra do que já foi falado nela, mesmo dias depois.", 13.5f, palette.muted).apply {
                setPadding(dp(6), dp(8), dp(6), dp(4))
            })
        }
        scroll.addView(col)
        return scroll
    }

    private fun sessionRow(item: Session?, title: String, subtitle: String, selected: Boolean): View {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(6), dp(8))
            background = rippled(round(if (selected) palette.accentSoft else palette.surface, 16f), 16f)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
            setOnClickListener { selectSession(item?.id) }
            // Lido como opção de rádio: "Viagem, 3 trocas, marcado".
            a11y(className = RadioButton::class.java.name, checked = selected, clickLabel = "escolher")
        }
        // marcador de escolha
        row.addView(FrameLayout(context).apply {
            layoutParams = LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), if (selected) palette.onAccentSoft else palette.muted)
            }
            if (selected) addView(View(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(palette.onAccentSoft) }
                layoutParams = FrameLayout.LayoutParams(dp(10), dp(10), Gravity.CENTER)
            })
        })
        val col = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        val fg = if (selected) palette.onAccentSoft else palette.text
        col.addView(text(title, 15f, fg, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        col.addView(text(subtitle, 12.5f, if (selected) palette.onAccentSoft else palette.muted).apply { setPadding(0, dp(2), 0, 0) })
        row.addView(col)
        if (item != null) {
            row.addView(iconButton(R.drawable.tecla_ic_pencil, "Renomear ${item.name}", fg) { beginRename(item) })
            if (confirmDeleteId == item.id) {
                row.addView(pill("Apagar?", palette.error, palette.background) { deleteSession(item.id) }.apply {
                    contentDescription = "Confirmar: apagar ${item.name}"
                })
            } else {
                row.addView(iconButton(R.drawable.tecla_ic_delete, "Apagar ${item.name}", fg) { deleteSession(item.id) })
            }
        }
        return row
    }

    private fun setupCard(): View {
        val card = card()
        val top = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(FrameLayout(context).apply {
            background = round(palette.accentSoft, 20f)
            layoutParams = LayoutParams(dp(40), dp(40))
            addView(ImageView(context).apply {
                setImageResource(R.drawable.tecla_ic_key)
                imageTintList = ColorStateList.valueOf(palette.onAccentSoft)
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
            })
        })
        val col = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) }
        }
        col.addView(text("Conecte a IA para começar", 15f, palette.text, bold = true))
        col.addView(text("Escolha o provedor, cole a chave da API e pronto.", 13f, palette.muted).apply {
            setPadding(0, dp(2), 0, 0)
        })
        top.addView(col)
        card.addView(top)
        card.addView(button("Configurar", primary = true) { host?.openApp() }.apply {
            (layoutParams as LayoutParams).topMargin = dp(12)
        })
        return card
    }

    private fun sourceCard(): View {
        val card = card()
        val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val canCycle = sources.size > 1
        val chip = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(6), dp(4))
            minimumHeight = dp(36)
            background = rippled(round(palette.accentSoft, 18f), 18f)
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            contentDescription = "Origem do texto: ${source.kind.label}"
            // Antes o setOnClickListener deixava o chip clicável mesmo com uma origem só (e o leitor dizia "toque para trocar").
            if (canCycle) {
                setOnClickListener { cycleSource() }
                a11y(clickLabel = "trocar a origem do texto")
            } else {
                isClickable = false
            }
        }
        chip.addView(icon(sourceIcon(source.kind), palette.onAccentSoft, 15))
        chip.addView(text(source.kind.label, 13f, palette.onAccentSoft, bold = true).apply {
            setPadding(dp(6), 0, dp(2), 0)
        })
        if (canCycle) chip.addView(icon(R.drawable.tecla_ic_chevron_down, palette.onAccentSoft, 16))
        row.addView(chip)
        row.addView(View(context), LayoutParams(0, 1, 1f))
        if (source.kind != SourceKind.NONE) {
            row.addView(text(charCount(source.text), 12f, palette.muted))
        }
        card.addView(row)

        val preview = if (source.kind == SourceKind.NONE) {
            val withSession = sessionCount() > 0
            text(
                if (withSession) "Sem texto de apoio: vai o seu pedido e o contexto da sessão."
                else "A IA responde só ao que você escrever abaixo.",
                13.5f, palette.muted,
            )
        } else {
            text(source.text.trim().replace(Regex("\\s+"), " "), 14f, ColorUtils.setAlphaComponent(palette.text, 225)).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
        }
        preview.setPadding(dp(2), dp(8), dp(2), 0)
        card.addView(preview)
        return card
    }

    private fun resultCard(): View {
        val card = card()
        val top = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(icon(actionIcon(runIcon), palette.accentText, 16))
        top.addView(text(runLabel.ifBlank { "Pedido" }, 13f, palette.muted, bold = true).apply {
            setPadding(dp(6), 0, 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        })
        val status = text(statusText(), 12f, palette.muted).apply { setPadding(dp(8), 0, 0, 0) }
        statusView = status
        top.addView(status)
        card.addView(top)

        val err = error
        if (err != null) {
            val errRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            errRow.addView(icon(R.drawable.tecla_ic_warning, palette.error, 18).apply {
                (layoutParams as LayoutParams).topMargin = dp(1)
            })
            errRow.addView(text(err.userMessage, 14f, palette.text).apply {
                setPadding(dp(10), 0, 0, 0)
                setLineSpacing(dp(2).toFloat(), 1f)
            })
            card.addView(errRow)
            val buttons = LinearLayout(context).apply { orientation = HORIZONTAL; setPadding(0, dp(12), 0, 0) }
            buttons.addView(button("Tentar de novo", primary = true) { request() }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            if (err.kind != TeclaException.Kind.NETWORK && err.kind != TeclaException.Kind.LIMIT) {
                buttons.addView(button("Configurar", primary = false) { host?.openApp() }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
            }
            card.addView(buttons)
            return card
        }

        val scroll = BoundedScrollView(context, maxResultHeight()).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(18))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
        }
        val body = text(resultText, 15.5f, palette.text).apply {
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextIsSelectable(false)
        }
        resultView = body
        val bodyWrap = FrameLayout(context)
        bodyWrap.addView(body)
        val dots = DotsView(context, palette.accent).apply {
            layoutParams = FrameLayout.LayoutParams(dp(36), dp(20), Gravity.START or Gravity.TOP)
            visibility = if (running && resultText.isEmpty()) VISIBLE else GONE
        }
        dotsView = dots
        bodyWrap.addView(dots)
        scroll.addView(bodyWrap)
        resultScroll = scroll
        card.addView(scroll)

        if (!running && resultText.isNotBlank()) {
            val buttons = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, 0)
            }
            if (canReplace) {
                buttons.addView(button("Substituir", primary = true, iconRes = R.drawable.tecla_ic_replace) { applyResult(true) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                buttons.addView(button("Inserir", primary = false, iconRes = R.drawable.tecla_ic_insert) { applyResult(false) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
            } else {
                buttons.addView(button("Inserir", primary = true, iconRes = R.drawable.tecla_ic_insert) { applyResult(false) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            }
            buttons.addView(roundIconButton(R.drawable.tecla_ic_copy, "Copiar a resposta") { v ->
                copy(resultText)
                (v as? FrameLayout)?.let { flashCheck(it) }
                announce("Resposta copiada.")
            }, LayoutParams(dp(BUTTON_MIN), dp(BUTTON_MIN)).apply { marginStart = dp(8) })
            if (!fromHistory) {
                buttons.addView(roundIconButton(R.drawable.tecla_ic_refresh, "Gerar de novo") { request() },
                    LayoutParams(dp(BUTTON_MIN), dp(BUTTON_MIN)).apply { marginStart = dp(8) })
            }
            card.addView(buttons)
        }
        // Gerando: acompanha o fim do texto. Pronto: mostra desde o começo.
        if (running) post { resultScroll?.fullScroll(View.FOCUS_DOWN) } else post { resultScroll?.scrollTo(0, 0) }
        return card
    }

    private fun historyList(): View {
        val entries = historyEntries()
        val scroll = BoundedScrollView(context, maxHistoryHeight()).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        val col = LinearLayout(context).apply { orientation = VERTICAL }
        if (entries.isEmpty()) {
            val empty = card()
            empty.addView(text("Nada por aqui ainda.", 15f, palette.text, bold = true))
            empty.addView(text("As respostas que a IA der aparecem aqui, guardadas só no seu celular.", 13.5f, palette.muted).apply {
                setPadding(0, dp(4), 0, 0)
            })
            col.addView(empty)
        }
        entries.forEach { e ->
            val item = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(12))
                background = rippled(round(palette.surface, 16f), 16f)
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
                setOnClickListener { openHistory(e) }
                a11y(clickLabel = "abrir a resposta")
            }
            val whenText = TeclaSessions.whenLabel(e.time)
            item.addView(text("${e.action}  ·  $whenText", 12.5f, palette.muted, bold = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            item.addView(text(e.result.replace(Regex("\\s+"), " "), 14.5f, palette.text).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            })
            col.addView(item)
        }
        scroll.addView(col)
        return scroll
    }

    private var previewHistory: List<HistoryEntry>? = null

    /** Só para as capturas de tela da CI. */
    fun setPreviewHistory(entries: List<HistoryEntry>) {
        previewHistory = entries
    }

    private fun historyEntries(): List<HistoryEntry> = previewHistory ?: historyStore.all()

    private fun openHistory(e: HistoryEntry) {
        stopJob()
        resetRun()
        fromHistory = true
        runLabel = e.action
        runIcon = "spark"
        runModel = e.model
        resultText = e.result
        elapsedMs = 0
        mode = Mode.RESULT
        render()
    }

    private fun fieldRow(): View {
        val wrap = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
        }
        // Sugestões e contador dividem a mesma linha de altura fixa: nenhum dos dois muda a altura do painel.
        val top = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = if (mode == Mode.SESSIONS) GONE else VISIBLE
            minimumHeight = dp(36)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        val suggest = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = if (field.isEmpty()) INVISIBLE else VISIBLE
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        val counter = text("", 11.5f, palette.muted).apply {
            visibility = GONE
            gravity = Gravity.END
            setPadding(dp(10), 0, dp(14), 0)
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        }
        counterView = counter
        suggestRow = suggest
        top.addView(suggest)
        top.addView(counter)
        wrap.addView(top)
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.BOTTOM
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        wrap.addView(row)
        (field.parent as? ViewGroup)?.removeView(field)
        field.hint = when {
            mode == Mode.SESSIONS && renamingId != null -> "Novo nome (até ${TeclaSessions.MAX_NAME})"
            mode == Mode.SESSIONS -> "Nova sessão: digite o nome"
            mode == Mode.CONVERSATION -> "Digite uma mensagem (Enter adiciona)"
            mode == Mode.RESULT && error == null && resultText.isNotBlank() -> "Ajustar: “mais curto”, “sem emoji”…"
            source.kind == SourceKind.NONE && sessionCount() > 0 -> "Continue a conversa…"
            source.kind == SourceKind.NONE -> "Pergunte ou peça qualquer coisa…"
            else -> "Diga o que fazer com o texto…"
        }
        val box = FrameLayout(context).apply {
            background = round(palette.surface, 22f)
            minimumHeight = dp(46)
            setPadding(dp(10), dp(11), dp(12), dp(11))
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        val inner = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        inner.addView(field, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val paste: View? = if (mode != Mode.SESSIONS && clipHasText) {
            FrameLayout(context).apply {
                background = rippled(null, 15f)
                contentDescription = "Colar o texto copiado"
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    pasteIntoField()
                }
                a11y()
                addView(ImageView(context).apply {
                    setImageResource(R.drawable.tecla_ic_clipboard)
                    imageTintList = ColorStateList.valueOf(palette.icon)
                    layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                })
                layoutParams = LayoutParams(dp(30), dp(30)).apply { marginStart = dp(6) }
            }.also { inner.addView(it) }
        } else {
            null
        }
        box.addView(inner, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        // O botão de colar tem 30 dp de desenho (para caber no campo); a área de toque vai até 44 dp por dentro da caixa.
        paste?.let { p -> expandTouch(box, p, BUTTON_MIN) }
        row.addView(box)

        val send = FrameLayout(context).apply {
            layoutParams = LayoutParams(dp(46), dp(46)).apply { marginStart = dp(8) }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (running) stopRun() else submitField()
            }
            a11y()
        }
        val sendImg = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
        }
        send.addView(sendImg)
        sendButton = send
        sendIcon = sendImg
        sendStateKey = Int.MIN_VALUE
        row.addView(send)
        updateSendButton()
        updateCounter()
        scheduleSuggestions()
        return wrap
    }

    /** Só mexe nos drawables quando o estado do botão muda (antes alocava tudo a cada tecla). */
    private fun updateSendButton() {
        val send = sendButton ?: return
        val img = sendIcon ?: return
        val active = running || field.value.isNotBlank() || mode == Mode.SESSIONS
        val iconRes = when {
            running -> R.drawable.tecla_ic_stop
            mode == Mode.SESSIONS && renamingId != null -> R.drawable.tecla_ic_check
            mode == Mode.SESSIONS || mode == Mode.CONVERSATION -> R.drawable.tecla_ic_add
            else -> R.drawable.tecla_ic_send
        }
        val key = iconRes * 2 + (if (active) 1 else 0)
        if (key == sendStateKey) return
        sendStateKey = key
        send.background = rippled(round(if (active) palette.accent else palette.surface, 23f), 23f)
        img.setImageResource(iconRes)
        img.imageTintList = ColorStateList.valueOf(if (active) palette.onAccent else palette.muted)
        send.contentDescription = when {
            running -> "Parar"
            mode == Mode.SESSIONS && renamingId != null -> "Salvar o nome"
            mode == Mode.SESSIONS -> "Criar sessão"
            mode == Mode.CONVERSATION -> "Adicionar a mensagem"
            else -> "Enviar"
        }
        send.isEnabled = active
    }

    /** Contador "5.200/6.000" perto do campo, só quando passa de 80% do limite. */
    private fun updateCounter() {
        if (field.value.length < maxFieldChars()) limitAnnounced = false
        val view = counterView ?: return
        val max = maxFieldChars()
        val n = field.value.length
        if (mode == Mode.SESSIONS || n < max * 8 / 10) {
            if (view.visibility != GONE) view.visibility = GONE
            return
        }
        view.text = "${thousands(n)}/${thousands(max)}"
        view.setTextColor(if (n >= max) palette.error else palette.muted)
        if (view.visibility != VISIBLE) view.visibility = VISIBLE
    }

    private fun thousands(n: Int): String {
        val s = n.toString()
        return if (s.length > 3) s.dropLast(3) + "." + s.takeLast(3) else s
    }

    private data class Chip(val label: String, val icon: String?, val active: Boolean = false, val onClick: () -> Unit)

    private fun chipsRow(chips: List<Chip>, label: String? = null, highlight: Boolean = false): View {
        // A fileira vai de borda a borda da tela (margem negativa) e o recuo fica dentro da rolagem,
        // para o último chip sumir na borda do celular e não cortado no meio do painel.
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
                marginStart = -dp(10)
                marginEnd = -dp(10)
            }
        }
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        if (label != null) {
            row.addView(text(label, 13f, if (highlight) palette.accentText else palette.muted, bold = true).apply {
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(36)
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply { marginEnd = dp(8) }
            })
        }
        chips.forEachIndexed { i, c ->
            val chip = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(if (c.icon != null) 11 else 14), dp(6), dp(14), dp(6))
                minimumHeight = dp(36)
                background = rippled(
                    round(if (c.active) palette.accentSoft else palette.surface, 18f).apply {
                        if (highlight) setStroke(dp(2), palette.accentText)
                    },
                    18f,
                )
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { if (i > 0) marginStart = dp(6) }
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    c.onClick()
                }
                // "Selecionado" no leitor de tela quando o chip está ligado (Eu sou, Copiados, quem fala).
                isSelected = c.active
                a11y()
            }
            if (c.icon != null) chip.addView(icon(actionIcon(c.icon), palette.icon, 17))
            chip.addView(text(c.label, 13.5f, if (c.active) palette.onAccentSoft else palette.text, bold = true).apply {
                if (c.icon != null) setPadding(dp(7), 0, 0, 0)
            })
            row.addView(chip)
        }
        scroll.addView(row)
        return scroll
    }

    private fun updateStreaming() {
        val view = resultView ?: return
        view.text = resultText
        dotsView?.visibility = if (resultText.isEmpty()) VISIBLE else GONE
        updateStatus()
        resultScroll?.post { resultScroll?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun updateStatus() {
        statusView?.text = statusText()
    }

    private fun statusText(): String = when {
        error != null -> "erro"
        running && thinking -> "pensando…"
        running -> "gerando…"
        fromHistory -> runModel
        stopped -> "interrompido"
        sessionHistory.isNotEmpty() -> "com contexto · " + "%.1f s".format(elapsedMs / 1000.0).replace('.', ',')
        else -> "%.1f s".format(elapsedMs / 1000.0).replace('.', ',')
    }

    private fun flashCheck(button: FrameLayout) {
        val img = button.getChildAt(0) as? ImageView ?: return
        img.setImageResource(R.drawable.tecla_ic_check)
        img.imageTintList = ColorStateList.valueOf(palette.accent)
        button.postDelayed({
            img.setImageResource(R.drawable.tecla_ic_copy)
            img.imageTintList = ColorStateList.valueOf(palette.icon)
        }, 1400)
    }

    // ---------------------------------------------------------------- peças visuais

    private fun card(): LinearLayout = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(14))
        background = round(palette.surface, 18f)
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
    }

    private fun text(value: String, sp: Float, @ColorInt color: Int, bold: Boolean = false) = TextView(context).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        includeFontPadding = false
        if (bold) typeface = medium
    }

    private fun icon(@DrawableRes res: Int, @ColorInt tint: Int, sizeDp: Int) = ImageView(context).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(tint)
        layoutParams = LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    private fun iconButton(@DrawableRes res: Int, desc: String, @ColorInt tint: Int, onClick: () -> Unit) = FrameLayout(context).apply {
        layoutParams = LayoutParams(dp(BUTTON_MIN), dp(BUTTON_MIN))
        background = rippled(null, BUTTON_MIN / 2f)
        contentDescription = desc
        setOnClickListener { onClick() }
        a11y()
        addView(ImageView(context).apply {
            setImageResource(res)
            imageTintList = ColorStateList.valueOf(tint)
            layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
        })
    }

    private fun roundIconButton(@DrawableRes res: Int, desc: String, onClick: (View) -> Unit) = FrameLayout(context).apply {
        background = rippled(round(palette.surfaceHigh, BUTTON_MIN / 2f), BUTTON_MIN / 2f)
        contentDescription = desc
        setOnClickListener { onClick(it) }
        a11y()
        addView(ImageView(context).apply {
            setImageResource(res)
            imageTintList = ColorStateList.valueOf(palette.icon)
            layoutParams = FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER)
        })
    }

    private fun button(label: String, primary: Boolean, @DrawableRes iconRes: Int? = null, onClick: () -> Unit): View {
        val bg = if (primary) palette.accent else palette.surfaceHigh
        val fg = if (primary) palette.onAccent else palette.text
        return LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(14), dp(8))
            minimumHeight = dp(BUTTON_MIN)
            background = rippled(round(bg, BUTTON_MIN / 2f), BUTTON_MIN / 2f)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClick()
            }
            a11y()
            if (iconRes != null) addView(icon(iconRes, fg, 17).apply { (layoutParams as LayoutParams).marginEnd = dp(6) })
            addView(text(label, 14.5f, fg, bold = true).apply { maxLines = 1 })
        }
    }

    private fun pill(label: String, @ColorInt bg: Int, @ColorInt fg: Int, maxWidthDp: Int = 0, onClick: () -> Unit) = TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(fg)
        typeface = medium
        includeFontPadding = false
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.MIDDLE
        if (maxWidthDp > 0) maxWidth = dp(maxWidthDp)
        // Desenho de 26 dp, área de toque de 44 dp: o fundo é recuado em cima e embaixo.
        setPadding(dp(10), dp(PILL_INSET + 4), dp(10), dp(PILL_INSET + 4))
        minHeight = dp(PILL_TOUCH)
        background = InsetDrawable(rippled(round(bg, 13f), 13f), 0, dp(PILL_INSET), 0, dp(PILL_INSET))
        layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(2) }
        setOnClickListener { onClick() }
        a11y()
    }

    private fun round(@ColorInt color: Int, radiusDp: Float): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp)
    }

    private fun rippled(content: Drawable?, radiusDp: Float): Drawable {
        val mask = round(0xFFFFFFFF.toInt(), radiusDp)
        return RippleDrawable(ColorStateList.valueOf(palette.ripple), content, mask)
    }

    @DrawableRes
    private fun sourceIcon(kind: SourceKind) = when (kind) {
        SourceKind.SELECTION -> R.drawable.tecla_ic_selection
        SourceKind.CLIPBOARD -> R.drawable.tecla_ic_clipboard
        SourceKind.FIELD -> R.drawable.tecla_ic_field
        SourceKind.NONE -> R.drawable.tecla_ic_chat
    }

    private fun charCount(text: String): String {
        val n = text.length
        val shown = if (n > Prompts.MAX_SOURCE_CHARS) "${Prompts.MAX_SOURCE_CHARS}+" else n.toString()
        return if (n == 1) "1 caractere" else "$shown caracteres"
    }

    private fun maxResultHeight(): Int = min(dp(150), (resources.displayMetrics.heightPixels * 0.19f).toInt())

    private fun maxHistoryHeight(): Int = min(dp(300), (resources.displayMetrics.heightPixels * 0.34f).toInt())

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    // ---------------------------------------------------------------- acessibilidade

    private fun panelTitle(): String = when (mode) {
        Mode.HISTORY -> "Histórico"
        Mode.SESSIONS -> "Sessões"
        Mode.CONVERSATION -> "Conversa"
        else -> "Tecla IA"
    }

    private fun accessibilityOn(): Boolean =
        (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.isEnabled == true

    /** Fala [message] pelo leitor de tela (só se houver um ligado; não faz nada nas capturas da CI). */
    private fun announce(message: String) {
        if (!isOpen || previewNotReady != null || !accessibilityOn()) return
        @Suppress("DEPRECATION")
        announceForAccessibility(message)
    }

    private var limitAnnounced = false

    /** No limite de caracteres, além da vibração, avisa uma vez por campo. */
    private fun announceLimit() {
        if (limitAnnounced) return
        limitAnnounced = true
        announce("Limite de ${thousands(maxFieldChars())} caracteres atingido.")
    }

    /**
     * Papel do elemento para o leitor de tela: por padrão "botão". [checked] o torna marcável (opções de rádio) e
     * [clickLabel] troca o "toque duas vezes para ativar" por "toque duas vezes para <clickLabel>".
     */
    private fun View.a11y(className: String = Button::class.java.name, checked: Boolean? = null, clickLabel: String? = null) {
        ViewCompat.setAccessibilityDelegate(this, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = className
                if (checked != null) {
                    info.setCheckable(true)
                    info.setChecked(checked)
                }
                if (clickLabel != null && host.isClickable) {
                    info.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat(AccessibilityNodeInfoCompat.ACTION_CLICK, clickLabel))
                }
            }
        })
    }

    /** Aumenta a área de toque de [child] até [minDp] (centrada nele), sem mudar o desenho, por um TouchDelegate em [parent]. */
    private fun expandTouch(parent: ViewGroup, child: View, minDp: Int) {
        parent.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (child.parent == null || child.width == 0) return@addOnLayoutChangeListener
            val r = Rect()
            child.getDrawingRect(r)
            parent.offsetDescendantRectToMyCoords(child, r)
            val extraX = ((dp(minDp) - r.width()) / 2).coerceAtLeast(0)
            val extraY = ((dp(minDp) - r.height()) / 2).coerceAtLeast(0)
            r.inset(-extraX, -extraY)
            parent.touchDelegate = TouchDelegate(r, child)
        }
    }

    companion object {
        /** Altura mínima dos botões e lado dos botões de ícone (área de toque). */
        private const val BUTTON_MIN = 44
        /** Selos do cabeçalho: 26 dp de desenho dentro de 44 dp de toque. */
        private const val PILL_TOUCH = 44
        private const val PILL_INSET = 9
        /** Quanto da resposta o leitor de tela fala ao terminar (o resto fica na tela para ler com calma). */
        private const val ANNOUNCE_CHARS = 400

        private const val MAX_FIELD_CHARS = 8000
        private const val MAX_SHOWN_MSGS = 60
        private const val NO_SPACE_BEFORE = ".,;:!?)…\"”"
        private const val MAX_SOURCE_PARSE_CHARS = 20_000
        private const val MAX_PROMPT_CHARS = 6000
        private const val MAX_RECENT_CLIPS = 15
        private const val MAX_SUGGEST_WORD = 40
        private const val RECENT_CLIP_MS = 10 * 60 * 1000L

        private val REFINE = listOf(
            "Mais curto" to "Deixe mais curto.",
            "Outra versão" to "Escreva outra versão, diferente da anterior.",
            "Mais formal" to "Deixe mais formal.",
            "Mais informal" to "Deixe mais informal e descontraído.",
            "Mais longo" to "Deixe um pouco mais longo e completo.",
        )

        @DrawableRes
        fun actionIcon(name: String) = when (name) {
            "answer" -> R.drawable.tecla_ic_answer
            "translate" -> R.drawable.tecla_ic_translate
            "check" -> R.drawable.tecla_ic_check
            "reply" -> R.drawable.tecla_ic_reply
            "tie" -> R.drawable.tecla_ic_tie
            "list" -> R.drawable.tecla_ic_list
            "smile" -> R.drawable.tecla_ic_smile
            "bolt" -> R.drawable.tecla_ic_bolt
            "clipboard" -> R.drawable.tecla_ic_clipboard
            "person" -> R.drawable.tecla_ic_person
            "chat" -> R.drawable.tecla_ic_chat
            "pencil" -> R.drawable.tecla_ic_pencil
            else -> R.drawable.tecla_ic_spark
        }
    }
}

/** ScrollView que cresce com o conteúdo até [maxHeight] e daí rola. */
private class BoundedScrollView(context: Context, private val maxHeight: Int) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST))
    }
}

/** Três pontos pulsando enquanto a primeira palavra não chega. */
private class DotsView(context: Context, color: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private var phase = 0f
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1100
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val r = height / 6f
        val gap = r * 3.2f
        val cy = height / 2f
        for (i in 0 until 3) {
            val t = ((phase - i * 0.18f) % 1f + 1f) % 1f
            val pulse = if (t < 0.5f) t * 2f else (1f - t) * 2f
            paint.alpha = (90 + 165 * pulse).toInt()
            canvas.drawCircle(r + i * gap, cy - pulse * r * 0.6f, r, paint)
        }
    }
}
