package com.finalexam.to_do_list.controller.home

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.activity.OnBackPressedCallback
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.finalexam.to_do_list.R
import com.finalexam.to_do_list.controller.WorkspaceActivity
import com.finalexam.to_do_list.databinding.ActivityAddTaskBinding
import com.finalexam.to_do_list.model.repository.*
import com.finalexam.to_do_list.util.TaskDefaults
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Calendar

class AddTaskActivity : WorkspaceActivity() {
    companion object {
        private const val EXTRA_CATEGORY_ID = "categoryId"
        private const val EXTRA_CATEGORY_UID = "categoryUid"

        internal fun createIntent(context: Context, category: CategoryRef?): Intent =
            Intent(context, AddTaskActivity::class.java).apply {
                if (category != null) {
                    putExtra(EXTRA_CATEGORY_ID, category.id)
                    putExtra(EXTRA_CATEGORY_UID, category.workspace.uid)
                }
            }
    }

    private lateinit var binding: ActivityAddTaskBinding
    private lateinit var model: AddTaskViewModel
    private var dueAt: Long = TaskDefaults.nextMidnight()
    private var reminderMinutes: Long? = 0L
    private var priority = 2
    private var repeatType = "NONE"
    private lateinit var repository: UnifiedTaskRepository
    private val dialogs by lazy { WorkspaceDialogs(this) }
    private var session: AccountSession? = null
    private var categoryNames = emptyList<WorkspaceCategory>()
    private lateinit var category: WorkspaceCategory
    private var categoryToRestore: String? = null
    private val reminderValues = listOf(null, 0L, 5L, 15L, 30L, 60L, 1440L)
    private val reminderLabels = arrayOf("Không nhắc", "Đúng giờ", "Trước 5 phút", "Trước 15 phút", "Trước 30 phút", "Trước 1 giờ", "Trước 1 ngày")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAddTaskBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyInsets(binding.root)
        model = ViewModelProvider(this)[AddTaskViewModel::class.java]
        repository = UnifiedTaskRepository.get(this)
        val current = AccountSession.current(this) ?: run { openEntrance(); return }
        session = current
        categoryToRestore = if (savedInstanceState != null) {
            savedInstanceState.takeIf { it.getString("categoryUid") == current.uid }?.getString("category")
        } else {
            intent.takeIf { it.getStringExtra(EXTRA_CATEGORY_UID) == current.uid }?.getStringExtra(EXTRA_CATEGORY_ID)
        }
        val blank = WorkspaceCategory(CategoryRef(WorkspaceRef(current.uid), ""), "", "OWNER")
        category = blank
        categoryNames = listOf(category)
        var optionsLoaded = false
        var categoryLoad = 0
        var checkingDestination = false
        var unavailableDestination: WorkspaceCategory? = null
        var destinationNeedsVerification = false
        priority = savedInstanceState?.getInt("priority", 2) ?: 2
        repeatType = savedInstanceState?.getString("repeatType") ?: "NONE"
        dueAt = savedInstanceState?.takeIf { it.containsKey("dueAt") }?.getLong("dueAt")
            ?: TaskDefaults.nextMidnight()
        reminderMinutes = if (savedInstanceState?.getBoolean("noReminder") == true) null
            else savedInstanceState?.getLong("reminderMinutes", 0L) ?: 0L
        setupDropdowns()
        fun applyCategories(writable: List<WorkspaceCategory>, preferredId: String?, locked: Boolean = false) {
            val unavailable = preferredId?.takeIf { id -> id.isNotEmpty() && writable.none { it.ref.id == id } }
                ?.let { id ->
                    WorkspaceCategory(CategoryRef(WorkspaceRef(current.uid), id), getString(
                        if (locked) R.string.category_shared_locked else R.string.task_editor_choose_category_again
                    ), "VIEWER")
                }
            val showVerification = locked && unavailable != null &&
                (!destinationNeedsVerification || unavailable != unavailableDestination)
            unavailableDestination = unavailable
            destinationNeedsVerification = locked
            val options = listOf(blank) + listOfNotNull(unavailable) + writable
            if (!optionsLoaded || options != categoryNames) {
                categoryNames = options
                category = options.firstOrNull { it.ref.id == preferredId } ?: blank
                binding.categories.adapter = adapter(options.map { it.label })
                binding.categories.setSelection(options.indexOf(category))
            }
            checkingDestination = false
            optionsLoaded = true
            categoryToRestore = null
            binding.save.isEnabled = !saving()
            if (showVerification) dialogs.showVerificationRequired()
        }
        fun refreshCategories() {
            val generation = ++categoryLoad
            repository.categories { result ->
                if (isFinishing || isDestroyed || generation != categoryLoad) return@categories
                if (AccountSession.current(this) !== current) { openEntrance(); return@categories }
                val categories = result.getOrElse {
                    checkingDestination = false
                    binding.error.setText(R.string.task_editor_save_error)
                    binding.error.visibility = View.VISIBLE
                    binding.save.isEnabled = optionsLoaded && !saving()
                    return@categories
                }
                val writable = categories.filter { it.role != "VIEWER" }
                val preferredId = if (optionsLoaded) category.ref.id else categoryToRestore
                if (preferredId.isNullOrBlank() || writable.any { it.ref.id == preferredId }) {
                    applyCategories(writable, preferredId)
                } else {
                    checkingDestination = true
                    binding.save.isEnabled = false
                    repository.categoryLocked(preferredId) { access ->
                        if (isFinishing || isDestroyed || generation != categoryLoad) return@categoryLocked
                        if (AccountSession.current(this) !== current) { openEntrance(); return@categoryLocked }
                        if (optionsLoaded && category.ref.id != preferredId) applyCategories(writable, category.ref.id)
                        else applyCategories(writable, preferredId, access.getOrDefault(false))
                    }
                }
            }
        }
        binding.close.setOnClickListener { if (!saving()) finish() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (!saving()) finish() }
        })
        binding.due.setOnClickListener { selectDue() }
        binding.reminder.setOnClickListener {
            if (saving()) return@setOnClickListener
            AlertDialog.Builder(this).setTitle(R.string.task_editor_reminder)
                .setSingleChoiceItems(reminderLabels, reminderValues.indexOf(reminderMinutes)) { dialog, index ->
                    reminderMinutes = reminderValues[index]; renderChoices(); dialog.dismiss()
                }.setNegativeButton("Hủy", null).show()
        }
        binding.save.setOnClickListener {
            if (!optionsLoaded || checkingDestination) return@setOnClickListener
            if (category == unavailableDestination) {
                if (destinationNeedsVerification) dialogs.showVerificationRequired()
                else {
                    binding.error.setText(R.string.task_editor_choose_category_again)
                    binding.error.visibility = View.VISIBLE
                }
                return@setOnClickListener
            }
            if (binding.taskTitle.text.toString().trim().isEmpty()) {
                binding.taskTitle.error = getString(R.string.task_editor_title_error)
                binding.taskTitle.requestFocus()
                return@setOnClickListener
            }
            model.save { saved ->
                repository.create(binding.taskTitle.text.toString(), binding.description.text.toString(), category,
                    priority, dueAt, reminderMinutes, repeatType, saved)
            }
        }
        renderChoices()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { WorkspaceSync.changes.collect { refreshCategories() } }
                model.state.collect { state ->
                    if (state == AddTaskViewModel.SaveState.SAVED) {
                        setResult(RESULT_OK); finish()
                    } else {
                        val busy = state == AddTaskViewModel.SaveState.SAVING
                        binding.save.isEnabled = !busy && optionsLoaded && !checkingDestination
                        binding.close.isEnabled = !busy
                        binding.taskTitle.isEnabled = !busy
                        binding.description.isEnabled = !busy
                        binding.due.isEnabled = !busy
                        binding.reminder.isEnabled = !busy
                        binding.categories.isEnabled = !busy
                        binding.repeats.isEnabled = !busy
                        binding.save.setText(if (busy) R.string.task_editor_saving else R.string.task_editor_save)
                        val message = when (state) {
                            AddTaskViewModel.SaveState.ERROR -> R.string.task_editor_save_error
                            AddTaskViewModel.SaveState.ELAPSED_REMINDER -> R.string.task_editor_reminder_elapsed
                            else -> null
                        }
                        binding.error.visibility = if (message == null) View.GONE else View.VISIBLE
                        message?.let { binding.error.setText(it) }
                        if (state == AddTaskViewModel.SaveState.VERIFICATION_REQUIRED) {
                            model.consumeVerificationRequest()
                            refreshCategories()
                            dialogs.showVerificationRequired()
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isFinishing && (session == null || AccountSession.current(this) !== session)) openEntrance()
    }

    private fun openEntrance() {
        startActivity(android.content.Intent(this, com.finalexam.to_do_list.MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::category.isInitialized) return
        outState.putString("category", categoryToRestore ?: category.ref.id)
        outState.putString("categoryUid", category.ref.workspace.uid)
        outState.putInt("priority", priority)
        outState.putString("repeatType", repeatType)
        outState.putLong("dueAt", dueAt)
        outState.putBoolean("noReminder", reminderMinutes == null)
        reminderMinutes?.let { outState.putLong("reminderMinutes", it) }
    }

    private fun saving() = model.state.value == AddTaskViewModel.SaveState.SAVING

    private fun selectDue() {
        if (saving()) return
        val calendar = Calendar.getInstance().apply { timeInMillis = dueAt }
        val date = DatePickerDialog(this, { _, year, month, day ->
            TimePickerDialog(this, { _, hour, minute ->
                calendar.set(year, month, day, hour, minute, 0)
                calendar.set(Calendar.MILLISECOND, 0)
                dueAt = calendar.timeInMillis
                renderChoices()
            }, calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE), true).show()
        }, calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH), calendar.get(Calendar.DAY_OF_MONTH))
        date.show()
    }

    private fun renderChoices() {
        binding.due.text = Instant.ofEpochMilli(dueAt).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("dd/MM/yyyy, HH:mm"))
        binding.reminder.text = reminderLabels[reminderValues.indexOf(reminderMinutes)]
        binding.priorities.removeAllViews()
        listOf(Triple("Cao", "#FCECEF", "#BA4B56"), Triple("Trung bình", "#FFF4DF", "#94651C"), Triple("Thấp", "#E8F5ED", "#358260"))
            .forEachIndexed { index, (label, fill, textColor) ->
                chip(binding.priorities, label, priority == 3 - index, fill, textColor) {
                    priority = 3 - index; renderChoices()
                }
            }
    }

    private fun setupDropdowns() {
        binding.categories.adapter = adapter(categoryNames.map { it.label })
        binding.categories.setSelection(categoryNames.indexOf(category))
        binding.categories.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                categoryNames.getOrNull(position)?.let { category = it }
            }
        }
        binding.repeats.adapter = adapter(listOf("Không", "Hằng ngày", "Hằng tuần", "Hằng tháng"))
        binding.repeats.setSelection(listOf("NONE", "DAILY", "WEEKLY", "MONTHLY").indexOf(repeatType).coerceAtLeast(0))
        binding.repeats.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                repeatType = listOf("NONE", "DAILY", "WEEKLY", "MONTHLY")[position]
            }
        }
    }

    private fun adapter(items: List<String>) = ArrayAdapter(this, R.layout.item_task_selected, items).apply {
        setDropDownViewResource(R.layout.item_task_dropdown)
    }

    private fun chip(parent: ViewGroup, label: String, selected: Boolean,
                     fill: String? = null, textColor: String? = null, onClick: () -> Unit) {
        val brand = Color.parseColor("#4F6BED")
        val view = TextView(this).apply {
            text = label; textSize = 11f; gravity = Gravity.CENTER
            minHeight = dp(30); includeFontPadding = false
            setPadding(dp(10), dp(7), dp(10), dp(7))
            setTypeface(typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(textColor?.let(Color::parseColor) ?: if (selected) brand else Color.parseColor("#5C6170"))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(fill?.let(Color::parseColor) ?: if (selected) Color.parseColor("#E5EDFF") else Color.WHITE)
                setStroke(dp(1), if (selected) brand else Color.parseColor("#D6DBE5"))
            }
            isSelected = selected; isFocusable = true
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.RadioButton"
                    info.isCheckable = true
                    val checkedState = if (selected) {
                        AccessibilityNodeInfoCompat.CHECKED_STATE_TRUE
                    } else {
                        AccessibilityNodeInfoCompat.CHECKED_STATE_FALSE
                    }
                    AccessibilityNodeInfoCompat.wrap(info).setChecked(checkedState)
                }
            }
            setOnClickListener { if (!saving()) onClick() }
        }
        parent.addView(view, ViewGroup.LayoutParams(-2, -2))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
