/*
 * Tecla — teclado com IA (fork pessoal do LeanType)
 * SPDX-License-Identifier: GPL-3.0-only
 */
package br.com.palora.tecla

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.graphics.ColorUtils
import br.com.palora.tecla.app.GlideState
import br.com.palora.tecla.app.HomeActions
import br.com.palora.tecla.app.HomeState
import br.com.palora.tecla.app.HomeTab
import br.com.palora.tecla.app.SessionInfo
import br.com.palora.tecla.app.TeclaColors
import br.com.palora.tecla.app.TeclaDark
import br.com.palora.tecla.app.TeclaHome
import br.com.palora.tecla.app.TeclaLight
import br.com.palora.tecla.app.TeclaTheme
import br.com.palora.tecla.app.TestState
import br.com.palora.tecla.core.DefaultActions
import br.com.palora.tecla.core.Source
import br.com.palora.tecla.core.SourceKind
import br.com.palora.tecla.keyboard.KeyboardPrefs
import br.com.palora.tecla.panel.PanelPalette
import br.com.palora.tecla.panel.TeclaAiPanelView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Acessibilidade: contraste das cores (WCAG AA) e o que o leitor de tela (TalkBack) encontra na tela do app e no painel.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h2900dp-xxhdpi")
class TeclaAcessibilidadeTest {

    @get:Rule
    val compose = createComposeRule()

    // ------------------------------------------------------------ contraste

    private fun ratio(fg: Color, bg: Color): Double =
        ColorUtils.calculateContrast(fg.compositeOver(bg).toArgb(), bg.toArgb())

    private fun ratio(fg: Int, bg: Int): Double =
        ColorUtils.calculateContrast(ColorUtils.compositeColors(fg, bg), bg)

    private fun assertText(name: String, fg: Color, bg: Color) {
        val r = ratio(fg, bg)
        assertTrue("$name: contraste ${"%.2f".format(r)}:1, precisa de 4,5:1", r >= 4.5)
    }

    private fun checkApp(tema: String, c: TeclaColors) {
        for ((nome, fundo) in listOf("background" to c.background, "surface" to c.surface, "surfaceHigh" to c.surfaceHigh)) {
            assertText("$tema texto/$nome", c.text, fundo)
            assertText("$tema secundário/$nome", c.muted, fundo)
            assertText("$tema destaque como texto/$nome", c.accentText, fundo)
            assertText("$tema erro/$nome", c.error, fundo)
        }
        assertText("$tema texto sobre o destaque", c.onAccent, c.accent)
        assertText("$tema texto sobre o fundo suave", c.onAccentSoft, c.accentSoft)
        assertText("$tema texto sobre o erro", c.onError, c.error)
        assertText("$tema sucesso/surface", c.success, c.surface)
        assertText("$tema selo rápido", c.sparkText, c.spark.copy(alpha = 0.14f).compositeOver(c.surface))
        // Ícones que informam algo: 3:1.
        assertTrue("$tema ✓ sobre o verde", ratio(c.onSuccess, c.success) >= 3.0)
    }

    @Test
    fun contraste_app_escuro() = checkApp("escuro", TeclaDark)

    @Test
    fun contraste_app_claro() = checkApp("claro", TeclaLight)

    private fun checkPanel(tema: String, p: PanelPalette) {
        val bg = ColorUtils.compositeColors(p.background, android.graphics.Color.BLACK)
        for ((nome, fundo) in listOf("fundo" to bg, "cartão" to p.surface)) {
            assertTrue("$tema painel secundário/$nome: ${"%.2f".format(ratio(p.muted, fundo))}", ratio(p.muted, fundo) >= 4.5)
            assertTrue("$tema painel destaque como texto/$nome: ${"%.2f".format(ratio(p.accentText, fundo))}", ratio(p.accentText, fundo) >= 4.5)
        }
        assertTrue("$tema painel texto no botão: ${"%.2f".format(ratio(p.onAccent, p.accent))}", ratio(p.onAccent, p.accent) >= 4.5)
    }

    @Test
    fun contraste_painel() {
        checkPanel("escuro", PanelPalette.DARK)
        checkPanel("claro", PanelPalette.LIGHT)
        // Temas de teclado de terceiros: dica apagada demais e destaque claro com texto branco.
        checkPanel(
            "verde",
            PanelPalette.fromTheme(
                background = 0xFF10201A.toInt(), text = 0xFFE6F2EC.toInt(), hint = 0xFF4F6A5C.toInt(),
                icon = 0xFFCFE3D8.toInt(), themeAccent = 0xFF3DDC97.toInt(), themeOnAccent = 0xFFFFFFFF.toInt(),
            ),
        )
        checkPanel(
            "branco",
            PanelPalette.fromTheme(
                background = 0xFFFFFFFF.toInt(), text = 0xFF202124.toInt(), hint = 0xFFB0B0B0.toInt(),
                icon = 0xFF5F6368.toInt(), themeAccent = 0xFF8AB4F8.toInt(), themeOnAccent = 0xFFFFFFFF.toInt(),
            ),
        )
    }

    // ------------------------------------------------------------ tela do app

    private val estado = HomeState(
        imeEnabled = true,
        imeCurrent = false,
        providerId = "openai",
        apiKey = "sk-proj-abc123",
        model = "gpt-6-luna",
        baseUrl = "https://api.openai.com/v1",
        reasoning = "low",
        models = listOf("gpt-6-luna"),
        test = TestState.Ok(820, "ok"),
        actions = DefaultActions.list,
        personal = "",
        historyEnabled = true,
        historyCount = 3,
        preferClipboard = true,
        version = "1.0.0",
        sessions = listOf(SessionInfo("a", "Viagem Chile", 5, System.currentTimeMillis())),
        activeSessionId = "a",
        barEnabled = KeyboardPrefs.Preset.ESSENCIAL.keys,
        barPinned = KeyboardPrefs.Preset.ESSENCIAL.pinned,
        glide = GlideState.Installed,
        voiceEnabled = true,
    )

    private fun label(n: SemanticsNode): String {
        val c = n.config
        return listOfNotNull(
            c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
            c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
        ).joinToString(" ").trim()
    }

    /** Todo elemento tocável tem nome para o leitor de tela (campos de texto ficam de fora: o nome deles é a dica). */
    private fun assertTudoComNome(tab: HomeTab) {
        compose.setContent { TeclaTheme(dark = true) { TeclaHome(estado, HomeActions(), initialTab = tab) } }
        val nodes = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertTrue(nodes.isNotEmpty())
        val semNome = nodes.filter { !it.config.contains(SemanticsActions.SetText) && label(it).isEmpty() }
        assertTrue("Elementos tocáveis sem nome: ${semNome.map { it.config }}", semNome.isEmpty())
    }

    @Test
    fun app_ia_tudoComNome() = assertTudoComNome(HomeTab.IA)

    @Test
    fun app_teclado_tudoComNome() = assertTudoComNome(HomeTab.TECLADO)

    @Test
    fun app_sessoes_tudoComNome() = assertTudoComNome(HomeTab.SESSOES)

    @Test
    fun app_abasTitulosEInterruptores() {
        compose.setContent { TeclaTheme(dark = false) { TeclaHome(estado, HomeActions(), initialTab = HomeTab.TECLADO) } }
        val abas = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes()
        assertEquals(3, abas.size)
        val abaMarcada = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and isSelected())
            .fetchSemanticsNodes()
        assertEquals(1, abaMarcada.size)
        assertTrue("Títulos de seção marcados como título", compose.onAllNodes(isHeading()).fetchSemanticsNodes().size >= 5)
        // Cada interruptor é a linha inteira, com nome e estado.
        val interruptores = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).fetchSemanticsNodes()
        assertTrue(interruptores.size >= KeyboardPrefs.catalog.size)
        interruptores.forEach {
            assertTrue("Interruptor sem nome", label(it).isNotEmpty())
            assertTrue("Interruptor sem estado", it.config.contains(SemanticsProperties.ToggleableState))
        }
    }

    // ------------------------------------------------------------ painel do teclado

    /** Junta o texto que o leitor de tela leria para um elemento tocável do painel. */
    private fun viewLabel(v: View): String {
        v.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        if (v is TextView && v.text.isNotBlank()) return v.text.toString()
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val child = v.getChildAt(i)
                if (child.visibility == View.VISIBLE && !child.isClickable) viewLabel(child).takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return ""
    }

    private fun clickables(v: View, out: MutableList<View> = mutableListOf()): List<View> {
        if (v.visibility != View.VISIBLE) return out
        if (v.isClickable) out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) clickables(v.getChildAt(i), out)
        return out
    }

    private fun assertPainelComNome(setup: (TeclaAiPanelView) -> Unit) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val panel = TeclaAiPanelView(activity)
        activity.setContentView(panel)
        setup(panel)
        shadowOf(Looper.getMainLooper()).idle()
        val list = clickables(panel)
        assertTrue(list.isNotEmpty())
        val semNome = list.filter { viewLabel(it).isBlank() }
        assertTrue("Botões do painel sem nome: ${semNome.map { it.javaClass.simpleName }}", semNome.isEmpty())
    }

    @Test
    fun painel_compor_tudoComNome() = assertPainelComNome {
        it.showPreview(PanelPalette.DARK, Source(SourceKind.CLIPBOARD, "Qual a capital do Chile?"), prompt = "responde curto")
    }

    @Test
    fun painel_resposta_tudoComNome() = assertPainelComNome {
        it.showPreview(PanelPalette.LIGHT, Source(SourceKind.FIELD, "eu vai chegar atrasado"), result = "Vou chegar atrasado.", label = "Corrigir", icon = "check")
    }
}
