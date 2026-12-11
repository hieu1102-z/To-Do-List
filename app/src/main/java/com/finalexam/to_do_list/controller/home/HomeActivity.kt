package com.finalexam.to_do_list.controller.home

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*
import com.finalexam.to_do_list.R
import com.finalexam.to_do_list.controller.WorkspaceActivity
import com.finalexam.to_do_list.controller.auth.RegisterActivity
import com.finalexam.to_do_list.controller.home.WorkspaceDialogs.Action
import com.finalexam.to_do_list.controller.home.WorkspaceDialogs.Tone
import com.finalexam.to_do_list.databinding.ActivityHomeBinding
import com.finalexam.to_do_list.model.local.relation.HomeTask
import com.finalexam.to_do_list.model.local.relation.TrashTask
import com.finalexam.to_do_list.model.repository.AuthRepository
import com.finalexam.to_do_list.model.repository.*
import androidx.annotation.DrawableRes
import androidx.annotation.IdRes
import androidx.annotation.StringRes
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import com.finalexam.to_do_list.MainActivity
import com.finalexam.to_do_list.model.repository.AccountCache
import com.finalexam.to_do_list.model.repository.AccountSession
import com.finalexam.to_do_list.util.TaskFilter
import com.finalexam.to_do_list.util.includesHomeTask
import com.finalexam.to_do_list.util.TaskDefaults
import com.finalexam.to_do_list.view.ChipFlowLayout
import com.finalexam.to_do_list.view.setCompletedTitleStyle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Locale
import kotlin.coroutines.resume
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.OnBackPressedCallback
import com.finalexam.to_do_list.notification.InvitationNotificationIntent
import com.finalexam.to_do_list.notification.InvitationNotifications
import com.finalexam.to_do_list.notification.NotificationHelper
import android.widget.Toast
import com.finalexam.to_do_list.notification.NotificationPreferences
import com.finalexam.to_do_list.notification.ReminderNotificationIntents
import com.finalexam.to_do_list.notification.TaskReminderScheduler
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat

open class HomeActivity : WorkspaceActivity() {
    private lateinit var binding: ActivityHomeBinding
    private lateinit var repository: UnifiedTaskRepository
    private lateinit var auth: AuthRepository
    private var tasks = emptyList<HomeTask>()
    private var filter = TaskFilter.ALL
    private var category: CategoryRef? = null
    private var categoryLabel: String? = null
    private var categoryWritable = true
    private var categoryOptions = emptyList<WorkspaceCategory>()
    private var lockedCategoryIds = emptySet<String>()
    private var verifiedForContent = false
    private val workspaceDialogs by lazy { WorkspaceDialogs(this) }
    private val sharing by lazy { SharingDialogs(this, repository, workspaceDialogs) }
    private val categorySettings by lazy { CategorySettingsDialog(this, repository, workspaceDialogs, sharing) }
    private val workspaceInvitations by viewModels<WorkspaceInvitations>()
    private val workspacePages = MutableStateFlow<OpenWorkspacePage?>(null)
    private val workspacePage get() = workspacePages.value
    private var selectedDate: LocalDate? = null
    private var selectedNavigation = 0
    private var calendarRefresh: (() -> Unit)? = null
    private var categoryFormOpen = false
    private var profileEditorOpen = false
    private var trashRefresh: TrashRefresh? = null
    private var reminderRefresh: (() -> Unit)? = null
    private var reminderCount = 0
    private var invitationCount = 0
    private var conflictCount = 0
    private var searchPageOpen = false
    private var returnFromNotification: (() -> Unit)? = null
    private var searchRefresh: (() -> Unit)? = null
    private var profileAvatarImage: ImageView? = null
    private var session: AccountSession? = null
    private var pendingReminderIntent: Intent? = null
    private var pendingInvitationUid: String? = null
    private var taskDetailDialog: TaskDetailDialog.OpenDialog? = null
    private val categoryDialogs = mutableMapOf<AlertDialog, String>()
    private val profileAvatarPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) saveAvatar { file ->
            checkNotNull(contentResolver.openInputStream(uri)).use { source ->
                file.outputStream().use { source.copyTo(it) }
            }
        }
    }
    private val profileCamera = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) saveAvatar { file ->
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
        }
    }

    private fun avatar() = session?.let { AccountCache(this).avatar(it.uid) }?.takeIf { it.isFile }

    private fun saveAvatar(write: (java.io.File) -> Unit) {
        val expected = session ?: return
        if (AccountSession.current(this) !== expected) return
        val file = AccountCache(this).avatar(expected.uid)
        runCatching {
            AccountSession.access(this, expected) {
                file.parentFile?.mkdirs()
                val pending = java.io.File(file.parentFile, file.name + ".tmp")
                try {
                    write(pending)
                    check(pending.renameTo(file))
                } finally { pending.delete() }
            }
        }.onSuccess {
            profileAvatarImage?.apply { setImageURI(null); setImageURI(android.net.Uri.fromFile(file)); visibility = View.VISIBLE }
        }.onFailure { toast("Không thể lưu ảnh đại diện.") }
    }

    private fun launchProfileAvatarPicker() {
        profileAvatarPicker.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }
    private var loading = true
    private var failed = false

    private val notificationPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->
            if (isGranted) {
                session?.takeIf { ::repository.isInitialized && AccountSession.current(this) === it }
                    ?.let { WorkspaceSync.refreshInvitationNotifications(this, it) }
                Toast.makeText(
                    this,
                    "Đã bật quyền thông báo!",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(
                    this,
                    "Bạn chưa cấp quyền thông báo.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

//    private var personalDialog: AlertDialog? = null
    private val zone get() = ZoneId.systemDefault()
    private val brand = Color.rgb(80, 100, 238)
    private val ink = Color.rgb(27, 31, 59)
    private val muted = Color.rgb(119, 125, 139)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingReminderIntent = if (savedInstanceState?.containsKey(STATE_PENDING_REMINDER_URI) == true) {
            savedInstanceState.getString(STATE_PENDING_REMINDER_URI)?.let { Intent(Intent.ACTION_VIEW, Uri.parse(it)) }
        } else {
            intent.takeIf { ReminderNotificationIntents.taskTarget(it) != null }
        }
        pendingInvitationUid = if (savedInstanceState == null) InvitationNotificationIntent.targetUid(intent)
            else savedInstanceState.getString(STATE_PENDING_INVITATION_UID)
        val savedPageUid = savedInstanceState?.getString(STATE_WORKSPACE_PAGE_UID)
        session = AccountSession.current(this) ?: (pendingInvitationUid ?: savedPageUid)?.let { AccountSession.restore(this) }
        if (session == null) { openEntrance(pendingReminderIntent); return }
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyInsets(binding.root)
        repository = UnifiedTaskRepository.get(this)
        auth = AuthRepository.get(this)
        verifiedForContent = auth.user?.emailVerified == true

        NotificationHelper.createChannel(this)
        requestNotificationPermission()

        val savedFilter = savedInstanceState?.getString("taskFilter")
        filter = TaskFilter.entries.firstOrNull { it.name == savedFilter } ?: TaskFilter.ALL
        category = savedInstanceState?.getString("category")?.let {
            CategoryRef(WorkspaceRef(savedInstanceState.getString("categoryUid")), it)
        }
        categoryWritable = savedInstanceState?.getBoolean("categoryWritable", true) ?: true
        val current = checkNotNull(session)
        observeBadgeSources(current)
        selectedDate = savedInstanceState?.getString("selectedDate")?.let(LocalDate::parse)
        selectedNavigation = savedInstanceState?.getInt("navigation") ?: 0
        binding.addTask.setOnClickListener { editTask(null) }
        binding.categoryPicker.setOnClickListener { showHomeCategoryPicker() }
        binding.search.setOnClickListener { showSearchScreen() }
        binding.query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { render() }
            override fun afterTextChanged(s: Editable?) {}
        })
        binding.notifications.setOnClickListener { openNotificationPage { showHomeScreen() } }
        binding.empty.setOnClickListener { if (failed) reload() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    workspacePage != null -> showPersonalScreen()
                    reminderRefresh != null -> closeNotificationPage()
                    searchPageOpen -> { searchPageOpen = false; showHomeScreen() }
                    profileEditorOpen -> { profileEditorOpen = false; showPersonalScreen() }
                    trashRefresh != null -> showPersonalScreen()
                    categoryFormOpen -> { categoryFormOpen = false; selectCategory() }
                    selectedNavigation != 0 -> showHomeScreen()
                    else -> finish()
                }
            }
        })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                workspacePages.collectLatest { page ->
                    if (page == null) return@collectLatest
                    val isCurrent = {
                        workspacePage === page && isCurrentSession(current) &&
                            lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                    }
                    when (page.destination) {
                        WorkspacePage.INVITATIONS -> displayInvitations(page.view, current, isCurrent)
                        WorkspacePage.SYNC_ISSUES -> displaySyncIssues(page, isCurrent)
                    }
                }
            }
        }
        render()
        if (savedPageUid != null && savedPageUid == session?.uid) {
            WorkspacePage.entries.firstOrNull { it.name == savedInstanceState?.getString(STATE_WORKSPACE_PAGE) }
                ?.let { destination ->
                    openWorkspacePage(destination)
                    if (workspacePage == null) showPersonalScreen()
                }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val invitationUid = InvitationNotificationIntent.targetUid(intent)
        if (invitationUid != null) {
            if (invitationUid != session?.uid) return
            pendingInvitationUid = invitationUid
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) openInvitationInbox()
            return
        }
        if (ReminderNotificationIntents.taskTarget(intent) == null) return
        setIntent(intent)
        pendingReminderIntent = intent
        if (::repository.isInitialized && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) reload()
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing) return
        if (session == null || AccountSession.current(this) !== session) {
            closeWorkspacePage()
            openEntrance(pendingReminderIntent)
            return
        }

        if (::repository.isInitialized) {
            refreshReminderInbox()
            updateExactReminderStatus()
            auth.refreshProfile()
            repository.start()
            reload()
            openInvitationInbox()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("taskFilter", filter.name)
        outState.putString("category", category?.id)
        outState.putString("categoryUid", category?.workspace?.uid)
        outState.putBoolean("categoryWritable", categoryWritable)
        outState.putString("selectedDate", selectedDate?.toString())
        outState.putInt("navigation", selectedNavigation)
        outState.putString(STATE_PENDING_REMINDER_URI, pendingReminderIntent?.dataString)
        outState.putString(STATE_PENDING_INVITATION_UID, pendingInvitationUid)
        workspacePage?.let {
            outState.putString(STATE_WORKSPACE_PAGE, it.destination.name)
            outState.putString(STATE_WORKSPACE_PAGE_UID, session?.uid)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        closeWorkspacePage()
        super.onDestroy()
    }

    private fun openInvitationInbox() {
        val uid = pendingInvitationUid ?: return
        pendingInvitationUid = null
        val current = session ?: return
        if (current.uid == uid && isCurrentSession(current)) openWorkspacePage(WorkspacePage.INVITATIONS)
    }

    private fun isCurrentSession(expected: AccountSession): Boolean =
        !isFinishing && !isDestroyed && AccountSession.current(this) === expected

    private enum class WorkspacePage(@get:StringRes val title: Int, @get:StringRes val empty: Int) {
        INVITATIONS(R.string.invitation_notification_channel, R.string.workspace_invitations_empty),
        SYNC_ISSUES(R.string.sync_conflict_list_title, R.string.workspace_sync_issues_empty)
    }

    private class OpenWorkspacePage(
        val destination: WorkspacePage,
        val view: WorkspaceListPage,
        val syncReloads: MutableStateFlow<Long>
    ) {
        fun refreshSyncIssues() { syncReloads.value++ }
    }

    private fun openWorkspacePage(destination: WorkspacePage) {
        val current = session?.takeIf(::isCurrentSession) ?: return
        if (workspacePage?.destination == destination) return
        if (destination == WorkspacePage.INVITATIONS && !sharing.requireVerified()) return
        closeWorkspacePage()
        taskDetailDialog?.dialog?.dismiss()
        categorySettings.dismiss()
        categoryDialogs.keys.toList().forEach { it.dismiss() }
        categoryDialogs.clear()
        reminderRefresh = null
        returnFromNotification = null
        trashRefresh = null
        calendarRefresh = null
        searchRefresh = null
        searchPageOpen = false
        profileEditorOpen = false
        categoryFormOpen = false
        selectedNavigation = 3

        val syncReloads = MutableStateFlow(0L)
        val view = WorkspaceListPage(this, destination.title, destination.empty, ::showPersonalScreen) {
            if (destination == WorkspacePage.INVITATIONS) workspaceInvitations.retry(current)
            else syncReloads.value++
        }
        showScreenWithNavigation(view, selectedNavigation, includeTopInset = true)
        view.render(loading = true)
        workspacePages.value = OpenWorkspacePage(destination, view, syncReloads)
    }

    private fun closeWorkspacePage() {
        val previous = workspacePage ?: return
        workspacePages.value = null
        if (previous.destination == WorkspacePage.SYNC_ISSUES) sharing.closeSyncIssue()
    }

    private suspend fun displayInvitations(view: WorkspaceListPage, current: AccountSession, isCurrent: () -> Boolean) {
        val dateFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(zone)
        workspaceInvitations.state(current).collect { state ->
            if (!isCurrent()) return@collect
            if (state.verificationRequired) {
                showPersonalScreen()
                sharing.showVerificationRequired()
                return@collect
            }
            val cards = state.cards.map { invitation ->
                fun respond(accept: Boolean) {
                    if (isCurrent()) workspaceInvitations.respond(current, invitation.id, accept)
                }
                WorkspaceCard(invitation.category, listOf(
                    getString(R.string.workspace_invitation_inviter, invitation.inviter),
                    getString(R.string.workspace_invitation_role, invitation.role),
                    getString(R.string.workspace_invitation_expiry, dateFormat.format(Instant.ofEpochMilli(invitation.expiresAt)))
                ), listOf(
                    WorkspaceCardAction(getString(R.string.workspace_invitation_accept), emphasized = true,
                        enabled = !invitation.busy) { respond(true) },
                    WorkspaceCardAction(getString(R.string.workspace_invitation_decline), enabled = !invitation.busy) { respond(false) }
                ), error = invitation.error)
            }
            view.render(cards, state.loading, state.error, state.message)
        }
    }

    private suspend fun displaySyncIssues(page: OpenWorkspacePage, isCurrent: () -> Boolean) {
        WorkspaceSync.changes.combine(page.syncReloads) { _, _ -> Unit }.collectLatest {
            if (!isCurrent()) return@collectLatest
            val result = suspendCancellableCoroutine<Result<List<SyncIssueCard>>> { continuation ->
                sharing.loadSyncIssues { continuation.resume(it) }
            }
            if (!isCurrent()) return@collectLatest
            result.fold({ issues ->
                page.view.render(issues.map { issue ->
                    val actions = if (issue.canResolve) listOf(WorkspaceCardAction(getString(R.string.workspace_sync_issue_details)) {
                        if (isCurrent()) sharing.showSyncIssue(issue, isCurrent, page::refreshSyncIssues)
                    }) else emptyList()
                    WorkspaceCard(issue.title, listOf(issue.category, issue.reason), actions)
                })
            }, { page.view.render(error = getString(R.string.workspace_sync_issues_load_error)) })
        }
    }

    private fun observeBadgeSources(current: AccountSession) = lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                WorkspaceSync.changes.collect {
                    if (!isCurrentSession(current)) return@collect
                    trashRefresh?.refresh()
                    refreshTasks()
                    repository.conflictCount { result ->
                        if (isCurrentSession(current)) result.onSuccess {
                            conflictCount = it
                            renderBadgeViews()
                        }
                    }
                }
            }
            launch {
                WorkspaceSync.pendingInvitationExpiries(this@HomeActivity, current).collectLatest { expiries ->
                    while (isCurrentSession(current)) {
                        val now = System.currentTimeMillis()
                        val active = expiries.values.filter { it > now }
                        invitationCount = active.size
                        renderBadgeViews()
                        val nextExpiry = active.minOrNull() ?: break
                        delay(nextExpiry - now)
                    }
                }
            }
            launch {
                while (isCurrentSession(current)) {
                    val now = System.currentTimeMillis()
                    val currentZone = zone
                    val tomorrow = Instant.ofEpochMilli(now).atZone(currentZone).toLocalDate().plusDays(1)
                    delay(tomorrow.atStartOfDay(currentZone).toInstant().toEpochMilli() - now)
                    if (isCurrentSession(current)) refreshReminderInbox()
                }
            }
        }
    }

    private fun reminderInbox(now: Long = System.currentTimeMillis()): List<HomeTask> =
        eligibleReminders(tasks, NotificationPreferences.dismissedReminders(this), now, zone)

    private fun refreshReminderInbox() {
        reminderRefresh?.invoke() ?: updateReminderCount(reminderInbox())
    }

    private fun updateReminderCount(reminders: List<HomeTask>, markSeen: Boolean = false) {
        val current = session?.takeIf(::isCurrentSession) ?: return
        if (markSeen && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            NotificationPreferences.markRemindersSeen(this, current.uid, reminders)
        }
        reminderCount = NotificationPreferences.unseenReminderCount(this, current.uid, reminders)
        renderBadgeViews()
    }

    private fun renderBadgeViews() {
        renderBadge(binding.notificationBadge, binding.notifications, reminderCount, R.string.badge_unseen_reminders)
        findViewById<View>(R.id.personalNavigation)?.let { item ->
            renderBadge(
                item.findViewById(R.id.personalNavigationBadge), item,
                reminderCount + invitationCount + conflictCount, R.string.badge_personal_total
            )
        }
        renderPersonalRowBadge(R.id.personalReminderBadge, reminderCount, R.string.badge_unseen_reminders)
        renderPersonalRowBadge(R.id.personalInvitationBadge, invitationCount, R.string.badge_pending_invitations)
        renderPersonalRowBadge(R.id.personalConflictBadge, conflictCount, R.string.badge_sync_conflicts)
    }

    private fun renderPersonalRowBadge(@IdRes id: Int, count: Int, @StringRes description: Int) {
        val badge = findViewById<TextView>(id) ?: return
        renderBadge(badge, badge.parent as View, count, description)
    }

    private fun newCountBadge(@IdRes id: Int): TextView =
        TextView(this, null, 0, R.style.CountBadge).apply { this.id = id }

    private fun renderBadge(badge: TextView, owner: View, count: Int, @StringRes description: Int) {
        badge.visibility = if (count > 0) View.VISIBLE else View.GONE
        badge.text = when {
            count > 99 -> getString(R.string.badge_overflow)
            count > 0 -> getString(R.string.badge_count, count)
            else -> null
        }
        ViewCompat.setStateDescription(owner, if (count > 0) getString(description, count) else null)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(
                    Manifest.permission.POST_NOTIFICATIONS
                )
            }
        }
    }

    private fun updateExactReminderStatus() {
        val status = findViewById<TextView>(R.id.exact_reminder_status) ?: return
        status.setText(
            if (TaskReminderScheduler.canScheduleExactAlarms(this)) R.string.exact_reminder_allowed
            else R.string.exact_reminder_delayed
        )
    }

    private fun openExactReminderSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val appUri = Uri.fromParts("package", packageName, null)
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, appUri))
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.exact_reminder_settings_unavailable))
        }
    }

    private fun reload() {
        loading = true
        failed = false
        val reminderRequest = pendingReminderIntent
        repository.loadHome { result ->
            if (isFinishing || isDestroyed || AccountSession.current(this) !== session) return@loadHome
            loading = false
            result.fold(::applyHomeContent, { failed = true; toast("Không thể đọc dữ liệu. Chạm thông báo để thử lại.") })
            renderCurrentTasks()
            if (reminderRequest != null && pendingReminderIntent === reminderRequest &&
                lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                result.onSuccess {
                    pendingReminderIntent = null
                    openReminderTask(reminderRequest, it.tasks)
                }
            }
        }
    }

    private fun openReminderTask(request: Intent, tasks: List<HomeTask>) {
        val target = ReminderNotificationIntents.taskTarget(request) ?: return
        val current = session
        if (target.uid != current?.uid) {
            toast(getString(R.string.reminder_task_unavailable))
            return
        }
        val task = tasks.firstOrNull { it.id == target.taskId && it.workspaceUid == target.uid }
        if (task != null) {
            showTaskDetail(task)
            return
        }
        repository.lockedReminderTask(target.taskId) { result ->
            if (isFinishing || isDestroyed || pendingReminderIntent != null || AccountSession.current(this) !== current) {
                return@lockedReminderTask
            }
            if (result.getOrDefault(false)) sharing.showVerificationRequired()
            else toast(getString(R.string.reminder_task_unavailable))
        }
    }

    private fun applyHomeContent(content: HomeContent) {
        val newLocks = content.lockedCategoryIds.any { it !in lockedCategoryIds }
        lockedCategoryIds = content.lockedCategoryIds
        val verified = auth.user?.emailVerified == true
        val lostVerification = verifiedForContent && !verified
        if (lostVerification) categorySettings.dismiss()
        verifiedForContent = verified
        sharing.dismissProtectedContent(lockedCategoryIds)
        val page = workspacePage
        when (page?.destination) {
            WorkspacePage.INVITATIONS -> if (!verified) showPersonalScreen()
            WorkspacePage.SYNC_ISSUES -> if (newLocks || lostVerification) {
                sharing.closeSyncIssue()
                page.view.render(loading = true)
                page.refreshSyncIssues()
            }
            null -> Unit
        }
        categoryDialogs.entries.removeAll { (dialog, cid) ->
            if (cid in lockedCategoryIds) dialog.dismiss()
            !dialog.isShowing
        }
        tasks = content.tasks
        taskDetailDialog?.refresh(tasks, lockedCategoryIds)
        updateCategoryOptions(content.categories)
        refreshReminderInbox()
    }

    private fun updateCategoryOptions(options: List<WorkspaceCategory>) {
        categoryOptions = options
        val selected = category ?: return
        selectHomeCategory(options.firstOrNull { it.ref == selected })
    }

    private fun selectHomeCategory(item: WorkspaceCategory?) {
        category = item?.ref
        categoryLabel = item?.label
        categoryWritable = item?.role != "VIEWER"
    }

    private fun showHomeCategoryPicker() {
        val options = categoryOptions
        val popup = PopupMenu(this, binding.categoryPicker, Gravity.END)
        popup.menu.add(0, 0, 0, R.string.home_category_all).isChecked = category == null
        options.forEachIndexed { index, item ->
            val id = index + 1
            popup.menu.add(0, id, id, item.label).isChecked = item.ref == category
        }
        popup.menu.setGroupCheckable(0, true, true)
        popup.setOnMenuItemClickListener { item ->
            val selected = options.getOrNull(item.itemId - 1)?.ref
            if (selected != null && !requireCategoryAccess(selected.id)) return@setOnMenuItemClickListener true
            selectHomeCategory(categoryOptions.firstOrNull { it.ref == selected })
            render()
            true
        }
        popup.show()
    }

    private fun render() {
        val today = LocalDate.now(zone)
        binding.greeting.text = "Xin chào, " + (auth.user?.displayName?.takeIf { it.isNotBlank() } ?: "bạn")
        binding.date.text = today.format(DateTimeFormatter.ofPattern("EEEE, dd/MM/yyyy", Locale.forLanguageTag("vi-VN")))
        val todays = tasks.filter { it.dueAt == null || Instant.ofEpochMilli(it.dueAt).atZone(zone).toLocalDate() == today }
        val completed = todays.count { it.done }
        val percent = if (todays.isEmpty()) 0 else completed * 100 / todays.size
        binding.progressLabel.text = "$completed/${todays.size} công việc"
        binding.progressPercent.text = "$percent%"
        binding.progress.progress = percent
        binding.filters.removeAllViews()
        TaskFilter.entries.forEach { option ->
            val button = TextView(this).apply {
                text = option.label; textSize = 11f; gravity = Gravity.CENTER
                setTextColor(if (filter == option && selectedDate == null) Color.WHITE else muted)
                background = rounded(if (filter == option && selectedDate == null) brand else Color.TRANSPARENT, 9)
                isSelected = filter == option && selectedDate == null
                setOnClickListener { filter = option; selectedDate = null; render() }
            }
            binding.filters.addView(button, LinearLayout.LayoutParams(0, -1, 1f))
        }
        binding.addTask.visibility = if (category != null && !categoryWritable) View.GONE else View.VISIBLE
        val categoryName = categoryLabel ?: getString(R.string.home_category_all)
        binding.categoryPicker.text = categoryName
        binding.categoryPicker.contentDescription = getString(R.string.home_category_picker, categoryName)
        val query = binding.query.text.toString().trim()
        val visible = tasks.filter { task ->
            filter.includesHomeTask(task, category, selectedDate, today, zone) &&
                (query.isEmpty() || task.title.contains(query, true) || task.description.contains(query, true))
        }
        binding.sectionTitle.text = selectedDate?.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) ?: when (filter) {
            TaskFilter.ALL -> getString(R.string.home_all_tasks)
            TaskFilter.TODAY -> "Công việc hôm nay"
            TaskFilter.WEEK -> "Công việc 7 ngày tới"
            TaskFilter.OVERDUE -> "Công việc quá hạn"
            TaskFilter.DONE -> "Đã hoàn thành"
        }
        binding.count.text = getString(R.string.home_task_count, visible.size)
        binding.taskList.removeAllViews()
        visible.forEach { addRow(it) }
        binding.empty.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
        binding.empty.text = when {
            loading -> "Đang tải công việc…"
            failed -> "Không thể đọc dữ liệu.\nChạm để thử lại."
            query.isNotEmpty() -> "Không tìm thấy công việc phù hợp."
            !categoryWritable -> "Chưa có công việc nào."
            else -> "Chưa có công việc nào.\nNhấn + để bắt đầu ngày của bạn."
        }
        binding.addTask.isEnabled = !loading && !failed
        populateNavigation(binding.navigation, selectedNavigation, -1)
        renderBadgeViews()
    }

    private fun addRow(task: HomeTask) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP
            setPadding(dp(8), dp(10), dp(14), dp(10)); background = rounded(Color.WHITE, 16, Color.rgb(232, 234, 240))
            isClickable = true; isFocusable = true
            setOnClickListener { showTaskDetail(task) }
            setOnLongClickListener { if (task.canEdit) confirmDelete(task); task.canEdit }
        }
        val check = CheckBox(this).apply {
            isChecked = task.done
            isEnabled = task.canEdit
            setButtonDrawable(R.drawable.task_checkbox)
            buttonTintList = null
            contentDescription = if (task.done) "Bỏ hoàn thành ${task.title}" else "Hoàn thành ${task.title}"
            setOnClickListener { isEnabled = false; repository.toggle(task) { changed(task, it) } }
        }
        row.addView(check, LinearLayout.LayoutParams(dp(40), dp(48)))
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, 0) }
        content.addView(taskTitleLabel(task, 14f))
        content.addView(label(taskMeta(task), 11f, muted).apply { setPadding(0, dp(7), 0, dp(7)) })
        val badgeColor = when (task.priority) { 3 -> 0xFFFCE9EC.toInt(); 1 -> 0xFFE6F3EC.toInt(); else -> 0xFFFFF2D8.toInt() }
        val badge = label(when (task.priority) { 3 -> "Cao"; 1 -> "Thấp"; else -> "Trung bình" }, 10f,
            when (task.priority) { 3 -> 0xFFB94662.toInt(); 1 -> 0xFF468466.toInt(); else -> 0xFF9B762E.toInt() }).apply {
            background = rounded(badgeColor, 5); setPadding(dp(6), dp(3), dp(6), dp(3))
        }
        content.addView(badge, LinearLayout.LayoutParams(-2, -2))
        row.addView(content, LinearLayout.LayoutParams(0, -2, 1f))
        binding.taskList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
    }

    private fun taskMeta(task: HomeTask): String {
        val date = task.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone) }
        val due = when {
            date == null -> "Không có hạn"
            date.toLocalDate() == LocalDate.now(zone) -> "Hôm nay, " + date.format(DateTimeFormatter.ofPattern("HH:mm"))
            else -> date.format(DateTimeFormatter.ofPattern("dd/MM, HH:mm"))
        }
        return listOf(due, task.category, "${task.sourceIcon} ${task.syncLabel}").filter { it.isNotBlank() }.joinToString(" · ")
    }

    private fun populateNavigation(bar: LinearLayout, selected: Int, itemHeight: Int) {
        bar.removeAllViews()
        listOf("Trang chủ" to R.drawable.ic_home, "Lịch" to R.drawable.ic_calendar, "Danh mục" to R.drawable.ic_grid, "Cá nhân" to R.drawable.ic_person).forEachIndexed { index, (name, icon) ->
            val tint = if (selected == index) brand else muted
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                contentDescription = name; isClickable = true; isFocusable = true; isSelected = selected == index
                setOnClickListener {
                    val leavingWorkspacePage = workspacePage != null
                    closeWorkspacePage()
                    reminderRefresh = null
                    returnFromNotification = null
                    when (index) {
                        0 -> showHomeScreen()
                        1 -> selectCalendarDate()
                        2 -> {
                            if (leavingWorkspacePage) showCategoryScreen(categoryOptions)
                            selectCategory()
                        }
                        3 -> showPersonalScreen()
                    }
                }
            }
            val iconView = ImageView(this).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(tint)
            }
            if (icon == R.drawable.ic_person) {
                item.id = R.id.personalNavigation
                val iconFrame = FrameLayout(this)
                iconFrame.addView(iconView, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
                iconFrame.addView(
                    newCountBadge(R.id.personalNavigationBadge),
                    FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END)
                )
                item.addView(iconFrame, LinearLayout.LayoutParams(dp(54), dp(22)))
            } else {
                item.addView(iconView, LinearLayout.LayoutParams(dp(22), dp(22)))
            }
            item.addView(label(name, 10f, tint).apply { gravity = Gravity.CENTER; setPadding(0, dp(5), 0, 0) })
            bar.addView(item, LinearLayout.LayoutParams(0, itemHeight, 1f))
        }
    }

    private fun selectCalendarDate() {
        showCalendarScreen(selectedDate ?: LocalDate.now(zone))
    }

    private fun showHomeScreen(item: WorkspaceCategory? = null) {
        if (item != null && !requireCategoryAccess(item.ref.id, item.role != "OWNER")) return
        selectedNavigation = 0
        trashRefresh = null
        selectHomeCategory(item)
        selectedDate = null
        calendarRefresh = null
        searchRefresh = null
        setContentView(binding.root)
        render()
    }

    private fun showSearchScreen() {
        searchPageOpen = true
        calendarRefresh = null
        val bg = Color.rgb(246, 247, 251)
        val white = Color.WHITE
        val line = Color.rgb(218, 222, 234)
        var statusFilter = 0 // all, open, done
        var priorityFilter = 0 // all, high, medium, low
        var categoryFilter: CategoryRef? = null
        var sortFilter = 0 // due date, priority, title
        var categoryNames = emptyList<WorkspaceCategory>()

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val scroll = ScrollView(this).apply { clipToPadding = false; isFillViewport = true }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(36), dp(24), dp(28)) }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val back = TextView(this).apply {
            text = "‹"; textSize = 38f; gravity = Gravity.CENTER; setTextColor(ink)
            isClickable = true; setOnClickListener { searchPageOpen = false; showHomeScreen() }
        }
        header.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(label("Tìm kiếm & bộ lọc", 22f, ink, true).apply { setPadding(dp(8), 0, 0, 0) })
        content.addView(header)

        val searchBox = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; background = rounded(white, 14, brand)
            setPadding(dp(14), 0, dp(12), 0)
        }
        searchBox.addView(label("⌕", 26f, brand), LinearLayout.LayoutParams(dp(32), dp(54)))
        val query = EditText(this).apply {
            hint = "Tìm công việc"; textSize = 16f; setTextColor(ink); setSingleLine(true)
            setPadding(dp(8), dp(10), dp(8), dp(10)); background = null
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        searchBox.addView(query, LinearLayout.LayoutParams(0, dp(54), 1f))
        val clear = TextView(this).apply {
            text = "⊗"; textSize = 22f; setTextColor(muted); gravity = Gravity.CENTER
            isClickable = true; setOnClickListener { query.text.clear() }
        }
        searchBox.addView(clear, LinearLayout.LayoutParams(dp(32), dp(48)))
        content.addView(searchBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22); bottomMargin = dp(18) })

        val filterGroups = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(filterGroups)
        val resultsHeader = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(18), 0, dp(14)) }
        resultsHeader.addView(label("Kết quả tìm kiếm", 18f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        val resultCount = label("0 công việc", 13f, muted)
        resultsHeader.addView(resultCount)
        content.addView(resultsHeader)
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(results)
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun addChoiceGroup(title: String, values: List<String>, selected: Int, onSelect: (Int) -> Unit) {
            filterGroups.addView(label(title, 14f, ink, true).apply { setPadding(0, dp(2), 0, dp(8)) })
            val flow = ChipFlowLayout(this)
            values.forEachIndexed { index, value ->
                val active = selected == index
                val chip = TextView(this).apply {
                    text = value; textSize = 12f; gravity = Gravity.CENTER; includeFontPadding = false
                    setPadding(dp(12), dp(8), dp(12), dp(8)); setTextColor(if (active) brand else muted)
                    background = rounded(if (active) Color.rgb(235, 239, 255) else white, 10, if (active) brand else line)
                    isClickable = true; isFocusable = true; setOnClickListener { onSelect(index) }
                }
                flow.addView(chip)
            }
            filterGroups.addView(flow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        }

        fun renderSearch() {
            filterGroups.removeAllViews()
            addChoiceGroup("Trạng thái", listOf("Tất cả", "Chưa xong", "Đã xong"), statusFilter) { statusFilter = it; renderSearch() }
            addChoiceGroup("Ưu tiên", listOf("Tất cả", "Cao", "Trung bình", "Thấp"), priorityFilter) { priorityFilter = it; renderSearch() }
            val selectedCategoryIndex = categoryFilter?.let { categoryNames.indexOfFirst { item -> item.ref == it } }?.takeIf { it >= 0 }?.plus(1) ?: 0
            addChoiceGroup("Danh mục", listOf("Tất cả") + categoryNames.map { it.label }, selectedCategoryIndex) {
                categoryFilter = if (it == 0) null else categoryNames[it - 1].ref
                renderSearch()
            }
            addChoiceGroup("Sắp xếp theo", listOf("Ngày hạn", "Ưu tiên", "Tên A–Z"), sortFilter) { sortFilter = it; renderSearch() }

            val needle = query.text.toString().trim()
            val filtered = tasks.filter { task ->
                (statusFilter == 0 || (statusFilter == 1 && !task.done) || (statusFilter == 2 && task.done)) &&
                    (priorityFilter == 0 || task.priority == 4 - priorityFilter) &&
                    (categoryFilter == null || task.categoryRef() == categoryFilter) &&
                    (needle.isEmpty() || task.title.contains(needle, true) || task.description.contains(needle, true))
            }
            val ordered = when (sortFilter) {
                1 -> filtered.sortedWith(compareByDescending<HomeTask> { it.priority }.thenBy { it.dueAt ?: Long.MAX_VALUE })
                2 -> filtered.sortedBy { it.title.lowercase(Locale.ROOT) }
                else -> filtered.sortedWith(compareBy<HomeTask> { it.dueAt ?: Long.MAX_VALUE }.thenByDescending { it.priority })
            }
            resultCount.text = "${ordered.size} công việc"
            results.removeAllViews()
            if (ordered.isEmpty()) {
                results.addView(label(if (needle.isEmpty()) "Không có công việc phù hợp với bộ lọc." else "Không tìm thấy công việc phù hợp.", 14f, muted).apply { setPadding(dp(4), dp(16), dp(4), dp(20)) })
            } else ordered.forEach { task ->
                val overdue = !task.done && task.dueAt?.let { it < System.currentTimeMillis() } == true
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP; background = rounded(white, 18, line)
                    setPadding(dp(12), dp(12), dp(14), dp(12)); isClickable = true; isFocusable = true
                    setOnClickListener { showTaskDetail(task) }
                }
                val check = CheckBox(this).apply {
                    isChecked = task.done; isEnabled = task.canEdit; setButtonDrawable(R.drawable.task_checkbox); buttonTintList = null
                    contentDescription = if (task.done) "Bỏ hoàn thành ${task.title}" else "Hoàn thành ${task.title}"
                    setOnClickListener {
                        isEnabled = false
                        repository.toggle(task) { result ->
                            if (result.isFailure) showTaskUpdateError(task, result.exceptionOrNull())
                            refreshTasks()
                        }
                    }
                }
                card.addView(check, LinearLayout.LayoutParams(dp(40), dp(40)))
                val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(2), 0, 0) }
                details.addView(taskTitleLabel(task, 15f))
                val dueLabel = task.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).format(DateTimeFormatter.ofPattern("dd/MM, HH:mm")) } ?: "Không có hạn"
                details.addView(label(listOf(dueLabel, task.category, "${task.sourceIcon} ${task.syncLabel}").filter { it.isNotBlank() }.joinToString(" · "), 12f, if (overdue) Color.rgb(205, 72, 85) else muted).apply { setPadding(0, dp(9), 0, dp(8)) })
                val badges = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val badgeFill = when (task.priority) { 3 -> Color.rgb(252, 233, 236); 1 -> Color.rgb(231, 244, 237); else -> Color.rgb(255, 243, 220) }
                val badgeText = when (task.priority) { 3 -> Color.rgb(190, 66, 82); 1 -> Color.rgb(57, 133, 99); else -> Color.rgb(157, 111, 35) }
                badges.addView(label(when (task.priority) { 3 -> "Cao"; 1 -> "Thấp"; else -> "Trung bình" }, 11f, badgeText).apply {
                    background = rounded(badgeFill, 7); setPadding(dp(8), dp(4), dp(8), dp(4))
                })
                if (overdue) badges.addView(label("Quá hạn", 11f, Color.rgb(205, 72, 85)).apply { setPadding(dp(8), dp(3), 0, dp(3)) })
                details.addView(badges)
                card.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                results.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            }
        }
        query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { renderSearch() }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        searchRefresh = { renderSearch() }
        renderSearch()
        setContentView(root)
        repository.categories { result -> result.onSuccess { names ->
            if (searchPageOpen) { categoryNames = names; renderSearch() }
        } }
    }

    private fun showCalendarScreen(date: LocalDate) {
        selectedDate = date
        selectedNavigation = 1
        val bg = Color.rgb(246, 247, 251)
        val white = Color.WHITE
        val line = Color.rgb(218, 222, 234)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val scroll = ScrollView(this).apply { clipToPadding = false; isFillViewport = true }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(48), dp(24), dp(24)) }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(label("Lịch", 24f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_calendar)
            imageTintList = ColorStateList.valueOf(brand)
            contentDescription = "Chọn ngày"
            isClickable = true; isFocusable = true
            setOnClickListener {
                val current = selectedDate ?: LocalDate.now(zone)
                DatePickerDialog(this@HomeActivity, { _, year, month, day ->
                    showCalendarScreen(LocalDate.of(year, month + 1, day))
                }, current.year, current.monthValue - 1, current.dayOfMonth).show()
            }
        }, LinearLayout.LayoutParams(dp(44), dp(48)))
        content.addView(header)

        val monthRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(24), 0, dp(18))
        }
        val monthTitle = label("", 21f, ink, true)
        monthRow.addView(monthTitle, LinearLayout.LayoutParams(0, -2, 1f))
        val previousWeek = TextView(this).apply {
            text = "‹"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(muted)
            contentDescription = "Tuần trước"
            isFocusable = true
        }
        val nextWeek = TextView(this).apply {
            text = "›"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(muted)
            contentDescription = "Tuần sau"
            isFocusable = true
        }
        monthRow.addView(previousWeek, LinearLayout.LayoutParams(dp(42), dp(42)))
        monthRow.addView(nextWeek, LinearLayout.LayoutParams(dp(42), dp(42)))
        content.addView(monthRow)

        val weekStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        content.addView(weekStrip, LinearLayout.LayoutParams(-1, dp(96)))
        val dayHeading = label("", 18f, ink, true)
        val taskCount = label("", 13f, muted)
        val dayHeader = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(26), 0, dp(16)) }
        dayHeader.addView(dayHeading, LinearLayout.LayoutParams(0, -2, 1f))
        dayHeader.addView(taskCount)
        content.addView(dayHeader)
        val timeline = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(timeline)
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun renderCalendar() {
            val selected = selectedDate ?: LocalDate.now(zone)
            val month = selected.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.forLanguageTag("vi-VN"))
            monthTitle.text = "${month.replaceFirstChar { it.titlecase(Locale.forLanguageTag("vi-VN")) }}, ${selected.year}"
            weekStrip.removeAllViews()
            val start = selected.with(java.time.DayOfWeek.MONDAY)
            val weekdayLabels = listOf("T2", "T3", "T4", "T5", "T6", "T7", "CN")
            repeat(7) { index ->
                val day = start.plusDays(index.toLong())
                val isSelected = day == selected
                val dateTasks = tasks.filter { it.dueAt?.let { due -> Instant.ofEpochMilli(due).atZone(zone).toLocalDate() == day } == true }
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    background = rounded(if (isSelected) brand else white, 15)
                    isClickable = true; isFocusable = true
                    contentDescription = "${day.dayOfMonth} ${day.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.forLanguageTag("vi-VN"))}"
                    setOnClickListener { selectedDate = day; renderCalendar() }
                }
                cell.addView(label(weekdayLabels[index], 11f, if (isSelected) Color.WHITE else muted).apply { gravity = Gravity.CENTER })
                cell.addView(label(day.dayOfMonth.toString(), 18f, if (isSelected) Color.WHITE else ink, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(7), 0, 0) })
                cell.addView(label(if (dateTasks.isNotEmpty()) "•" else " ", 10f, if (isSelected) Color.WHITE else brand).apply { gravity = Gravity.CENTER })
                weekStrip.addView(cell, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(5) })
            }
            dayHeading.text = selected.format(DateTimeFormatter.ofPattern("EEEE, dd MMMM", Locale.forLanguageTag("vi-VN")))
                .replaceFirstChar { it.titlecase(Locale.forLanguageTag("vi-VN")) }
            val dayTasks = tasks.filter { it.dueAt?.let { due -> Instant.ofEpochMilli(due).atZone(zone).toLocalDate() == selected } == true }
                .sortedBy { it.dueAt }
            taskCount.text = "${dayTasks.size} công việc"
            timeline.removeAllViews()
            if (dayTasks.isEmpty()) {
                timeline.addView(label("Không có công việc trong ngày này.", 14f, muted).apply { setPadding(0, dp(20), 0, dp(12)) })
            } else {
                dayTasks.forEach { task ->
                    val time = Instant.ofEpochMilli(requireNotNull(task.dueAt)).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
                    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP; setPadding(0, 0, 0, dp(18)) }
                    row.addView(label(time, 12f, brand, true).apply { setPadding(dp(3), dp(14), dp(8), 0) }, LinearLayout.LayoutParams(dp(58), -1))
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP; background = rounded(white, 18, line)
                        setPadding(dp(12), dp(12), dp(12), dp(12)); isClickable = true; isFocusable = true
                        setOnClickListener { showTaskDetail(task) }
                    }
                    val check = CheckBox(this).apply {
                        isChecked = task.done; isEnabled = task.canEdit; setButtonDrawable(R.drawable.task_checkbox); buttonTintList = null
                        contentDescription = if (task.done) "Bỏ hoàn thành ${task.title}" else "Hoàn thành ${task.title}"
                        setOnClickListener {
                            isEnabled = false
                            repository.toggle(task) { result ->
                                if (result.isFailure) showTaskUpdateError(task, result.exceptionOrNull())
                                repository.load { loaded ->
                                    loaded.onSuccess { tasks = it; render(); renderCalendar() }
                                }
                            }
                        }
                    }
                    card.addView(check, LinearLayout.LayoutParams(dp(38), dp(40)))
                    val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(2), 0, 0) }
                    details.addView(taskTitleLabel(task, 15f))
                    details.addView(label(listOf(selected.format(DateTimeFormatter.ofPattern("dd/MM")), task.category).filter { it.isNotBlank() }.joinToString(" · "), 12f, muted).apply { setPadding(0, dp(8), 0, dp(8)) })
                    val (badgeColor, badgeText) = when (task.priority) {
                        3 -> Color.rgb(252, 233, 236) to Color.rgb(190, 66, 82)
                        1 -> Color.rgb(231, 244, 237) to Color.rgb(57, 133, 99)
                        else -> Color.rgb(255, 243, 220) to Color.rgb(157, 111, 35)
                    }
                    details.addView(label(when (task.priority) { 3 -> "Cao"; 1 -> "Thấp"; else -> "Trung bình" }, 11f, badgeText).apply {
                        background = rounded(badgeColor, 7); setPadding(dp(8), dp(4), dp(8), dp(4))
                    }, LinearLayout.LayoutParams(-2, -2))
                    card.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                    row.addView(card, LinearLayout.LayoutParams(0, -2, 1f))
                    timeline.addView(row)
                }
            }
        }
        previousWeek.setOnClickListener {
            selectedDate = (selectedDate ?: LocalDate.now(zone)).minusWeeks(1)
            renderCalendar()
        }
        nextWeek.setOnClickListener {
            selectedDate = (selectedDate ?: LocalDate.now(zone)).plusWeeks(1)
            renderCalendar()
        }
        calendarRefresh = { renderCalendar() }
        renderCalendar()
        showScreenWithNavigation(root, 1)
    }

    private fun selectCategory() {
        selectedNavigation = 2
        calendarRefresh = null
        repository.loadHome { result ->
            if (isFinishing || isDestroyed || selectedNavigation != 2 || categoryFormOpen ||
                AccountSession.current(this) !== session) return@loadHome
            result.onSuccess {
                applyHomeContent(it)
                showCategoryScreen(it.categories)
            }
                .onFailure { toast("Không thể tải danh mục.") }
        }
    }

    private fun showCategoryScreen(names: List<WorkspaceCategory>) {
        val bg = Color.rgb(246, 247, 251); val white = Color.WHITE
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(48), dp(24), dp(28)) }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(label("Danh mục", 24f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(TextView(this).apply {
            text = "+"; textSize = 32f; gravity = Gravity.CENTER; setTextColor(brand)
            isClickable = true; setOnClickListener { showAddCategoryScreen() }
            contentDescription = "Thêm danh mục"
        }, LinearLayout.LayoutParams(dp(44), dp(48)))
        content.addView(header)
        content.addView(label("${names.size} danh mục · ${tasks.size} công việc", 14f, muted).apply {
            setPadding(0, dp(24), 0, dp(26))
        })
        if (lockedCategoryIds.isNotEmpty()) {
            content.addView(Button(this).apply {
                setText(R.string.category_shared_locked)
                isAllCaps = false
                setTextColor(brand)
                background = rounded(white, 18, Color.rgb(218, 222, 234))
                minHeight = dp(48)
                setOnClickListener { sharing.showVerificationRequired() }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        val grid = android.widget.GridLayout(this).apply { columnCount = 2; useDefaultMargins = false }
        names.forEachIndexed { index, item ->
            val name = item.name
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = rounded(white, 18, Color.rgb(218, 222, 234))
                setPadding(dp(16), dp(16), dp(12), dp(16)); isClickable = true; isFocusable = true
                setOnClickListener { showHomeScreen(item) }
                setOnLongClickListener { showCategoryActions(item); true }
            }
            val iconRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            val icon = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(0, dp(9), 0, dp(9))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                renderCategoryIcon(CategoryIcon.fromKey(item.icon), item.color, 13)
            }
            iconRow.addView(icon, LinearLayout.LayoutParams(dp(42), dp(42), 1f))
            iconRow.addView(TextView(this).apply {
                text = "⋮"; textSize = 22f; gravity = Gravity.CENTER; setTextColor(muted)
                contentDescription = "Tùy chọn danh mục $name"
                isClickable = true; setOnClickListener { showCategoryActions(item) }
            }, LinearLayout.LayoutParams(dp(30), dp(42)))
            card.addView(iconRow)
            val title = if (item.ref.workspace.uid != null && item.role != "OWNER") "$name · " + item.owner else name
            card.addView(label(title, 16f, ink, true).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(16), 0, dp(5))
            })
            val source = when {
                else -> item.role
            }
            card.addView(label("${tasks.count { it.categoryRef() == item.ref }} công việc · $source", 12f, muted))
            val lp = android.widget.GridLayout.LayoutParams().apply {
                width = 0; height = dp(142); columnSpec = android.widget.GridLayout.spec(index % 2, 1f)
                setMargins(if (index % 2 == 0) 0 else dp(7), dp(0), if (index % 2 == 0) dp(7) else 0, dp(8))
            }
            grid.addView(card, lp)
        }
        content.addView(grid)
        content.addView(label("Xem nhanh", 18f, ink, true).apply { setPadding(0, dp(20), 0, dp(16)) })
        val quick = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rounded(white, 18); setPadding(dp(16), dp(6), dp(16), dp(6)) }
        listOf(
            Triple(TaskFilter.TODAY, "☼", "Hôm nay"),
            Triple(TaskFilter.WEEK, "▦", "7 ngày tới"),
            Triple(TaskFilter.OVERDUE, "◷", "Quá hạn"),
            Triple(TaskFilter.DONE, "✓", "Đã hoàn thành")
        ).forEach { (f, symbol, title) ->
            val count = tasks.count { f.includes(it.done, it.dueAt, LocalDate.now(zone), zone) }
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(11), 0, dp(11)); isClickable = true; setOnClickListener { filter = f; showHomeScreen() } }
            row.addView(label(symbol, 20f, if (f == TaskFilter.OVERDUE) Color.rgb(205, 72, 85) else brand), LinearLayout.LayoutParams(dp(34), -2))
            row.addView(label(title, 14f, ink), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(label("$count   ›", 14f, muted, true))
            quick.addView(row)
        }
        content.addView(quick)
        scroll.addView(content); root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        showScreenWithNavigation(root, 2)
    }

    private fun HomeTask.categoryRef() = CategoryRef(WorkspaceRef(workspaceUid), categoryId)

    private fun showCategoryActions(item: WorkspaceCategory) {
        if (!requireCategoryAccess(item.ref.id, item.role != "OWNER")) return
        categorySettings.show(item, ::refreshTasks) {
            if (category == item.ref) selectHomeCategory(null)
            refreshTasks()
        }?.let { categoryDialogs[it] = item.ref.id }
    }

    private fun showAddCategoryScreen() {
        categoryFormOpen = true
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(48), dp(24), dp(24)); setBackgroundColor(Color.rgb(246, 247, 251)) }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply { text = "×"; textSize = 30f; setTextColor(ink); isClickable = true; setOnClickListener { categoryFormOpen = false; selectCategory() } }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(label("Thêm danh mục", 22f, ink, true))
        root.addView(header)
        var appearance = CategoryAppearance()
        val icon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val appearanceRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            addView(icon, LinearLayout.LayoutParams(dp(80), dp(80)))
            addView(label(getString(R.string.category_appearance_choose), 14f, brand, true),
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(14) })
        }
        fun renderAppearance() {
            icon.renderCategoryIcon(appearance.icon, appearance.color.hex, 16)
            appearanceRow.contentDescription = getString(R.string.category_appearance_selection,
                getString(appearance.icon.label), getString(appearance.color.label))
        }
        appearanceRow.setOnClickListener {
            showCategoryAppearancePicker(this, workspaceDialogs, appearance) { selected ->
                appearance = selected
                renderAppearance()
            }
        }
        renderAppearance()
        root.addView(appearanceRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(54) })
        root.addView(label("Nhóm các công việc liên quan để dễ theo dõi và sắp xếp.", 16f, muted).apply { setPadding(0, dp(24), 0, dp(34)) })
        root.addView(label("Tên danh mục", 14f, ink, true))
        val input = EditText(this).apply { setSingleLine(true); hint = "Ví dụ: Sức khỏe"; textSize = 16f; setPadding(dp(14), dp(12), dp(14), dp(12)); background = rounded(Color.WHITE, 14, Color.rgb(214, 219, 231)); filters = arrayOf(InputFilter.LengthFilter(100)) }
        root.addView(input, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(8) })
        root.addView(label("Ví dụ: Sức khỏe, Du lịch, Dự án cá nhân", 12f, muted).apply { setPadding(0, dp(8), 0, dp(30)) })
        val save = Button(this)
        save.apply { text = "Lưu danh mục"; isAllCaps = false; setTextColor(Color.WHITE); background = rounded(brand, 14); setOnClickListener {
            val name = input.text.toString().trim()
            if (name.isEmpty()) { input.error = "Nhập tên danh mục"; return@setOnClickListener }
            isEnabled = false
            val target = WorkspaceRef(repository.currentUid ?: return@setOnClickListener)
            val iconKey = appearance.icon.takeUnless { it == CategoryIcon.PLUS }?.key
            repository.createCategory(name, target, appearance.color.hex, iconKey) { result ->
                if (isFinishing || isDestroyed) return@createCategory
                result.onSuccess {
                    categoryFormOpen = false
                    selectHomeCategory(null)
                    selectedNavigation = 2
                    refreshTasks()
                    selectCategory()
                }.onFailure { error ->
                    save.isEnabled = true
                    val message = error.message ?: "Không thể lưu danh mục."
                    workspaceDialogs.notice(message, error = true)
                }
            }
        } }
        root.addView(save, LinearLayout.LayoutParams(-1, dp(58)))
        setContentView(root)
    }

    private fun showScreenWithNavigation(root: LinearLayout, selected: Int, includeTopInset: Boolean = false) {
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setBackgroundColor(Color.WHITE); setPadding(0, dp(8), 0, dp(8)) }
        populateNavigation(bar, selected, dp(56))
        root.addView(bar)
        setContentView(root)
        applyInsets(root, includeTop = includeTopInset)
        renderBadgeViews()
    }

    private fun signOutWorkspace() {
        auth.signOut()
        openEntrance()
    }

    private fun openEntrance(reminderRequest: Intent? = null) {
        val next = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        if (reminderRequest != null) next.setAction(reminderRequest.action).setData(reminderRequest.data)
        startActivity(next)
        finish()
    }

    private fun showTaskDetail(task: HomeTask) {
        if (!requireCategoryAccess(task.categoryId, task.isCategoryShared)) return
        taskDetailDialog?.dialog?.dismiss()
        taskDetailDialog = TaskDetailDialog.show(this, task, repository,
            onEdit = ::editTask,
            onDelete = { dialog, current -> confirmDelete(current) { dialog.dismiss() } },
            onChanged = { refreshTasks() },
            onVerificationRequired = sharing::showVerificationRequired,
            onDismissed = { if (taskDetailDialog?.dialog === it) taskDetailDialog = null })
    }

    private fun requireCategoryAccess(categoryId: String, knownShared: Boolean = false): Boolean {
        if (categoryId in lockedCategoryIds || knownShared && auth.user?.emailVerified != true) {
            sharing.showVerificationRequired()
            return false
        }
        return true
    }

    private fun editTask(task: HomeTask?) {
        if (task == null) {
            val target = category
            if (target != null && !requireCategoryAccess(target.id)) return
            if (target != null && !categoryWritable) return
            startActivity(Intent(this, AddTaskActivity::class.java).apply {
            })
            return
        }
        if (!requireCategoryAccess(task.categoryId, task.isCategoryShared) || !task.canEdit) return
        val dialog = EditTaskDialog.show(this, task, repository,
            onDelete = { dialog -> confirmDelete(task) { dialog.dismiss() } },
            onVerificationRequired = sharing::showVerificationRequired,
            onSaved = { refreshTasks() })
        categoryDialogs[dialog] = task.categoryId
    }
    private fun confirmDelete(task: HomeTask, onDeleted: () -> Unit = {}) {
        if (!requireCategoryAccess(task.categoryId, task.isCategoryShared) || !task.canEdit) return
        val dialog = DeleteTaskDialog.show(this, task, repository, sharing::showVerificationRequired) {
            onDeleted()
            refreshTasks()
        }
        categoryDialogs[dialog] = task.categoryId
    }

    private fun refreshTasks() {
        repository.loadHome { result ->
            if (isFinishing || isDestroyed || AccountSession.current(this) !== session) return@loadHome
            result.fold({
                applyHomeContent(it)
                renderCurrentTasks()
            }, { failed = true; toast("Không thể tải lại công việc.") })
        }
    }

    private fun renderCurrentTasks() {
        render()
        if (workspacePage == null && selectedNavigation == 2 && !categoryFormOpen) showCategoryScreen(categoryOptions)
        calendarRefresh?.invoke()
        searchRefresh?.invoke()
    }

    private fun changed(task: HomeTask, result: Result<Unit>) {
        if (isFinishing || isDestroyed) return
        if (result.isFailure) showTaskUpdateError(task, result.exceptionOrNull())
        reload()
    }

    private fun showTaskUpdateError(task: HomeTask, error: Throwable?) {
        if (sharing.showVerificationFailure(error)) return
        val message = "Không thể cập nhật công việc. Vui lòng thử lại."
        if (task.workspaceUid != null) workspaceDialogs.notice(message, error = true) else toast(message)
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun taskTitleLabel(task: HomeTask, size: Float) = label(task.title, size, ink, true).apply {
        setCompletedTitleStyle(task.done)
    }
    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun rounded(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat(); stroke?.let { setStroke(dp(1), it) }
    }
    private fun toast(value: String) { Toast.makeText(this, value, Toast.LENGTH_LONG).show() }


    private fun openNotificationPage(onBack: () -> Unit) {
        returnFromNotification = onBack
        showNotificationScreen()
    }

    private fun closeNotificationPage() {
        val onBack = returnFromNotification
        reminderRefresh = null
        returnFromNotification = null
        if (onBack != null) onBack() else showHomeScreen()
    }

    private fun showNotificationScreen() {
        val bg = Color.rgb(246, 247, 251)
        val white = Color.WHITE
        val ink = Color.rgb(27, 31, 59)
        val muted = Color.rgb(119, 125, 139)
        val red = Color.rgb(204, 69, 82)
        val border = Color.rgb(216, 221, 233)

        var selectionMode = false
        val selectedReminderIds = mutableSetOf<String>()
        var visibleReminderIds = emptySet<String>()
        var confirmDeleteReminders: ((Set<String>, String) -> Unit)? = null

        fun text(
            value: String,
            size: Float,
            color: Int,
            bold: Boolean = false
        ) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }

        // Thanh tiêu đề
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }

        val back = TextView(this).apply {
            text = "‹"
            textSize = 38f
            setTextColor(ink)
            gravity = Gravity.CENTER
            setPadding(0, 0, dp(12), dp(4))
            setOnClickListener { closeNotificationPage() }
        }

        header.addView(back, LinearLayout.LayoutParams(dp(42), dp(48)))

        val title = text("Thông báo", 23f, ink, true)
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        val selectAction = text("Chọn", 14f, brand, true).apply {
            gravity = Gravity.CENTER; setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener {
                selectionMode = !selectionMode
                if (!selectionMode) selectedReminderIds.clear()
                reminderRefresh?.invoke()
            }
        }
        val deleteAllAction = text("Xóa tất cả", 14f, red, true).apply {
            gravity = Gravity.CENTER; setPadding(dp(8), dp(10), 0, dp(10))
            setOnClickListener {
                if (visibleReminderIds.isEmpty()) return@setOnClickListener
                confirmDeleteReminders?.invoke(visibleReminderIds, "Xóa tất cả thông báo đang hiển thị?")
            }
        }
        header.addView(selectAction)
        header.addView(deleteAllAction)

        root.addView(
            header,
            LinearLayout.LayoutParams(-1, dp(72))
        )

        // Khu vực danh sách có thể cuộn
        val scroll = ScrollView(this).apply {
            clipToPadding = false
            isFillViewport = true
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(24))
        }

        scroll.addView(content)

        root.addView(
            scroll,
            LinearLayout.LayoutParams(-1, 0, 1f)
        )

        // Tiêu đề từng khu vực
        fun addSectionHeader(
            title: String,
            count: Int,
            titleColor: Int,
            titleSize: Float = 18f,
            countColor: Int = titleColor
        ) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            row.addView(
                text(title, titleSize, titleColor, true),
                LinearLayout.LayoutParams(0, -2, 1f)
            )

            row.addView(text("$count công việc", 14f, countColor))

            content.addView(
                row,
                LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(12)
                }
            )
        }

        fun updateSelectionActions() {
            title.text = if (selectionMode) "${selectedReminderIds.size} đã chọn" else "Nhắc nhở"
            selectAction.text = if (selectionMode) "Hủy" else "Chọn"
            deleteAllAction.visibility = if (selectionMode) View.GONE else View.VISIBLE
        }

        fun toggleReminderSelection(taskId: String) {
            if (!selectedReminderIds.add(taskId)) selectedReminderIds.remove(taskId)
            reminderRefresh?.invoke()
        }

        confirmDeleteReminders = { ids, message ->
            if (ids.isNotEmpty()) {
                AlertDialog.Builder(this)
                    .setMessage(message)
                    .setNegativeButton("Hủy", null)
                    .setPositiveButton("Xóa") { _, _ ->
                        val selected = tasks.filter { it.reminderKey() in ids }
                        repository.removeReminders(selected) { result ->
                            result.onSuccess {
                                NotificationPreferences.dismissReminders(this, selected.map { it.reminderKey() }.toSet())
                                selected.forEach { NotificationManagerCompat.from(this).cancel(it.workspaceUid, it.id.hashCode()) }
                                selectedReminderIds.removeAll(ids)
                                selectionMode = false
                                refreshTasks()
                                reminderRefresh?.invoke()
                            }.onFailure {
                                if (!sharing.showVerificationFailure(it)) toast("Không thể hủy một số lịch nhắc.")
                            }
                        }
                    }
                    .show()
            }
        }

        // Thẻ công việc
        fun addReminderCard(task: HomeTask, overdue: Boolean) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                setPadding(dp(12), dp(13), dp(14), dp(13))
                background = rounded(white, 20, border)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (selectionMode) toggleReminderSelection(task.reminderKey()) else showTaskDetail(task)
                }
                setOnLongClickListener {
                    selectionMode = true
                    selectedReminderIds.add(task.reminderKey())
                    reminderRefresh?.invoke()
                    true
                }
                if (task.reminderKey() in selectedReminderIds) background = rounded(Color.rgb(235, 239, 255), 20, brand)
            }

            // Nút hoàn thành hình tròn
            val check = CheckBox(this).apply {
                isChecked = if (selectionMode) task.reminderKey() in selectedReminderIds else task.done
                isEnabled = selectionMode || task.canEdit
                if (!selectionMode) setButtonDrawable(R.drawable.task_checkbox)
                else buttonTintList = ColorStateList.valueOf(brand)
                if (!selectionMode) buttonTintList = null
                contentDescription = if (selectionMode) {
                    "Chọn thông báo ${task.title}"
                } else if (task.done) {
                    "Bỏ hoàn thành ${task.title}"
                } else {
                    "Hoàn thành ${task.title}"
                }

                setOnClickListener {
                    if (selectionMode) {
                        toggleReminderSelection(task.reminderKey())
                        return@setOnClickListener
                    }
                    isEnabled = false

                    repository.toggle(task) { result ->
                        if (isFinishing || isDestroyed) return@toggle

                        if (result.isFailure) {
                            showTaskUpdateError(task, result.exceptionOrNull())
                        }

                        repository.load { loadResult ->
                            if (isFinishing || isDestroyed) return@load

                            loadResult.fold(
                                { tasks = it },
                                { toast("Không thể tải lại công việc.") }
                            )

                            render()
                            reminderRefresh?.invoke()
                        }
                    }
                }
            }

            card.addView(
                check,
                LinearLayout.LayoutParams(dp(44), dp(40))
            )

            // Nội dung công việc
            val details = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(0), dp(2), 0, 0)
            }

            details.addView(
                text(task.title, 15f, ink, true)
            )

            details.addView(
                text(taskMeta(task), 13f, if (overdue) red else muted).apply {
                    setPadding(0, dp(10), 0, dp(9))
                }
            )

            // Nhãn ưu tiên
            val priorityColor: Int
            val priorityBackground: Int
            val priorityText: String

            when (task.priority) {
                3 -> {
                    priorityText = "Cao"
                    priorityColor = Color.rgb(190, 66, 82)
                    priorityBackground = Color.rgb(252, 233, 236)
                }
                1 -> {
                    priorityText = "Thấp"
                    priorityColor = Color.rgb(57, 133, 99)
                    priorityBackground = Color.rgb(231, 244, 237)
                }
                else -> {
                    priorityText = "Trung bình"
                    priorityColor = Color.rgb(157, 111, 35)
                    priorityBackground = Color.rgb(255, 243, 220)
                }
            }

            val badges = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            badges.addView(
                text(priorityText, 11f, priorityColor).apply {
                    background = rounded(priorityBackground, 7)
                    setPadding(dp(9), dp(4), dp(9), dp(4))
                }
            )

            if (overdue) {
                badges.addView(
                    text("Quá hạn", 11f, red).apply {
                        setPadding(dp(8), dp(3), 0, dp(3))
                    }
                )
            }

            details.addView(
                badges,
                LinearLayout.LayoutParams(-2, -2)
            )

            card.addView(
                details,
                LinearLayout.LayoutParams(0, -2, 1f)
            )

            content.addView(
                card,
                LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(12)
                }
            )
        }

        // Tạo lại nội dung khi trạng thái công việc thay đổi
        fun buildReminderContent() {
            content.removeAllViews()

            val now = System.currentTimeMillis()
            val reminderZone = zone
            val today = Instant.ofEpochMilli(now).atZone(reminderZone).toLocalDate()
            val startOfTomorrow = today.plusDays(1).atStartOfDay(reminderZone).toInstant().toEpochMilli()
            val startOfFourthDay = today.plusDays(4).atStartOfDay(reminderZone).toInstant().toEpochMilli()
            val reminders = reminderInbox(now)
            val overdueTasks = mutableListOf<HomeTask>()
            val todayTasks = mutableListOf<HomeTask>()
            val nextThreeDaysTasks = mutableListOf<HomeTask>()
            val nextSevenDaysTasks = mutableListOf<HomeTask>()
            for (task in reminders) {
                val dueAt = checkNotNull(task.dueAt)
                val group = when {
                    dueAt < now -> overdueTasks
                    dueAt < startOfTomorrow -> todayTasks
                    dueAt < startOfFourthDay -> nextThreeDaysTasks
                    else -> nextSevenDaysTasks
                }
                group.add(task)
            }
            val upcomingGroups = listOf(
                "Hôm nay" to todayTasks,
                "3 ngày tới" to nextThreeDaysTasks,
                "7 ngày tới" to nextSevenDaysTasks
            )

            visibleReminderIds = reminders.mapTo(mutableSetOf()) { it.reminderKey() }
            selectedReminderIds.retainAll(visibleReminderIds)
            updateSelectionActions()

            if (selectionMode) {
                val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(14)) }
                actions.addView(text("Chọn mục cần xóa", 13f, muted), LinearLayout.LayoutParams(0, -2, 1f))
                val deleteSelected = text("Xóa đã chọn", 14f, red, true).apply {
                    isEnabled = selectedReminderIds.isNotEmpty()
                    alpha = if (isEnabled) 1f else 0.45f
                    setOnClickListener {
                        val ids = selectedReminderIds.toSet()
                        if (ids.isNotEmpty()) confirmDeleteReminders?.invoke(ids, "Xóa ${ids.size} thông báo đã chọn?")
                    }
                }
                actions.addView(deleteSelected)
                content.addView(actions)
            }

            // Quá hạn
            addSectionHeader(
                "Quá hạn",
                overdueTasks.size,
                red
            )

            if (overdueTasks.isEmpty()) {
                content.addView(
                    text("Không có công việc quá hạn", 13f, muted).apply {
                        setPadding(0, dp(8), 0, dp(22))
                    }
                )
            } else {
                overdueTasks.sortedBy { it.dueAt }.forEach {
                    addReminderCard(it, true)
                }
            }

            // Sắp đến hạn
            content.addView(
                text("Sắp đến hạn", 18f, ink, true),
                LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(14)
                    bottomMargin = dp(14)
                }
            )

            for ((groupTitle, groupTasks) in upcomingGroups) {
                addSectionHeader(groupTitle, groupTasks.size, ink, titleSize = 15f, countColor = muted)
                groupTasks.sortedBy { it.dueAt }.forEach { addReminderCard(it, false) }
            }
            if (upcomingGroups.all { (_, groupTasks) -> groupTasks.isEmpty() }) {
                content.addView(
                    text("Không có công việc sắp đến hạn", 13f, muted)
                        .apply {
                            setPadding(0, dp(8), 0, dp(20))
                        }
                )
            }
            updateReminderCount(reminders, markSeen = true)
        }

        reminderRefresh = ::buildReminderContent
        showScreenWithNavigation(root, selectedNavigation, includeTopInset = true)
        buildReminderContent()
    }

    private fun showProfileEditScreen() {
        profileEditorOpen = true
        val bg = Color.rgb(246, 247, 251)
        val white = Color.WHITE
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(34), dp(20), dp(12)) }
        header.addView(TextView(this).apply {
            text = "×"; textSize = 30f; gravity = Gravity.CENTER; setTextColor(ink)
            isClickable = true; setOnClickListener { profileEditorOpen = false; showPersonalScreen() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(label("Chỉnh sửa hồ sơ", 22f, ink, true).apply { setPadding(dp(8), 0, 0, 0) })
        root.addView(header)

        val user = auth.user
        val currentName = user?.displayName?.takeIf { it.isNotBlank() } ?: "bạn"
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(26), dp(38), dp(26), dp(20)) }
        val avatarFrame = FrameLayout(this)
        val avatarInitials = label(
            currentName.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.takeLast(2).joinToString("") { it.first().uppercase() }.take(2),
            28f, Color.WHITE, true
        ).apply { gravity = Gravity.CENTER; background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(brand) } }
        avatarFrame.addView(avatarInitials, FrameLayout.LayoutParams(dp(112), dp(112), Gravity.CENTER))
        val avatarImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT) }
            clipToOutline = true
            avatar()?.let { saved ->
                runCatching { setImageURI(android.net.Uri.fromFile(saved)) }
            }
        }
        profileAvatarImage = avatarImage
        avatarFrame.addView(avatarImage, FrameLayout.LayoutParams(dp(112), dp(112), Gravity.CENTER))
        val camera = TextView(this).apply {
            text = "📷"; textSize = 18f; gravity = Gravity.CENTER; setTextColor(brand)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE); setStroke(dp(1), Color.rgb(218, 222, 234)) }
            contentDescription = "Chụp ảnh đại diện"
            isClickable = true; isFocusable = true
            setOnClickListener { profileCamera.launch(null) }
        }
        avatarFrame.addView(camera, FrameLayout.LayoutParams(dp(38), dp(38), Gravity.BOTTOM or Gravity.END).apply { rightMargin = dp(4); bottomMargin = dp(4) })
        body.addView(avatarFrame, LinearLayout.LayoutParams(-1, dp(128)))
        body.addView(label("Đổi ảnh đại diện", 14f, brand, true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(32)); isClickable = true
            setOnClickListener { launchProfileAvatarPicker() }
        })

        body.addView(label("Họ và tên", 14f, ink, true))
        val nameInput = EditText(this).apply {
            setSingleLine(true); setText(currentName); textSize = 16f; setTextColor(ink)
            setPadding(dp(14), dp(12), dp(14), dp(12)); background = rounded(white, 14, Color.rgb(214, 219, 231))
            filters = arrayOf(InputFilter.LengthFilter(100))
        }
        body.addView(nameInput, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(8); bottomMargin = dp(24) })

        body.addView(label("Email", 14f, ink, true))
        val emailRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; background = rounded(white, 14, Color.rgb(214, 219, 231)); setPadding(dp(14), 0, dp(14), 0)
        }
        val emailInput = EditText(this).apply {
            setSingleLine(true); setText(user?.email ?: "Chưa đăng nhập"); textSize = 16f; setTextColor(ink)
            isFocusable = false; isClickable = false; isCursorVisible = false; background = null; setPadding(0, dp(12), 0, dp(12))
        }
        emailRow.addView(emailInput, LinearLayout.LayoutParams(0, dp(56), 1f))
        emailRow.addView(label("✉", 20f, muted))
        body.addView(emailRow, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(8) })
        body.addView(label("Email dùng để đăng nhập và khôi phục tài khoản.", 12f, muted).apply { setPadding(0, dp(10), 0, 0) })

        val scroll = ScrollView(this).apply { isFillViewport = true; addView(body) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val save = Button(this).apply {
            text = "Lưu thay đổi"; isAllCaps = false; setTextColor(Color.WHITE); background = rounded(brand, 14)
            setOnClickListener {
                val name = nameInput.text.toString().trim()
                if (name.isEmpty()) { nameInput.error = "Nhập họ và tên"; return@setOnClickListener }
                isEnabled = false
                auth.updateDisplayName(name) { result ->
                    if (isFinishing || isDestroyed) return@updateDisplayName
                    result.fold({
                        profileEditorOpen = false
                        render()
                        showPersonalScreen()
                        toast("Đã cập nhật hồ sơ.")
                    }, { error ->
                        isEnabled = true
                        Toast.makeText(this@HomeActivity, error.message ?: "Không thể cập nhật hồ sơ.", Toast.LENGTH_LONG).show()
                    })
                }
            }
        }
        root.addView(save, LinearLayout.LayoutParams(-1, dp(58)).apply { setMargins(dp(26), dp(8), dp(26), dp(20)) })
        setContentView(root)
    }

    private fun showTrashScreen() {
        val trashSession = session ?: return
        val bg = Color.rgb(246, 247, 251)
        val danger = Color.rgb(194, 65, 79)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12)) }
        val back = TextView(this).apply {
            text = "‹"; textSize = 36f; setTextColor(ink); gravity = Gravity.CENTER
            setOnClickListener { showPersonalScreen() }
        }
        header.addView(back, LinearLayout.LayoutParams(dp(44), dp(48)))
        val heading = TextView(this).apply { text = "Thùng rác"; textSize = 22f; setTextColor(ink); setTypeface(typeface, Typeface.BOLD) }
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        val clear = TextView(this).apply {
            text = "Dọn sạch"; textSize = 14f; setTextColor(danger); gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), 0, dp(10))
        }
        header.addView(clear)
        root.addView(header, LinearLayout.LayoutParams(-1, dp(64)))

        val scroll = ScrollView(this).apply { isFillViewport = true }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(24)) }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        applyInsets(root)

        fun trashIsCurrent() = trashRefresh != null && root.parent != null && !isFinishing && !isDestroyed &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && AccountSession.current(this) === trashSession

        trashRefresh = TrashRefresh(
            isCurrent = ::trashIsCurrent,
            load = repository::trash,
            display = { result ->
                content.removeAllViews()
                result.fold({ deleted ->
                    clear.isEnabled = deleted.any { it.role == "OWNER" }
                    clear.visibility = if (clear.isEnabled) View.VISIBLE else View.GONE
                    if (deleted.isEmpty()) {
                        content.addView(TextView(this).apply {
                            text = "Thùng rác đang trống"; textSize = 15f; setTextColor(muted); gravity = Gravity.CENTER
                            setPadding(dp(12), dp(72), dp(12), dp(24))
                        }, LinearLayout.LayoutParams(-1, -2))
                    } else {
                        content.addView(TextView(this).apply {
                            text = "Task đã xóa vẫn được giữ trên thiết bị cho đến khi bạn khôi phục hoặc xóa vĩnh viễn."
                            textSize = 13f; setTextColor(muted); setPadding(0, 0, 0, dp(14))
                        })
                        deleted.forEach { item ->
                            val card = LinearLayout(this).apply {
                                orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(13), dp(14), dp(12))
                                background = rounded(Color.WHITE, 17, Color.rgb(218, 222, 234))
                            }
                            card.addView(TextView(this).apply {
                                text = item.title; textSize = 16f; setTextColor(ink); setTypeface(typeface, Typeface.BOLD)
                            })
                            card.addView(TextView(this).apply {
                                val deletedDate = java.time.Instant.ofEpochMilli(item.deletedAt).atZone(zone)
                                    .format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
                                text = listOf(item.category, "Đã xóa $deletedDate").filter { it.isNotBlank() }.joinToString(" · "); textSize = 12f; setTextColor(muted)
                                setPadding(0, dp(5), 0, dp(11))
                            })
                            val actions = LinearLayout(this).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
                            val restore = TextView(this).apply {
                                text = "Khôi phục"; textSize = 13f; setTextColor(brand); gravity = Gravity.CENTER
                                setPadding(dp(12), dp(8), dp(12), dp(8)); isClickable = true; isFocusable = true
                                setOnClickListener {
                                    if (!requireCategoryAccess(item.categoryId, item.role != "OWNER")) return@setOnClickListener
                                    fun restoreItem(name: String?, finish: ((String?) -> Unit)? = null) {
                                        repository.trashAction(item, false, name) { restored ->
                                            if (!trashIsCurrent()) return@trashAction
                                            restored.onSuccess {
                                                finish?.invoke(null)
                                                showHomeScreen()
                                                reload()
                                                workspaceDialogs.notice("Đã khôi phục " +
                                                    if (item.entityType == "CATEGORY") "danh mục." else "công việc.")
                                            }.onFailure {
                                                if (sharing.showVerificationFailure(it, { finish?.invoke(null) })) return@onFailure
                                                val message = it.message ?: "Không thể khôi phục mục này."
                                                if (finish != null) finish(message)
                                                else workspaceDialogs.notice(message, error = true)
                                            }
                                        }
                                    }
                                    if (item.entityType == "CATEGORY") {
                                        workspaceDialogs.form("Khôi phục danh mục", "Tên danh mục", "Khôi phục",
                                            value = item.title, maxLength = 100) { name, finish -> restoreItem(name, finish) }
                                            ?.let { categoryDialogs[it] = item.categoryId }
                                    } else restoreItem(null)
                                }
                            }
                            val permanentlyDelete = TextView(this).apply {
                                text = "Xóa vĩnh viễn"; textSize = 13f; setTextColor(danger); gravity = Gravity.CENTER
                                setPadding(dp(12), dp(8), dp(4), dp(8)); isClickable = true; isFocusable = true
                                setOnClickListener {
                                    if (!requireCategoryAccess(item.categoryId)) return@setOnClickListener
                                    workspaceDialogs.confirm(
                                        "Xóa vĩnh viễn?",
                                        item.title + "\nsẽ bị xóa vĩnh viễn. Không thể hoàn tác.",
                                        Action("Xóa vĩnh viễn", Tone.DESTRUCTIVE) {
                                            repository.trashAction(item, true, null) { removed ->
                                                if (!trashIsCurrent()) return@trashAction
                                                removed.onSuccess {
                                                    trashRefresh?.refresh()
                                                    workspaceDialogs.notice("Đã lưu yêu cầu xóa vĩnh viễn để đồng bộ.")
                                                }.onFailure {
                                                    if (!sharing.showVerificationFailure(it)) {
                                                        workspaceDialogs.notice(it.message ?: "Không thể xóa mục này.", error = true)
                                                    }
                                                }
                                            }
                                        })?.let { categoryDialogs[it] = item.categoryId }
                                }
                            }
                            actions.addView(restore)
                            if (item.role == "OWNER") actions.addView(permanentlyDelete)
                            card.addView(actions, LinearLayout.LayoutParams(-1, -2))
                            content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                        }
                    }
                }, { error ->
                    clear.isEnabled = false
                    content.addView(TextView(this).apply {
                        text = error.message ?: "Không thể mở thùng rác."; textSize = 14f; setTextColor(danger)
                    })
                })
            }
        )
        clear.setOnClickListener {
            workspaceDialogs.confirm(
                "Dọn sạch thùng rác?",
                "Các mục bạn sở hữu sẽ bị xóa vĩnh viễn. Không thể hoàn tác.",
                Action("Dọn sạch", Tone.DESTRUCTIVE) {
                    repository.permanentlyDeleteAll { result ->
                        if (!trashIsCurrent()) return@permanentlyDeleteAll
                        result.onSuccess { trashRefresh?.refresh() }
                            .onFailure { workspaceDialogs.notice(it.message ?: "Không thể dọn thùng rác.", error = true) }
                    }
                })
        }
        trashRefresh?.refresh()
    }

    private fun showPersonalScreen() {
        closeWorkspacePage()
        selectedNavigation = 3
        trashRefresh = null
        calendarRefresh = null
        val bg = Color.rgb(246, 247, 251)
        val white = Color.WHITE
        val blue = Color.rgb(80, 100, 238)
        val ink = Color.rgb(27, 31, 59)
        val muted = Color.rgb(119, 125, 139)
        val green = Color.rgb(54, 139, 101)
        val red = Color.rgb(195, 76, 88)
        val line = Color.rgb(240, 242, 247)

        fun text(
            value: String,
            size: Float,
            color: Int,
            bold: Boolean = false
        ) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

        fun card(): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(white, 20)
                setPadding(dp(18), dp(10), dp(6), dp(10))
            }
        }

        fun divider(): View {
            return View(this).apply {
                setBackgroundColor(line)
            }
        }

        fun settingRow(
            icon: String = "",
            title: String,
            isSwitch: Boolean = false,
            checked: Boolean = true,
            danger: Boolean = false,
            summary: TextView? = null,
            @DrawableRes iconRes: Int? = null,
            @IdRes badgeId: Int? = null,
            onSwitchChanged: ((Boolean) -> Unit)? = null
        ): LinearLayout {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(0), dp(12), dp(12), dp(12))
                minimumHeight = dp(64)
            }

            val iconColor = if (danger) red else blue
            val iconBox = if (iconRes != null) {
                ImageView(this).apply {
                    setImageResource(iconRes)
                    imageTintList = ColorStateList.valueOf(iconColor)
                    scaleType = ImageView.ScaleType.CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
            } else {
                text(icon, 22f, iconColor).apply { gravity = Gravity.CENTER }
            }
            iconBox.background = rounded(
                if (danger) Color.rgb(253, 237, 239) else Color.rgb(235, 239, 255),
                12
            )

            row.addView(
                iconBox,
                LinearLayout.LayoutParams(dp(40), dp(40))
            )

            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), 0, dp(6), 0)
            }

            content.addView(
                text(title, 14f, if (danger) red else ink)
            )
            summary?.let { content.addView(it) }

            row.addView(
                content,
                LinearLayout.LayoutParams(0, -2, 1f)
            )

            if (isSwitch) {
                val switch = Switch(this).apply {
                    isChecked = checked
                    thumbTintList = ColorStateList.valueOf(white)
                    trackTintList = ColorStateList.valueOf(
                        if (checked) blue else Color.LTGRAY
                    )

                    setOnCheckedChangeListener { _, isChecked ->
                        trackTintList = ColorStateList.valueOf(
                            if (isChecked) blue else Color.LTGRAY
                        )
                        onSwitchChanged?.invoke(isChecked)
                    }
                }

                row.addView(switch)
            } else {
                badgeId?.let { id ->
                    row.contentDescription = title
                    row.isFocusable = true
                    row.addView(newCountBadge(id), LinearLayout.LayoutParams(-2, -2).apply {
                        marginEnd = dp(8)
                    })
                }
                row.addView(
                    text("›", 28f, Color.rgb(153, 160, 180)).apply {
                        gravity = Gravity.CENTER
                    }
                )
            }

            return row
        }

        val user = auth.user
        val profileName = user?.displayName?.takeIf { it.isNotBlank() } ?: "bạn"
        val completed = tasks.count { it.done }
        val doing = tasks.count { !it.done && it.dueAt?.let {
            Instant.ofEpochMilli(it).atZone(zone).toLocalDate() < LocalDate.now(zone)
        } != true }
        val overdue = tasks.count {
            !it.done && it.dueAt != null &&
                    Instant.ofEpochMilli(it.dueAt).atZone(zone).toLocalDate() < LocalDate.now(zone)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }

        // Nội dung có thể cuộn
        val scroll = ScrollView(this).apply {
            clipToPadding = false
            isFillViewport = true
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(24), dp(22), dp(14))
        }

        // Avatar
        val avatarInitials = TextView(this).apply {
            val name = profileName
            text = name.trim().split(" ")
                .filter { it.isNotEmpty() }
                .takeLast(2)
                .joinToString("") { it.first().uppercase() }
                .take(2)

            textSize = 28f
            setTextColor(white)
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            background = rounded(blue, 100)
        }
        val avatarFrame = FrameLayout(this).apply {
            clipToOutline = true
            background = rounded(blue, 100)
        }
        avatarFrame.addView(avatarInitials, FrameLayout.LayoutParams(-1, -1))
        val avatarImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            visibility = View.GONE
        }
        avatar()?.let { savedAvatar ->
            runCatching {
                avatarImage.setImageURI(android.net.Uri.fromFile(savedAvatar))
                avatarImage.visibility = View.VISIBLE
            }
        }
        avatarFrame.addView(avatarImage, FrameLayout.LayoutParams(-1, -1))
        content.addView(avatarFrame, LinearLayout.LayoutParams(dp(96), dp(96)).apply {
            gravity = Gravity.CENTER
        })

        content.addView(
            text(profileName, 24f, ink, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(14), 0, dp(4))
            }
        )

        content.addView(
            text(user?.email ?: "", 14f, muted).apply {
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(28))
            }
        )

        // Thống kê công việc
        val stats = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rounded(white, 20)
            setPadding(dp(8), dp(20), dp(8), dp(18))
        }

        fun addStat(number: Int, title: String, color: Int) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }

            item.addView(
                text(number.toString(), 27f, color, true).apply {
                    gravity = Gravity.CENTER
                }
            )

            item.addView(
                text(title, 12f, muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(7), 0, 0)
                }
            )

            stats.addView(
                item,
                LinearLayout.LayoutParams(0, -2, 1f)
            )
        }

        addStat(completed, "Hoàn thành", green)
        addStat(doing, "Đang làm", blue)
        addStat(overdue, "Quá hạn", red)

        content.addView(
            stats,
            LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(28)
            }
        )

        // Chỉnh sửa hồ sơ và nhắc nhở
        val accountCard = card()

        accountCard.addView(
            settingRow("♙", "Chỉnh sửa hồ sơ").apply {
                isClickable = true; isFocusable = true
                setOnClickListener { showProfileEditScreen() }
            }
        )

        accountCard.addView(
            divider(),
            LinearLayout.LayoutParams(-1, dp(1))
        )

        accountCard.addView(
            settingRow(title = "Nhắc nhở của tôi", iconRes = R.drawable.ic_bell, badgeId = R.id.personalReminderBadge).apply {
                isClickable = true; isFocusable = true
                setOnClickListener { openNotificationPage { showPersonalScreen() } }
            }
        )

        accountCard.addView(divider(), LinearLayout.LayoutParams(-1, dp(1)))
        accountCard.addView(
            settingRow("▤", "Thùng rác").apply {
                isClickable = true; isFocusable = true
                setOnClickListener { showTrashScreen() }
            }
        )

        content.addView(
            accountCard,
            LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(20)
            }
        )

        // Cài đặt
        val settingsCard = card()

        settingsCard.addView(
            settingRow(
                title = "Bật thông báo",
                isSwitch = true,
                checked = NotificationPreferences.isEnabled(this),
                iconRes = R.drawable.ic_bell,
                onSwitchChanged = { enabled ->

                    NotificationPreferences.setEnabled(this, enabled)
                    AccountSession.current(this)?.let { current ->
                        if (enabled) WorkspaceSync.refreshInvitationNotifications(this, current)
                        else InvitationNotifications.cancel(this, current.uid)
                    }

                    UnifiedTaskRepository.get(this).refreshNotifications { result ->

                        result.onFailure { error ->
                            Toast.makeText(
                                this,
                                "Không thể cập nhật lịch nhắc: ${error.message}",
                                Toast.LENGTH_LONG
                            ).show()
                        }

                    }
                }
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val exactReminderStatus = text("", 12f, muted).apply {
                id = R.id.exact_reminder_status
                setPadding(0, dp(4), 0, 0)
            }
            settingsCard.addView(divider(), LinearLayout.LayoutParams(-1, dp(1)))
            settingsCard.addView(
                settingRow("◷", getString(R.string.exact_reminder_settings), summary = exactReminderStatus).apply {
                    isFocusable = true
                    setOnClickListener { openExactReminderSettings() }
                }
            )
        }

        content.addView(
            settingsCard,
            LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(20)
            }
        )

        // Đăng xuất
        if (user != null) {
            content.addView(card().apply {
                addView(settingRow("✉", getString(WorkspacePage.INVITATIONS.title), badgeId = R.id.personalInvitationBadge).apply {
                    setOnClickListener { openWorkspacePage(WorkspacePage.INVITATIONS) }
                })
                addView(settingRow("↻", getString(WorkspacePage.SYNC_ISSUES.title), badgeId = R.id.personalConflictBadge).apply {
                    setOnClickListener { openWorkspacePage(WorkspacePage.SYNC_ISSUES) }
                })
            })
        }
        val logoutCard = card()

        logoutCard.addView(
            settingRow(
                "⇥",
                "Đăng xuất",
                danger = true
            ).apply {
                setOnClickListener {
                    workspaceDialogs.confirm("Đăng xuất?", "Bạn có chắc chắn muốn đăng xuất khỏi tài khoản không?",
                        Action("Đăng xuất", Tone.DESTRUCTIVE, ::signOutWorkspace))
                }
            }
        )

        // Thêm thẻ đăng xuất vào giao diện
        content.addView(
            logoutCard,
            LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(12)
            }
        )

        scroll.addView(content)

        root.addView(
            scroll,
            LinearLayout.LayoutParams(-1, 0, 1f)
        )

        showScreenWithNavigation(root, 3)
        updateExactReminderStatus()
    }

    private companion object {
        const val STATE_PENDING_REMINDER_URI = "pendingReminderUri"
        const val STATE_PENDING_INVITATION_UID = "pendingInvitationUid"
        const val STATE_WORKSPACE_PAGE = "workspacePage"
        const val STATE_WORKSPACE_PAGE_UID = "workspacePageUid"
    }
}

internal class TrashRefresh(
    private val isCurrent: () -> Boolean,
    private val load: ((Result<List<TrashTask>>) -> Unit) -> Unit,
    private val display: (Result<List<TrashTask>>) -> Unit
) {
    private var loading = false
    private var pending = false

    fun refresh() {
        if (!isCurrent()) return
        if (loading) {
            pending = true
            return
        }
        loading = true
        load { result ->
            loading = false
            val again = pending
            pending = false
            if (!isCurrent()) return@load
            if (again) refresh() else display(result)
        }
    }
}
