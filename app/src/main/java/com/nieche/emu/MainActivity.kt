package com.nieche.emu

import android.app.AlertDialog
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File
import java.nio.ByteBuffer
import org.json.JSONArray

class MainActivity : AppCompatActivity() {

    private lateinit var screen: ScreenView
    private lateinit var status: TextView
    private lateinit var py: PyObject

    @Volatile private var thread: Thread? = null
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var running = false

    @Volatile private var paused = false

    @Volatile private var cheatPaused = false

    @Volatile private var loopIdle = false
    private val cheatState = CheatPanel.State()
    private val idleStop = Runnable {
        if (running) {
            stopEmu()
            status.text = "已保存并停止"
        }
    }

    @Volatile private var keyMask = 0

    private val keyLock = Any()
    private var keyLatch = 0
    private val touchLock = Any()

    private val coreLock = Any()

    private val coreExec = java.util.concurrent.Executors.newSingleThreadExecutor()

    private val touchQueue = ArrayDeque<Triple<Int, Int, String>>()

    private val softQueue = ArrayDeque<String>()

    private val inputQueue = ArrayDeque<Pair<String, Boolean>>()
    private var inputDialog: AlertDialog? = null

    private val audio = AudioOut()

    private val freeFrames = java.util.concurrent.ConcurrentLinkedQueue<Bitmap>()
    private var held = mutableSetOf<String>()
    private lateinit var binds: KeyBinds
    private val padButtons = mutableMapOf<String, Button>()

    @Volatile private var fps = 20

    private var statusBase = ""

    private val pickFile = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri: Uri? -> if (uri != null) importAndRun(uri) }

    private val FPS_MIN = 1
    private val FPS_MAX = 240
    private lateinit var fpsButton: Button
    private lateinit var topBar: LinearLayout
    private lateinit var rootBox: LinearLayout

    private lateinit var controlsArea: View
    private lateinit var joystick: JoystickView
    private var controlsVisible = true
    private lateinit var controlsPanel: LinearLayout
    private lateinit var pullBar: TextView

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        if (!Python.isStarted()) Python.start(AndroidPlatform(this))
        py = Python.getInstance().getModule("nieche_bridge")

        binds = KeyBinds(getSharedPreferences("nieche", MODE_PRIVATE))
        setContentView(buildUi())

        val msg = py.callAttr("init",
            applicationInfo.nativeLibraryDir,
            File(filesDir, "nieche").absolutePath).toString()

        val ver = packageManager.getPackageInfo(packageName, 0).versionName

        val core = try {
            assets.open("core.stamp").bufferedReader().readText().trim()
                .split(" ").getOrNull(1)?.let { " · 核心 $it" } ?: ""
        } catch (_: java.io.IOException) { "" }
        status.text = "v$ver$core  $msg"
        android.util.Log.i("nieche", "init: v$ver$core " + msg)
        if (getSharedPreferences("nieche", MODE_PRIVATE).getBoolean("bw_lock", false)) {
            py.callAttr("bw_set_lock", true)
        }

        intent?.getStringExtra("autorun")?.let { path -> startEmu(File(path)) }

        intent?.getStringExtra("selftest")?.let { path ->
            Thread {
                val r = py.callAttr("selftest", path, 40).toString()
                android.util.Log.i("nieche", "selftest: " + r)
            }.start()
        }
    }

    private fun buildUi(): View {
        rootBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF101014.toInt())
        }
        val root = rootBox

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(12, 12, 12, 4)
        }
        bar.addView(Button(this).apply {
            text = "打开 .cbe"
            setOnClickListener { pickFile.launch(arrayOf("*/*")) }
        })
        bar.addView(Button(this).apply {
            text = "游戏库"
            setOnClickListener { showLibrary() }
        })
        bar.addView(Button(this).apply {
            text = "停止"
            setOnClickListener { stopEmu() }
        })
        bar.addView(Button(this).apply {
            text = "复位缩放"
            setOnClickListener { screen.resetZoom() }
        })
        val prefs = getSharedPreferences("nieche", MODE_PRIVATE)
        audio.enabled = prefs.getBoolean("sound", true)
        bar.addView(Button(this).apply {
            text = if (audio.enabled) "声音 开" else "声音 关"
            setOnClickListener {
                audio.enabled = !audio.enabled
                text = if (audio.enabled) "声音 开" else "声音 关"
                prefs.edit().putBoolean("sound", audio.enabled).apply()
            }
        })
        fps = prefs.getInt("fps", fps)
        fpsButton = Button(this).apply {
            text = "${fps}fps"
            setOnClickListener { askFps() }
        }
        bar.addView(fpsButton)
        bar.addView(Button(this).apply {
            text = "键位"
            setOnClickListener {
                KeyPanel(this@MainActivity, binds) {
                    for ((slot, b) in padButtons) b.text = Keys.label[binds.onPad(slot)]
                }.show()
            }
        })
        bar.addView(Button(this).apply {
            text = "修改器"
            setOnClickListener { openCheat() }
        })
        topBar = bar

        root.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(bar)
        })

        status = TextView(this).apply {
            setPadding(16, 0, 16, 4)
            textSize = 11f
            setTextColor(0xFF9AA0A6.toInt())
        }
        root.addView(status)

        screen = ScreenView(this)
        screen.onTouchGuest = { x, y, st ->
            synchronized(touchLock) {

                if (st == "move" && touchQueue.lastOrNull()?.third == "move") {
                    touchQueue.removeLast()
                }
                if (st == "up" || touchQueue.size < 64) touchQueue.addLast(Triple(x, y, st))
            }
        }
        screen.onZoom = { z ->
            ui.post { status.text = "缩放 %.1fx（双指捏合缩放/平移，单指是游戏触摸）".format(z) }
        }
        root.addView(screen, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        controlsArea = buildControls()
        root.addView(controlsArea)
        return root
    }

    private fun press(id: String) {
        held.add(id)
        pushKeys()
        if (id == "rsk") synchronized(touchLock) { softQueue.add("right") }
    }

    private fun release(id: String) {
        held.remove(id)
        pushKeys()
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val id = (if (running) binds.find(e.keyCode) else null) ?: return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) press(id)
        if (e.action == KeyEvent.ACTION_UP) release(id)
        return true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            held.clear()
            pushKeys()
        }
    }

    private fun padButton(slot: String, autoRepeat: Boolean = false): Button =
        Button(this).apply {
            padButtons[slot] = this
            text = Keys.label[binds.onPad(slot)]
            textSize = 13f
            isAllCaps = false
            setPadding(0, 0, 0, 0)
            minHeight = 0
            minimumHeight = 0

            var id = ""
            var repeatTask: Runnable? = null

            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        id = binds.onPad(slot)
                        press(id)
                        v.isPressed = true
                        if (autoRepeat) {
                            repeatTask = object : Runnable {
                                var down = true
                                override fun run() {
                                    down = !down
                                    if (down) held.add(id) else held.remove(id)
                                    pushKeys()

                                    v.postDelayed(this, 30)
                                }
                            }
                            v.postDelayed(repeatTask, 50)
                        }
                    }
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL -> {
                        release(id)
                        v.isPressed = false
                        if (autoRepeat) {
                            repeatTask?.let { v.removeCallbacks(it) }
                            repeatTask = null
                        }
                    }
                }
                true
            }
        }

    private fun buildControls(): View {
        val dp = resources.displayMetrics.density
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT)
            setBackgroundColor(0xFF101014.toInt())
        }

        pullBar = TextView(this).apply {
            text = "▼  收起按键  ▼"
            textSize = 12f
            setTextColor(0xFF888888.toInt())
            gravity = Gravity.CENTER
            setPadding(0, (6 * dp).toInt(), 0, (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener { toggleControls() }
        }
        wrapper.addView(pullBar)

        val h = (180 * dp).toInt()
        controlsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), (12 * dp).toInt())
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h)
        }

        joystick = JoystickView(this)
        joystick.onDirection = { dirs ->
            held.removeAll(setOf("up", "down", "left", "right"))
            held.addAll(dirs)
            pushKeys()
        }
        val joySize = h - (12 * dp).toInt()
        controlsPanel.addView(joystick, LinearLayout.LayoutParams(joySize, joySize))

        controlsPanel.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))

        val rightPanel = android.widget.RelativeLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(joySize, joySize)
        }

        val okSize = (joySize * 0.46).toInt()
        val funcSize = (joySize * 0.27).toInt()

        val okBtn = padButton("center", autoRepeat = true).apply { textSize = 20f }
        val okLp = android.widget.RelativeLayout.LayoutParams(okSize, okSize).apply {
            addRule(android.widget.RelativeLayout.CENTER_IN_PARENT)
        }
        rightPanel.addView(okBtn, okLp)

        val lskBtn = padButton("lt")
        val lskLp = android.widget.RelativeLayout.LayoutParams(funcSize, funcSize).apply {
            addRule(android.widget.RelativeLayout.ALIGN_PARENT_TOP)
            addRule(android.widget.RelativeLayout.ALIGN_PARENT_LEFT)
        }
        rightPanel.addView(lskBtn, lskLp)

        val rskBtn = padButton("rt")
        val rskLp = android.widget.RelativeLayout.LayoutParams(funcSize, funcSize).apply {
            addRule(android.widget.RelativeLayout.ALIGN_PARENT_TOP)
            addRule(android.widget.RelativeLayout.ALIGN_PARENT_RIGHT)
        }
        rightPanel.addView(rskBtn, rskLp)

        val callBtn = padButton("lb")
        val callLp = android.widget.RelativeLayout.LayoutParams(funcSize, funcSize).apply {
            addRule(android.widget.RelativeLayout.ALIGN_PARENT_BOTTOM)
            addRule(android.widget.RelativeLayout.ALIGN_PARENT_LEFT)
        }
        rightPanel.addView(callBtn, callLp)

        val endBtn = padButton("rb")
        val endLp = android.widget.RelativeLayout.LayoutParams(funcSize, funcSize).apply {
            addRule(android.widget.RelativeLayout.ALIGN_PARENT_BOTTOM)
            addRule(android.widget.RelativeLayout.ALIGN_PARENT_RIGHT)
        }
        rightPanel.addView(endBtn, endLp)

        controlsPanel.addView(rightPanel)

        wrapper.addView(controlsPanel)
        return wrapper
    }

    private fun toggleControls() {
        controlsVisible = !controlsVisible
        controlsPanel.visibility = if (controlsVisible) View.VISIBLE else View.GONE
        pullBar.text = if (controlsVisible) "▼  收起按键  ▼" else "▲  展开按键  ▲"
    }

    private fun askFps() {
        val input = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(fps.toString())
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("帧率")
            .setMessage("这就是游戏速度：模块按帧推进，跑多快游戏就多快。\n" +
                        "真机上这些游戏大概只有 10-15fps。范围 $FPS_MIN-$FPS_MAX。")
            .setView(input)
            .setPositiveButton("好") { _, _ ->

                val v = input.text.toString().toIntOrNull() ?: fps
                setFps(v.coerceIn(FPS_MIN, FPS_MAX))
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun askInput(o: org.json.JSONObject) {
        if (!running || isFinishing) return
        val secret = o.optBoolean("password")
        val limit = o.optInt("max", 1)
        val input = android.widget.EditText(this).apply {
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                (if (secret) android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD else 0)
            filters = arrayOf(android.text.InputFilter.LengthFilter(limit.coerceAtLeast(1)))
            setText(o.optString("text"))
            setSelection(text.length)
        }
        val reply = { text: String, ok: Boolean ->
            inputDialog = null
            synchronized(touchLock) { inputQueue.addLast(Pair(text, ok)) }
        }
        inputDialog = AlertDialog.Builder(this)
            .setTitle(o.optString("title").ifEmpty { if (secret) "输入密码" else "输入文字" })
            .setMessage("最多 $limit 个字")
            .setView(input)
            .setPositiveButton("好") { _, _ -> reply(input.text.toString(), true) }
            .setNegativeButton("取消") { _, _ -> reply("", false) }
            .setOnCancelListener { reply("", false) }
            .show()
    }

    private fun openCheat() {
        if (!running) {
            status.text = "先打开一个游戏"
            return
        }

        loopIdle = false
        cheatPaused = true
        audio.held = true
        status.text = "$statusBase  修改器（游戏已暂停）"
        CheatPanel(this, py, ui, ::runCore, cheatState).show {
            cheatPaused = false
            audio.held = paused
            if (running && !paused) status.text = statusBase
        }
    }

    private fun runCore(work: () -> Unit) {
        coreExec.execute {
            val t0 = System.currentTimeMillis()
            while (running && !loopIdle && System.currentTimeMillis() - t0 < 3000) {
                try { Thread.sleep(10) } catch (_: InterruptedException) {}
            }
            if (!running) return@execute
            synchronized(coreLock) {
                if (!running) return@synchronized
                try {
                    work()
                } catch (e: Throwable) {
                    android.util.Log.e("nieche", "修改器调用失败", e)
                }
            }
        }
    }

    private fun setFps(v: Int) {
        fps = v
        fpsButton.text = "${fps}fps"
        getSharedPreferences("nieche", MODE_PRIVATE).edit().putInt("fps", fps).apply()
    }

    private fun pushKeys() {
        val m = held.fold(0) { a, id -> a or (Keys.mask[id] ?: 0) }
        synchronized(keyLock) {
            keyLatch = keyLatch or (m and keyMask.inv())
            keyMask = m
        }
    }

    private fun gamesDir() = File(filesDir, "games").apply { mkdirs() }

    private fun importAndRun(uri: Uri) {
        val tmp = File(cacheDir, "import.tmp")
        val dst = try {
            val name = (queryName(uri) ?: "").replace('\\', '/').substringAfterLast('/').trim()
                .takeIf { it.isNotEmpty() && it != "." && it != ".." } ?: "game.cbe"
            val input = contentResolver.openInputStream(uri) ?: throw java.io.IOException("读不到这个文件")
            input.use { src -> tmp.outputStream().use { src.copyTo(it) } }
            File(gamesDir(), name).also {
                if (!tmp.renameTo(it)) throw java.io.IOException("写不进游戏库")
            }
        } catch (e: Exception) {
            tmp.delete()
            status.text = "导入失败：${e.message}"
            return
        }
        startEmu(dst)
    }

    private fun queryName(uri: Uri): String? {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) return c.getString(i)
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun showLibrary() {
        val files = gamesDir().listFiles { f -> f.name.lowercase().endsWith(".cbe") }
            ?.sortedBy { it.name } ?: emptyList()
        if (files.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("游戏库是空的")
                .setMessage("模拟器不自带游戏。用「打开 .cbe」从手机存储里选一个，" +
                            "选过的会留在库里。")
                .setPositiveButton("知道了", null).show()
            return
        }
        val names = files.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("游戏库")
            .setItems(names) { _, i -> startEmu(files[i]) }
            .setNegativeButton("取消", null).show()
    }

    private fun startEmu(file: File) {
        stopEmu()
        ui.removeCallbacks(idleStop)
        rootBox.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        running = true
        paused = false
        cheatPaused = false
        cheatState.clear()
        audio.held = false
        held.clear()
        keyMask = 0
        synchronized(touchLock) { touchQueue.clear(); softQueue.clear(); inputQueue.clear() }
        synchronized(keyLock) { keyLatch = 0 }
        val t = Thread {
            val me = Thread.currentThread()
            try {
                val size = synchronized(coreLock) {
                    if (!alive()) return@Thread
                    py.callAttr("start", file.absolutePath, false).toString()
                }
                val (w, h) = size.split(",").map { it.trim().toInt() }
                freeFrames.clear()
                postFrom(me) {
                    statusBase = "${file.name}  ${w}x${h}"
                    status.text = statusBase
                    title = file.nameWithoutExtension
                }
                loop(w, h)
            } catch (e: Throwable) {
                android.util.Log.e("nieche", "模拟线程出错", e)
                postFrom(me) {
                    stopEmu()
                    status.text = "出错了：${e.message}"
                }
            } finally {
                synchronized(coreLock) {
                    val cur = thread
                    if (cur == null || cur === me) try { py.callAttr("stop") } catch (_: Throwable) {}
                }
            }
        }
        thread = t
        t.start()
    }

    private fun alive() = running && thread === Thread.currentThread()

    private fun postFrom(me: Thread, body: () -> Unit) {
        ui.post { if (thread === me) body() }
    }

    private fun loop(startW: Int, startH: Int) {
        val me = Thread.currentThread()
        var fw = startW
        var fh = startH

        var allocated = 0
        var lastMask = -1

        var tick = 0
        var mark = System.currentTimeMillis()
        var next = System.nanoTime()
        while (alive()) {

            if (paused || cheatPaused) {
                lastMask = -1
                loopIdle = true
                try { Thread.sleep(if (cheatPaused) 10 else 100) } catch (_: InterruptedException) {}
                continue
            }
            loopIdle = false

            val period = 1_000_000_000L / fps

            val m = synchronized(keyLock) {
                val v = keyMask or keyLatch
                keyLatch = 0
                v
            }
            val ev = synchronized(coreLock) {
                py.callAttr("set_keys", m)
                if (m != lastMask) {
                    android.util.Log.i("nieche", "keys=0x%08x".format(m))
                    lastMask = m
                }

                while (true) {
                    val t = synchronized(touchLock) { touchQueue.removeFirstOrNull() } ?: break
                    py.callAttr("set_touch", t.first, t.second, t.third)
                }
                while (true) {
                    val s = synchronized(touchLock) { softQueue.removeFirstOrNull() } ?: break
                    py.callAttr("soft_key", s)
                }
                while (true) {
                    val r = synchronized(touchLock) { inputQueue.removeFirstOrNull() } ?: break
                    py.callAttr("input_reply", r.first, r.second)
                }
                val px = py.callAttr("step").toJava(ByteArray::class.java)
                if (px.isNotEmpty()) {

                    if (px.size != fw * fh * 2) {
                        val (w, h) = py.callAttr("size").toString().split(",").map { it.trim().toInt() }

                        if (w > 0 && h > 0 && w * h * 2 == px.size) {
                            fw = w
                            fh = h
                            freeFrames.clear()
                            allocated = 0
                            postFrom(me) {
                                statusBase = statusBase.replace(Regex("\\d+x\\d+$"), "${w}x${h}")
                                status.text = statusBase
                            }
                        }
                    }
                    if (px.size == fw * fh * 2) {
                        var target = freeFrames.poll()
                        if (target != null && (target.width != fw || target.height != fh)) target = null
                        if (target == null && allocated < MAX_FRAMES) {
                            target = Bitmap.createBitmap(fw, fh, Bitmap.Config.RGB_565)
                            allocated++
                        }
                        if (target != null) {

                            target.copyPixelsFromBuffer(ByteBuffer.wrap(px))
                            val shown = target
                            postFrom(me) {
                                val old = screen.setFrame(shown)
                                if (old != null && old !== shown) freeFrames.offer(old)
                            }
                        }
                    }
                }

                py.callAttr("events").toString()
            }
            var bye = false
            if (ev.length > 2) {
                try {
                    val arr = JSONArray(ev)
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        when (o.optString("kind")) {
                            "exit" -> bye = true
                            "input" -> postFrom(me) { askInput(o) }
                            "audio" -> postFrom(me) { audio.handle(o) }
                        }
                    }
                } catch (e: org.json.JSONException) {
                    bye = ev.contains("\"exit\"")
                }
            }
            if (bye) {
                postFrom(me) { stopEmu() }
                return
            }
            next += period
            val rest = next - System.nanoTime()
            if (rest > 0) {
                try { Thread.sleep(rest / 1_000_000, (rest % 1_000_000).toInt()) } catch (_: InterruptedException) {}
            } else if (rest < -2 * period) {
                next = System.nanoTime()
            }

            if (++tick >= 30) {
                val now = System.currentTimeMillis()
                val real = 30000.0 / (now - mark).coerceAtLeast(1)
                tick = 0
                mark = now
                postFrom(me) { if (!paused && !cheatPaused) status.text = "%s  实测 %.1f fps".format(statusBase, real) }
            }
        }
    }

    private fun stopEmu() {
        if (!running && thread == null) return
        rootBox.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        running = false
        paused = false
        cheatPaused = false
        cheatState.clear()
        inputDialog?.dismiss()
        inputDialog = null
        audio.stop()

        thread?.join(3000)
        thread = null
        held.clear()
        keyMask = 0
        screen.clear()
        status.text = "已停止"
    }

    override fun onStart() {
        super.onStart()
        ui.removeCallbacks(idleStop)
        if (running && paused) {
            paused = false
            audio.held = cheatPaused

            held.clear()
            pushKeys()
            if (!cheatPaused) status.text = statusBase
        }
    }

    override fun onStop() {
        if (running && !isFinishing) {
            paused = true
            audio.held = true
            status.text = "$statusBase  已暂停"
            ui.postDelayed(idleStop, IDLE_STOP_MS)
        }
        super.onStop()
    }

    override fun onDestroy() {
        ui.removeCallbacks(idleStop)
        stopEmu()
        coreExec.shutdown()
        super.onDestroy()
    }

    private companion object {

        const val IDLE_STOP_MS = 30_000L

        const val MAX_FRAMES = 4
    }
}
