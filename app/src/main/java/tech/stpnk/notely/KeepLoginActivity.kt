package tech.stpnk.notely

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.res.Configuration
import android.content.res.ColorStateList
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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Switch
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
    private lateinit var createNoteButton: TextView
    private var notes = emptyList<KeepNote>()
    private var snapshot: KeepResult? = null
    private var editor: KeepEditor? = null
    private var busy = false
    private var signedIn = false
    private var grid = true
    private var account = ""
    private var section = "Заметки"
    private var sort = 0
    private var reminderIds = emptySet<String>()
    private var remindersLoaded = false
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
        worker.execute { LoginCache.clear(this) }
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
        val menu = menuIcon(R.drawable.ic_menu, "Меню") { showNavigation() }
        toolbar.addView(menu, LinearLayout.LayoutParams(dp(42), dp(52)))
        val searchBox = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = shape(searchColor, 30)
            setPadding(0, 0, dp(12), 0)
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
        val viewToggle = ToolbarIcon(false) { grid = !grid; it.invalidate(); renderNotes() }
        viewToggle.contentDescription = "Список или сетка"
        searchBox.addView(viewToggle, LinearLayout.LayoutParams(dp(40), dp(52)))
        val sorting = ToolbarIcon(true) { showSort() }
        sorting.contentDescription = "Порядок сортировки"
        searchBox.addView(sorting, LinearLayout.LayoutParams(dp(40), dp(52)))
        toolbar.addView(searchBox, LinearLayout.LayoutParams(0, dp(52), 1f))
        avatar = icon("●", "Аккаунт") { showAccounts() }
        toolbar.addView(avatar, LinearLayout.LayoutParams(dp(40), dp(52)).apply { marginStart = dp(8) })
        root.addView(toolbar)
        status = TextView(this).apply { textSize = 14f; setTextColor(muted); setPadding(dp(20), dp(12), dp(20), dp(8)) }
        root.addView(status)
        login = Button(this).apply {
            text = "Войти через Google"
            setOnClickListener { @Suppress("DEPRECATION") startActivityForResult(Intent(this@KeepLoginActivity, GoogleLoginActivity::class.java), 1) }
        }
        root.addView(login, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(20), 0, dp(20), 0) })
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(32)) }
        val feed = FrameLayout(this)
        feed.addView(ScrollView(this).apply { isFillViewport = true; addView(content) }, FrameLayout.LayoutParams(-1, -1))
        val create = icon("+", "Создать заметку") { newNote(if (KeepSettings(this).get("textByDefault")) "NOTE" else "LIST") }.apply {
            textSize = 42f; setTextColor(Color.BLACK); background = shape(Color.rgb(126, 149, 204), 16)
            setOnLongClickListener {
                AlertDialog.Builder(this@KeepLoginActivity).setItems(arrayOf("Текстовая заметка", "Список")) { _, choice -> newNote(if (choice == 0) "NOTE" else "LIST") }.show()
                true
            }
        }
        createNoteButton = create
        feed.addView(create, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.BOTTOM or Gravity.END).apply { setMargins(dp(16), dp(16), dp(16), dp(16)) })
        root.addView(feed, LinearLayout.LayoutParams(-1, 0, 1f))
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
                    notes = loaded.notes; snapshot = loaded; account = credentials.email; signedIn = true; updateControls()
                    setBusy(false, "")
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
                "Напоминания" -> (if (remindersLoaded) it.id in reminderIds else it.hasReminder) && !it.trashed
                else -> section.startsWith("label:") && section.substringAfter("label:") in it.labelIds && !it.trashed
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
        else if (visible.isEmpty() && signedIn && snapshot != null && (section != "Напоминания" || remindersLoaded))
            content.addView(label(if (section == "Напоминания") "Заметок с напоминаниями не найдено" else "Здесь пока нет заметок", 15f, muted).apply { setPadding(dp(16), dp(24), 0, 0) })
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
        if (KeepSettings(this@KeepLoginActivity).get("linkPreviews")) {
            val annotations = snapshot?.raw?.get(note.id)?.optJSONObject("annotationsGroup")?.optJSONArray("annotations")
            if (annotations != null) for (index in 0 until annotations.length()) {
                val link = annotations.optJSONObject(index)?.optJSONObject("webLink") ?: continue
                val url = link.optString("url")
                val uri = android.net.Uri.parse(url)
                if (uri.scheme !in listOf("https", "http")) continue
                addView(label(link.optString("title").ifBlank { uri.host.orEmpty() }, 13f, muted).apply {
                    setPadding(dp(8), dp(10), dp(8), dp(10)); background = shape(searchColor, 8)
                    setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                })
            }
        }
        val names = snapshot?.labels.orEmpty().filter { it.id in note.labelIds }.joinToString("  ") { it.name }
        if (names.isNotBlank()) addView(label(names, 12f, muted).apply { setPadding(0, dp(8), 0, 0) })
        if (note.title.isBlank() && note.text.isBlank()) addView(label("Вложение", 14f, muted))
        setOnClickListener { showEditor(note) }
    }

    private fun newNote(type: String) {
        if (!signedIn || busy) return
        showEditor(KeepNote("", "", false, id = KeepClient.newId(), type = type))
    }

    private fun showEditor(note: KeepNote) {
        var baseline = snapshot ?: return
        var baseNote = note
        val editingAccount = account
        val screen = KeepEditor(this, note, dark, baseline.labels, {
            manageReminder(baseNote) { loaded -> baseline = loaded; baseNote = loaded.notes.firstOrNull { it.id == note.id } ?: baseNote }
        }) { edit, verifyOnly, complete ->
            worker.execute {
                try {
                    val credentials = store.load() ?: throw KeepFailure("Сначала войдите в аккаунт.")
                    if (credentials.email != editingAccount) throw KeepFailure("Аккаунт изменился. Откройте заметку снова.")
                    val client = KeepClient()
                    if (!baseline.raw.containsKey(note.id) && (edit.trashed || (edit.title.isBlank() && edit.text.isBlank() && edit.items.isEmpty() && edit.labelIds.isEmpty() && edit.invitees.isEmpty()))) {
                        runOnUiThread { if (alive()) complete(null) }
                        return@execute
                    }
                    val loaded = when {
                        verifyOnly -> client.checkSaved(credentials, baseNote, edit)
                        !baseline.raw.containsKey(note.id) -> client.createNote(credentials, baseNote, edit, KeepSettings(this).get("moveChecked"))
                        else -> client.saveNote(credentials, baseline, baseNote, edit)
                    }
                    baseline = loaded
                    baseNote = loaded.notes.firstOrNull { it.id == note.id } ?: baseNote
                    runOnUiThread { if (alive()) {
                        snapshot = loaded; notes = loaded.notes; KeepSettings(this).applyServer(loaded.userInfo); setStatus(""); renderNotes(); complete(null)
                    } }
                } catch (e: Exception) {
                    val failure = if (e is KeepFailure) e else KeepFailure("Не удалось сохранить: ${e.javaClass.simpleName}")
                    runOnUiThread { if (alive()) complete(failure) }
                }
            }
        }
        editor = screen
        screen.setOnDismissListener { editor = null }
        screen.show()
    }

    private inner class ToolbarIcon(private val sorting: Boolean, private val action: (View) -> Unit) : View(this) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = muted; style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat(); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        init { setOnClickListener { action(this) } }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val scale = dp(1).toFloat(); canvas.save(); canvas.translate(width / 2f - 12 * scale, height / 2f - 12 * scale); canvas.scale(scale, scale)
            paint.strokeWidth = 2f
            if (sorting) {
                canvas.drawLine(7f, 3f, 7f, 19f, paint); canvas.drawLine(3f, 7f, 7f, 3f, paint); canvas.drawLine(11f, 7f, 7f, 3f, paint)
                canvas.drawLine(17f, 5f, 17f, 21f, paint); canvas.drawLine(13f, 17f, 17f, 21f, paint); canvas.drawLine(21f, 17f, 17f, 21f, paint)
            } else if (grid) {
                canvas.drawRoundRect(3f, 3f, 21f, 10f, 1.5f, 1.5f, paint); canvas.drawRoundRect(3f, 14f, 21f, 21f, 1.5f, 1.5f, paint)
            } else for (x in listOf(3f, 14f)) for (y in listOf(3f, 14f)) canvas.drawRect(x, y, x + 7f, y + 7f, paint)
            canvas.restore()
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
        val dialog = Dialog(this, if (dark) R.style.Theme_Notely_Dark else R.style.Theme_Notely_Light)
        dialog.setCanceledOnTouchOutside(true)
        val items = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(16)) }
        items.addView(label("Google Keep", 24f, textColor).apply { setPadding(dp(12), dp(16), 0, dp(28)) })
        val navigation = listOf("Заметки", "Напоминания", if (snapshot?.labels.isNullOrEmpty()) "Создать ярлык" else "Изменить ярлыки", "Архив", "Корзина", "Настройки") + snapshot?.labels.orEmpty().map { it.name }
        val icons = listOf(R.drawable.ic_notes, R.drawable.ic_reminder,
            if (snapshot?.labels.isNullOrEmpty()) R.drawable.ic_add else R.drawable.ic_label_edit,
            R.drawable.ic_archive, R.drawable.ic_trash, R.drawable.ic_settings)
        navigation.forEachIndexed { index, name ->
            val labelId = snapshot?.labels.orEmpty().getOrNull(index - 6)?.id
            val selected = if (index >= 6) section == "label:$labelId" else section == name
            val color = if (selected) Color.BLACK else textColor
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), 0, dp(12), 0)
                if (selected) background = shape(Color.rgb(126, 149, 204), 28)
                addView(ImageView(this@KeepLoginActivity).apply {
                    setImageResource(icons.getOrElse(index) { R.drawable.ic_label })
                    imageTintList = ColorStateList.valueOf(color)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(24), dp(24)))
                addView(label(name, 16f, color), LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(28) })
                setOnClickListener {
                    dialog.dismiss()
                    when (index) {
                        0, 3, 4 -> { section = name; renderNotes() }
                        1 -> showReminders()
                        2 -> showCreateLabel()
                        5 -> showSettings()
                        else -> { section = "label:" + labelId.orEmpty(); renderNotes() }
                    }
                }
            }
            items.addView(row, LinearLayout.LayoutParams(-1, dp(56)))
        }
        val panel = ScrollView(this).apply {
            isFillViewport = true; setBackgroundColor(surface); addView(items)
        }
        dialog.setContentView(panel)
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(surface))
            setGravity(Gravity.TOP or Gravity.START)
            setLayout((resources.displayMetrics.widthPixels * .8).toInt(), WindowManager.LayoutParams.MATCH_PARENT)
            statusBarColor = surface; navigationBarColor = surface
            @Suppress("DEPRECATION")
            decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                (if (android.os.Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                setDecorFitsSystemWindows(false)
                panel.setOnApplyWindowInsetsListener { view, insets ->
                    val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    insets
                }
                panel.requestApplyInsets()
            } else panel.fitsSystemWindows = true
        }
    }

    private fun showSort() {
        val values = arrayOf("Другой (по умолчанию)", "Дата создания", "Дата изменения")
        AlertDialog.Builder(this).setTitle("Порядок сортировки").setSingleChoiceItems(values, sort) { dialog, which ->
            sort = which; renderNotes(); dialog.dismiss()
        }.setNegativeButton("Отмена", null).show()
    }

    private fun showCreateLabel() {
        if (busy) return
        val dialog = AlertDialog.Builder(this).setTitle("Изменить ярлыки").setPositiveButton("Готово", null).create()
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(12)) }
        fun render() {
            page.removeAllViews()
            val labels = snapshot?.labels.orEmpty()
            (listOf<KeepLabel?>(null) + labels).forEach { label ->
                val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                var editing = label == null
                val name = EditText(this).apply {
                    setSingleLine(); textSize = 16f; hint = "Создать ярлык"; setText(label?.name.orEmpty()); background = null
                    isFocusable = editing; isFocusableInTouchMode = editing; isCursorVisible = editing
                }
                row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
                fun submit(delete: Boolean) {
                    val credentials = store.load() ?: return
                    val value = name.text.toString()
                    if (!delete && value.isBlank()) { name.error = "Введите название"; return }
                    for (i in 0 until row.childCount) row.getChildAt(i).isEnabled = false
                    worker.execute {
                        try {
                            val loaded = KeepClient().saveLabel(credentials, label?.id, value, delete)
                            runOnUiThread { if (alive() && account == credentials.email) {
                                snapshot = loaded; notes = loaded.notes; KeepSettings(this).applyServer(loaded.userInfo); renderNotes(); render()
                            } }
                        } catch (e: Exception) { runOnUiThread { if (alive()) {
                            for (i in 0 until row.childCount) row.getChildAt(i).isEnabled = true
                            name.error = if (e is KeepFailure) e.message else "Ошибка соединения"
                        } } }
                    }
                }
                val edit = menuIcon(if (label == null) R.drawable.ic_add else R.drawable.ic_edit, if (label == null) "Создать ярлык" else "Переименовать ярлык") { }
                edit.setOnClickListener {
                    if (!editing) {
                        editing = true; name.isFocusable = true; name.isFocusableInTouchMode = true; name.isCursorVisible = true
                        edit.setImageResource(R.drawable.ic_check); edit.contentDescription = "Сохранить название ярлыка"
                        name.requestFocus(); name.setSelection(name.length())
                        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(name, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                    } else submit(false)
                }
                row.addView(edit, LinearLayout.LayoutParams(dp(44), dp(48)))
                if (label != null) row.addView(menuIcon(R.drawable.ic_trash, "Удалить ярлык") {
                    AlertDialog.Builder(this).setMessage("Удалить ярлык «${label.name}»? Заметки останутся.")
                        .setNegativeButton("Отмена", null).setPositiveButton("Удалить") { _, _ -> submit(true) }.show()
                }, LinearLayout.LayoutParams(dp(44), dp(48)))
                page.addView(row)
            }
        }
        render()
        dialog.setView(ScrollView(this).apply { addView(page) })
        dialog.show()
    }

    private fun manageReminder(note: KeepNote, accept: (KeepResult) -> Unit) {
        val credentials = store.load() ?: return
        val progress = AlertDialog.Builder(this).setMessage("Загружаем напоминания Google Tasks…").create().apply { setCancelable(false); show() }
        worker.execute {
            try {
                val client = KeepClient()
                val current = if (snapshot?.raw?.containsKey(note.id) != true) client.createNote(credentials, note,
                    KeepEdit(note.title, note.text, note.items, note.pinned, note.archived, note.labelIds), KeepSettings(this).get("moveChecked")) else snapshot!!
                val target = current.notes.firstOrNull { it.id == note.id } ?: throw KeepFailure("Сначала сохраните заметку.")
                val state = client.loadReminders(credentials)
                runOnUiThread { if (alive() && account == credentials.email) {
                    progress.dismiss()
                    snapshot = current; notes = current.notes; accept(current); renderNotes()
                    ReminderDialog.show(this, target, state) { draft, complete ->
                        worker.execute {
                            try {
                                val loaded = KeepClient().saveReminder(credentials, target, draft)
                                runOnUiThread { if (alive() && account == credentials.email) {
                                    snapshot = loaded; notes = loaded.notes; KeepSettings(this).applyServer(loaded.userInfo); accept(loaded); renderNotes(); complete(null)
                                } }
                            } catch (e: Exception) { runOnUiThread { if (alive()) complete(e) } }
                        }
                    }
                } }
            } catch (e: Exception) { runOnUiThread { if (alive()) {
                progress.dismiss(); AlertDialog.Builder(this).setMessage(e.message ?: "Ошибка Google Tasks").setPositiveButton("Закрыть", null).show()
            } } }
        }
    }

    private fun showReminders() {
        val baseline = snapshot ?: return
        val credentials = store.load() ?: return
        section = "Напоминания"; remindersLoaded = false; reminderIds = emptySet()
        setBusy(true, "Загружаем напоминания Google Tasks…"); renderNotes()
        worker.execute {
            try {
                val state = KeepClient().loadReminders(credentials)
                if (baseline.notes.any { note -> note.taskIds.any { it !in state.tasks } })
                    throw KeepFailure("Google Tasks не вернул часть связанных напоминаний. Полнота списка пока не подтверждена; это не означает, что напоминаний нет.")
                val ids = baseline.notes.filter { note -> note.taskIds.any { id -> state.tasks[id]?.let { !it.deleted && !it.completed } == true } }.map { it.id }.toSet()
                runOnUiThread { if (alive() && account == credentials.email) {
                    reminderIds = ids; remindersLoaded = true; setBusy(false, ""); renderNotes()
                } }
            } catch (e: Exception) { showFailure(e) }
        }
    }

    private fun showSettings() {
        val settings = KeepSettings(this)
        val choices = arrayOf("По умолчанию", "Светлая", "Тёмная")
        val prefs = getSharedPreferences("appearance", MODE_PRIVATE)
        val dialog = Dialog(this, if (dark) R.style.Theme_Notely_Dark else R.style.Theme_Notely_Light)
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(24)); setBackgroundColor(this@KeepLoginActivity.background) }
        page.addView(label("‹    Настройки", 20f, textColor).apply { minHeight = dp(56); gravity = Gravity.CENTER_VERTICAL; setOnClickListener { dialog.dismiss(); renderNotes() } })
        fun heading(text: String) { page.addView(label(text, 24f, textColor).apply { setPadding(0, dp(24), 0, dp(12)) }) }
        fun toggle(text: String, key: String) {
            page.addView(Switch(this).apply {
                this.text = text; textSize = 14f; setTextColor(textColor); minHeight = dp(56)
                var applying = false
                isChecked = settings.get(key)
                setOnCheckedChangeListener { _, checked ->
                    if (applying) return@setOnCheckedChangeListener
                    if (key == "textByDefault") { settings.set(key, checked); return@setOnCheckedChangeListener }
                    val credentials = store.load() ?: return@setOnCheckedChangeListener
                    isEnabled = false
                    worker.execute {
                        try {
                            val loaded = KeepClient().saveSetting(credentials, key, checked)
                            runOnUiThread { if (alive() && account == credentials.email) {
                                snapshot = loaded; notes = loaded.notes; settings.applyServer(loaded.userInfo); isEnabled = true; renderNotes()
                            } }
                        } catch (e: Exception) { runOnUiThread { if (alive()) {
                            applying = true; isChecked = !checked; applying = false; isEnabled = true
                            AlertDialog.Builder(this@KeepLoginActivity).setMessage(e.message ?: "Не удалось изменить настройку").setPositiveButton("Закрыть", null).show()
                        } } }
                    }
                }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        heading("Параметры отображения")
        toggle("Добавлять новые пункты в конец", "addToEnd")
        toggle("Перемещать отмеченные пункты в конец", "moveChecked")
        toggle("Предпросмотр ссылок", "linkPreviews")
        val theme = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(18), 0, dp(18)) }
        theme.addView(label("Тема", 15f, textColor), LinearLayout.LayoutParams(0, -2, 1f))
        theme.addView(label(choices[prefs.getInt("theme", 0)], 15f, muted))
        theme.setOnClickListener {
            AlertDialog.Builder(this).setTitle("Тема").setSingleChoiceItems(choices, prefs.getInt("theme", 0)) { picker, which ->
                prefs.edit().putInt("theme", which).apply(); picker.dismiss(); dialog.dismiss(); recreate()
            }.setNegativeButton("Отмена", null).show()
        }
        page.addView(theme)
        heading("Создание заметок")
        toggle("Создавать текстовые заметки по умолчанию", "textByDefault")
        page.addView(label("Для создания других типов заметок долго нажимайте кнопку.", 12f, muted))
        heading("Совместный доступ")
        toggle("Разрешить совместный доступ", "sharing")
        heading("Хранилище")
        val cache = label("", 14f, muted)
        fun cacheSize() {
            worker.execute {
                val size = LoginCache.bytes(this) / 1024
                runOnUiThread { if (alive()) cache.text = "Кеш входа: $size КБ" }
            }
        }
        cacheSize(); page.addView(cache)
        page.addView(label("Очистить кеш входа", 15f, textColor).apply {
            minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { worker.execute { LoginCache.clear(this@KeepLoginActivity); runOnUiThread { if (alive()) cacheSize() } } }
        })
        dialog.setContentView(ScrollView(this).apply { addView(page); fitsSystemWindows = true })
        dialog.setOnDismissListener { renderNotes() }
        dialog.show()
        dialog.window?.apply { setBackgroundDrawableResource(android.R.color.transparent); setLayout(-1, -1) }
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
    private fun updateControls() { createNoteButton.visibility = if (signedIn) View.VISIBLE else View.GONE; login.visibility = if (signedIn) View.GONE else View.VISIBLE; avatar.text = account.firstOrNull()?.uppercase() ?: "●" }
    private fun showSignedOut(message: String) { signedIn = false; updateControls(); setStatus(message) }
    private fun setStatus(message: String) { status.text = message; status.visibility = if (message.isBlank()) View.GONE else View.VISIBLE }
    private fun setBusy(value: Boolean, message: String) { busy = value; login.isEnabled = !value; setStatus(message) }
    private fun icon(symbol: String, description: String, action: (View) -> Unit): TextView = label(symbol, 24f, muted).apply {
        gravity = Gravity.CENTER; contentDescription = description; setOnClickListener(action)
    }
    private fun menuIcon(resource: Int, description: String, action: (View) -> Unit) = ImageView(this).apply {
        setImageResource(resource); imageTintList = ColorStateList.valueOf(muted)
        scaleType = ImageView.ScaleType.CENTER; contentDescription = description; setOnClickListener(action)
    }
    private fun label(value: String, size: Float, color: Int) = TextView(this).apply { text = value; textSize = size; setTextColor(color) }
    private fun cardParams() = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(4), 0, dp(4), dp(8)) }
    private fun shape(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat(); if (stroke != null) setStroke(dp(1), stroke)
    }
    private fun alive() = !isFinishing && !isDestroyed
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    override fun onDestroy() { editor?.dismiss(); worker.shutdownNow(); super.onDestroy() }
}
