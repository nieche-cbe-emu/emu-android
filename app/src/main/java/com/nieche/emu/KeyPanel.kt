package com.nieche.emu

import android.app.AlertDialog
import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ListView

class KeyPanel(
    private val ctx: Context,
    private val binds: KeyBinds,
    private val onChange: () -> Unit,
) {

    private class Row(val text: String, val open: (() -> Unit)?)

    private val rows = mutableListOf<Row>()
    private lateinit var adapter: ArrayAdapter<String>

    fun show() {
        adapter = object : ArrayAdapter<String>(ctx, android.R.layout.simple_list_item_1) {
            override fun areAllItemsEnabled() = false
            override fun isEnabled(i: Int) = rows[i].open != null
            override fun getView(i: Int, old: View?, parent: ViewGroup): View =
                super.getView(i, old, parent).apply { alpha = if (isEnabled(i)) 1f else 0.55f }
        }
        refresh()
        val list = ListView(ctx).apply {
            adapter = this@KeyPanel.adapter
            setOnItemClickListener { _, _, i, _ -> rows.getOrNull(i)?.open?.invoke() }
        }
        AlertDialog.Builder(ctx)
            .setTitle("键位")
            .setView(list)
            .setPositiveButton("完成", null)
            .setNeutralButton("恢复默认") { _, _ -> binds.reset(); onChange() }
            .show()
    }

    private fun refresh() {
        rows.clear()
        rows.add(Row("屏幕上的按键，点一行换成别的手机键", null))
        for (slot in Keys.pad.keys) {
            rows.add(Row("${Keys.padName[slot]}　${Keys.label[binds.onPad(slot)]}") { pick(slot) })
        }
        rows.add(Row("键盘、手柄、音量键，点一行再按一下想用的键", null))
        for (id in Keys.label.keys) {
            val names = binds.codes(id).joinToString(" / ") { keyName(it) }
            rows.add(Row("${Keys.label[id]}　${names.ifEmpty { "（未绑定）" }}") { record(id) })
        }
        adapter.clear()
        adapter.addAll(rows.map { it.text })
    }

    private fun changed() {
        refresh()
        onChange()
    }

    private fun pick(slot: String) {
        val ids = Keys.label.keys.toList()
        AlertDialog.Builder(ctx)
            .setTitle("${Keys.padName[slot]}的按键")
            .setSingleChoiceItems(ids.map { Keys.label[it] }.toTypedArray(),
                                  ids.indexOf(binds.onPad(slot))) { d, i ->
                binds.setPad(slot, ids[i])
                d.dismiss()
                changed()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun record(id: String) {
        AlertDialog.Builder(ctx)
            .setTitle("给「${Keys.label[id]}」录制")
            .setMessage("按一下想用的键，一个手机键可以绑多个。")
            .setNegativeButton("取消", null)
            .setNeutralButton("清空") { _, _ -> binds.clear(id); changed() }
            .setOnKeyListener { d, code, e ->
                if (code == KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
                if (e.action == KeyEvent.ACTION_DOWN && code != KeyEvent.KEYCODE_UNKNOWN) {
                    binds.bind(code, id)
                    d.dismiss()
                    changed()
                }
                true
            }
            .show()
    }

    private fun keyName(code: Int): String = when (code) {
        KeyEvent.KEYCODE_DPAD_UP -> "↑"
        KeyEvent.KEYCODE_DPAD_DOWN -> "↓"
        KeyEvent.KEYCODE_DPAD_LEFT -> "←"
        KeyEvent.KEYCODE_DPAD_RIGHT -> "→"
        KeyEvent.KEYCODE_DPAD_CENTER -> "方向键中心"
        KeyEvent.KEYCODE_SPACE -> "空格"
        KeyEvent.KEYCODE_ENTER -> "回车"
        KeyEvent.KEYCODE_NUMPAD_ENTER -> "小键盘回车"
        KeyEvent.KEYCODE_ESCAPE -> "Esc"
        KeyEvent.KEYCODE_MINUS -> "-"
        KeyEvent.KEYCODE_EQUALS -> "="
        KeyEvent.KEYCODE_STAR -> "*"
        KeyEvent.KEYCODE_POUND -> "#"
        KeyEvent.KEYCODE_VOLUME_UP -> "音量加"
        KeyEvent.KEYCODE_VOLUME_DOWN -> "音量减"
        KeyEvent.KEYCODE_SOFT_LEFT -> "左软键"
        KeyEvent.KEYCODE_SOFT_RIGHT -> "右软键"
        else -> KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_")
            .replace("BUTTON_", "手柄 ").replace("NUMPAD_MULTIPLY", "小键盘 *")
            .replace("NUMPAD_", "小键盘 ")
    }
}
