package tech.stpnk.notely

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

class KeepLoginActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var store: KeepCredentialStore
    private lateinit var status: TextView
    private lateinit var content: LinearLayout
    private lateinit var login: Button
    private lateinit var toolbar: LinearLayout
    private lateinit var search: EditText
    private lateinit var avatar: TextView
    private var notes = emptyList<KeepNote>()
    private var busy = false
    private var signedIn = false
    private var grid = true
    private var account = ""
    private var section = "Заметки"
    private var sort = 0
    private var dark = true
    private var background = 0
    private var surface = 0
    private var textColor = 0
    private var muted = 0
    private var searchColor = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        val choice = getSharedPreferences("appearance", MODE_PRIVATE).getInt("theme", 0)
        dark = when (choice) { 1 -> false; 2 -> true; else -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES }
        setTheme(if (dark) R.style.Theme_Notely_Dark else R.style.Theme_Notely_Light)
        super.onCreate(savedInstanceState)
        background = if (dark) Color.rgb(27, 28, 33) else Color.WHITE
        surface = if (dark) Color.rgb(17, 18, 22) else Color.WHITE
        textColor = if (dark) Color.rgb(239, 238, 245) else Color.rgb(32, 33, 36)
        muted = if (dark) Color.rgb(185, 184, 194) else Color.rgb(95, 99, 104)
        searchColor = if (dark) Color.rgb(48, 49, 56) else Color.rgb(241, 243, 244)
        window.statusBarColor = background
        window.navigationBarColor = background
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        store = KeepCredentialStore(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(this@KeepLoginActivity.background) }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        toolbar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        val menu = icon("☰", "Меню") { showNavigation() }
        toolbar.addView(menu, LinearLayout.LayoutParams(dp(42), dp(52)))
        val searchBox = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = shape(searchColor, 30)
        }
        search = EditText(this).apply {
            hint = "Поиск в Google Keep"; setSingleLine(); textSize = 15f; setTextColor(textColor); setHintTextColor(muted)
            background = null; setPadding(dp(18), 0, dp(4), 0)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { renderNotes() }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        searchBox.addView(search, LinearLayout.LayoutParams(0, dp(52), 1f))
        searchBox.addView(icon("▤", "Список или сетка") { grid = !grid; renderNotes() }, LinearLayout.LayoutParams(dp(48), dp(52)))
        searchBox.addView(icon("↕", "Порядок сортировки") { showSort() }, LinearLayout.LayoutParams(dp(40), dp(52)))
        toolbar.addView(searchBox, LinearLayout.LayoutParams(0, dp(52), 1f))
        avatar = icon("●", "Аккаунт") { showAccounts() }
        toolbar.addView(avatar, LinearLayout.LayoutParams(dp(48), dp(52)))
        root.addView(toolbar)
        status = TextView(this).apply { textSize = 14f; setTextColor(muted); setPadding(dp(20), dp(12), dp(20), dp(8)) }
        root.addView(status)
        login = Button(this).apply {
            text = "Войти через Google"
            setOnClickListener { @Suppress("DEPRECATION") startActivityForResult(Intent(this@KeepLoginActivity, GoogleLoginActivity::class.java), 1) }
        }
        root.addView(login, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(20), 0, dp(20), 0) })
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(32)) }
        root.addView(ScrollView(this).apply { isFillViewport = true; addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        try {
            val saved = store.load()
            if (saved == null) showSignedOut("Войдите в Google, чтобы загрузить заметки.")
            else { account = saved.email; signedIn = true; updateControls(); loadSaved() }
        } catch (_: Exception) { showSignedOut("Не удалось прочитать данные входа. Войдите заново.") }
    }

    @Deprecated("Platform activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 1) return
        val token = data?.getStringExtra("oauth_token")
        if (resultCode != RESULT_OK || token.isNullOrBlank()) { setStatus("Вход не завершён."); return }
        setBusy(true, "Подключаем аккаунт Google…")
        worker.execute {
            try {
                val credentials = KeepClient().exchange(token)
                store.save(credentials)
                runOnUiThread { if (alive()) {
                    account = credentials.email; signedIn = true; notes = emptyList(); section = "Заметки"
                    avatar.setCompoundDrawablesWithIntrinsicBounds(null, null, null, null)
                    updateControls(); renderNotes(); setBusy(false, ""); loadSaved()
                } }
            } catch (e: Exception) { showFailure(e) }
        }
    }

    private fun loadSaved() {
        if (busy) return
        setBusy(true, "Загружаем заметки Google Keep…")
        worker.execute {
            try {
                val credentials = store.load() ?: throw KeepFailure("Сначала войдите в аккаунт.")
                val client = KeepClient()
                val loaded = client.loadNotes(credentials)
                runOnUiThread { if (alive()) {
                    notes = loaded.notes; account = credentials.email; signedIn = true; updateControls()
                    setBusy(false, if (notes.isEmpty()) "Нет активных заметок. Аккаунт: $account\nСтраниц: ${loaded.pages}; объектов: ${loaded.nodeCount}; заметок и списков: ${loaded.noteNodes}." else "")
                    renderNotes()
                } }
                val photo = try { client.profilePhoto(credentials) } catch (_: Exception) { null }
                if (photo != null) runOnUiThread { if (alive() && account == credentials.email) showPhoto(photo) }
            } catch (e: Exception) { showFailure(e) }
        }
    }

    private fun renderNotes() {
        if (!::content.isInitialized || !::search.isInitialized) return
        content.removeAllViews()
        val query = search.text.toString().trim()
        val visible = notes.filter {
            val inSection = when (section) {
                "Архив" -> it.archived && !it.trashed
                "Корзина" -> it.trashed
                "Заметки" -> !it.archived && !it.trashed
                else -> false
            }
            inSection && (query.isEmpty() || it.title.contains(query, true) || it.text.contains(query, true))
        }.let { list -> when (sort) {
            1 -> list.sortedByDescending { it.created }
            2 -> list.sortedByDescending { it.modified }
            else -> list.sortedByDescending { it.order }
        } }
        val pinned = visible.filter { it.pinned }
        val other = visible.filterNot { it.pinned }
        if (pinned.isNotEmpty()) section("Закрепленные", pinned)
        if (other.isNotEmpty()) section(if (pinned.isEmpty()) "" else "Другие", other)
        if (visible.isEmpty() && query.isNotEmpty()) content.addView(label("Ничего не найдено", 15f, muted))
        else if (visible.isEmpty() && notes.isNotEmpty()) content.addView(label("Здесь пока нет заметок", 15f, muted).apply { setPadding(dp(16), dp(24), 0, 0) })
    }

    private fun section(name: String, notes: List<KeepNote>) {
        if (name.isNotEmpty()) content.addView(label(name, 12f, textColor).apply { setPadding(dp(14), dp(18), 0, dp(16)) })
        if (!grid) {
            notes.forEach { content.addView(card(it), cardParams()) }
            return
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        row.addView(left, LinearLayout.LayoutParams(0, -2, 1f)); row.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
        var leftSize = 0; var rightSize = 0
        notes.forEach {
            val target = if (leftSize <= rightSize) left else right
            val noteCard = card(it)
            val width = ((resources.displayMetrics.widthPixels - dp(16)) / 2 - dp(8)).coerceAtLeast(1)
            noteCard.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            val size = noteCard.measuredHeight + dp(8)
            target.addView(noteCard, cardParams())
            if (target === left) leftSize += size else rightSize += size
        }
        content.addView(row)
    }

    private fun card(note: KeepNote): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = shape(surface, 12, Color.rgb(122, 122, 130))
        if (note.title.isNotBlank()) addView(label(note.title, 16f, textColor).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) })
        if (note.items.isNotEmpty()) {
            if (note.title.isNotBlank()) addView(View(this@KeepLoginActivity), LinearLayout.LayoutParams(1, dp(12)))
            note.items.filterNot { it.checked }.take(7).forEach { addView(itemRow(it)) }
            val checked = note.items.count { it.checked }
            if (checked > 0) addView(label("и ещё $checked отмеченных пунктов", 12f, muted).apply { setPadding(0, dp(12), 0, 0) })
        } else if (note.text.isNotBlank()) addView(label(note.text, 14f, textColor).apply { maxLines = 12; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, if (note.title.isBlank()) 0 else dp(12), 0, 0) })
        if (note.title.isBlank() && note.text.isBlank()) addView(label("Вложение", 14f, muted))
        setOnClickListener {
            val builder = AlertDialog.Builder(this@KeepLoginActivity).setTitle(note.title.ifBlank { "Заметка" })
            if (note.items.isEmpty()) builder.setMessage(note.text.ifBlank { "Содержимое вложения пока не поддерживается." })
            else {
                val list = LinearLayout(this@KeepLoginActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(12), dp(24), dp(12)) }
                note.items.forEach { list.addView(itemRow(it)) }
                builder.setView(ScrollView(this@KeepLoginActivity).apply { addView(list) })
            }
            builder.setPositiveButton("Закрыть", null).show()
        }
    }

    private fun itemRow(item: KeepItem): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(item.depth * 16), dp(2), 0, dp(2))
        addView(label(if (item.checked) "☑" else "□", 17f, muted), LinearLayout.LayoutParams(dp(18), -2))
        addView(label(item.text, 14f, if (item.checked) muted else textColor).apply {
            if (item.checked) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun showNavigation() {
        if (!signedIn || busy) return
        val dialog = Dialog(this)
        val items = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(24), dp(12), 0); setBackgroundColor(surface) }
        items.addView(label("Google Keep", 24f, textColor).apply { setPadding(dp(12), dp(16), 0, dp(28)) })
        listOf("Заметки", "Напоминания", "Создать ярлык", "Архив", "Корзина", "Настройки").forEachIndexed { index, name ->
            val symbol = listOf("♧", "♧", "+", "▣", "▤", "⚙")[index]
            items.addView(label("$symbol      $name", 16f, if (section == name) Color.BLACK else textColor).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(22), 0, 0, 0)
                if (section == name) background = shape(Color.rgb(126, 149, 204), 28)
                setOnClickListener {
                    dialog.dismiss()
                    when (name) {
                        "Заметки", "Архив", "Корзина" -> { section = name; renderNotes() }
                        "Настройки" -> showSettings()
                        else -> AlertDialog.Builder(this@KeepLoginActivity).setMessage("Раздел «$name» пока не поддерживается.").setPositiveButton("Закрыть", null).show()
                    }
                }
            }, LinearLayout.LayoutParams(-1, dp(56)))
        }
        dialog.setContentView(items)
        dialog.window?.apply { setBackgroundDrawableResource(android.R.color.transparent); setGravity(Gravity.START); setLayout((resources.displayMetrics.widthPixels * .8).toInt(), WindowManager.LayoutParams.MATCH_PARENT) }
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * .8).toInt(), WindowManager.LayoutParams.MATCH_PARENT)
    }

    private fun showSort() {
        val values = arrayOf("Другой (по умолчанию)", "Дата создания", "Дата изменения")
        AlertDialog.Builder(this).setTitle("Порядок сортировки").setSingleChoiceItems(values, sort) { dialog, which ->
            sort = which; renderNotes(); dialog.dismiss()
        }.setNegativeButton("Отмена", null).show()
    }

    private fun showSettings() {
        val choices = arrayOf("Как в системе", "Светлая", "Тёмная")
        val prefs = getSharedPreferences("appearance", MODE_PRIVATE)
        AlertDialog.Builder(this).setTitle("Тема").setSingleChoiceItems(choices, prefs.getInt("theme", 0)) { dialog, which ->
            prefs.edit().putInt("theme", which).apply(); dialog.dismiss(); recreate()
        }.setNegativeButton("Отмена", null).show()
    }

    private fun showAccounts() {
        if (busy) return
        val accounts = try { store.all() } catch (_: Exception) { emptyList() }
        val names = accounts.map { if (it.email == account) "✓  ${it.email}" else it.email } + listOf("Добавить аккаунт", "Обновить заметки", "Выйти из текущего аккаунта")
        AlertDialog.Builder(this).setTitle("Аккаунты Google").setItems(names.toTypedArray()) { _, which ->
            when {
                which < accounts.size -> {
                    val chosen = accounts[which]
                    if (chosen.email != account) {
                        store.select(chosen.email); account = chosen.email; notes = emptyList(); section = "Заметки"
                        avatar.setCompoundDrawablesWithIntrinsicBounds(null, null, null, null)
                        updateControls(); renderNotes(); loadSaved()
                    }
                }
                which == accounts.size -> { @Suppress("DEPRECATION") startActivityForResult(Intent(this, GoogleLoginActivity::class.java), 1) }
                which == accounts.size + 1 -> loadSaved()
                else -> AlertDialog.Builder(this).setMessage("Удалить данные входа текущего аккаунта с этого устройства?")
                    .setNegativeButton("Отмена", null).setPositiveButton("Выйти") { _, _ ->
                        store.clear(); notes = emptyList(); section = "Заметки"; renderNotes()
                        avatar.setCompoundDrawablesWithIntrinsicBounds(null, null, null, null)
                        val next = store.load()
                        if (next == null) { account = ""; showSignedOut("Войдите в Google, чтобы загрузить заметки.") }
                        else { account = next.email; updateControls(); loadSaved() }
                    }.show()
            }
        }.setNegativeButton("Закрыть", null).show()
    }

    private fun showPhoto(source: Bitmap) {
        val size = dp(32)
        val scaled = Bitmap.createScaledBitmap(source, size, size, true)
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        Canvas(output).drawCircle(size / 2f, size / 2f, size / 2f, paint)
        avatar.text = ""
        avatar.setCompoundDrawablesWithIntrinsicBounds(android.graphics.drawable.BitmapDrawable(resources, output), null, null, null)
    }

    private fun showFailure(e: Exception) {
        val message = if (e is KeepFailure) e.message ?: "Ошибка Google." else "Ошибка соединения или хранения: ${e.javaClass.simpleName}"
        runOnUiThread { if (alive()) setBusy(false, message) }
    }
    private fun updateControls() { login.visibility = if (signedIn) View.GONE else View.VISIBLE; avatar.text = account.firstOrNull()?.uppercase() ?: "●" }
    private fun showSignedOut(message: String) { signedIn = false; updateControls(); setStatus(message) }
    private fun setStatus(message: String) { status.text = message; status.visibility = if (message.isBlank()) View.GONE else View.VISIBLE }
    private fun setBusy(value: Boolean, message: String) { busy = value; login.isEnabled = !value; setStatus(message) }
    private fun icon(symbol: String, description: String, action: (View) -> Unit): TextView = label(symbol, 24f, muted).apply {
        gravity = Gravity.CENTER; contentDescription = description; setOnClickListener(action)
    }
    private fun label(value: String, size: Float, color: Int) = TextView(this).apply { text = value; textSize = size; setTextColor(color) }
    private fun cardParams() = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(4), 0, dp(4), dp(8)) }
    private fun shape(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat(); if (stroke != null) setStroke(dp(1), stroke)
    }
    private fun alive() = !isFinishing && !isDestroyed
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }
}
