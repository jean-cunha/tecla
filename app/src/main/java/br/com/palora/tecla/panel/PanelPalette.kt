/*
 * Tecla — teclado com IA (fork pessoal do LeanType)
 * SPDX-License-Identifier: GPL-3.0-only
 */
package br.com.palora.tecla.panel

import android.graphics.Color
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils

/**
 * Cores do painel. Saem do tema do teclado (para o painel parecer parte dele) e as superfícies
 * são misturas do texto sobre o fundo, o que funciona em qualquer tema, claro ou escuro.
 *
 * Contraste (WCAG AA): [fromTheme] garante 4,5:1 para o texto secundário sobre os cartões e para o texto
 * sobre o botão de destaque, mesmo quando o tema do teclado é de outra pessoa (Material You, temas próprios).
 */
data class PanelPalette(
    @ColorInt val background: Int,
    @ColorInt val text: Int,
    @ColorInt val muted: Int,
    @ColorInt val icon: Int,
    @ColorInt val accent: Int,
    @ColorInt val onAccent: Int,
) {
    val isDark: Boolean get() = ColorUtils.calculateLuminance(opaque(background)) < 0.4

    /** Cartões e campos. */
    @ColorInt val surface: Int = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(text, if (isDarkBg(background)) 22 else 14), opaque(background))

    /** Botões secundários e chips pressionados. */
    @ColorInt val surfaceHigh: Int = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(text, if (isDarkBg(background)) 38 else 26), opaque(background))

    @ColorInt val outline: Int = ColorUtils.setAlphaComponent(text, 40)

    @ColorInt val ripple: Int = ColorUtils.setAlphaComponent(text, 40)

    @ColorInt val error: Int = if (isDarkBg(background)) Color.parseColor("#FF8A80") else Color.parseColor("#C62828")

    /** Tom suave do destaque, para o fundo do chip de origem e do selo do modelo. */
    @ColorInt val accentSoft: Int = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(accent, if (isDarkBg(background)) 60 else 40), opaque(background))

    @ColorInt val onAccentSoft: Int = if (isDarkBg(background)) ColorUtils.blendARGB(accent, Color.WHITE, 0.55f) else ColorUtils.blendARGB(accent, Color.BLACK, 0.45f)

    /** O destaque quando vira texto ou contorno sobre o fundo e os cartões (o roxo cheio pode ficar apagado demais). */
    @ColorInt val accentText: Int = ensureContrast(opaque(accent), surface, if (isDarkBg(background)) Color.WHITE else Color.BLACK, TEXT_RATIO)

    companion object {
        /** Contraste mínimo para texto (WCAG AA). */
        const val TEXT_RATIO = 4.5

        /** Ponto de partida da marca: índigo elétrico com faísca âmbar. Branco por cima dá 5,2:1. */
        @ColorInt val BRAND = Color.parseColor("#6B50F0")
        @ColorInt val SPARK = Color.parseColor("#FFC24B")

        val DARK = PanelPalette(
            background = Color.parseColor("#1B1B1F"),
            text = Color.parseColor("#ECEBF2"),
            muted = Color.parseColor("#9C9AA8"),
            icon = Color.parseColor("#CFCDD8"),
            accent = BRAND,
            onAccent = Color.WHITE,
        )
        val LIGHT = PanelPalette(
            background = Color.parseColor("#F1F0F5"),
            text = Color.parseColor("#1C1B21"),
            muted = Color.parseColor("#5E5C6A"), // 5,2:1 sobre os cartões (o anterior ficava em 4,2)
            icon = Color.parseColor("#45434F"),
            accent = Color.parseColor("#6A4FF5"),
            onAccent = Color.WHITE,
        )

        private fun opaque(@ColorInt c: Int): Int =
            if (Color.alpha(c) == 255) c else ColorUtils.compositeColors(c, Color.BLACK)

        private fun isDarkBg(@ColorInt c: Int) = ColorUtils.calculateLuminance(opaque(c)) < 0.4

        /** A mesma conta de [surface], para conferir o contraste antes de montar a paleta. */
        private fun surfaceOf(@ColorInt background: Int, @ColorInt text: Int): Int =
            ColorUtils.compositeColors(ColorUtils.setAlphaComponent(text, if (isDarkBg(background)) 22 else 14), opaque(background))

        /**
         * Puxa [fg] na direção de [toward] (em passos de 10%) até chegar a [ratio] de contraste sobre [bg].
         * Se já passa, devolve a cor como está.
         */
        @ColorInt
        fun ensureContrast(@ColorInt fg: Int, @ColorInt bg: Int, @ColorInt toward: Int, ratio: Double): Int {
            val back = opaque(bg)
            val start = ColorUtils.compositeColors(fg, back)
            var color = start
            var t = 0f
            while (ColorUtils.calculateContrast(color, back) < ratio && t < 1f) {
                t = (t + 0.1f).coerceAtMost(1f)
                color = ColorUtils.blendARGB(start, opaque(toward), t)
            }
            return color
        }

        /** Branco ou quase preto, o que der mais contraste sobre [bg]. */
        @ColorInt
        private fun bestOn(@ColorInt bg: Int): Int {
            val dark = Color.parseColor("#141218")
            return if (ColorUtils.calculateContrast(Color.WHITE, opaque(bg)) >= ColorUtils.calculateContrast(dark, opaque(bg))) Color.WHITE else dark
        }

        /**
         * Monta a paleta a partir das cores do tema do teclado. Se a cor de destaque do tema quase
         * some no fundo, usa o índigo da marca.
         */
        fun fromTheme(
            @ColorInt background: Int,
            @ColorInt text: Int,
            @ColorInt hint: Int,
            @ColorInt icon: Int,
            @ColorInt themeAccent: Int,
            @ColorInt themeOnAccent: Int,
        ): PanelPalette {
            val bg = opaque(background)
            val accentOk = ColorUtils.calculateContrast(opaque(themeAccent), bg) >= 1.6 && Color.alpha(themeAccent) > 200
            val accent = if (accentOk) opaque(themeAccent) else BRAND
            val onAccent = if (accentOk && ColorUtils.calculateContrast(opaque(themeOnAccent), accent) >= TEXT_RATIO) opaque(themeOnAccent)
                else bestOn(accent)
            // Texto secundário: a cor de dica do tema, se for legível; senão, o texto mais apagado. Nos dois casos,
            // reforçada até 4,5:1 sobre os cartões (que são a superfície de menos contraste no painel).
            val mutedBase = if (Color.alpha(hint) > 120 && ColorUtils.calculateContrast(opaque(hint), bg) >= 2.5) hint
                else ColorUtils.blendARGB(text, bg, 0.38f)
            val muted = ensureContrast(mutedBase, surfaceOf(background, text), opaque(text), TEXT_RATIO)
            return PanelPalette(
                background = background,
                text = text,
                muted = muted,
                icon = icon,
                accent = accent,
                onAccent = onAccent,
            )
        }
    }
}
