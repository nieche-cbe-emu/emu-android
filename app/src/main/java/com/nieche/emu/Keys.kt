package com.nieche.emu

import android.content.SharedPreferences
import android.view.KeyEvent

object Keys {
    val label: Map<String, String> = linkedMapOf(
        "up" to "▲", "down" to "▼", "left" to "◀", "right" to "▶", "ok" to "OK",
        "lsk" to "左软键", "rsk" to "右软键", "call" to "呼叫", "end" to "挂断",
        "k1" to "1", "k2" to "2", "k3" to "3", "k4" to "4", "k5" to "5",
        "k6" to "6", "k7" to "7", "k8" to "8", "k9" to "9",
        "star" to "✱", "k0" to "0", "pound" to "#",
    )

    val mask: Map<String, Int> = mapOf(
        "up" to ((1 shl 17) or (1 shl 2)),
        "down" to ((1 shl 18) or (1 shl 8)),
        "left" to ((1 shl 15) or (1 shl 4)),
        "right" to ((1 shl 16) or (1 shl 6)),
        "ok" to ((1 shl 14) or (1 shl 5)),
        "lsk" to (1 shl 12), "rsk" to 0, "call" to (1 shl 31), "end" to (1 shl 13),
        "k1" to (1 shl 1), "k2" to (1 shl 2), "k3" to (1 shl 3),
        "k4" to (1 shl 4), "k5" to (1 shl 5), "k6" to (1 shl 6),
        "k7" to (1 shl 7), "k8" to (1 shl 8), "k9" to (1 shl 9),
        "star" to (1 shl 11), "k0" to (1 shl 0), "pound" to (1 shl 10),
    )

    val pad: Map<String, String> = linkedMapOf(
        "center" to "ok", "lt" to "lsk", "rt" to "rsk", "lb" to "call", "rb" to "end",
    )

    val padName: Map<String, String> = mapOf(
        "center" to "中间", "lt" to "左上", "rt" to "右上", "lb" to "左下", "rb" to "右下",
    )

    val hard: Map<String, List<Int>> = mapOf(
        "up" to listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W),
        "down" to listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S),
        "left" to listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A),
        "right" to listOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D),
        "ok" to listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_SPACE,
                       KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A),
        "lsk" to listOf(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_BUTTON_X),
        "rsk" to listOf(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_BUTTON_B),
        "call" to listOf(KeyEvent.KEYCODE_U),
        "end" to listOf(KeyEvent.KEYCODE_ESCAPE),
        "k1" to listOf(KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1),
        "k2" to listOf(KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2),
        "k3" to listOf(KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3),
        "k4" to listOf(KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4),
        "k5" to listOf(KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5),
        "k6" to listOf(KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_NUMPAD_6),
        "k7" to listOf(KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_NUMPAD_7),
        "k8" to listOf(KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_NUMPAD_8),
        "k9" to listOf(KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_NUMPAD_9),
        "star" to listOf(KeyEvent.KEYCODE_STAR, KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_MULTIPLY),
        "k0" to listOf(KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0),
        "pound" to listOf(KeyEvent.KEYCODE_POUND, KeyEvent.KEYCODE_EQUALS),
    )
}

class KeyBinds(private val store: SharedPreferences) {

    private val pad = LinkedHashMap<String, String>()
    private val hard = LinkedHashMap<Int, String>()

    init {
        for ((slot, usual) in Keys.pad) {
            pad[slot] = store.getString("pad_$slot", null)?.takeIf { it in Keys.label } ?: usual
        }
        val (changed, usual) = Keys.hard.keys.partition { store.contains("key_$it") }
        for (id in usual) for (code in Keys.hard.getValue(id)) hard[code] = id
        for (id in changed) {
            store.getString("key_$id", "")!!.split(',').mapNotNull { it.toIntOrNull() }
                .forEach { hard[it] = id }
        }
    }

    fun onPad(slot: String) = pad.getValue(slot)

    fun setPad(slot: String, id: String) {
        pad[slot] = id
        save()
    }

    fun find(code: Int): String? = hard[code]

    fun codes(id: String): List<Int> = hard.filterValues { it == id }.keys.toList()

    fun bind(code: Int, id: String) {
        hard[code] = id
        save()
    }

    fun clear(id: String) {
        hard.values.removeAll { it == id }
        save()
    }

    fun reset() {
        pad.putAll(Keys.pad)
        hard.clear()
        for ((id, codes) in Keys.hard) for (code in codes) hard[code] = id
        save()
    }

    private fun save() {
        val e = store.edit()
        for ((slot, id) in pad) {
            if (id == Keys.pad[slot]) e.remove("pad_$slot") else e.putString("pad_$slot", id)
        }
        for ((id, usual) in Keys.hard) {
            val now = codes(id)
            if (now.toSet() == usual.toSet()) e.remove("key_$id")
            else e.putString("key_$id", now.joinToString(","))
        }
        e.apply()
    }
}
