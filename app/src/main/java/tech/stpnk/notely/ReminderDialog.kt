package tech.stpnk.notely

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.view.Gravity
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import java.text.DateFormat
import java.util.Calendar
import java.util.TimeZone

object ReminderDialog {
    fun show(activity: Activity, note: KeepNote, state: KeepTaskState,
             save: (ReminderDraft, (Exception?) -> Unit) -> Unit) {
        val reminders = note.taskIds.mapNotNull { state.tasks[it] }.filterNot { it.deleted || it.completed }
        if (note.taskIds.isNotEmpty() && reminders.isEmpty()) {
            val dialog = AlertDialog.Builder(activity).setMessage("В заметке осталась ссылка на выполненную, удалённую или недоступную задачу. Можно убрать ссылку из заметки; сама задача удаляться не будет.")
                .setNegativeButton("Закрыть", null).setPositiveButton("Убрать ссылку", null).create()
            dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val taskId = note.taskIds.first()
                val now = Calendar.getInstance()
                val draft = ReminderDraft(taskId, now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH), 8, 0,
                    TimeZone.getDefault().id, action = "UNLINK", expectedRevision = state.tasks[taskId]?.revision.orEmpty())
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                save(draft) { error ->
                    if (error == null) dialog.dismiss()
                    else { dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true; AlertDialog.Builder(activity).setMessage(error.message).setPositiveButton("Закрыть", null).show() }
                }
            } }
            dialog.show()
            return
        }
        if (reminders.size > 1) {
            AlertDialog.Builder(activity).setTitle("Напоминания").setItems(reminders.map { it.title.ifBlank { it.id } }.toTypedArray()) { _, index ->
                edit(activity, note, reminders[index], save)
            }.setNegativeButton("Закрыть", null).show()
        } else edit(activity, note, reminders.firstOrNull(), save)
    }

    private fun edit(activity: Activity, note: KeepNote, task: KeepReminder?, save: (ReminderDraft, (Exception?) -> Unit) -> Unit) {
        fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()
        val zone = task?.zone?.takeIf { it.isNotBlank() } ?: TimeZone.getDefault().id
        val calendar = Calendar.getInstance(TimeZone.getTimeZone(zone)).apply {
            if (task?.date?.size == 3) set(task.date[0], task.date[1] - 1, task.date[2], task.time.getOrElse(0) { 8 }, task.time.getOrElse(1) { 0 }, 0)
            else { add(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 8); set(Calendar.MINUTE, 0) }
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val taskId = task?.id ?: KeepTasks.id()
        val seriesId = task?.seriesId?.takeIf { it.isNotBlank() } ?: KeepTasks.id()
        val page = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(12), dp(24), dp(12)) }
        fun button(): TextView = TextView(activity).apply { textSize = 16f; minHeight = dp(52); gravity = Gravity.CENTER_VERTICAL; page.addView(this) }
        val date = button()
        val time = button()
        val daily = CheckBox(activity).apply {
            text = "Каждый день"; isChecked = !task?.seriesId.isNullOrBlank(); isEnabled = task?.seriesId.isNullOrBlank()
        }
        page.addView(daily)
        if (!task?.seriesId.isNullOrBlank()) page.addView(TextView(activity).apply { text = "Изменяется выбранное напоминание; параметры существующей серии сохраняются."; textSize = 12f })
        fun update() {
            date.text = DateFormat.getDateInstance(DateFormat.LONG).apply { timeZone = calendar.timeZone }.format(calendar.time)
            time.text = DateFormat.getTimeInstance(DateFormat.SHORT).apply { timeZone = calendar.timeZone }.format(calendar.time)
        }
        update()
        date.setOnClickListener { DatePickerDialog(activity, { _, y, m, d -> calendar.set(y, m, d); update() }, calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH), calendar.get(Calendar.DAY_OF_MONTH)).show() }
        time.setOnClickListener { TimePickerDialog(activity, { _, h, m -> calendar.set(Calendar.HOUR_OF_DAY, h); calendar.set(Calendar.MINUTE, m); update() }, calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(activity)).show() }
        val builder = AlertDialog.Builder(activity).setTitle("Напоминание").setView(page).setNegativeButton("Отмена", null).setPositiveButton("Сохранить", null)
        if (task != null) builder.setNeutralButton("Другие действия", null)
        val dialog = builder.create()
        fun perform(action: String) {
            val draft = ReminderDraft(taskId, calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH) + 1, calendar.get(Calendar.DAY_OF_MONTH),
                calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE), zone, daily.isChecked, action, seriesId, task?.revision.orEmpty())
            date.isEnabled = false; time.isEnabled = false; daily.isEnabled = false
            listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach { dialog.getButton(it)?.isEnabled = false }
            save(draft) { error ->
                if (!dialog.isShowing) return@save
                date.isEnabled = true; time.isEnabled = true; daily.isEnabled = task?.seriesId.isNullOrBlank()
                listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach { dialog.getButton(it)?.isEnabled = true }
                if (error == null) dialog.dismiss()
                else AlertDialog.Builder(activity).setMessage(error.message ?: "Не удалось изменить напоминание.").setPositiveButton("Закрыть", null).show()
            }
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { perform("SAVE") }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                AlertDialog.Builder(activity).setItems(arrayOf("Убрать из заметки, оставить задачу", "Удалить задачу")) { _, index ->
                    if (index == 0) perform("UNLINK")
                    else AlertDialog.Builder(activity).setMessage("Удалить задачу Google Tasks? Заметка останется.").setNegativeButton("Отмена", null).setPositiveButton("Удалить") { _, _ -> perform("DELETE") }.show()
                }.show()
            }
        }
        dialog.show()
    }
}
