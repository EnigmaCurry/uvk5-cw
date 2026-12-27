package com.enigmacurry.uvk5_cw

import android.content.Context

/** What is kept between runs. */
class Store(context: Context) {
    private val p = context.getSharedPreferences("cw", Context.MODE_PRIVATE)

    var call: String
        get() = p.getString("call", "")!!
        set(v) = p.edit().putString("call", v).apply()
    var wpm: Int
        get() = p.getInt("wpm", 15)
        set(v) = p.edit().putInt("wpm", v).apply()
    var messages: List<String>
        get() = p.getString("messages", null)?.lines()?.filter { it.isNotBlank() } ?: DEFAULTS
        set(v) = p.edit().putString("messages", v.joinToString("\n")).apply()

    private companion object {
        val DEFAULTS = listOf(
            "CQ CQ DE {CALL} {CALL} K",
            "{DX} DE {CALL} {CALL} <KN>",
            "{DX} DE {CALL} UR {RST} {RST} <BT> HW? <KN>",
            "{DX} DE {CALL} TU 73 <SK>",
            "AGN?",
            "DE {CALL}",
        )
    }
}
