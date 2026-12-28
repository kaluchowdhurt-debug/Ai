package com.example.device

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.ai.GeminiDeviceAgent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Floating control panel rendered via WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY.
 * - Collapsed state shrinks to a tiny 44dp edge button hugged against the right screen edge
 *   so it NEVER blocks scroll/swipe gestures.
 * - Automatically collapses / turns untouchable during dispatchGesture swipes.
 * - Routes mic listening, command execution, Gemini calls, retries, STOP, and TTS strictly
 *   through ElectronTouchAccessibilityService.
 * - Displays Speech / AI / Action / Total millisecond timing for every command.
 */
class AccessibilityFloatingPanel(
    private val service: ElectronTouchAccessibilityService
) {
    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var rootView: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var edgeButtonContainer: LinearLayout? = null
    private var edgeDotView: View? = null
    private var edgeLabelView: TextView? = null
    private var expandedContainer: LinearLayout? = null
    private var commandInput: EditText? = null
    private var micButton: Button? = null
    private var timingTextView: TextView? = null
    private var logTextView: TextView? = null
    private var confirmContainer: LinearLayout? = null
    private var confirmTitleView: TextView? = null
    private var confirmDetailView: TextView? = null
    private var retryContainer: LinearLayout? = null
    private var retryTitleView: TextView? = null
    private var retryDetailView: TextView? = null
    private var pickerContainer: LinearLayout? = null
    private var pickerTitleView: TextView? = null
    private var pickerChoicesLayout: LinearLayout? = null
    private var headerTitleView: TextView? = null

    private var isExpanded = false
    private var isAttached = false
    private var stateCollectorJob: Job? = null

    // Theme tokens matching Electron AI Obsidian/Cyan dark palette
    private val colorSurface = Color.parseColor("#EE111827")
    private val colorCard = Color.parseColor("#FF161F30")
    private val colorBorder = Color.parseColor("#FF263348")
    private val colorCyan = Color.parseColor("#FF22D3EE")
    private val colorCyanDark = Color.parseColor("#FF04151D")
    private val colorEmerald = Color.parseColor("#FF34D399")
    private val colorCoral = Color.parseColor("#FFEF4444")
    private val colorAmber = Color.parseColor("#FFFBBF24")
    private val colorTextPrimary = Color.parseColor("#FFF1F5F9")
    private val colorTextSecondary = Color.parseColor("#FF94A3B8")

    fun show(): Boolean {
        if (isAttached) return true
        return try {
            val view = buildRootLayout()
            val dm = service.resources.displayMetrics
            val edgeWidthPx = dp(44)
            val lp = WindowManager.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (dm.widthPixels - edgeWidthPx - dp(6)).coerceAtLeast(0)
                y = (dm.heightPixels * 0.36f).toInt()
            }
            windowManager.addView(view, lp)
            rootView = view
            params = lp
            isAttached = true
            isExpanded = false
            updateModeVisibility()
            startObservingServiceState()
            true
        } catch (e: Exception) {
            ElectronTouchAccessibilityService.recordLog("Overlay", "FAILED", e.localizedMessage ?: "Overlay error")
            false
        }
    }

    fun hide() {
        stateCollectorJob?.cancel()
        stateCollectorJob = null
        val view = rootView
        if (view != null && isAttached) {
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        rootView = null
        params = null
        isAttached = false
    }

    fun destroy() {
        hide()
        try {
            scope.cancel()
        } catch (_: Exception) {
        }
    }

    fun setCommandText(text: String) {
        commandInput?.setText(text)
    }

    /**
     * Makes the overlay completely untouchable & transparent during dispatchGesture swipes
     * so it can never block or swallow a gesture.
     */
    fun setTouchPassThrough(enabled: Boolean) {
        val view = rootView ?: return
        val lp = params ?: return
        if (!isAttached) return
        val nextFlags = if (enabled) {
            lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        } else {
            lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        if (nextFlags != lp.flags) {
            lp.flags = nextFlags
            updateWindowLayout()
        }
        view.alpha = if (enabled) 0.25f else 1.0f
    }

    private fun startObservingServiceState() {
        stateCollectorJob?.cancel()
        stateCollectorJob = scope.launch {
            launch {
                ElectronTouchAccessibilityService.actionLog.collect { entries ->
                    val latest = entries.firstOrNull()
                    logTextView?.text = if (latest != null) {
                        "${latest.timestamp} • ${latest.status}: ${latest.detail}"
                    } else {
                        "Ready — tap MIC or type a command"
                    }
                }
            }
            launch {
                ElectronTouchAccessibilityService.lastTiming.collect { snap ->
                    timingTextView?.text = if (snap.totalMs > 0L || snap.speechMs > 0L || snap.aiMs > 0L || snap.actionMs > 0L) {
                        snap.formatCompact()
                    } else {
                        "Speech 0ms • AI 0ms • Action 0ms • Total 0ms"
                    }
                    timingTextView?.setTextColor(if (snap.isError) colorCoral else colorCyan)
                }
            }
            launch {
                ElectronTouchAccessibilityService.isAssistantListening.collect { listening ->
                    if (listening) {
                        micButton?.text = "•••"
                        micButton?.background = roundedBg(colorCoral, dp(10))
                        edgeDotView?.background = roundedBg(colorCoral, dp(6))
                        edgeLabelView?.text = "•••"
                    } else {
                        micButton?.text = "MIC"
                        micButton?.background = roundedBg(colorCard, dp(10), colorCyan, dp(1))
                        edgeDotView?.background = roundedBg(colorEmerald, dp(6))
                        edgeLabelView?.text = "E"
                    }
                }
            }
            launch {
                ElectronTouchAccessibilityService.pendingConfirmation.collect { pending ->
                    if (pending != null) {
                        if (!isExpanded) {
                            isExpanded = true
                            updateModeVisibility()
                        }
                        confirmTitleView?.text = pending.title
                        confirmDetailView?.text = pending.detail
                        confirmContainer?.visibility = View.VISIBLE
                    } else {
                        confirmContainer?.visibility = View.GONE
                    }
                }
            }
            launch {
                GeminiDeviceAgent.pendingRetry.collect { pending ->
                    if (pending != null) {
                        if (!isExpanded) {
                            isExpanded = true
                            updateModeVisibility()
                        }
                        retryTitleView?.text = "Step Failed (${pending.completedCount}/${pending.totalPlanned})"
                        retryDetailView?.text = "${pending.failedStepLabel}: ${pending.failureDetail}"
                        retryContainer?.visibility = View.VISIBLE
                    } else {
                        retryContainer?.visibility = View.GONE
                    }
                }
            }
            launch {
                InstalledAppCache.pendingDisambiguation.collect { pending ->
                    val container = pickerContainer ?: return@collect
                    val choicesLayout = pickerChoicesLayout ?: return@collect
                    choicesLayout.removeAllViews()
                    if (pending != null && pending.options.isNotEmpty()) {
                        if (!isExpanded) {
                            isExpanded = true
                            updateModeVisibility()
                        }
                        pickerTitleView?.text = "Which \"${pending.query}\"? (saves nickname)"
                        pending.options.take(3).forEach { entry ->
                            val btn = Button(service).apply {
                                text = entry.displayLabel
                                isAllCaps = false
                                setTextColor(colorTextPrimary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                typeface = Typeface.DEFAULT_BOLD
                                background = roundedBg(colorCard, dp(10), colorAmber, dp(1))
                                minHeight = dp(44)
                                minimumHeight = dp(44)
                                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                                setPadding(dp(12), dp(6), dp(12), dp(6))
                                layoutParams = LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT
                                ).apply { bottomMargin = dp(6) }
                                setOnClickListener {
                                    isExpanded = false
                                    updateModeVisibility()
                                    ElectronTouchAccessibilityService.resolvePendingAppChoice(service, entry)
                                }
                            }
                            choicesLayout.addView(btn)
                        }
                        container.visibility = View.VISIBLE
                    } else {
                        container.visibility = View.GONE
                    }
                }
            }
            launch {
                GeminiDeviceAgent.status.collect { agentStatus ->
                    val modeTag = agentStatus.source.ifBlank { "AI" }
                    if (agentStatus.isRunning) {
                        headerTitleView?.text = if (agentStatus.awaitingConfirmation) {
                            "CONFIRM • ${agentStatus.currentStep}/${agentStatus.maxSteps}"
                        } else if (agentStatus.awaitingRetryApproval) {
                            "RETRY? • ${agentStatus.currentStep}/${agentStatus.maxSteps}"
                        } else {
                            "ELECTRON $modeTag • ${agentStatus.currentStep}/${agentStatus.maxSteps}"
                        }
                        if (agentStatus.lastStepSummary.isNotBlank()) {
                            logTextView?.text = agentStatus.lastStepSummary
                        }
                    } else {
                        val msTag = if (agentStatus.totalMs > 0L) " • $modeTag ${agentStatus.totalMs}ms" else " • READY"
                        headerTitleView?.text = "ELECTRON$msTag"
                    }
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildRootLayout(): LinearLayout {
        val root = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
        }

        // --- Collapsed Tiny Edge Button (44x44dp, hugs right edge so swipes are never blocked) ---
        val edgeBtn = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = roundedBg(colorSurface, dp(22), colorCyan, dp(1))
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setOnClickListener {
                isExpanded = true
                updateModeVisibility()
            }
        }
        val dot = View(service).apply {
            background = roundedBg(colorEmerald, dp(4))
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { bottomMargin = dp(2) }
        }
        val eLabel = TextView(service).apply {
            text = "E"
            setTextColor(colorCyan)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        edgeDotView = dot
        edgeLabelView = eLabel
        edgeBtn.addView(dot)
        edgeBtn.addView(eLabel)
        attachDragBehavior(edgeBtn, snapToEdge = true)

        // --- Expanded Control Panel ---
        val panel = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(colorSurface, dp(18), colorBorder, dp(1))
            setPadding(dp(12), dp(10), dp(12), dp(12))
            val panelWidth = (service.resources.displayMetrics.widthPixels - dp(24))
                .coerceIn(dp(290), dp(350))
            layoutParams = LinearLayout.LayoutParams(panelWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        // Header row (drag handle + minimize + close)
        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        val headerTitle = TextView(service).apply {
            text = "ELECTRON • READY"
            setTextColor(colorCyan)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val minBtn = smallHeaderButton("–") {
            setInputFocusable(false)
            hideSoftKeyboard()
            isExpanded = false
            updateModeVisibility()
        }
        val closeBtn = smallHeaderButton("×") {
            setInputFocusable(false)
            hideSoftKeyboard()
            ElectronTouchAccessibilityService.hideFloatingPanel()
        }
        headerTitleView = headerTitle
        header.addView(headerTitle)
        header.addView(minBtn)
        header.addView(closeBtn)
        attachDragBehavior(header, snapToEdge = false)
        panel.addView(header)

        // Timing Breakdown Strip (Speech / AI / Action / Total)
        val timingView = TextView(service).apply {
            text = "Speech 0ms • AI 0ms • Action 0ms • Total 0ms"
            setTextColor(colorCyan)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.MONOSPACE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = roundedBg(colorCard, dp(8), colorBorder, dp(1))
            setPadding(dp(8), dp(5), dp(8), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        timingTextView = timingView
        panel.addView(timingView)

        // Inline Safety Confirmation Card
        val confirmBox = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(Color.parseColor("#FF2A1A06"), dp(12), colorAmber, dp(1))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val cTitle = TextView(service).apply {
            text = "Confirm Action"
            setTextColor(colorAmber)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val cDetail = TextView(service).apply {
            text = ""
            setTextColor(colorTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, dp(2), 0, dp(6))
        }
        val cRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val cancelConfirmBtn = smallActionButton("Cancel", colorCard, colorTextPrimary, colorBorder) {
            ElectronTouchAccessibilityService.cancelPendingAction()
        }
        (cancelConfirmBtn.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8)
        val okConfirmBtn = smallActionButton("Confirm", colorEmerald, colorCyanDark, null) {
            scope.launch { ElectronTouchAccessibilityService.confirmPendingAction() }
        }
        cRow.addView(cancelConfirmBtn)
        cRow.addView(okConfirmBtn)
        confirmBox.addView(cTitle)
        confirmBox.addView(cDetail)
        confirmBox.addView(cRow)
        confirmContainer = confirmBox
        confirmTitleView = cTitle
        confirmDetailView = cDetail
        panel.addView(confirmBox)

        // Inline Retry / Cancel Card
        val retryBox = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(Color.parseColor("#FF2A1115"), dp(12), colorCoral, dp(1))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val rTitle = TextView(service).apply {
            text = "Step Failed"
            setTextColor(colorCoral)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val rDetail = TextView(service).apply {
            text = ""
            setTextColor(colorTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, dp(2), 0, dp(6))
        }
        val rRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val cancelRetryBtn = smallActionButton("Cancel", colorCard, colorTextPrimary, colorBorder) {
            ElectronTouchAccessibilityService.dismissPendingAssistantRetry()
        }
        (cancelRetryBtn.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8)
        val okRetryBtn = smallActionButton("Retry", colorCyan, colorCyanDark, null) {
            ElectronTouchAccessibilityService.retryPendingAssistantStep()
        }
        rRow.addView(cancelRetryBtn)
        rRow.addView(okRetryBtn)
        retryBox.addView(rTitle)
        retryBox.addView(rDetail)
        retryBox.addView(rRow)
        retryContainer = retryBox
        retryTitleView = rTitle
        retryDetailView = rDetail
        panel.addView(retryBox)

        // Inline Top-3 App Disambiguation Picker Card (saves tapped app as persistent nickname)
        val pickerBox = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(Color.parseColor("#FF2A1A06"), dp(12), colorAmber, dp(1))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val pTitle = TextView(service).apply {
            text = "Which app?"
            setTextColor(colorAmber)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6))
        }
        val pChoices = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
        }
        val pCancelRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val pCancelBtn = smallActionButton("Cancel", colorCard, colorTextPrimary, colorBorder) {
            ElectronTouchAccessibilityService.cancelPendingAppChoice()
        }
        pCancelRow.addView(pCancelBtn)
        pickerBox.addView(pTitle)
        pickerBox.addView(pChoices)
        pickerBox.addView(pCancelRow)
        pickerContainer = pickerBox
        pickerTitleView = pTitle
        pickerChoicesLayout = pChoices
        panel.addView(pickerBox)

        // Command input row + RUN + MIC (on-demand only!)
        val inputRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val input = EditText(service).apply {
            hint = "Command or question…"
            setHintTextColor(colorTextSecondary)
            setTextColor(colorTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_GO
            background = roundedBg(colorCard, dp(10), colorBorder, dp(1))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_DOWN) {
                    setInputFocusable(true)
                    requestFocus()
                    showSoftKeyboard(this)
                }
                false
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                    submitCommandFromInput()
                    true
                } else {
                    false
                }
            }
        }
        val runBtn = Button(service).apply {
            text = "RUN"
            isAllCaps = false
            setTextColor(colorCyanDark)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(colorCyan, dp(10))
            minHeight = dp(38)
            minimumHeight = dp(38)
            minWidth = dp(48)
            minimumWidth = dp(48)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            setOnClickListener { submitCommandFromInput() }
        }
        val micBtn = Button(service).apply {
            text = "MIC"
            isAllCaps = false
            setTextColor(colorCyan)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(colorCard, dp(10), colorCyan, dp(1))
            minHeight = dp(38)
            minimumHeight = dp(38)
            minWidth = dp(48)
            minimumWidth = dp(48)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener {
                setInputFocusable(false)
                hideSoftKeyboard()
                ElectronTouchAccessibilityService.toggleAssistantMic()
            }
        }
        commandInput = input
        micButton = micBtn
        inputRow.addView(input)
        inputRow.addView(runBtn)
        inputRow.addView(micBtn)
        panel.addView(inputRow)

        // Quick action chips row
        val chipsScroll = HorizontalScrollView(service).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val chipsRow = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            "Down" to "scroll down",
            "Up" to "scroll up",
            "Thoda ↓" to "thoda neeche",
            "Left" to "scroll left",
            "Right" to "scroll right",
            "Back" to "back",
            "Home" to "home",
            "Recents" to "recents",
            "Close" to "close app"
        ).forEach { (label, cmdText) ->
            val chip = Button(service).apply {
                text = label
                isAllCaps = false
                setTextColor(colorTextPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                background = roundedBg(colorCard, dp(10), colorBorder, dp(1))
                minHeight = dp(34)
                minimumHeight = dp(34)
                minWidth = dp(48)
                minimumWidth = dp(48)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener {
                    isExpanded = false
                    updateModeVisibility()
                    ElectronTouchAccessibilityService.submitAssistantCommand(cmdText, speakReply = false)
                }
            }
            chipsRow.addView(chip)
        }
        chipsScroll.addView(chipsRow)
        panel.addView(chipsScroll)

        // Big red STOP button
        val stopBtn = Button(service).apply {
            text = "STOP ALL ACTIONS"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(colorCoral, dp(12))
            minHeight = dp(44)
            minimumHeight = dp(44)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            setOnClickListener {
                ElectronTouchAccessibilityService.stopAllAssistantWork()
            }
        }
        panel.addView(stopBtn)

        // Latest Action Log Line
        val logView = TextView(service).apply {
            text = "Ready — tap MIC or type a command"
            setTextColor(colorTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            background = roundedBg(colorCard, dp(8), colorBorder, dp(1))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        logTextView = logView
        panel.addView(logView)

        edgeButtonContainer = edgeBtn
        expandedContainer = panel
        root.addView(edgeBtn)
        root.addView(panel)
        return root
    }

    private fun smallActionButton(
        label: String,
        bgColor: Int,
        textColor: Int,
        strokeColor: Int?,
        onClick: () -> Unit
    ): Button = Button(service).apply {
        text = label
        isAllCaps = false
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.DEFAULT_BOLD
        background = roundedBg(bgColor, dp(8), strokeColor, if (strokeColor != null) dp(1) else 0)
        minHeight = dp(34)
        minimumHeight = dp(34)
        setPadding(dp(12), dp(4), dp(12), dp(4))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        setOnClickListener { onClick() }
    }

    private fun smallHeaderButton(label: String, onClick: () -> Unit): Button = Button(service).apply {
        text = label
        isAllCaps = false
        setTextColor(colorTextPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        background = roundedBg(colorCard, dp(8), colorBorder, dp(1))
        minHeight = dp(32)
        minimumHeight = dp(32)
        minWidth = dp(36)
        minimumWidth = dp(36)
        setPadding(dp(8), 0, dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(6) }
        setOnClickListener { onClick() }
    }

    private fun updateModeVisibility() {
        edgeButtonContainer?.visibility = if (isExpanded) View.GONE else View.VISIBLE
        expandedContainer?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        val lp = params ?: return
        val dm = service.resources.displayMetrics
        if (!isExpanded) {
            // Snap compact button cleanly to the closest vertical edge so it stays out of swipe paths
            lp.x = if (lp.x + dp(22) < dm.widthPixels / 2) dp(4) else (dm.widthPixels - dp(48)).coerceAtLeast(0)
        } else {
            lp.x = dp(12)
        }
        updateWindowLayout()
    }

    private fun setInputFocusable(focusable: Boolean) {
        val lp = params ?: return
        val nextFlags = if (focusable) {
            lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (nextFlags != lp.flags) {
            lp.flags = nextFlags
            updateWindowLayout()
        }
    }

    private fun updateWindowLayout() {
        val view = rootView ?: return
        val lp = params ?: return
        if (!isAttached) return
        try {
            windowManager.updateViewLayout(view, lp)
        } catch (_: Exception) {
        }
    }

    private fun showSoftKeyboard(view: View) {
        try {
            val imm = service.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        } catch (_: Exception) {
        }
    }

    private fun hideSoftKeyboard() {
        val view = commandInput ?: return
        try {
            val imm = service.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(view.windowToken, 0)
        } catch (_: Exception) {
        }
    }

    private fun submitCommandFromInput() {
        val text = commandInput?.text?.toString()?.trim().orEmpty()
        commandInput?.setText("")
        setInputFocusable(false)
        hideSoftKeyboard()
        if (text.isNotEmpty()) {
            ElectronTouchAccessibilityService.submitAssistantCommand(text, speakReply = true)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragBehavior(target: View, snapToEdge: Boolean) {
        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var moved = false

        target.setOnTouchListener { _, event ->
            val lp = params ?: return@setOnTouchListener false
            val dm = service.resources.displayMetrics
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = lp.x
                    initialY = lp.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).toInt()
                    val dy = (event.rawY - touchStartY).toInt()
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) {
                        moved = true
                        lp.x = (initialX + dx).coerceIn(0, (dm.widthPixels - dp(44)).coerceAtLeast(0))
                        lp.y = (initialY + dy).coerceIn(dp(40), (dm.heightPixels - dp(96)).coerceAtLeast(dp(40)))
                        updateWindowLayout()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved && snapToEdge) {
                        lp.x = if (lp.x + dp(22) < dm.widthPixels / 2) {
                            dp(4)
                        } else {
                            (dm.widthPixels - dp(48)).coerceAtLeast(0)
                        }
                        updateWindowLayout()
                    } else if (!moved) {
                        target.performClick()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun roundedBg(
        fillColor: Int,
        radiusPx: Int,
        strokeColor: Int? = null,
        strokeWidthPx: Int = 0
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx.toFloat()
        setColor(fillColor)
        if (strokeColor != null && strokeWidthPx > 0) {
            setStroke(strokeWidthPx, strokeColor)
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        service.resources.displayMetrics
    ).toInt()
}
