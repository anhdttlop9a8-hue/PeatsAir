package com.tuananh.peatsair.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.tuananh.peatsair.core.EarbudFinish
import com.tuananh.peatsair.core.EarbudState
import com.tuananh.peatsair.core.PeatsStateStore
import com.tuananh.peatsair.core.RustCore
import kotlin.math.abs
import kotlin.math.sin

/**
 * PEAK >=95% Authentic Apple AirPods iOS 26 Floating Liquid Glass Popup.
 * Features:
 *  - Real hardware live backdrop blur (FLAG_BLUR_BEHIND on System Overlay + RenderEffect on in-app preview!)
 *  - True GPU-Raymarched 3D PBR SoundPEATS C30 Earbuds + Hinged Open Charging Case (touch-to-spin 360°!)
 *  - 120Hz Rust Spring-Damper Choreography (under-damped sheet rise, staggered lid snap + haptic click,
 *    sweeping Apple circular battery rings, physical sliding liquid glass ANC segmented bar)
 *  - Interactive Apple swipe-down-to-dismiss with upward rubber-band resistance
 */
class AirPodsLiquidPopup(
    private val context: Context,
    private val onSetAnc: (Int) -> Unit,
    private val onToggleGameMode: () -> Unit,
    private val onToggleTouchLock: () -> Unit
) {

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private var rootOverlay: FrameLayout? = null
    private var sheetCard: LiquidGlassCard? = null
    private var showcaseView: AirPod3DShowcaseView? = null
    private var tvTitle: TextView? = null
    private var tvStatusBadge: TextView? = null
    private var tvSpinHint: TextView? = null
    private var eqWaveView: MiniLiveWaveView? = null
    private var leftRingView: AppleBatteryRingPod? = null
    private var rightRingView: AppleBatteryRingPod? = null
    private var caseRingView: AppleBatteryRingPod? = null
    private var ancSegmentedBar: LiquidAncSegmentedBar? = null
    private var chipGame: TextView? = null
    private var chipLock: TextView? = null
    private var chipFinish: TextView? = null

    private var isShowing = false
    private var attachedToWindowManager = false
    private var attachedParent: FrameLayout? = null
    private var blurTargetView: View? = null
    private var unsubState: (() -> Unit)? = null

    private var lastFrameNs = 0L
    private var openStartMs = 0L
    private var dragOffsetY = 0f
    private var lastAppliedBlur = -1f

    private val autoDismissRunnable = Runnable { dismiss() }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isShowing) return
            val dtSec = if (lastFrameNs == 0L) 1f / 120f
            else ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0.002f, 0.04f)
            lastFrameNs = frameTimeNanos

            val frame = if (RustCore.isLoaded) {
                RustCore.nativePopupStepFrame(dtSec)
            } else {
                floatArrayOf(1f, 1f, 96f, 1f, 0.25f, 0.22f, 0f, 1f, 0f, 0f)
            }

            val sheetP = frame[0]
            val scale = frame[1]
            val lidDeg = frame[2]
            val budLift = frame[3]
            val yawRad = frame[4]
            val pitchRad = frame[5]
            val shimmer = frame[6]
            val ringSweep = frame[7]
            val ancThumbPos = frame[8]
            val flags = frame[9].toInt()

            val card = sheetCard
            val root = rootOverlay
            if (card != null && root != null) {
                val h = if (card.height > 0) card.height.toFloat() else 480f * density
                val baseTransY = (1f - sheetP) * (h + 56f * density)
                card.translationY = baseTransY + dragOffsetY
                card.scaleX = scale
                card.scaleY = scale
                card.alpha = (sheetP * 1.15f).coerceIn(0f, 1f)
                card.shimmerPhase = shimmer

                val dimAlpha = (sheetP.coerceIn(0f, 1f) * 98f).toInt()
                root.setBackgroundColor(Color.argb(dimAlpha, 8, 13, 24))
                applyBackdropBlur(sheetP.coerceIn(0f, 1f) * 26f)
            }

            showcaseView?.applyPhysicsFrame(lidDeg, budLift, yawRad, pitchRad, shimmer)
            leftRingView?.setSweep(ringSweep)
            rightRingView?.setSweep(ringSweep)
            caseRingView?.setSweep(ringSweep)
            ancSegmentedBar?.setThumbPosition(ancThumbPos)
            eqWaveView?.advance(shimmer)

            // Gently fade out "Vuốt để xoay 3D" hint after 3.2 seconds
            val ageMs = System.currentTimeMillis() - openStartMs
            if (ageMs > 2800L) {
                val fade = (1f - (ageMs - 2800L) / 900f).coerceIn(0f, 1f)
                tvSpinHint?.alpha = fade * 0.72f
            }

            // Crisp iOS haptic click right when case lid snaps open!
            if ((flags and 2) != 0) {
                fireHaptic(strong = false)
            }

            if ((flags and 1) != 0) {
                detachImmediate()
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    fun show(
        statusHint: String? = null,
        fallbackContainer: FrameLayout? = null,
        backgroundBlurView: View? = null,
        demoIfDisconnected: Boolean = false
    ) {
        mainHandler.post {
            if (isShowing) {
                resetAutoDismissTimer()
                return@post
            }

            val canOverlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context)
            if (!canOverlay && fallbackContainer == null) {
                return@post
            }

            blurTargetView = backgroundBlurView
            lastAppliedBlur = -1f

            val overlay = buildPopupHierarchy(statusHint, demoIfDisconnected)
            rootOverlay = overlay

            if (canOverlay && fallbackContainer == null) {
                var flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                if (Build.VERSION.SDK_INT >= 31) {
                    flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                }
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    flags,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.BOTTOM
                    if (Build.VERSION.SDK_INT >= 31) {
                        blurBehindRadius = 46
                    }
                }
                try {
                    wm.addView(overlay, params)
                    attachedToWindowManager = true
                } catch (_: Exception) {
                    return@post
                }
            } else if (fallbackContainer != null) {
                attachedParent = fallbackContainer
                attachedToWindowManager = false
                fallbackContainer.addView(
                    overlay,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            }

            isShowing = true
            dragOffsetY = 0f
            lastFrameNs = 0L
            openStartMs = System.currentTimeMillis()

            val initialAncTab = ancModeToTab(PeatsStateStore.state.ancMode)
            if (RustCore.isLoaded) RustCore.nativePopupTriggerOpen(initialAncTab)

            unsubState = PeatsStateStore.subscribe { st ->
                mainHandler.post { bindState(st, statusHint, demoIfDisconnected) }
            }

            Choreographer.getInstance().postFrameCallback(frameCallback)
            resetAutoDismissTimer()
        }
    }

    fun dismiss() {
        mainHandler.post {
            if (!isShowing) return@post
            mainHandler.removeCallbacks(autoDismissRunnable)
            if (RustCore.isLoaded) {
                RustCore.nativePopupTriggerDismiss()
            } else {
                detachImmediate()
            }
        }
    }

    private fun detachImmediate() {
        isShowing = false
        mainHandler.removeCallbacks(autoDismissRunnable)
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        unsubState?.invoke()
        unsubState = null

        applyBackdropBlur(0f)
        blurTargetView = null

        val overlay = rootOverlay ?: return
        try {
            if (attachedToWindowManager) {
                wm.removeView(overlay)
            } else {
                attachedParent?.removeView(overlay)
            }
        } catch (_: Exception) {
        }
        rootOverlay = null
        attachedParent = null
        attachedToWindowManager = false
    }

    private fun applyBackdropBlur(radiusPx: Float) {
        val target = blurTargetView ?: return
        if (Build.VERSION.SDK_INT < 31) return
        if (abs(radiusPx - lastAppliedBlur) < 0.8f && radiusPx > 0.5f) return
        lastAppliedBlur = radiusPx
        if (radiusPx <= 0.6f) {
            target.setRenderEffect(null)
        } else {
            target.setRenderEffect(RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP))
        }
    }

    private fun fireHaptic(strong: Boolean) {
        try {
            val vib = if (Build.VERSION.SDK_INT >= 31) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (Build.VERSION.SDK_INT >= 29) {
                vib.vibrate(
                    VibrationEffect.createPredefined(
                        if (strong) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_TICK
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(if (strong) 14L else 8L)
            }
        } catch (_: Exception) {
        }
    }

    private fun ancModeToTab(ancMode: Int): Float = when (ancMode) {
        1, 3 -> 0f // ANC / Adaptive
        2 -> 1f    // Transparency
        else -> 2f // Normal / Off
    }

    private fun resetAutoDismissTimer() {
        mainHandler.removeCallbacks(autoDismissRunnable)
        mainHandler.postDelayed(autoDismissRunnable, 16_000L)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildPopupHierarchy(statusHint: String?, demoIfDisconnected: Boolean): FrameLayout {
        val dp = { v: Float -> (v * density).toInt() }

        val root = FrameLayout(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { dismiss() }
        }

        // Authentic iOS 26 Super-Ellipse AirPods Floating Bottom Card (38dp corners, 10dp side margin)
        val card = LiquidGlassCard(context).apply {
            cornerRadiusDp = 38f
            popupHeroStyle = true
            orientation = LinearLayout.VERTICAL
            elevation = 28f * density
            setPadding(dp(18f), dp(12f), dp(18f), dp(18f))
            isClickable = true
        }
        sheetCard = card

        // Swipe-down-to-dismiss gesture with iOS upward rubber-band physics
        var downY = 0f
        card.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = ev.rawY
                    resetAutoDismissTimer()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = ev.rawY - downY
                    dragOffsetY = if (dy >= 0f) dy else dy * 0.18f
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragOffsetY > 88f * density) {
                        dismiss()
                    } else {
                        dragOffsetY = 0f
                    }
                }
            }
            false
        }

        // Crisp iOS grabber capsule
        val grabber = View(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.argb(44, 15, 23, 42))
                cornerRadius = 3f * density
            }
        }
        card.addView(
            grabber,
            LinearLayout.LayoutParams(dp(40f), dp(4.5f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(10f)
            }
        )

        // Header: Centered AirPods Title + Live Animated Status Pill + Top-Right Circular Close X
        val headerFrame = FrameLayout(context)

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val titleTv = TextView(context).apply {
            text = "SoundPEATS C30"
            setTextColor(Color.parseColor("#0B1220"))
            textSize = 22f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = -0.03f
        }
        tvTitle = titleTv

        val badgeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(3f), dp(10f), dp(3f))
            background = GradientDrawable().apply {
                setColor(Color.argb(14, 15, 23, 42))
                cornerRadius = 12f * density
            }
        }

        val wave = MiniLiveWaveView(context)
        eqWaveView = wave
        badgeRow.addView(wave, LinearLayout.LayoutParams(dp(14f), dp(11f)).apply { marginEnd = dp(6f) })

        val badgeTv = TextView(context).apply {
            text = statusHint ?: "Đã kết nối • LDAC Hi-Res"
            setTextColor(Color.parseColor("#475569"))
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        tvStatusBadge = badgeTv
        badgeRow.addView(badgeTv)

        titleCol.addView(titleTv)
        titleCol.addView(
            badgeRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4f) }
        )

        headerFrame.addView(
            titleCol,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        val btnClose = TextView(context).apply {
            text = "✕"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#475569"))
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(22, 15, 23, 42))
            }
            setOnClickListener {
                fireHaptic(false)
                dismiss()
            }
        }
        SpringTouch.attach(btnClose)
        headerFrame.addView(
            btnClose,
            FrameLayout.LayoutParams(dp(30f), dp(30f), Gravity.END or Gravity.TOP)
        )

        card.addView(
            headerFrame,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        // HERO 224dp Interactive GPU-Raymarched 3D Studio Stage (Touch-Spin 360°!)
        val stageFrame = FrameLayout(context)
        val showcase = AirPod3DShowcaseView(context).apply {
            onSpinDrag = { dyaw, dpitch, dragging ->
                resetAutoDismissTimer()
                if (RustCore.isLoaded) {
                    RustCore.nativePopupSpinDrag(dyaw, dpitch, dragging)
                }
            }
        }
        showcaseView = showcase
        stageFrame.addView(
            showcase,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(224f))
        )

        val spinHint = TextView(context).apply {
            text = "Vuốt để xoay 3D"
            setTextColor(Color.parseColor("#64748B"))
            textSize = 10.5f
            alpha = 0.72f
            setPadding(dp(8f), dp(2f), dp(8f), dp(2f))
        }
        tvSpinHint = spinHint
        stageFrame.addView(
            spinHint,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(2f) }
        )

        card.addView(
            stageFrame,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(224f)).apply {
                topMargin = dp(2f)
            }
        )

        // Apple Watch / AirPods iOS 26 Circular Battery Ring Pods (L • R • Case)
        val battRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val leftPod = AppleBatteryRingPod(context, "Trái (L)")
        val rightPod = AppleBatteryRingPod(context, "Phải (R)")
        val casePod = AppleBatteryRingPod(context, "Hộp sạc")
        leftRingView = leftPod
        rightRingView = rightPod
        caseRingView = casePod

        listOf(leftPod, rightPod, casePod).forEachIndexed { idx, pod ->
            battRow.addView(
                pod,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(8f)
                }
            )
        }

        card.addView(
            battRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4f)
                bottomMargin = dp(12f)
            }
        )

        // Physical Sliding Liquid Glass ANC Segmented Bar (ANC | Xuyên âm | Tắt)
        val segBar = LiquidAncSegmentedBar(context) { tabIdx ->
            resetAutoDismissTimer()
            fireHaptic(strong = true)
            if (RustCore.isLoaded) RustCore.nativePopupSetAncTab(tabIdx.toFloat())
            val mode = when (tabIdx) {
                0 -> 1 // ANC
                1 -> 2 // Transparency
                else -> 0 // Normal / Off
            }
            onSetAnc(mode)
        }
        ancSegmentedBar = segBar
        card.addView(
            segBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42f)).apply {
                bottomMargin = dp(10f)
            }
        )

        // Compact Bottom Smart Mod Strip (Game 60ms | Khóa chạm | Đổi màu vỏ 3D)
        val bottomRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

        fun makeMiniChip(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            SpringTouch.attach(this)
            setOnClickListener {
                resetAutoDismissTimer()
                fireHaptic(false)
                onClick()
            }
        }

        val cGame = makeMiniChip("Game 60ms") { onToggleGameMode() }
        val cLock = makeMiniChip("Khóa chạm") { onToggleTouchLock() }
        val cFinish = makeMiniChip("Màu: Obsidian") {
            val all = EarbudFinish.entries
            val next = all[(PeatsStateStore.state.finishStyle.ordinal + 1) % all.size]
            PeatsStateStore.update { it.copy(finishStyle = next) }
            PeatsStateStore.savePrefs(context)
        }

        chipGame = cGame
        chipLock = cLock
        chipFinish = cFinish

        listOf(cGame, cLock, cFinish).forEachIndexed { idx, tv ->
            bottomRow.addView(
                tv,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(7f)
                }
            )
        }
        card.addView(bottomRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Mount card at bottom with authentic iOS 10dp floating margins
        val cardLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ).apply {
            setMargins(dp(10f), dp(12f), dp(10f), dp(18f))
        }
        root.addView(card, cardLp)

        bindState(PeatsStateStore.state, statusHint, demoIfDisconnected)
        return root
    }

    private fun bindState(st: EarbudState, statusHint: String?, demoIfDisconnected: Boolean) {
        tvTitle?.text = st.deviceName.ifBlank { "SoundPEATS C30" }
        showcaseView?.finish = st.finishStyle

        val showDemo = demoIfDisconnected && !st.connected && st.leftBattery < 0
        val lb = if (showDemo) 96 else st.leftBattery
        val rb = if (showDemo) 94 else st.rightBattery
        val bb = if (showDemo) 85 else st.boxBattery

        showcaseView?.caseBatteryPct = if (bb >= 0) bb else 85

        val codecTag = if (st.ldac) "LDAC Hi-Res" else "AAC"
        tvStatusBadge?.text = when {
            showDemo -> "3D Studio • $codecTag • BT 6.0"
            statusHint != null -> "$statusHint • $codecTag"
            st.connected -> "${st.transport} • $codecTag"
            else -> "Mở hộp • Sẵn sàng kết nối"
        }

        leftRingView?.setBattery(lb, st.leftCharging)
        rightRingView?.setBattery(rb, st.rightCharging)
        caseRingView?.setBattery(bb, st.boxCharging || showDemo)

        val tab = ancModeToTab(st.ancMode)
        if (RustCore.isLoaded) RustCore.nativePopupSetAncTab(tab)
        ancSegmentedBar?.setActiveIndex(tab.toInt())

        styleMiniChip(chipGame, st.gameMode, Color.parseColor("#AF52DE"))
        styleMiniChip(chipLock, st.touchLocked, Color.parseColor("#FF9500"))
        chipFinish?.text = "Vỏ: ${st.finishStyle.label.substringAfter(' ')}"
        styleMiniChip(chipFinish, false, Color.parseColor("#007AFF"))
    }

    private fun styleMiniChip(tv: TextView?, active: Boolean, activeColor: Int) {
        if (tv == null) return
        tv.background = GradientDrawable().apply {
            cornerRadius = 16f * density
            if (active) {
                setColor(activeColor)
            } else {
                setColor(Color.argb(15, 15, 23, 42))
                setStroke((1f * density).toInt(), Color.argb(20, 15, 23, 42))
            }
        }
        tv.setTextColor(if (active) Color.WHITE else Color.parseColor("#1E293B"))
    }

    /**
     * Animated 3-bar mini audio wave indicator inside the Dynamic status badge.
     */
    private class MiniLiveWaveView(context: Context) : View(context) {
        private var phase = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#34C759")
            strokeCap = Paint.Cap.ROUND
        }

        fun advance(p: Float) {
            phase = p * 2.6f
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val barW = w / 5f
            paint.strokeWidth = barW
            for (i in 0..2) {
                val x = w * (0.18f + i * 0.32f)
                val amp = 0.28f + 0.62f * (0.5f + 0.5f * sin(phase + i * 1.35f))
                val half = h * 0.45f * amp
                canvas.drawLine(x, h * 0.5f - half, x, h * 0.5f + half, paint)
            }
        }
    }

    /**
     * Authentic Apple iOS 26 Circular Arc Battery Ring Pod (like iOS Battery Widget + AirPods).
     */
    private class AppleBatteryRingPod(context: Context, label: String) : LinearLayout(context) {
        private val density = context.resources.displayMetrics.density
        private val ring = RingGaugeView(context)
        private val tvLabel = TextView(context)

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val dp = { v: Float -> (v * density).toInt() }
            setPadding(dp(6f), dp(10f), dp(6f), dp(9f))
            background = GradientDrawable().apply {
                setColor(Color.argb(11, 15, 23, 42))
                cornerRadius = 22f * density
                setStroke((1f * density).toInt(), Color.argb(16, 15, 23, 42))
            }

            addView(ring, LayoutParams(dp(58f), dp(58f)))

            tvLabel.apply {
                text = label
                setTextColor(Color.parseColor("#5B6678"))
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, dp(4f), 0, 0)
            }
            addView(tvLabel)
        }

        fun setBattery(percent: Int, charging: Boolean) {
            ring.percent = percent
            ring.charging = charging
            ring.invalidate()
        }

        fun setSweep(sweep: Float) {
            ring.sweepFrac = sweep
            ring.invalidate()
        }
    }

    private class RingGaugeView(context: Context) : View(context) {
        var percent: Int = -1
        var charging: Boolean = false
        var sweepFrac: Float = 1f

        private val density = context.resources.displayMetrics.density
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(28, 15, 23, 42)
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = Color.parseColor("#0F172A")
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = Color.parseColor("#34C759")
            typeface = Typeface.DEFAULT_BOLD
        }
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val sw = 4.8f * density
            val pad = sw * 0.9f
            rect.set(pad, pad, w - pad, h - pad)

            trackPaint.strokeWidth = sw
            canvas.drawArc(rect, -90f, 360f, false, trackPaint)

            val pct = percent.coerceIn(0, 100)
            if (percent >= 0) {
                val color = when {
                    charging -> Color.parseColor("#34C759")
                    pct <= 15 -> Color.parseColor("#FF3B30")
                    pct <= 25 -> Color.parseColor("#FF9500")
                    else -> Color.parseColor("#30D158")
                }
                val sweepAngle = 360f * (pct / 100f) * sweepFrac.coerceIn(0f, 1f)

                // Soft luminous halo behind active arc
                glowPaint.strokeWidth = sw * 1.9f
                glowPaint.color = Color.argb(46, Color.red(color), Color.green(color), Color.blue(color))
                canvas.drawArc(rect, -90f, sweepAngle, false, glowPaint)

                arcPaint.strokeWidth = sw
                arcPaint.color = color
                canvas.drawArc(rect, -90f, sweepAngle, false, arcPaint)
            }

            // Tabular bold percentage centered inside ring
            textPaint.textSize = (if (charging) 13.5f else 15f) * density
            val label = if (percent in 0..100) "${(pct * sweepFrac).toInt()}%" else "--"
            val cy = h * 0.5f - (textPaint.descent() + textPaint.ascent()) * 0.5f - (if (charging) 3f * density else 0f)
            canvas.drawText(label, w * 0.5f, cy, textPaint)

            if (charging && percent >= 0) {
                boltPaint.textSize = 9.5f * density
                canvas.drawText("⚡", w * 0.5f, h * 0.77f, boltPaint)
            }
        }
    }

    /**
     * Physical Sliding iOS 26 Liquid Glass ANC Segmented Bar (ANC | Xuyên âm | Tắt).
     * Luminous glass pill glides across segments via Rust 120Hz spring physics.
     */
    private class LiquidAncSegmentedBar(
        context: Context,
        private val onSelect: (Int) -> Unit
    ) : View(context) {

        private val labels = arrayOf("Chống ồn ANC", "Xuyên âm", "Tắt")
        private val density = context.resources.displayMetrics.density
        private var thumbPos = 0f
        private var activeIdx = 0

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(19, 15, 23, 42)
        }
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumbRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.1f * density
            color = Color.argb(190, 255, 255, 255)
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 12.2f * density
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val rect = RectF()

        fun setThumbPosition(pos: Float) {
            thumbPos = pos.coerceIn(0f, 2f)
            invalidate()
        }

        fun setActiveIndex(idx: Int) {
            activeIdx = idx.coerceIn(0, 2)
            invalidate()
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_UP && width > 0) {
                val seg = ((event.x / width) * 3f).toInt().coerceIn(0, 2)
                activeIdx = seg
                onSelect(seg)
                return true
            }
            return event.actionMasked == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val r = h * 0.5f
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, r, r, trackPaint)

            // Sliding glowing liquid pill
            val pad = 3.5f * density
            val segW = (w - pad * 2f) / 3f
            val tx = pad + thumbPos * segW

            val pillColor = when (activeIdx) {
                0 -> Color.parseColor("#007AFF") // Apple Blue ANC
                1 -> Color.parseColor("#30D158") // Apple Green Transparency
                else -> Color.parseColor("#1E293B") // Slate Off
            }
            thumbPaint.color = pillColor
            rect.set(tx, pad, tx + segW, h - pad)
            canvas.drawRoundRect(rect, (h - pad * 2f) * 0.5f, (h - pad * 2f) * 0.5f, thumbPaint)
            canvas.drawRoundRect(rect, (h - pad * 2f) * 0.5f, (h - pad * 2f) * 0.5f, thumbRimPaint)

            val textY = h * 0.5f - (textPaint.descent() + textPaint.ascent()) * 0.5f
            for (i in 0..2) {
                val cx = pad + segW * (i + 0.5f)
                val dist = abs(thumbPos - i.toFloat())
                textPaint.color = if (dist < 0.45f) Color.WHITE else Color.parseColor("#334155")
                canvas.drawText(labels[i], cx, textY, textPaint)
            }
        }
    }
}
