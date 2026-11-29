/*
 * Tecla — teclado com IA (fork pessoal do LeanType)
 * SPDX-License-Identifier: GPL-3.0-only
 */
package br.com.palora.tecla.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Uma mensagem da conversa. [author] só existe quando veio de uma conversa exportada (WhatsApp). */
data class Msg(val fromMe: Boolean, val text: String, val author: String? = null)

/**
 * Lê conversas coladas do WhatsApp (várias mensagens de uma vez) e separa por autor. Reconhece:
 * - "[29/11/2026, 00:59] Nome: texto" (iPhone, com ou sem segundos, ano com 2 ou 4 dígitos);
 * - "[00:59, 29/11/2026] Nome: texto";
 * - "29/11/2026 00:59 - Nome: texto" (exportação do Android).
 * Linhas sem cabeçalho continuam a mensagem anterior; texto antes do primeiro cabeçalho vira uma mensagem sem autor.
 * Texto sem nenhum cabeçalho vira uma mensagem só.
 * Kotlin puro (sem Android) para testar na JVM.
 */
object ConversationParser {
    private const val DATE = """\d{1,2}[/.\-]\d{1,2}[/.\-]\d{2,4}"""
    private const val TIME = """\d{1,2}:\d{2}(?::\d{2})?(?:\s?[AaPp]\.?\s?[Mm]\.?)?"""

    private val bracketDateTime = Regex("""^\[\s*$DATE[,\s]+$TIME\s*]\s*([^:]+?):\s*(.*)$""")
    private val bracketTimeDate = Regex("""^\[\s*$TIME[,\s]+$DATE\s*]\s*([^:]+?):\s*(.*)$""")
    private val androidExport = Regex("""^$DATE[,\s]+$TIME\s+[-–]\s+([^:]+?):\s*(.*)$""")

    // Linhas com data e hora mas sem "Nome:" são avisos do sistema ("Mensagens e ligações são protegidas…").
    private val systemLines = listOf(
        Regex("""^\[\s*$DATE[,\s]+$TIME\s*].*$"""),
        Regex("""^\[\s*$TIME[,\s]+$DATE\s*].*$"""),
        Regex("""^$DATE[,\s]+$TIME\s+[-–]\s.*$"""),
    )

    private val fullHeaders = listOf(bracketDateTime, bracketTimeDate, androidExport)

    private class Draft(val author: String, val text: StringBuilder)

    fun parse(raw: String): List<Msg> {
        // Formatos 12h do iOS/Android em inglês vêm com espaço estreito (U+202F) ou sem quebra (U+00A0) antes de AM/PM.
        val normalized = raw.replace('\u202f', ' ').replace('\u00a0', ' ')
            .replace("\r\n", "\n").replace('\r', '\n')
        val drafts = mutableListOf<Draft>()
        val preamble = StringBuilder()
        var current: Draft? = null
        var sawHeader = false

        for (rawLine in normalized.split('\n')) {
            // O WhatsApp põe marcas invisíveis de direção no começo das linhas.
            val line = rawLine.trimStart('\u200e', '\u200f', '\u202a', '\u202b', '\u202c', '\u202d', '\ufeff')
            val full = fullHeaders.firstNotNullOfOrNull { it.find(line) }
            if (full != null) {
                sawHeader = true
                val started = Draft(full.groupValues[1].trim(), StringBuilder(full.groupValues[2]))
                current = started
                drafts.add(started)
            } else if (systemLines.any { it.matches(line) }) {
                // Sem mensagem em andamento é um aviso do sistema; com uma, é parte do texto dela (data e hora citadas).
                val c = current
                if (c != null) {
                    c.text.append('\n').append(line)
                } else {
                    sawHeader = true
                }
            } else {
                val c = current
                if (c != null) c.text.append('\n').append(line)
                else if (!sawHeader) preamble.append(line).append('\n')
            }
        }

        if (!sawHeader) {
            val all = normalized.trim()
            return if (all.isEmpty()) emptyList() else listOf(Msg(false, all))
        }
        val msgs = drafts
            .map { Msg(false, it.text.toString().trim(), it.author.ifBlank { null }) }
            .filter { it.text.isNotEmpty() }
        val before = preamble.toString().trim()
        return if (before.isNotEmpty() && msgs.isNotEmpty()) listOf(Msg(false, before)) + msgs else msgs
    }

    /**
     * Duas ou mais mensagens com autor: parece uma conversa copiada do WhatsApp. Uma primeira mensagem sem autor
     * (texto que veio antes do primeiro cabeçalho, por exemplo uma seleção cortada no meio) é aceita.
     */
    fun isConversation(list: List<Msg>): Boolean {
        val rest = if (list.firstOrNull()?.author == null) list.drop(1) else list
        return rest.size >= 2 && rest.all { it.author != null }
    }

    /**
     * Só as mensagens de [incoming] que ainda não estão em [existing]: acha o maior k em que os últimos k de
     * [existing] têm o mesmo texto (sem espaços nas pontas) que os primeiros k de [incoming] e devolve o resto.
     * Assim colar de novo uma conversa já atualizada acrescenta só o que é novo.
     */
    fun mergeNew(existing: List<Msg>, incoming: List<Msg>): List<Msg> {
        val old = existing.map { it.text.trim() }
        val new = incoming.map { it.text.trim() }
        var k = minOf(old.size, new.size)
        while (k > 0) {
            if (old.subList(old.size - k, old.size) == new.subList(0, k)) break
            k--
        }
        return incoming.drop(k)
    }

    /** Autores, na ordem em que aparecem. */
    fun authors(list: List<Msg>): List<String> = list.mapNotNull { it.author }.distinct()

    /** Marca como minhas todas as mensagens do autor [name] (e desmarca as dos outros autores). Sem autor: não mexe. */
    fun markMe(list: List<Msg>, name: String): List<Msg> =
        list.map { if (it.author != null) it.copy(fromMe = it.author == name) else it }
}

/** Rascunho da conversa e o nome que é "eu" nela. */
data class ConversationState(val msgs: List<Msg>, val me: String?)

/**
 * Guarda o rascunho em filesDir/tecla_conversa.json para sobreviver a fechar o painel ou o teclado
 * (no Instagram se copia uma mensagem, volta, copia outra...). A escrita roda fora da thread principal,
 * numa fila única (as gravações saem na ordem em que foram pedidas; a leitura em [loadAsync] usa a mesma fila).
 */
object ConversationDraft {
    const val MAX_MSGS = 200
    const val MAX_MSG_CHARS = 4000

    private const val FILE = "tecla_conversa.json"
    private val lock = Any()
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "tecla-conversa").apply { isDaemon = true } }

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE)

    fun load(context: Context): ConversationState = synchronized(lock) {
        try {
            val f = file(context)
            if (!f.exists()) ConversationState(emptyList(), null) else {
                val o = JSONObject(f.readText())
                val arr = o.optJSONArray("msgs") ?: JSONArray()
                val msgs = List(arr.length()) { i ->
                    val m = arr.getJSONObject(i)
                    Msg(m.optBoolean("m"), m.optString("t"), m.optString("a").ifBlank { null })
                }.filter { it.text.isNotBlank() }.takeLast(MAX_MSGS)
                ConversationState(msgs, o.optString("me").ifBlank { null })
            }
        } catch (e: Exception) {
            ConversationState(emptyList(), null)
        }
    }

    /**
     * Lê o rascunho na mesma fila das gravações (assim não lê dado velho com uma gravação pendente) e chama
     * [onLoaded] na thread da fila: quem precisa da thread principal deve passar para ela.
     */
    fun loadAsync(context: Context, onLoaded: (ConversationState) -> Unit) {
        val app = context.applicationContext
        executor.execute { onLoaded(load(app)) }
    }

    /** Pede a gravação e volta na hora; quem grava é outra thread. */
    fun saveAsync(context: Context, state: ConversationState) {
        val f = file(context)
        executor.execute { runCatching { write(f, state) } }
    }

    private fun write(f: File, state: ConversationState) {
        synchronized(lock) {
            if (state.msgs.isEmpty()) {
                f.delete()
            } else {
                val arr = JSONArray()
                state.msgs.takeLast(MAX_MSGS).forEach { m ->
                    arr.put(JSONObject().put("m", m.fromMe).put("t", m.text).put("a", m.author ?: ""))
                }
                val json = JSONObject().put("me", state.me ?: "").put("msgs", arr).toString()
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(json)
                if (!tmp.renameTo(f)) {
                    f.writeText(json)
                    tmp.delete()
                }
            }
        }
    }
}
