package com.marslinux.link.backends.mars.call

data class Sim(val id: String, val label: String)

data class SimList(val sims: List<Sim>, val default: String?)

object CallSims {
    val NONE = SimList(emptyList(), null)

    fun chosen(list: SimList, asked: String?): Sim? =
        if (asked != null) {
            list.sims.firstOrNull { it.id == asked }
        } else {
            list.sims.firstOrNull { it.id == list.default } ?: list.sims.firstOrNull()
        }
}
