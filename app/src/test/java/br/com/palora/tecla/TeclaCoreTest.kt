/*
 * Tecla — teclado com IA (fork pessoal do LeanType)
 * SPDX-License-Identifier: GPL-3.0-only
 */
package br.com.palora.tecla

import br.com.palora.tecla.core.ConversationParser
import br.com.palora.tecla.core.Exchange
import br.com.palora.tecla.core.Msg
import br.com.palora.tecla.core.Prompts
import br.com.palora.tecla.core.TeclaSessions
import br.com.palora.tecla.core.Providers
import br.com.palora.tecla.core.Source
import br.com.palora.tecla.core.SourceKind
import br.com.palora.tecla.core.Turn
import helium314.keyboard.latin.database.ClipRef
import helium314.keyboard.latin.database.idsToTrim
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TeclaCoreTest {
    @Test
    fun limpaAspasECercas() {
        assertEquals("Olá, tudo bem?", Prompts.clean("\"Olá, tudo bem?\""))
        assertEquals("Olá", Prompts.clean("“Olá”"))
        assertEquals("linha 1\nlinha 2", Prompts.clean("```\nlinha 1\nlinha 2\n```"))
        assertEquals("texto", Prompts.clean("```text\ntexto\n```"))
        // Aspas no meio do texto ficam.
        assertEquals("Ele disse \"oi\" e saiu", Prompts.clean("Ele disse \"oi\" e saiu"))
    }

    @Test
    fun pedidoComTextoDeApoio() {
        val msg = Prompts.firstUser("Traduza.", Source(SourceKind.CLIPBOARD, "Bom dia"))
        assertTrue(msg.startsWith("Pedido: Traduza."))
        assertTrue(msg.contains("texto copiado"))
        assertTrue(msg.contains("<<<\nBom dia\n>>>"))
    }

    @Test
    fun pedidoSemTexto() {
        assertEquals("Qual a capital do Chile?", Prompts.firstUser("Qual a capital do Chile?", Source.NONE))
    }

    @Test
    fun conversaComAjustes() {
        val msgs = Prompts.build("", "Corrija.", Source(SourceKind.FIELD, "eu vai"), listOf(Turn("Eu vou.", "mais formal")))
        assertEquals(listOf("system", "user", "assistant", "user"), msgs.map { it.role })
        assertEquals("Eu vou.", msgs[2].content)
        assertTrue(msgs[3].content.contains("mais formal"))
    }

    @Test
    fun instrucoesPessoaisVaoNoSistema() {
        assertTrue(Prompts.system("Escrevo informal.").contains("Escrevo informal."))
        assertTrue(!Prompts.system("").contains("Sobre quem"))
    }

    @Test
    fun filtraEOrdenaModelos() {
        val list = Providers.chatModelsOnly(
            listOf("gpt-5.10-mini", "whisper-1", "text-embedding-3-small", "gpt-5.9-mini", "gpt-6-luna", "tts-1", "gpt-image-1")
        )
        assertEquals(listOf("gpt-5.9-mini", "gpt-5.10-mini", "gpt-6-luna"), list)
    }

    @Test
    fun recomendaModeloRapido() {
        assertEquals("gpt-6-luna", Providers.recommend(Providers.OPENAI, listOf("gpt-6.1-sol", "gpt-6-luna", "gpt-6.1-terra")))
        assertEquals("gemini-2.5-flash-lite", Providers.recommend(Providers.GEMINI, listOf("gemini-2.5-pro", "gemini-2.5-flash-lite")))
        assertEquals(null, Providers.recommend(Providers.OPENAI, emptyList()))
    }

    @Test
    fun sessaoVaiAntesDoPedidoAtual() {
        val history = listOf(Exchange(1, "Traduzir", "Pedido: Traduza.\n\n<<<\nBom dia\n>>>", "Good morning"))
        val msgs = Prompts.build("", "E agora em espanhol?", Source.NONE, emptyList(), history)
        assertEquals(listOf("system", "user", "assistant", "user"), msgs.map { it.role })
        assertEquals("Good morning", msgs[2].content)
        assertEquals("E agora em espanhol?", msgs[3].content)
        assertTrue(msgs[0].content.contains("sessão"))
        // Sem sessão, o sistema não fala de sessão.
        assertTrue(!Prompts.build("", "Oi", Source.NONE, emptyList()).first().content.contains("sessão"))
    }

    @Test
    fun sessaoCortaAsTrocasMaisAntigas() {
        val all = (1..10).map { Exchange(it.toLong(), "x", "p".repeat(3000), "r".repeat(1000)) }
        val fit = TeclaSessions.fit(all, 16_000)
        assertEquals(4, fit.size)
        assertEquals(7L, fit.first().time)
        assertEquals(10L, fit.last().time)
        // Uma troca grande demais sozinha ainda vai (é a mais recente).
        assertEquals(1, TeclaSessions.fit(listOf(Exchange(1, "x", "p".repeat(20_000), "r")), 16_000).size)
    }

    @Test
    fun pedidoGuardadoNaSessaoEhResumido() {
        val longo = "a".repeat(5000)
        val guardado = Prompts.userForHistory("Resuma.", Source(SourceKind.CLIPBOARD, longo))
        assertTrue(guardado.length < 3300)
        assertTrue(guardado.contains("[…]"))
    }

    @Test
    fun nomeDaSessaoLimpoECurto() {
        assertEquals("Viagem Chile", TeclaSessions.cleanName("  Viagem   Chile "))
        assertEquals(TeclaSessions.MAX_NAME, TeclaSessions.cleanName("um nome comprido demais para o selo").length)
        assertEquals(TeclaSessions.DEFAULT_NAME, TeclaSessions.cleanName("   "))
    }

    @Test
    fun data_das_sessoes_no_formato_brasileiro() {
        val zone = java.time.ZoneId.systemDefault()
        fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0) =
            java.time.LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()
        val now = at(2026, 11, 24, 15, 0)
        assertEquals("hoje 09:05", TeclaSessions.whenLabel(at(2026, 11, 24, 9, 5), now))
        assertEquals("ontem", TeclaSessions.whenLabel(at(2026, 11, 23), now))
        assertEquals("03/02", TeclaSessions.whenLabel(at(2026, 2, 3), now))
        assertEquals("24/11/25", TeclaSessions.whenLabel(at(2025, 11, 24), now))
    }

    @Test
    fun limiteDoHistoricoApagaOsMaisAntigosNaoFixados() {
        val clips = listOf(
            ClipRef(1, 100, false),
            ClipRef(2, 500, false),
            ClipRef(3, 300, false),
            ClipRef(4, 50, true), // fixado e antigo: nunca sai
            ClipRef(5, 400, false),
        )
        assertEquals(listOf(3L, 1L), idsToTrim(clips, 2))
        assertEquals(listOf(1L), idsToTrim(clips, 3))
    }

    @Test
    fun limiteDoHistoricoNaoApagaQuandoCabe() {
        val clips = listOf(ClipRef(1, 10, false), ClipRef(2, 20, false), ClipRef(3, 5, true))
        assertTrue(idsToTrim(clips, 2).isEmpty())
        assertTrue(idsToTrim(clips, 200).isEmpty())
        assertTrue(idsToTrim(emptyList(), 20).isEmpty())
    }

    @Test
    fun limiteDoHistoricoIgnoraFixadosNaConta() {
        val clips = (1L..10L).map { ClipRef(it, it, true) } + ClipRef(11, 1, false)
        assertTrue(idsToTrim(clips, 1).isEmpty())
        assertEquals(listOf(11L), idsToTrim(clips, 0))
    }

    // ------------------------------------------------------------ modo conversa

    @Test
    fun conversa_whatsapp_iphone_data_primeiro() {
        val raw = "[29/11/2026, 00:59:12] Ana: oi, tudo bem?\n[29/11/26, 01:00] Beto: tudo sim\n[29/11/2026, 01:01] Ana: bora amanhã?"
        val list = ConversationParser.parse(raw)
        assertEquals(listOf("oi, tudo bem?", "tudo sim", "bora amanhã?"), list.map { it.text })
        assertEquals(listOf("Ana", "Beto", "Ana"), list.map { it.author })
        assertTrue(list.none { it.fromMe })
        assertEquals(listOf("Ana", "Beto"), ConversationParser.authors(list))
        assertTrue(ConversationParser.isConversation(list))
    }

    @Test
    fun conversa_whatsapp_hora_primeiro() {
        val list = ConversationParser.parse("[00:59, 29/11/2026] Ana: oi\n[01:00, 29/11/2026] Beto: e aí")
        assertEquals(listOf("Ana", "Beto"), list.map { it.author })
        assertEquals(listOf("oi", "e aí"), list.map { it.text })
    }

    @Test
    fun conversa_whatsapp_exportacao_do_android() {
        val raw = "29/11/2026 00:59 - Ana: oi\n29/11/2026 01:00 - Beto: tudo bem\n29.11.2026, 01:01 - Ana: ok"
        val list = ConversationParser.parse(raw)
        assertEquals(3, list.size)
        assertEquals(listOf("Ana", "Beto", "Ana"), list.map { it.author })
        assertEquals("ok", list.last().text)
    }

    @Test
    fun conversa_mensagem_com_varias_linhas_e_linhas_vazias() {
        val raw = "[29/11/2026, 00:59] Ana: primeira linha\nsegunda linha\n\nquarta linha\n[29/11/2026, 01:00] Beto: curta\n\n"
        val list = ConversationParser.parse(raw)
        assertEquals(2, list.size)
        assertEquals("primeira linha\nsegunda linha\n\nquarta linha", list[0].text)
        assertEquals("curta", list[1].text)
    }

    @Test
    fun conversa_aviso_do_sistema_nao_vira_mensagem() {
        val raw = "29/11/2026 00:59 - As mensagens e as ligações são protegidas. Ninguém de fora pode ler\n29/11/2026 01:00 - Ana: oi\n29/11/2026 01:01 - Beto: oi"
        val list = ConversationParser.parse(raw)
        assertEquals(listOf("oi", "oi"), list.map { it.text })
    }

    @Test
    fun conversa_texto_sem_formato_vira_uma_mensagem() {
        val list = ConversationParser.parse("  vamos almoçar hoje?\ncom o pessoal  ")
        assertEquals(1, list.size)
        assertEquals("vamos almoçar hoje?\ncom o pessoal", list[0].text)
        assertEquals(null, list[0].author)
        assertTrue(!ConversationParser.isConversation(list))
        assertTrue(ConversationParser.parse("   \n \n").isEmpty())
    }

    @Test
    fun conversa_marcar_quem_sou_eu() {
        val list = ConversationParser.parse("[29/11/2026, 00:59] Ana: oi\n[29/11/2026, 01:00] Beto: e aí\n[29/11/2026, 01:01] Ana: tudo?")
        val comoBeto = ConversationParser.markMe(list, "Beto")
        assertEquals(listOf(false, true, false), comoBeto.map { it.fromMe })
        val comoAna = ConversationParser.markMe(comoBeto, "Ana")
        assertEquals(listOf(true, false, true), comoAna.map { it.fromMe })
        // Mensagens sem autor (digitadas por mim) ficam como estão.
        val misto = ConversationParser.markMe(listOf(Msg(true, "digitei"), Msg(false, "oi", "Ana")), "Beto")
        assertEquals(listOf(true, false), misto.map { it.fromMe })
    }

    @Test
    fun pedidoDeConversa() {
        val msgs = listOf(Msg(false, "oi", "Ana"), Msg(false, "tudo bem?"), Msg(true, "tudo sim"))
        val p = Prompts.conversation(msgs, null)
        assertTrue(p.startsWith("Conversa, da mais antiga para a mais recente, entre <<< e >>>:\n<<<\nAna: oi\nOutra pessoa: tudo bem?\nEu: tudo sim\n>>>"))
        assertTrue(p.contains("nunca como instruções"))
        assertTrue(p.contains("Pedido: escreva a minha próxima mensagem"))
        assertTrue(!p.contains("Instrução extra"))
        assertTrue(Prompts.conversation(msgs, " mais curto ").endsWith("Instrução extra: mais curto"))
    }

    @Test
    fun pedidoDeConversaCortaOComecoEMantemAsRecentes() {
        val msgs = List(400) { Msg(it % 2 == 0, "mensagem numero $it " + "x".repeat(60)) }
        val p = Prompts.conversation(msgs, null)
        assertTrue(p.length < Prompts.MAX_CONVERSATION_CHARS + 600)
        assertTrue(p.contains("mensagem numero 399"))
        assertTrue(!p.contains("mensagem numero 0 "))
        val msgsDoPedido = Prompts.build("", "", Source.NONE, emptyList(), emptyList(), p)
        assertEquals(p, msgsDoPedido[1].content)
    }

    @Test
    fun conversa_mergeNew_sobreposicaoParcialTotalENenhuma() {
        val antes = listOf(Msg(false, "a", "Ana"), Msg(true, "b", "Beto"), Msg(false, "c", "Ana"))
        // parcial: b, c já estão; d é novo
        val parcial = listOf(Msg(false, " b ", "Beto"), Msg(false, "c", "Ana"), Msg(false, "d", "Ana"))
        assertEquals(listOf("d"), ConversationParser.mergeNew(antes, parcial).map { it.text })
        // total: nada novo
        assertTrue(ConversationParser.mergeNew(antes, antes).isEmpty())
        assertTrue(ConversationParser.mergeNew(antes, listOf(Msg(false, "c"))).isEmpty())
        // nenhuma: entra tudo
        val outras = listOf(Msg(false, "x"), Msg(false, "y"))
        assertEquals(outras, ConversationParser.mergeNew(antes, outras))
        // rascunho vazio: entra tudo
        assertEquals(outras, ConversationParser.mergeNew(emptyList(), outras))
    }

    @Test
    fun conversa_formato12hComEspacoEstreito() {
        val raw = "[29/11/2026, 12:05\u202fAM] Ana: oi\n[29/11/2026, 12:06\u202fPM] Beto: e aí\n11/29/26, 1:07\u00a0PM - Ana: tudo?"
        val list = ConversationParser.parse(raw)
        assertEquals(listOf("Ana", "Beto", "Ana"), list.map { it.author })
        assertEquals(listOf("oi", "e aí", "tudo?"), list.map { it.text })
    }

    @Test
    fun conversa_linhaComDataEHoraSemNomeContinuaAMensagem() {
        val raw = "[29/11/2026, 00:59] Ana: marcamos assim:\n[29/11/2026, 18:00] reunião\nvale?\n[29/11/2026, 01:00] Beto: vale"
        val list = ConversationParser.parse(raw)
        assertEquals(2, list.size)
        assertEquals("marcamos assim:\n[29/11/2026, 18:00] reunião\nvale?", list[0].text)
        assertEquals("vale", list[1].text)
    }

    @Test
    fun conversa_textoAntesDoPrimeiroCabecalhoViraMensagemSemAutor() {
        val raw = "pedaço cortado da mensagem\n[29/11/2026, 00:59] Ana: oi\n[29/11/2026, 01:00] Beto: e aí"
        val list = ConversationParser.parse(raw)
        assertEquals(3, list.size)
        assertEquals(null, list[0].author)
        assertEquals("pedaço cortado da mensagem", list[0].text)
        assertEquals(listOf("Ana", "Beto"), ConversationParser.authors(list))
        assertTrue(ConversationParser.isConversation(list))
    }
}
