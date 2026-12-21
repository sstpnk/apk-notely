package tech.stpnk.notely

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

data class KeepEdit(val title: String, val text: String, val items: List<KeepItem>, val pinned: Boolean, val archived: Boolean,
    val labelIds: Set<String> = emptySet(), val invitees: Set<String> = emptySet(), val trashed: Boolean = false)

class KeepEditor(private val activity: Activity, private val note: KeepNote, private val dark: Boolean,
                 private val labels: List<KeepLabel>, private val reminderAction: () -> Unit,
                 private val save: (KeepEdit, Boolean, (Exception?) -> Unit) -> Unit) :
    Dialog(activity, if (dark) R.style.Theme_Notely_Dark else R.style.Theme_Notely_Light) {
    private val surface = if (dark) Color.rgb(17, 18, 22) else Color.WHITE
    private val textColor = if (dark) Color.rgb(239, 238, 245) else Color.rgb(32, 33, 36)
    private val muted = if (dark) Color.rgb(185, 184, 194) else Color.rgb(95, 99, 104)
    private val completed = if (dark) Color.rgb(101, 102, 110) else Color.rgb(128, 132, 137)
    private val accent = if (dark) Color.rgb(167, 194, 255) else Color.rgb(98, 127, 185)
    private val draft = KeepListDraft(note.items)
    private class ItemDrag(val item: KeepItem, val row: View, val startX: Float, val startY: Float, val top: Int,
                           val descendants: Set<String>) {
        var x = startX
        var y = startY
        var active = false
        var targetId = item.id
        var target: View? = null
        var after = false
        var depth = item.depth
    }
    private var itemDrag: ItemDrag? = null
    private val itemViews = linkedMapOf<String, View>()
    private val settings = KeepSettings(activity)
    private var selectedLabels = note.labelIds
    private val invitees = mutableSetOf<String>()
    private var pendingEdit: KeepEdit? = null
    private val editors = mutableMapOf<String, EditText>()
    private lateinit var root: LinearLayout
    private lateinit var rows: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var title: EditText
    private lateinit var body: EditText
    private lateinit var progress: TextView
    private var expanded = false
    private var saving = false
    private var pinned = note.pinned
    private var archived = note.archived
    private var trashed = note.trashed
    private var afterSave: (() -> Unit)? = null
    private var dragScrollSpeed = 0
    private val dragScroll = object : Runnable {
        override fun run() {
            if (dragScrollSpeed == 0) return
            scroll.scrollBy(0, dragScrollSpeed)
            itemDrag?.let { updateDrag(it) }
            scroll.postDelayed(this, 32)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setCanceledOnTouchOutside(false)
        root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(surface)
            isFocusableInTouchMode = true
        }
        val toolbar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(16), dp(8)) }
        toolbar.addView(glyph("back", "Сохранить и вернуться") { finishEditing() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        progress = label("", 13f, muted)
        toolbar.addView(progress, LinearLayout.LayoutParams(0, -2, 1f))
        toolbar.addView(glyph("pin", "Закрепить заметку") { view -> pinned = !pinned; view.isSelected = pinned; view.invalidate() }.apply { isSelected = pinned }, LinearLayout.LayoutParams(dp(48), dp(48)))
        toolbar.addView(glyph("archive", "Архивировать заметку") { archived = !archived; finishEditing() }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) })
        root.addView(toolbar)
        scroll = ScrollView(context).apply { isFillViewport = true }
        val page = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(24), dp(16), dp(24)) }
        val heading = LinearLayout(context).apply { gravity = Gravity.TOP }
        title = input(note.title, "Название", 24f).apply { setPadding(dp(4), dp(8), 0, dp(24)) }
        heading.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        heading.addView(glyph("more", "Действия с заметкой") { showMenu() }, LinearLayout.LayoutParams(dp(40), dp(48)))
        page.addView(heading)
        body = input(note.text, "Заметка", 16f)
        rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (note.type == "NOTE") page.addView(body) else { page.addView(rows); renderItems() }
        scroll.addView(page)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottom = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(4)) }
        if (note.type == "LIST") bottom.addView(glyph("add", "Новый пункт") { addItem() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        bottom.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        bottom.addView(glyph("more", "Действия с заметкой") { showMenu() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(bottom)
        setContentView(root)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(surface))
            setLayout(-1, -1)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            statusBarColor = surface; navigationBarColor = surface
            @Suppress("DEPRECATION")
            decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            if (Build.VERSION.SDK_INT >= 30) {
                setDecorFitsSystemWindows(false)
                root.setOnApplyWindowInsetsListener { view, insets ->
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    val ime = insets.getInsets(WindowInsets.Type.ime())
                    view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
                    insets
                }
            }
        }
        root.requestFocus()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = if (saving) true else super.dispatchTouchEvent(event)

    @Deprecated("Platform back callback")
    override fun onBackPressed() { finishEditing() }

    override fun dismiss() { if (::scroll.isInitialized) endDrag(false); super.dismiss() }

    private fun currentEdit() = KeepEdit(title.text.toString(), body.text.toString(), draft.forSave(), pinned, archived, selectedLabels, invitees.toSet(), trashed)

    private fun finishEditing(verifyOnly: Boolean = pendingEdit != null) {
        if (saving) return
        val edit = if (verifyOnly) pendingEdit ?: currentEdit() else currentEdit()
        saving = true; progress.text = if (verifyOnly) "Проверяем в Google…" else "Сохранение…"
        (editors.values + title + body).forEach { it.isEnabled = false }
        (context.getSystemService(Activity.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(root.windowToken, 0)
        root.clearFocus()
        save(edit, verifyOnly) { error ->
            saving = false; progress.text = ""
            (editors.values + title + body).forEach { it.isEnabled = true }
            if (error == null) {
                pendingEdit = null
                if (currentEdit() == edit) {
                    val action = afterSave; afterSave = null
                    if (action == null) dismiss() else action()
                } else finishEditing(false)
            } else {
                val uncertain = error is KeepSaveIssue && error.verificationOnly
                pendingEdit = if (uncertain) edit else null
                AlertDialog.Builder(context).setTitle(if (uncertain) "Сохранение ещё не проверено" else "Не удалось сохранить")
                    .setMessage(error.message).setNegativeButton("Продолжить редактирование") { _, _ -> afterSave = null }
                    .setPositiveButton(if (uncertain) "Проверить на сервере" else "Повторить сохранение") { _, _ -> finishEditing(uncertain) }.show()
            }
        }
    }

    private fun showMenu() {
        val actions = mutableListOf("Сохранить и закрыть", "Напоминание", "Ярлыки", "Отправить текст", if (trashed) "Восстановить" else "Удалить", "Отменить изменения")
        if (settings.get("sharing")) actions.add("Совместный доступ")
        AlertDialog.Builder(context).setItems(actions.toTypedArray()) { _, which ->
            when (actions[which]) {
                "Сохранить и закрыть" -> finishEditing()
                "Напоминание" -> { afterSave = reminderAction; finishEditing() }
                "Ярлыки" -> chooseLabels()
                "Удалить", "Восстановить" -> { trashed = !trashed; finishEditing() }
                "Отправить текст" -> activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(Intent.EXTRA_TEXT, title.text.toString() + "\n" +
                        if (note.type == "LIST") draft.items.joinToString("\n") { "  ".repeat(it.depth) + (if (it.checked) "☑ " else "☐ ") + it.text } else body.text.toString())
                }, "Отправить заметку"))
                "Совместный доступ" -> showSharing()
                else -> AlertDialog.Builder(context).setMessage("Закрыть без сохранения изменений?")
                    .setNegativeButton("Продолжить редактирование", null).setPositiveButton("Закрыть") { _, _ -> dismiss() }.show()
            }
        }.show()
    }

    private fun showSharing() {
        val email = input("", "Адрес Google-аккаунта", 16f).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS }
        val page = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(12), dp(24), dp(12))
            addView(label((note.collaborators + invitees).joinToString("\n"), 14f, muted))
            addView(email)
            addView(label("При сохранении заметки будет отправлено приглашение с доступом на редактирование.", 13f, muted))
        }
        val dialog = AlertDialog.Builder(context).setTitle("Совместный доступ").setView(page)
            .setNegativeButton("Отмена", null).setPositiveButton("Добавить", null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val address = email.text.toString().trim()
            if (!android.util.Patterns.EMAIL_ADDRESS.matcher(address).matches()) email.error = "Проверьте адрес"
            else { invitees.add(address); dialog.dismiss() }
        } }
        dialog.show()
    }

    private fun chooseLabels() {
        if (labels.isEmpty()) { AlertDialog.Builder(context).setMessage("Сначала создайте ярлык в главном меню.").setPositiveButton("Закрыть", null).show(); return }
        val selected = selectedLabels.toMutableSet()
        AlertDialog.Builder(context).setTitle("Ярлыки").setMultiChoiceItems(labels.map { it.name }.toTypedArray(),
            labels.map { it.id in selected }.toBooleanArray()) { _, index, checked ->
                if (checked) selected.add(labels[index].id) else selected.remove(labels[index].id)
            }.setNegativeButton("Отмена", null).setPositiveButton("Готово") { _, _ -> selectedLabels = selected }.show()
    }

    private fun addItem() {
        val item = draft.add(settings.get("addToEnd")); renderItems(); focusItem(item.id, 0)
    }

    private fun renderItems() {
        endDrag(false)
        rows.removeAllViews(); editors.clear(); itemViews.clear()
        if (!settings.get("moveChecked")) {
            draft.items.forEach { rows.addView(itemRow(it)) }
            rows.addView(label("＋    Новый пункт", 16f, muted).apply { minHeight = dp(48); setOnClickListener { addItem() } })
            return
        }
        draft.items.filterNot { it.checked }.forEach { rows.addView(itemRow(it)) }
        rows.addView(label("＋    Новый пункт", 16f, muted).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(40), 0, 0, 0); minHeight = dp(48)
            setOnClickListener { addItem() }
        })
        val checked = draft.items.filter { it.checked }
        if (checked.isNotEmpty()) {
            rows.addView(label("${if (expanded) "⌄" else "›"}     ${checked.size} отмеченных пунктов", 16f, muted).apply {
                gravity = Gravity.CENTER_VERTICAL; minHeight = dp(56)
                setOnClickListener { expanded = !expanded; renderItems() }
            })
            if (expanded) draft.completedRows().forEach { (item, contextOnly) -> rows.addView(if (contextOnly) parentContext(item) else itemRow(item)) }
        }
    }

    private fun parentContext(item: KeepItem): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(48)
        setPadding(dp(32 + item.depth.coerceAtMost(4) * 36), dp(4), 0, dp(4))
        alpha = .35f
        addView(CheckBox(context).apply {
            isChecked = item.checked; isEnabled = false; isFocusable = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            buttonTintList = ColorStateList.valueOf(completed); setPadding(0, 0, 0, 0)
        }, LinearLayout.LayoutParams(dp(48), dp(40)))
        addView(label(item.text, 16f, completed), LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun itemRow(item: KeepItem): View {
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(48)
            setPadding(dp(item.depth.coerceAtMost(4) * 36), dp(4), 0, dp(4))
        }
        itemViews[item.id] = row
        val handle = glyph("handle", "Перетащить пункт; вправо — вложить, влево — поднять уровень") { }
        handle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (saving) return@setOnTouchListener false
                    val location = IntArray(2); row.getLocationOnScreen(location)
                    val index = draft.items.indexOfFirst { it.id == item.id }
                    val descendants = draft.items.drop(index + 1).takeWhile { it.depth > item.depth }.map { it.id }.toSet()
                    itemDrag = ItemDrag(item, row, event.rawX, event.rawY, location[1], descendants)
                    scroll.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> itemDrag?.let { drag ->
                    drag.x = event.rawX; drag.y = event.rawY
                    if (!drag.active && maxOf(kotlin.math.abs(drag.x - drag.startX), kotlin.math.abs(drag.y - drag.startY)) > ViewConfiguration.get(context).scaledTouchSlop) {
                        drag.active = true; row.alpha = .75f; row.elevation = dp(8).toFloat(); row.setBackgroundColor(surface)
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    }
                    if (drag.active) updateDrag(drag)
                }
                MotionEvent.ACTION_UP -> {
                    if (itemDrag?.active != true) view.performClick()
                    endDrag(true)
                }
                MotionEvent.ACTION_CANCEL -> endDrag(false)
            }
            true
        }
        row.addView(handle, LinearLayout.LayoutParams(dp(32), dp(40)))
        val check = CheckBox(context).apply {
            isChecked = item.checked; contentDescription = "Отметить пункт"
            buttonTintList = ColorStateList.valueOf(if (item.checked) completed else muted)
            setPadding(0, 0, 0, 0)
        }
        row.addView(check, LinearLayout.LayoutParams(dp(48), dp(40)))
        val field = input(item.text, "Пункт списка", 16f).apply {
            setTextColor(if (item.checked) completed else textColor)
            if (item.checked) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        }
        row.addView(field, LinearLayout.LayoutParams(0, -2, 1f))
        editors[item.id] = field
        check.setOnCheckedChangeListener { _, value ->
            draft.setChecked(item.id, value)
            row.post { renderItems() }
        }
        field.addTextChangedListener(object : TextWatcher {
            private var splitting = false
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(value: Editable?) {
                if (splitting) return
                val text = value.toString()
                if ('\n' !in text && '\r' !in text) { draft.update(item.id, text = text); return }
                splitting = true
                val added = draft.split(item.id, text)
                field.setText(draft.items.first { it.id == item.id }.text)
                field.post {
                    renderItems()
                    val next = added.lastOrNull()
                    if (next != null) focusItem(next.id, 0)
                }
            }
        })
        return row
    }

    private fun updateDrag(drag: ItemDrag) {
        val delta = drag.x - drag.startX
        drag.depth = (drag.item.depth + when { delta > dp(18) -> 1; delta < -dp(18) -> -1; else -> 0 }).coerceIn(0, 1)
        fun top(view: View): Float {
            val location = IntArray(2); view.getLocationOnScreen(location)
            return location[1] - view.translationY
        }
        val target = itemViews.filterKeys { it !in drag.descendants }.minByOrNull { (_, view) ->
            kotlin.math.abs(drag.y - top(view) - view.height / 2f)
        } ?: return
        drag.target?.foreground = null
        drag.targetId = target.key; drag.target = target.value
        drag.after = drag.y > top(target.value) + target.value.height / 2f
        val moved = draft.previewMove(drag.item.id, drag.targetId, drag.after, drag.depth)
        val depth = moved?.firstOrNull { it.id == drag.item.id }?.depth ?: drag.item.depth
        target.value.foreground = GradientDrawable().apply {
            setColor(Color.TRANSPARENT); setStroke(dp(1), accent); cornerRadius = dp(8).toFloat()
        }
        drag.row.translationY = drag.y - drag.startY + drag.top - top(drag.row)
        drag.row.translationX = dp(36).toFloat() * (depth - drag.item.depth)
        progress.text = when {
            moved == null -> "Перенесите вложенные пункты отдельно"
            depth == 1 -> "Вложенный пункт"
            else -> "Верхний уровень"
        }
        val location = IntArray(2); scroll.getLocationOnScreen(location)
        scrollAtEdge(drag.y - location[1])
    }

    private fun endDrag(commit: Boolean) {
        stopDragScroll()
        val drag = itemDrag ?: return
        itemDrag = null
        scroll.requestDisallowInterceptTouchEvent(false)
        drag.target?.foreground = null
        drag.row.apply { translationX = 0f; translationY = 0f; elevation = 0f; alpha = 1f; background = null }
        progress.text = ""
        if (commit && drag.active && draft.move(drag.item.id, drag.targetId, drag.after, drag.depth)) renderItems()
    }

    private fun scrollAtEdge(y: Float) {
        val speed = when { y < dp(64) -> -dp(8); y > scroll.height - dp(64) -> dp(8); else -> 0 }
        if (speed == dragScrollSpeed) return
        dragScrollSpeed = speed; scroll.removeCallbacks(dragScroll)
        if (speed != 0) scroll.post(dragScroll)
    }

    private fun stopDragScroll() { dragScrollSpeed = 0; scroll.removeCallbacks(dragScroll) }

    private fun focusItem(id: String, position: Int) {
        editors[id]?.let { field -> field.post {
            field.requestFocus(); field.setSelection(position.coerceAtMost(field.length()))
            (context.getSystemService(Activity.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
        } }
    }

    private fun input(value: String, hintText: String, size: Float) = EditText(context).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        setText(value); hint = hintText; textSize = size
        setTextColor(textColor); setHintTextColor(muted); background = null
        setPadding(dp(4), dp(8), dp(4), dp(8)); gravity = Gravity.TOP
    }

    private fun label(value: String, size: Float, color: Int) = TextView(context).apply { text = value; textSize = size; setTextColor(color) }
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    private fun glyph(name: String, description: String, action: (View) -> Unit): View = object : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2f; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        init { contentDescription = description; setOnClickListener { if (!saving) action(this) } }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.save(); canvas.translate(width / 2f, height / 2f)
            val unit = context.resources.displayMetrics.density; canvas.scale(unit, unit); canvas.translate(-12f, -12f)
            paint.color = if (name == "handle") muted else textColor
            if (name == "pin" || name == "archive") {
                paint.style = Paint.Style.FILL; paint.color = if (dark) Color.rgb(39, 40, 46) else Color.rgb(241, 243, 244)
                canvas.drawRoundRect(-8f, -8f, 32f, 32f, 12f, 12f, paint)
                paint.style = Paint.Style.STROKE; paint.color = textColor
            }
            when (name) {
                "back" -> { canvas.drawLine(4f, 12f, 20f, 12f, paint); canvas.drawLine(4f, 12f, 11f, 5f, paint); canvas.drawLine(4f, 12f, 11f, 19f, paint) }
                "handle" -> for (x in listOf(9f, 15f)) for (y in listOf(6f, 12f, 18f)) { paint.style = Paint.Style.FILL; canvas.drawCircle(x, y, 1.7f, paint) }
                "more" -> for (y in listOf(5f, 12f, 19f)) { paint.style = Paint.Style.FILL; canvas.drawCircle(12f, y, 1.8f, paint) }
                "add" -> { canvas.drawRect(3f, 3f, 21f, 21f, paint); canvas.drawLine(7f, 12f, 17f, 12f, paint); canvas.drawLine(12f, 7f, 12f, 17f, paint) }
                "archive" -> { canvas.drawRect(3f, 5f, 21f, 21f, paint); canvas.drawLine(3f, 9f, 21f, 9f, paint); canvas.drawLine(12f, 11f, 12f, 18f, paint); canvas.drawLine(8f, 14f, 12f, 18f, paint); canvas.drawLine(16f, 14f, 12f, 18f, paint) }
                "pin" -> {
                    if (isSelected) paint.style = Paint.Style.FILL
                    canvas.drawRect(8f, 3f, 16f, 13f, paint); canvas.drawLine(5f, 15f, 19f, 15f, paint)
                    canvas.drawLine(12f, 15f, 12f, 22f, paint)
                }
            }
            paint.style = Paint.Style.STROKE; canvas.restore()
        }
    }
}
