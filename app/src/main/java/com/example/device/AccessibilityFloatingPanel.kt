package com.example.device

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.InputType
import android.text.TextUtils
import android.util.Log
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
import androidx.core.content.ContextCompat
import com.example.ai.GeminiDeviceAgent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Draggable Floating Control Panel rendered via WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY.
 * Requires ZERO SYSTEM_ALERT_WINDOW permission because it runs inside ElectronTouchAccessibilityService.
 * Includes:
 * - Command input box + Run button
 * - Live Mic button (on-device SpeechRecognizer)
 * - Big red STOP button to halt any action loop immediately
 * - Quick Scroll / Navigation / Close App buttons
 * - Inline Confirmation prompt for send / pay / delete / install actions
 * - Live latest Action Log readout
 */
class AccessibilityFloatingPanel(
    private val service: ElectronTouchAccessibilityService
) {
    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var rootView: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var collapsedContainer: LinearLayout? = null
    private var expandedContainer: LinearLayout? = null
    private var commandInput: EditText? = null
    private var micButton: Button? = null
    private var logTextView: TextView? = null
    private var confirmContainer: LinearLayout? = null
    private var confirmTitleView: TextView? = null
    private var confirmDetailView: TextView? = null
    private var retryContainer: LinearLayout? = null
    private var retryTitleView: TextView? = null
    private var retryDetailView: TextView? = null
    private var pillTitleView: TextView? = null
    private var headerTitleView: TextView? = null

    private var isExpanded = false
    private var isAttached = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListeningSpeech = false
    private var speechStartMs = 0L
    private var stateCollectorJob: Job? = null
    private var commandJob: Job? = null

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
            val widthPx = ViewGroup.LayoutParams.WRAP_CONTENT
            val lp = WindowManager.LayoutParams(
                widthPx,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(16)
                y = dp(140)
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
        stopSpeech()
        commandJob?.cancel()
        commandJob = null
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

    fun stopSpeech() {
        isListeningSpeech = false
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
        micButton?.text = "MIC"
        micButton?.background = roundedBg(colorCard, dp(10), colorCyan, dp(1))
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
                        "Ready for voice or text commands"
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
                GeminiDeviceAgent.status.collect { agentStatus ->
                    val modeTag = agentStatus.source.ifBlank { "AI" }
                    if (agentStatus.isRunning) {
                        val stepText = if (agentStatus.awaitingConfirmation) {
                            "CONFIRM • ${agentStatus.currentStep}/${agentStatus.maxSteps}"
                        } else if (agentStatus.awaitingRetryApproval) {
                            "RETRY? • ${agentStatus.currentStep}/${agentStatus.maxSteps}"
                        } else if (agentStatus.maxSteps > 0) {
                            "$modeTag • ${agentStatus.currentStep}/${agentStatus.maxSteps}"
                        } else {
                            "$modeTag • RUN"
                        }
                        pillTitleView?.text = stepText
                        headerTitleView?.text = "ELECTRON $stepText"
                        if (agentStatus.lastStepSummary.isNotBlank()) {
                            logTextView?.text = agentStatus.lastStepSummary
                        }
                    } else {
                        pillTitleView?.text = "Electron"
                        val timingSuffix = if (agentStatus.totalMs > 0L) {
                            " • $modeTag ${agentStatus.totalMs}ms"
                        } else {
                            " • ON"
                        }
                        headerTitleView?.text = "ELECTRON CONTROL$timingSuffix"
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

        // --- Collapsed Draggable Pill ---
        val pill = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(colorSurface, dp(24), colorCyan, dp(1))
            setPadding(dp(12), dp(6), dp(6), dp(6))
        }
        val dot = View(service).apply {
            background = roundedBg(colorEmerald, dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                marginEnd = dp(8)
            }
        }
        val pillTitle = TextView(service).apply {
            text = "Electron"
            setTextColor(colorTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(10), 0)
            setOnClickListener {
                isExpanded = true
                updateModeVisibility()
            }
        }
        val miniStop = Button(service).apply {
            text = "STOP"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(colorCoral, dp(14))
            minHeight = dp(32)
            minimumHeight = dp(32)
            minWidth = dp(52)
            minimumWidth = dp(52)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener {
                commandJob?.cancel()
                GeminiDeviceAgent.stop()
            }
        }
        pillTitleView = pillTitle
        pill.addView(dot)
        pill.addView(pillTitle)
        pill.addView(miniStop)
        attachDragBehavior(pill)
        attachDragBehavior(pillTitle)

        // --- Expanded Control Panel ---
        val panel = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(colorSurface, dp(18), colorBorder, dp(1))
            setPadding(dp(12), dp(10), dp(12), dp(12))
            val panelWidth = (service.resources.displayMetrics.widthPixels - dp(24))
                .coerceIn(dp(290), dp(360))
            layoutParams = LinearLayout.LayoutParams(panelWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        // Header row (drag handle + minimize + close)
        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val headerTitle = TextView(service).apply {
            text = "ELECTRON CONTROL • ON"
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
        attachDragBehavior(header)
        panel.addView(header)

        // Inline Safety Confirmation Card (hidden unless send/pay/delete/install pending)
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
        val cancelConfirmBtn = Button(service).apply {
            text = "Cancel"
            isAllCaps = false
            setTextColor(colorTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            background = roundedBg(colorCard, dp(8), colorBorder, dp(1))
            minHeight = dp(34)
            minimumHeight = dp(34)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            setOnClickListener { ElectronTouchAccessibilityService.cancelPendingAction() }
        }
        val okConfirmBtn = Button(service).apply {
            text = "Confirm"
            isAllCaps = false
            setTextColor(colorCyanDark)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(colorEmerald, dp(8))
            minHeight = dp(34)
            minimumHeight = dp(34)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            setOnClickListener {
                scope.launch { ElectronTouchAccessibilityService.confirmPendingAction() }
            }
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

        // Inline Retry / Cancel Card when a planned step fails (no auto-retry)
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
        val cancelRetryBtn = Button(service).apply {
            text = "Cancel"
            isAllCaps = false
            setTextColor(colorTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            background = roundedBg(colorCard, dp(8), colorBorder, dp(1))
            minHeight = dp(34)
            minimumHeight = dp(34)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            setOnClickListener { GeminiDeviceAgent.dismissPendingRetry() }
        }
        val approveRetryBtn = Button(service).apply {
            text = "Retry"
            isAllCaps = false
            setTextColor(colorCyanDark)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(colorCyan, dp(8))
            minHeight = dp(34)
            minimumHeight = dp(34)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            setOnClickListener {
                commandJob?.cancel()
                commandJob = scope.launch {
                    val res = GeminiDeviceAgent.approveAndRetryPending(service.applicationContext)
                    if (res != null) {
                        logTextView?.text = res.finalMessage
                    }
                }
            }
        }
        rRow.addView(cancelRetryBtn)
        rRow.addView(approveRetryBtn)
        retryBox.addView(rTitle)
        retryBox.addView(rDetail)
        retryBox.addView(rRow)
        retryContainer = retryBox
        retryTitleView = rTitle
        retryDetailView = rDetail
        panel.addView(retryBox)

        // Command input row + Run + Mic
        val inputRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val input = EditText(service).apply {
            hint = "Hindi / Hinglish / English command…"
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
            setOnClickListener { toggleVoiceListening() }
        }
        inputRow.addView(input)
        inputRow.addView(runBtn)
        inputRow.addView(micBtn)
        commandInput = input
        micButton = micBtn
        panel.addView(inputRow)

        // Quick action chips row
        val chipScroll = HorizontalScrollView(service).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val chipRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val quickActions = listOf(
            "▲ Up" to "scroll up",
            "▼ Down" to "scroll down",
            "◀ Left" to "scroll left",
            "▶ Right" to "scroll right",
            "↩ Back" to "back",
            "● Home" to "home",
            "▣ Recents" to "recents",
            "🔔 Notif" to "notifications",
            "✕ Close App" to "close app"
        )
        quickActions.forEach { (label, cmd) ->
            val chip = Button(service).apply {
                text = label
                isAllCaps = false
                setTextColor(colorTextPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                background = roundedBg(colorCard, dp(8), colorBorder, dp(1))
                minHeight = dp(34)
                minimumHeight = dp(34)
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(10), dp(4), dp(10), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener { executeOverlayCommand(cmd, forceDirect = true) }
            }
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        panel.addView(chipScroll)

        // BIG STOP button
        val bigStopBtn = Button(service).apply {
            text = "■ STOP ALL ACTIONS"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(colorCoral, dp(12))
            minHeight = dp(46)
            minimumHeight = dp(46)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
            setOnClickListener {
                commandJob?.cancel()
                GeminiDeviceAgent.stop()
            }
        }
        panel.addView(bigStopBtn)

        // Live action log readout
        val logView = TextView(service).apply {
            text = "Ready for voice or text commands"
            setTextColor(colorTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        logTextView = logView
        panel.addView(logView)

        collapsedContainer = pill
        expandedContainer = panel
        root.addView(pill)
        root.addView(panel)
        return root
    }

    private fun smallHeaderButton(symbol: String, onClick: () -> Unit): Button {
        return Button(service).apply {
            text = symbol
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
    }

    private fun updateModeVisibility() {
        collapsedContainer?.visibility = if (isExpanded) View.GONE else View.VISIBLE
        expandedContainer?.visibility = if (isExpanded) View.VISIBLE else View.GONE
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
            executeOverlayCommand(text)
        }
    }

    private fun executeOverlayCommand(
        rawCommand: String,
        forceDirect: Boolean = false,
        speechElapsedMs: Long? = null
    ) {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return

        commandJob?.cancel()
        commandJob = scope.launch {
            val cmd = VoiceCommandParser.parse(trimmed, isDockCurrentlyVisible = false)
            if (cmd == VoiceUiCommand.StopSpeakingOnly) {
                GeminiDeviceAgent.stop()
                return@launch
            }

            if (forceDirect && cmd != null) {
                ElectronTouchAccessibilityService.recordLog("Command", "RUN", trimmed)
                val action = mapParsedCommandToAction(cmd)
                if (action != null) {
                    val res = AutonomousActionEngine.execute(service.applicationContext, action)
                    if (action.tool == "app.open" || action.tool == "settings.open" || action.tool == "browser.search") {
                        ElectronTouchAccessibilityService.recordLog(
                            action.label,
                            if (res.success) "OK" else "FAILED",
                            res.detail
                        )
                    }
                }
                return@launch
            }

            // Fast exact Kotlin path first, otherwise single-call Gemini 3.5 Flash-Lite
            val result = GeminiDeviceAgent.runCommand(
                context = service.applicationContext,
                userCommand = trimmed,
                speechElapsedMs = speechElapsedMs
            )
            logTextView?.text = result.finalMessage
        }
    }

    private fun mapParsedCommandToAction(cmd: VoiceUiCommand): AgentToolAction? = when (cmd) {
        is VoiceUiCommand.ScreenScroll -> AgentToolAction(
            "screen.scroll",
            "Scroll ${cmd.direction}",
            mapOf("direction" to cmd.direction, "count" to cmd.count.toString(), "amount" to cmd.amount)
        )
        is VoiceUiCommand.ScreenSwipe -> AgentToolAction(
            "screen.swipe",
            "Swipe ${cmd.direction}",
            mapOf("direction" to cmd.direction)
        )
        is VoiceUiCommand.ScreenTap -> AgentToolAction(
            "screen.click",
            if (cmd.targetText.isNullOrBlank()) "Tap Screen" else "Tap ${cmd.targetText}",
            if (cmd.targetText.isNullOrBlank()) mapOf("x_percent" to "50", "y_percent" to "50") else mapOf("target" to cmd.targetText)
        )
        is VoiceUiCommand.ScreenNavigate -> AgentToolAction(
            "screen.navigate",
            "Navigate ${cmd.action}",
            mapOf("action" to cmd.action)
        )
        is VoiceUiCommand.CloseApp -> AgentToolAction(
            "app.close",
            "Close App",
            mapOf("mode" to if (cmd.homeOnly) "home" else "recents_swipe")
        )
        is VoiceUiCommand.KeyboardType -> AgentToolAction(
            "keyboard.type",
            "Type Text",
            mapOf("text" to cmd.text, "submit" to cmd.submit.toString())
        )
        is VoiceUiCommand.KeyboardPress -> AgentToolAction(
            "keyboard.press",
            cmd.label,
            mapOf("key" to cmd.key)
        )
        is VoiceUiCommand.OpenApp -> AgentToolAction(
            "app.open",
            cmd.label,
            mapOf("name" to cmd.appName)
        )
        is VoiceUiCommand.OpenSettings -> AgentToolAction(
            "settings.open",
            cmd.label,
            mapOf("name" to cmd.section)
        )
        is VoiceUiCommand.AdjustVolume -> AgentToolAction(
            "volume.adjust",
            cmd.label,
            mapOf("level" to cmd.level)
        )
        is VoiceUiCommand.WebSearch -> AgentToolAction(
            "browser.search",
            cmd.label,
            mapOf("query" to cmd.query, "engine" to cmd.engine)
        )
        else -> null
    }

    private fun toggleVoiceListening() {
        if (isListeningSpeech) {
            stopSpeech()
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(
            service,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            ElectronTouchAccessibilityService.recordLog("Mic", "BLOCKED", "Grant Microphone permission in Electron AI")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(service)) {
            ElectronTouchAccessibilityService.recordLog("Mic", "FAILED", "Speech recognition unavailable on device")
            return
        }

        try {
            stopSpeech()
            speechStartMs = SystemClock.elapsedRealtime()
            val recognizer = SpeechRecognizer.createSpeechRecognizer(service)
            speechRecognizer = recognizer
            isListeningSpeech = true
            micButton?.text = "•••"
            micButton?.background = roundedBg(colorCoral, dp(10))

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    speechStartMs = SystemClock.elapsedRealtime()
                }
                override fun onBeginningOfSpeech() {
                    speechStartMs = SystemClock.elapsedRealtime()
                }
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit

                override fun onError(error: Int) {
                    val elapsed = (SystemClock.elapsedRealtime() - speechStartMs).coerceAtLeast(0L)
                    Log.w("ElectronPerf", "overlay_speech_error code=$error ms=$elapsed")
                    stopSpeech()
                    ElectronTouchAccessibilityService.recordLog("Mic", "FAILED", "Speech error $error (${elapsed}ms)")
                }

                override fun onResults(results: Bundle?) {
                    val elapsed = (SystemClock.elapsedRealtime() - speechStartMs).coerceAtLeast(0L)
                    val heard = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    stopSpeech()
                    if (heard.isNotEmpty()) {
                        Log.d("ElectronPerf", "overlay_speech_result ms=$elapsed text=\"$heard\"")
                        commandInput?.setText(heard)
                        executeOverlayCommand(heard, speechElapsedMs = elapsed)
                    }
                }
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 800L)
            }
            recognizer.startListening(intent)
        } catch (e: Exception) {
            stopSpeech()
            ElectronTouchAccessibilityService.recordLog("Mic", "FAILED", e.localizedMessage ?: "Mic start failed")
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragBehavior(target: View) {
        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var moved = false

        target.setOnTouchListener { _, event ->
            val lp = params ?: return@setOnTouchListener false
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
                        lp.x = initialX + dx
                        lp.y = initialY + dy
                        updateWindowLayout()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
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
