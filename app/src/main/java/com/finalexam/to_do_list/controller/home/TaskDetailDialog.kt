package com.finalexam.to_do_list.controller.home

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.finalexam.to_do_list.R
import com.finalexam.to_do_list.databinding.DialogTaskDetailBinding
import com.finalexam.to_do_list.model.local.relation.HomeTask
import com.finalexam.to_do_list.model.repository.UnifiedTaskRepository
import com.finalexam.to_do_list.model.repository.businessCode
import com.finalexam.to_do_list.util.TaskDetailText
import com.finalexam.to_do_list.view.setCompletedTitleStyle

/** Figma detail content adapted to a floating window. */
internal object TaskDetailDialog {
    class OpenDialog(val dialog: AlertDialog, private val target: HomeTask, private val update: (HomeTask) -> Unit) {
        fun refresh(tasks: List<HomeTask>, lockedCategoryIds: Set<String>) {
            if (target.categoryId in lockedCategoryIds) dialog.dismiss()
            else tasks.firstOrNull { it.id == target.id && it.workspaceUid == target.workspaceUid }?.let(update)
        }
    }

    fun show(activity: ComponentActivity, initialTask: HomeTask, repository: UnifiedTaskRepository,
             onEdit: (HomeTask) -> Unit, onDelete: (AlertDialog, HomeTask) -> Unit, onChanged: () -> Unit,
             onVerificationRequired: () -> Unit, onDismissed: (AlertDialog) -> Unit): OpenDialog {
        var task = initialTask
        val binding = DialogTaskDetailBinding.inflate(activity.layoutInflater)
        val dialog = AlertDialog.Builder(activity).create()
        dialog.setView(binding.root, 0, 0, 0, 0)
        var subtaskDialog: AlertDialog? = null
        fun verificationRequired(failure: Throwable?): Boolean {
            if (failure?.businessCode() != "EMAIL_NOT_VERIFIED") return false
            if (dialog.isShowing) {
                dialog.dismiss()
                onVerificationRequired()
            }
            return true
        }
        fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()
        fun newBadge() = TextView(activity).apply {
            textSize = 11f; gravity = Gravity.CENTER
            includeFontPadding = false; minHeight = dp(30)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            setTypeface(typeface, Typeface.NORMAL)
            binding.badges.addView(this, ViewGroup.LayoutParams(-2, -2))
        }
        fun TextView.setBadge(label: String, fill: String, color: String, stroke: String = "#D9DCE5") {
            text = label
            setTextColor(Color.parseColor(color))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat(); setColor(Color.parseColor(fill))
                setStroke(dp(1), Color.parseColor(stroke))
            }
        }
        val statusBadge = newBadge()
        fun renderCompletion() {
            val done = task.done
            binding.taskTitle.setCompletedTitleStyle(done)
            val color = if (done) "#358260" else "#4F6BED"
            statusBadge.setBadge(activity.getString(if (done) R.string.task_detail_done else R.string.task_detail_pending),
                if (done) "#E8F5ED" else "#EAEFFD", color, color)
            binding.completeLabel.setText(if (done) R.string.task_detail_uncomplete else R.string.task_detail_complete)
            binding.complete.contentDescription = binding.completeLabel.text
        }
        renderCompletion()
        when (task.priority) {
            3 -> newBadge().setBadge("Cao", "#FCECEF", "#BA4B56")
            1 -> newBadge().setBadge("Thấp", "#E8F5ED", "#358260")
            else -> newBadge().setBadge("Trung bình", "#FFF4DF", "#94651C")
        }
        newBadge().setBadge(TaskDetailText.repeat(task.repeatType), "#FFFFFF", "#5B6270")
        binding.taskTitle.text = task.title
        ViewCompat.setAccessibilityHeading(binding.taskTitle, true)
        binding.due.text = TaskDetailText.due(task)
        binding.reminder.text = TaskDetailText.reminder(task)
        binding.category.text = task.category
        binding.categoryRow.isVisible = task.category.isNotBlank()
        fun renderParticipants() {
            val shared = task.category.isNotBlank() && task.isCategoryShared
            binding.participantRow.isVisible = shared
            binding.participant.text = task.participantNames?.takeIf { it.isNotBlank() }
                ?: activity.getString(R.string.task_detail_no_participant)
            binding.participantAction.isVisible = shared && task.canEdit && task.workspaceUid != null
            val joined = task.isCurrentUserParticipant
            binding.participantAction.setImageResource(
                if (joined) R.drawable.ic_task_participant_remove else R.drawable.ic_category_members_add
            )
            binding.participantAction.contentDescription = activity.getString(
                if (joined) R.string.task_detail_participant_withdraw else R.string.task_detail_participant_join
            )
        }
        renderParticipants()
        binding.description.text = task.description.takeIf { it.isNotBlank() }
            ?: activity.getString(R.string.task_detail_no_description)

        fun showSubtasks() {
            repository.subtasks(task) { result ->
                if (activity.isFinishing || activity.isDestroyed || !dialog.isShowing) return@subtasks
                result.fold({ items ->
                    binding.subtaskList.removeAllViews()
                    if (items.isEmpty()) {
                        binding.subtaskList.addView(TextView(activity).apply {
                            text = "Chưa có công việc con"; textSize = 12f; setTextColor(Color.rgb(119, 125, 139))
                            setPadding(0, dp(6), 0, dp(8))
                        })
                    }
                    items.forEach { subtask ->
                        val row = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(2), 0, dp(2)) }
                        lateinit var editSubtask: () -> Unit
                        editSubtask = {
                            val input = EditText(activity).apply { setSingleLine(true); setText(subtask.title); setSelection(text.length); filters = arrayOf(android.text.InputFilter.LengthFilter(200)) }
                            subtaskDialog = AlertDialog.Builder(activity).setTitle("Sửa công việc con").setView(input)
                                .setNegativeButton("Hủy", null).setPositiveButton("Lưu") { _, _ ->
                                    repository.changeSubtask(task, subtask, input.text.toString(), subtask.isDone) { changed ->
                                        if (changed.isSuccess) showSubtasks()
                                        else if (!verificationRequired(changed.exceptionOrNull())) binding.error.apply {
                                            visibility = View.VISIBLE; text = "Không thể sửa công việc con."
                                        }
                                    }
                                }.show()
                        }
                        val check = CheckBox(activity).apply {
                            isChecked = subtask.isDone; setButtonDrawable(R.drawable.task_checkbox); buttonTintList = null
                            contentDescription = if (subtask.isDone) "Bỏ hoàn thành ${subtask.title}" else "Hoàn thành ${subtask.title}"
                            setOnCheckedChangeListener { _, checked ->
                                isEnabled = false
                                repository.changeSubtask(task, subtask, subtask.title, checked) { changed ->
                                    if (changed.isSuccess) showSubtasks()
                                    else if (!verificationRequired(changed.exceptionOrNull())) binding.error.apply {
                                        visibility = View.VISIBLE; text = "Không thể cập nhật công việc con."
                                    }
                                }
                            }
                        }
                        row.addView(check, LinearLayout.LayoutParams(dp(38), dp(42)))
                        val name = TextView(activity).apply {
                            text = subtask.title; textSize = 13f; setTextColor(Color.rgb(27, 31, 59)); isClickable = true
                            setCompletedTitleStyle(subtask.isDone)
                            setOnClickListener { editSubtask.invoke() }
                        }
                        row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
                        row.addView(TextView(activity).apply {
                            text = "Xóa"; textSize = 12f; setTextColor(Color.rgb(190, 66, 82)); gravity = Gravity.CENTER
                            setPadding(dp(8), dp(8), dp(4), dp(8)); isClickable = true
                            setOnClickListener {
                                subtaskDialog = AlertDialog.Builder(activity).setMessage("Xóa công việc con này?")
                                    .setNegativeButton("Hủy", null)
                                    .setPositiveButton("Xóa") { _, _ ->
                                        repository.changeSubtask(task, subtask, null, subtask.isDone) { deleted ->
                                            if (deleted.isSuccess) showSubtasks()
                                            else if (!verificationRequired(deleted.exceptionOrNull())) binding.error.apply {
                                                visibility = View.VISIBLE; text = "Không thể xóa công việc con."
                                            }
                                        }
                                    }.show()
                            }
                        })
                        if (!task.canEdit) {
                            for (index in 0 until row.childCount) row.getChildAt(index).isEnabled = false
                        }
                        binding.subtaskList.addView(row, LinearLayout.LayoutParams(-1, -2))
                    }
                }, {
                    if (!verificationRequired(it)) binding.error.apply {
                        visibility = View.VISIBLE; text = "Không thể tải công việc con."
                    }
                })
            }
        }
        binding.addSubtask.setOnClickListener {
            subtaskDialog = WorkspaceDialogs(activity).form(
                title = activity.getString(R.string.subtask_add_title),
                label = activity.getString(R.string.subtask_name),
                submitLabel = activity.getString(R.string.subtask_add_action),
                maxLength = 200
            ) { title, finish ->
                if (title.isBlank()) {
                    finish(activity.getString(R.string.subtask_name_required))
                    return@form
                }
                repository.addSubtask(task, title) { result ->
                    result.fold({
                        finish(null)
                        showSubtasks()
                    }, {
                        if (!verificationRequired(it)) finish(activity.getString(R.string.subtask_add_error))
                    })
                }
            }
        }
        binding.complete.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Button"
            }
        }
        if (!task.canEdit) {
            binding.edit.visibility = View.GONE
            binding.delete.visibility = View.GONE
            binding.addSubtask.visibility = View.GONE
            binding.complete.visibility = View.GONE
        }
        binding.participantAction.setOnClickListener {
            if (!binding.participantAction.isEnabled || !binding.participantAction.isVisible) return@setOnClickListener
            binding.participantAction.isEnabled = false
            repository.setParticipating(task, participating = !task.isCurrentUserParticipant) { result ->
                if (activity.isFinishing || activity.isDestroyed) return@setParticipating
                if (result.isSuccess) {
                    dialog.dismiss()
                    onChanged()
                } else if (dialog.isShowing && !verificationRequired(result.exceptionOrNull())) {
                    binding.participantAction.isEnabled = true
                    binding.error.setText(R.string.task_detail_participant_error)
                    binding.error.isVisible = true
                }
            }
        }
        binding.close.setOnClickListener { dialog.dismiss() }
        binding.edit.setOnClickListener { dialog.dismiss(); onEdit(task) }
        binding.delete.setOnClickListener { onDelete(dialog, task) }
        binding.complete.setOnClickListener {
            binding.complete.isEnabled = false
            binding.complete.alpha = 0.6f
            binding.edit.isEnabled = false; binding.delete.isEnabled = false
            dialog.setCancelable(false); dialog.setCanceledOnTouchOutside(false)
            binding.close.isEnabled = false
            repository.toggle(task) { result ->
                if (activity.isFinishing || activity.isDestroyed) return@toggle
                if (result.isSuccess) { dialog.dismiss(); onChanged() }
                else if (dialog.isShowing && !verificationRequired(result.exceptionOrNull())) {
                    binding.error.visibility = View.VISIBLE
                    binding.complete.isEnabled = true; binding.complete.alpha = 1f
                    binding.edit.isEnabled = true; binding.delete.isEnabled = true
                    binding.close.isEnabled = true
                    dialog.setCancelable(true); dialog.setCanceledOnTouchOutside(true)
                }
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) dialog.dismiss()
        }
        activity.lifecycle.addObserver(observer)
        dialog.setOnDismissListener {
            activity.lifecycle.removeObserver(observer)
            subtaskDialog?.dismiss()
            onDismissed(dialog)
        }
        dialog.setOnShowListener {
            val display = activity.resources.displayMetrics
            val width = minOf(display.widthPixels - dp(48), dp(560)).coerceAtLeast(dp(240))
            binding.content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            binding.content.layoutParams = binding.content.layoutParams.apply {
                height = minOf(binding.content.measuredHeight, (display.heightPixels * 0.5f).toInt())
            }
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
        showSubtasks()
        return OpenDialog(dialog, initialTask) { latest ->
            val completionChanged = task.done != latest.done
            task = latest
            if (completionChanged) renderCompletion()
            renderParticipants()
        }
    }
}
