package com.finalexam.to_do_list.controller.home

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.finalexam.to_do_list.R
import com.finalexam.to_do_list.view.ChipFlowLayout
import kotlin.math.roundToInt

internal data class WorkspaceCard(
    val title: String,
    val lines: List<String>,
    val actions: List<WorkspaceCardAction> = emptyList(),
    val error: String? = null
)

internal data class WorkspaceCardAction(
    val label: String,
    val emphasized: Boolean = false,
    val enabled: Boolean = true,
    val invoke: () -> Unit
)

internal class WorkspaceListPage(
    context: Context,
    @StringRes title: Int,
    @param:StringRes private val empty: Int,
    back: () -> Unit,
    private val retry: () -> Unit
) : LinearLayout(context) {
    private val brand = ContextCompat.getColor(context, R.color.brand)
    private val ink = ContextCompat.getColor(context, R.color.ink)
    private val secondary = Color.rgb(100, 106, 121)
    private val danger = Color.rgb(167, 50, 62)
    private val border = Color.rgb(216, 221, 233)
    private val content = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(22), dp(18), dp(22), dp(24))
    }

    init {
        id = R.id.workspace_list_page
        orientation = VERTICAL
        setBackgroundColor(ContextCompat.getColor(context, R.color.surface))

        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72)
            setPadding(dp(16), dp(12), dp(20), dp(12))
        }
        val backButton = ImageButton(context).apply {
            setImageResource(R.drawable.ic_detail_back)
            contentDescription = context.getString(R.string.back)
            val ripple = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
            setBackgroundResource(ripple.resourceId)
            setOnClickListener { back() }
        }
        val heading = label(context.getString(title), 23f, ink, bold = true).apply {
            id = R.id.workspace_list_title
            ViewCompat.setAccessibilityHeading(this, true)
        }
        header.addView(backButton, LayoutParams(dp(48), dp(48)))
        header.addView(heading, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val scroll = ScrollView(context).apply {
            clipToPadding = false
            isFillViewport = true
            addView(content)
        }
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun render(
        cards: List<WorkspaceCard> = emptyList(),
        loading: Boolean = false,
        error: String? = null,
        message: String? = null
    ) {
        content.removeAllViews()
        message?.let { addStatus(it, secondary) }
        when {
            error != null -> {
                addStatus(error, danger)
                content.addView(
                    actionButton(WorkspaceCardAction(context.getString(R.string.workspace_dialog_retry), invoke = retry)),
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
                )
            }
            cards.isEmpty() -> addStatus(context.getString(if (loading) R.string.workspace_list_loading else empty), secondary)
        }
        cards.forEach { content.addView(cardView(it), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        }) }
    }

    private fun cardView(card: WorkspaceCard) = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(14), dp(13), dp(14), dp(13))
        background = rounded(Color.WHITE, 20, border)
        addView(label(card.title, 15f, ink, bold = true))
        card.lines.forEach { line ->
            addView(label(line, 13f, secondary), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(5)
            })
        }
        card.error?.let { error ->
            addView(statusLabel(error, danger), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            })
        }
        if (card.actions.isNotEmpty()) {
            val actions = ChipFlowLayout(context).apply {
                card.actions.forEach { addView(actionButton(it)) }
            }
            addView(actions, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        }
    }

    private fun addStatus(message: String, color: Int) {
        content.addView(statusLabel(message, color), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })
    }

    private fun statusLabel(message: String, color: Int) = label(message, 14f, color).apply {
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }

    private fun actionButton(action: WorkspaceCardAction) = Button(context).apply {
        text = action.label
        textSize = 14f
        isAllCaps = false
        setTextColor(if (action.emphasized) Color.WHITE else brand)
        setTypeface(typeface, Typeface.BOLD)
        minimumHeight = dp(48)
        minHeight = dp(48)
        minimumWidth = dp(48)
        minWidth = dp(48)
        setPadding(dp(16), dp(8), dp(16), dp(8))
        backgroundTintList = null
        stateListAnimator = null
        background = RippleDrawable(
            ColorStateList.valueOf(if (action.emphasized) 0x33FFFFFF else 0x225064EE),
            if (action.emphasized) rounded(brand, 12) else rounded(Color.WHITE, 12, brand),
            null
        )
        isEnabled = action.enabled
        alpha = if (isEnabled) 1f else 0.55f
        setOnClickListener { if (isEnabled) action.invoke() }
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun rounded(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
