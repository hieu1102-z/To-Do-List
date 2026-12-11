package com.finalexam.to_do_list.controller.home

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.finalexam.to_do_list.R
import com.finalexam.to_do_list.controller.auth.RegisterActivity
import com.finalexam.to_do_list.databinding.DialogWorkspaceBinding
import com.finalexam.to_do_list.databinding.ViewSyncConflictCardBinding
import com.finalexam.to_do_list.databinding.ViewWorkspaceNoticeBinding
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

internal class WorkspaceDialogs(private val activity: ComponentActivity) {
    enum class Tone { NEUTRAL, PRIMARY, DESTRUCTIVE }

    data class Action(val label: String, val tone: Tone = Tone.PRIMARY, val run: () -> Unit)
    data class ConflictChoice(val title: String, val category: String, val reason: String, val onSelect: () -> Unit)

    private val closeLabel get() = activity.getString(R.string.workspace_dialog_close)
    private val cancelLabel get() = activity.getString(R.string.task_delete_cancel)
    private val active get() = !activity.isFinishing && !activity.isDestroyed
    private var notice: ViewWorkspaceNoticeBinding? = null
    private var verificationDialog: AlertDialog? = null

    fun showVerificationRequired(onOpen: () -> Unit = {}) {
        if (verificationDialog?.isShowing == true) return
        verificationDialog = show(
            title = activity.getString(R.string.verify_email_title),
            message = activity.getString(R.string.sharing_verification_required),
            primary = Action(activity.getString(R.string.verify_email_title)) {
                onOpen()
                activity.startActivity(Intent(activity, RegisterActivity::class.java)
                    .putExtra(RegisterActivity.EXTRA_VERIFY_ONLY, true))
            },
            secondary = Action(activity.getString(R.string.sharing_verify_later), Tone.NEUTRAL) {}
        )
    }

    fun show(
        title: String,
        message: String? = null,
        primary: Action? = null,
        secondary: Action = Action(closeLabel, Tone.NEUTRAL) {},
        extra: Action? = null,
        content: View? = null,
        onCancel: (() -> Unit)? = null
    ) = panel(title, message) { dialog, binding ->
        if (onCancel != null) dialog.setOnCancelListener { onCancel() }
        binding.addContent(content)
        binding.secondary.bind(secondary, dialog)
        primary?.let { binding.primary.bind(it, dialog) }
        extra?.let { binding.extra.bind(it, dialog) }
    }

    fun conflictChoices(choices: List<ConflictChoice>): AlertDialog? {
        val message = activity.getString(R.string.workspace_dialog_empty).takeIf { choices.isEmpty() }
        return panel(activity.getString(R.string.sync_conflict_list_title), message) { dialog, binding ->
            binding.secondary.bind(Action(closeLabel, Tone.NEUTRAL) {}, dialog)
            choices.forEachIndexed { index, choice ->
                val card = ViewSyncConflictCardBinding.inflate(activity.layoutInflater, binding.options, false)
                card.issueTitle.text = choice.title
                card.issueCategory.text = choice.category
                card.issueReason.text = choice.reason
                ViewCompat.setScreenReaderFocusable(card.root, true)
                ViewCompat.setAccessibilityDelegate(card.root, object : AccessibilityDelegateCompat() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = Button::class.java.name
                    }
                })
                card.root.setOnClickListener {
                    dialog.dismiss()
                    choice.onSelect()
                }
                binding.options.addView(card.root, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { if (index > 0) topMargin = dp(8) })
            }
        }
    }

    fun selectConflictFields(
        title: String,
        content: ((Set<String>) -> Unit) -> View?,
        discard: Action,
        submit: (Set<String>) -> Unit
    ) = panel(title, activity.getString(R.string.sync_conflict_select_help)) { dialog, binding ->
        var selected: Set<String> = emptySet()
        binding.secondary.bind(Action(closeLabel, Tone.NEUTRAL) {}, dialog)
        binding.primary.style(activity.getString(R.string.sync_conflict_reapply), Tone.PRIMARY)
        binding.primary.isEnabled = false
        binding.primary.alpha = 0.6f
        binding.addContent(content { fields ->
            selected = fields
            binding.primary.isEnabled = fields.isNotEmpty()
            binding.primary.alpha = if (binding.primary.isEnabled) 1f else 0.6f
        })
        binding.primary.setOnClickListener {
            if (selected.isEmpty()) return@setOnClickListener
            dialog.dismiss()
            submit(selected)
        }
        binding.root.addView(Button(activity).apply { bind(discard, dialog) }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
    }

    private fun DialogWorkspaceBinding.addContent(content: View?) {
        if (content == null) return
        options.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            if (message.isVisible) topMargin = dp(12)
        })
    }

    fun confirm(title: String, message: String, action: Action, cancel: String = cancelLabel) =
        show(title, message, action, Action(cancel, Tone.NEUTRAL) {})

    fun choices(title: String, options: List<Pair<String, () -> Unit>>): AlertDialog? {
        val message = activity.getString(R.string.workspace_dialog_empty).takeIf { options.isEmpty() }
        return panel(title, message) { dialog, binding ->
            binding.secondary.bind(Action(closeLabel, Tone.NEUTRAL) {}, dialog)
            binding.addChoices(options, dialog)
        }
    }

    fun liveChoices(
        title: String,
        loading: String,
        updates: Flow<Result<List<Pair<String, () -> Unit>>>>,
        retry: () -> Unit,
        failureMessage: (Throwable) -> String,
        onDismiss: () -> Unit = {}
    ) = panel(title, loading) { dialog, binding ->
        binding.secondary.bind(Action(closeLabel, Tone.NEUTRAL) {}, dialog)
        binding.primary.style(activity.getString(R.string.workspace_dialog_retry), Tone.NEUTRAL)
        binding.primary.isVisible = false
        binding.primary.setOnClickListener { retry() }
        binding.message.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE

        val collection = activity.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                updates.collect { result ->
                    if (!dialog.isShowing) return@collect
                    result.fold({ options ->
                        binding.options.removeAllViews()
                        binding.addChoices(options, dialog)
                        binding.message.setText(R.string.workspace_dialog_empty)
                        binding.message.isVisible = options.isEmpty()
                        binding.primary.isVisible = false
                    }, { error ->
                        binding.message.text = failureMessage(error)
                        binding.message.isVisible = true
                        binding.primary.isVisible = true
                    })
                }
            }
        }
        dialog.setOnDismissListener {
            collection.cancel()
            onDismiss()
        }
        binding.root.post { if (dialog.isShowing) collection.start() else collection.cancel() }
    }

    private fun DialogWorkspaceBinding.addChoices(choices: List<Pair<String, () -> Unit>>, dialog: AlertDialog) {
        choices.forEachIndexed { index, (label, select) ->
            val button = Button(activity).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(dp(14), dp(8), dp(14), dp(8))
                bind(Action(label, Tone.NEUTRAL, select), dialog)
            }
            options.addView(button, LinearLayout.LayoutParams(-1, -2).apply {
                if (index > 0) topMargin = dp(8)
            })
        }
    }

    fun customChoice(title: String, content: View, apply: Action) = panel(title, null) { dialog, binding ->
        binding.options.addView(content)
        binding.secondary.bind(Action(cancelLabel, Tone.NEUTRAL) {}, dialog)
        binding.primary.bind(apply, dialog)
    }

    fun form(
        title: String,
        label: String,
        submitLabel: String,
        message: String? = null,
        value: String = "",
        inputType: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
        maxLength: Int? = null,
        submit: (String, (String?) -> Unit) -> Unit
    ) = panel(title, message) { dialog, binding ->
        binding.field.isVisible = true
        binding.fieldLabel.text = label
        binding.input.apply {
            this.inputType = inputType
            maxLength?.let { filters = arrayOf(InputFilter.LengthFilter(it)) }
            setText(value)
            setSelection(text.length)
        }
        binding.secondary.bind(Action(cancelLabel, Tone.NEUTRAL) {}, dialog)
        binding.primary.style(submitLabel, Tone.PRIMARY)
        fun setBusy(busy: Boolean) {
            binding.primary.isEnabled = !busy
            binding.primary.alpha = if (busy) 0.65f else 1f
            binding.secondary.isEnabled = !busy
            binding.input.isEnabled = !busy
            dialog.setCancelable(!busy)
            dialog.setCanceledOnTouchOutside(!busy)
        }
        binding.primary.setOnClickListener {
            if (!binding.primary.isEnabled) return@setOnClickListener
            binding.error.isVisible = false
            val text = binding.input.text.toString()
            setBusy(true)
            submit(text) { error ->
                if (!active || !dialog.isShowing) return@submit
                if (error == null) {
                    dialog.dismiss()
                } else {
                    setBusy(false)
                    binding.error.text = error
                    binding.error.isVisible = true
                }
            }
        }
        binding.input.setOnEditorActionListener { _, action, _ ->
            action == EditorInfo.IME_ACTION_DONE && binding.primary.isEnabled && binding.primary.performClick()
        }
    }

    fun notice(message: String, error: Boolean = false) {
        if (!active) return
        val container = activity.findViewById<FrameLayout>(android.R.id.content)
        container.post {
            if (!active) return@post
            notice?.let { container.removeView(it.root) }
            val banner = ViewWorkspaceNoticeBinding.inflate(activity.layoutInflater, container, false)
            notice = banner
            if (error) banner.accent.setBackgroundResource(R.color.task_delete_danger)
            val insets = ViewCompat.getRootWindowInsets(container)?.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val width = (container.width - dp(32) - (insets?.left ?: 0) -
                (insets?.right ?: 0)).coerceIn(1, dp(440))
            container.addView(banner.root, FrameLayout.LayoutParams(width, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = (insets?.top ?: 0) + dp(12)
            })
            banner.message.text = message
            fun dismiss() {
                container.removeView(banner.root)
                if (notice === banner) notice = null
            }
            banner.close.setOnClickListener { dismiss() }
            val timeout = if (Build.VERSION.SDK_INT >= 29) {
                activity.getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(
                    5_000, AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS
                )
            } else 5_000
            banner.root.postDelayed({ dismiss() }, timeout.toLong())
        }
    }

    private fun panel(title: String, message: String?, bind: (AlertDialog, DialogWorkspaceBinding) -> Unit): AlertDialog? {
        if (!active) return null
        val binding = DialogWorkspaceBinding.inflate(activity.layoutInflater)
        val dialog = AlertDialog.Builder(activity).create()
        dialog.setView(binding.root, 0, 0, 0, 0)
        binding.heading.text = title
        ViewCompat.setAccessibilityHeading(binding.heading, true)
        binding.message.text = message
        binding.message.isVisible = !message.isNullOrEmpty()
        bind(dialog, binding)
        dialog.setOnShowListener {
            val width = (activity.resources.displayMetrics.widthPixels - dp(40)).coerceIn(1, dp(440))
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
        }
        dialog.show()
        return dialog
    }

    private fun Button.bind(action: Action, dialog: AlertDialog) {
        style(action.label, action.tone)
        setOnClickListener {
            dialog.dismiss()
            action.run()
        }
    }

    private fun Button.style(label: String, tone: Tone) {
        text = label
        isVisible = true
        isAllCaps = false
        minHeight = dp(48)
        backgroundTintList = null
        setBackgroundResource(when (tone) {
            Tone.NEUTRAL -> R.drawable.bg_task_delete_cancel
            Tone.PRIMARY -> R.drawable.bg_primary
            Tone.DESTRUCTIVE -> R.drawable.bg_task_delete_confirm
        })
        setTextColor(ContextCompat.getColor(activity, if (tone == Tone.NEUTRAL) R.color.ink else android.R.color.white))
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()
}
