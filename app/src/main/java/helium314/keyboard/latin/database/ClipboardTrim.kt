// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.database

/** Dados mínimos de um item do histórico para decidir o corte por quantidade. */
class ClipRef(val id: Long, val timeStamp: Long, val isPinned: Boolean)

/**
 * Regra do limite de quantidade do histórico da área de transferência.
 * Itens fixados não contam e nunca são apagados. Dos demais ficam os [max] mais recentes;
 * devolve os ids dos que passam do limite (os mais antigos).
 */
fun idsToTrim(clips: List<ClipRef>, max: Int): List<Long> {
    val unpinned = clips.filter { !it.isPinned }
    if (max < 0 || unpinned.size <= max) return emptyList()
    return unpinned.sortedByDescending { it.timeStamp }.drop(max).map { it.id }
}
