package com.tuananh.peatsair.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import com.tuananh.peatsair.core.EarbudFinish
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 120Hz Hardware-Accelerated 3D Rotating SoundPEATS C30 Earbuds & Open Charging Case Showcase.
 * Driven directly by Rust AirPopupPhysics (lidDeg, budLift, yawRad, shimmerPhase).
 * Designed to replicate >=90% of Apple AirPods iOS 26 pairing/connection showcase fluidity.
 */
class AirPod3DShowcaseView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var finish: EarbudFinish = EarbudFinish.OBSIDIAN
        set(value) {
            field = value
            invalidate()
        }

    var lidAngleDeg: Float = 96f
    var budLift: Float = 1f
    var yawRad: Float = 0.25f
    var shimmerPhase: Float = 0f
    var caseBatteryPct: Int = 85

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val path = Path()

    fun applyPhysicsFrame(lidDeg: Float, lift: Float, yaw: Float, shimmer: Float) {
        lidAngleDeg = lidDeg.coerceIn(0f, 108f)
        budLift = lift.coerceIn(0f, 1.15f)
        yawRad = yaw
        shimmerPhase = shimmer
        invalidate()
    }

    private data class Palette(
        val caseTop: Int,
        val caseMid: Int,
        val caseBot: Int,
        val caseEdge: Int,
        val cavityDark: Int,
        val budLight: Int,
        val budMid: Int,
        val budDark: Int,
        val accentMetal: Int,
        val tipColor: Int
    )

    private fun paletteFor(f: EarbudFinish): Palette = when (f) {
        EarbudFinish.OBSIDIAN -> Palette(
            caseTop = Color.parseColor("#383E4A"),
            caseMid = Color.parseColor("#1E222B"),
            caseBot = Color.parseColor("#111319"),
            caseEdge = Color.parseColor("#6B7487"),
            cavityDark = Color.parseColor("#0B0D12"),
            budLight = Color.parseColor("#545C6C"),
            budMid = Color.parseColor("#232732"),
            budDark = Color.parseColor("#0E1016"),
            accentMetal = Color.parseColor("#D4B483"), // SoundPEATS signature champagne titanium
            tipColor = Color.parseColor("#181B22")
        )
        EarbudFinish.PEARL -> Palette(
            caseTop = Color.parseColor("#FFFFFF"),
            caseMid = Color.parseColor("#F1F4F9"),
            caseBot = Color.parseColor("#D5DCE8"),
            caseEdge = Color.parseColor("#FFFFFF"),
            cavityDark = Color.parseColor("#C2CAD8"),
            budLight = Color.parseColor("#FFFFFF"),
            budMid = Color.parseColor("#EEF2F8"),
            budDark = Color.parseColor("#C8D1DF"),
            accentMetal = Color.parseColor("#A7B4C9"),
            tipColor = Color.parseColor("#E3E8F0")
        )
        EarbudFinish.TITANIUM -> Palette(
            caseTop = Color.parseColor("#3B5578"),
            caseMid = Color.parseColor("#1F324D"),
            caseBot = Color.parseColor("#121F33"),
            caseEdge = Color.parseColor("#7BA4D9"),
            cavityDark = Color.parseColor("#0B1320"),
            budLight = Color.parseColor("#5B7DA8"),
            budMid = Color.parseColor("#263D5E"),
            budDark = Color.parseColor("#122036"),
            accentMetal = Color.parseColor("#9CC8FF"),
            tipColor = Color.parseColor("#192940")
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val pal = paletteFor(finish)
        val cx = w * 0.5f
        val unit = minOf(w * 0.28f, h * 0.31f)

        // Subtle ambient studio spotlight backdrop glow (Apple AirPods pairing aura)
        paint.shader = RadialGradient(
            cx, h * 0.52f, unit * 2.15f,
            intArrayOf(
                Color.argb(38, 0, 122, 255),
                Color.argb(18, 130, 175, 255),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, h * 0.52f, unit * 2.15f, paint)
        paint.shader = null

        // Soft studio ground contact shadows
        val caseCx = cx - unit * 0.62f
        val caseCy = h * 0.58f
        val budsCx = cx + unit * 0.62f
        val budsCy = h * 0.50f

        drawFloorShadow(canvas, caseCx, caseCy + unit * 0.78f, unit * 0.85f, unit * 0.16f)
        drawFloorShadow(canvas, budsCx, caseCy + unit * 0.78f, unit * 0.92f, unit * 0.15f)

        // Left side: 3D SoundPEATS C30 Charging Case with animated hinged lid
        drawChargingCase3D(canvas, caseCx, caseCy, unit, pal)

        // Right side: Pair of 3D turntable rotating SoundPEATS C30 earbuds (z-sorted by depth!)
        drawTurntableEarbuds3D(canvas, budsCx, budsCy, unit, pal)
    }

    private fun drawFloorShadow(canvas: Canvas, cx: Float, cy: Float, rx: Float, ry: Float) {
        paint.shader = RadialGradient(
            cx, cy, rx,
            intArrayOf(Color.argb(56, 15, 23, 42), Color.argb(18, 15, 23, 42), Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.save()
        canvas.scale(1f, ry / rx, cx, cy)
        canvas.drawCircle(cx, cy, rx, paint)
        canvas.restore()
        paint.shader = null
    }

    private fun drawChargingCase3D(canvas: Canvas, cx: Float, cy: Float, u: Float, pal: Palette) {
        val caseW = u * 1.48f
        val caseH = u * 1.24f
        val left = cx - caseW * 0.5f
        val top = cy - caseH * 0.5f
        val seamY = top + caseH * 0.34f
        val r = u * 0.38f

        // Gentle 3D breathing sway synced to yaw
        val swayX = sin(yawRad * 0.7f) * u * 0.04f

        canvas.save()
        canvas.translate(swayX, 0f)

        val openFrac = (lidAngleDeg / 96f).coerceIn(0f, 1.05f)

        // 1. Open Lid tilted behind case (visible as lid opens)
        if (openFrac > 0.03f) {
            val lidVisH = caseH * 0.36f * (0.35f + 0.65f * openFrac)
            val lidTop = seamY - lidVisH - openFrac * u * 0.28f
            val lidRect = RectF(
                left + u * 0.04f * openFrac,
                lidTop,
                left + caseW - u * 0.04f * openFrac,
                seamY + u * 0.14f
            )
            paint.shader = LinearGradient(
                lidRect.left, lidRect.top, lidRect.right, lidRect.bottom,
                pal.caseTop, pal.caseBot, Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(lidRect, r * 0.92f, r * 0.92f, paint)

            // Inner lid recess glow
            val innerLid = RectF(
                lidRect.left + u * 0.11f,
                lidRect.top + u * 0.10f,
                lidRect.right - u * 0.11f,
                seamY + u * 0.04f
            )
            paint.shader = LinearGradient(
                innerLid.left, innerLid.top, innerLid.left, innerLid.bottom,
                pal.cavityDark, pal.caseMid, Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(innerLid, r * 0.65f, r * 0.65f, paint)
            paint.shader = null
        }

        // 2. Dark interior charging cradle cavity (visible when open)
        if (openFrac > 0.08f) {
            rect.set(left + u * 0.06f, seamY - u * 0.14f * openFrac, left + caseW - u * 0.06f, seamY + u * 0.18f)
            paint.color = pal.cavityDark
            canvas.drawOval(rect, paint)

            // Earbud cradle silhouettes peeking out inside case
            val peekLift = budLift * u * 0.12f
            drawMiniCradleBud(canvas, cx - u * 0.26f, seamY - peekLift, u * 0.22f, pal)
            drawMiniCradleBud(canvas, cx + u * 0.26f, seamY - peekLift, u * 0.22f, pal)
        }

        // 3. Lower Case Body (3D cylindrical specular shading)
        val bodyRect = RectF(left, seamY - u * 0.02f, left + caseW, top + caseH)
        val glintX = left + caseW * (0.28f + 0.18f * sin(shimmerPhase))
        paint.shader = LinearGradient(
            left, bodyRect.top, left + caseW, bodyRect.bottom,
            intArrayOf(pal.caseMid, pal.caseTop, pal.caseMid, pal.caseBot),
            floatArrayOf(0f, ((glintX - left) / caseW).coerceIn(0.15f, 0.75f), 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        path.reset()
        path.addRoundRect(
            bodyRect,
            floatArrayOf(u * 0.08f, u * 0.08f, u * 0.08f, u * 0.08f, r, r, r, r),
            Path.Direction.CW
        )
        canvas.drawPath(path, paint)

        // Subtle metallic rim on body
        strokePaint.strokeWidth = 1.6f
        strokePaint.shader = LinearGradient(
            left, bodyRect.top, left, bodyRect.bottom,
            Color.argb(140, 255, 255, 255),
            Color.argb(35, 0, 0, 0),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(path, strokePaint)
        strokePaint.shader = null

        // 4. Closed Lid Front Cap (fades out cleanly as lid opens past 35 deg)
        val closedAlpha = ((1f - openFrac * 1.45f).coerceIn(0f, 1f) * 255).toInt()
        if (closedAlpha > 4) {
            val closedRect = RectF(left, top, left + caseW, seamY + u * 0.03f)
            paint.shader = LinearGradient(
                left, top, left + caseW, seamY,
                pal.caseTop, pal.caseMid, Shader.TileMode.CLAMP
            )
            paint.alpha = closedAlpha
            path.reset()
            path.addRoundRect(
                closedRect,
                floatArrayOf(r, r, r, r, u * 0.06f, u * 0.06f, u * 0.06f, u * 0.06f),
                Path.Direction.CW
            )
            canvas.drawPath(path, paint)
            paint.alpha = 255
        }

        // 5. Recessed thumb lip + glowing status LED (Apple AirPods signature detail)
        val lipW = caseW * 0.24f
        rect.set(cx - lipW * 0.5f, seamY + u * 0.01f, cx + lipW * 0.5f, seamY + u * 0.07f)
        paint.shader = null
        paint.color = Color.argb(70, 0, 0, 0)
        canvas.drawRoundRect(rect, u * 0.03f, u * 0.03f, paint)

        val ledColor = when {
            caseBatteryPct in 0..20 -> Color.parseColor("#FF9500")
            else -> Color.parseColor("#34C759")
        }
        val ledPulse = 0.72f + 0.28f * sin(shimmerPhase * 1.8f)
        val ledY = seamY + u * 0.30f
        paint.shader = RadialGradient(
            cx, ledY, u * 0.13f,
            intArrayOf(Color.argb((170 * ledPulse).toInt(), Color.red(ledColor), Color.green(ledColor), Color.blue(ledColor)), Color.TRANSPARENT),
            floatArrayOf(0.2f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, ledY, u * 0.13f, paint)
        paint.shader = null
        paint.color = ledColor
        canvas.drawCircle(cx, ledY, u * 0.035f, paint)

        canvas.restore()
    }

    private fun drawMiniCradleBud(canvas: Canvas, cx: Float, cy: Float, r: Float, pal: Palette) {
        paint.shader = RadialGradient(
            cx - r * 0.25f, cy - r * 0.25f, r * 1.1f,
            pal.budLight, pal.budDark, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, paint)
        paint.shader = null
    }

    private fun drawTurntableEarbuds3D(canvas: Canvas, cx: Float, cy: Float, u: Float, pal: Palette) {
        // 3D orbit coordinates for Left & Right earbuds around shared turntable axis
        val orbitRx = u * 0.44f
        val orbitRy = u * 0.08f
        val liftOffset = (1f - budLift) * u * 0.38f

        val angleL = yawRad
        val angleR = yawRad + Math.PI.toFloat()

        data class BudPose(val isLeft: Boolean, val x: Float, val y: Float, val z: Float, val angle: Float)

        val poseL = BudPose(
            isLeft = true,
            x = cx + cos(angleL) * orbitRx,
            y = cy + sin(angleL) * orbitRy + liftOffset,
            z = sin(angleL),
            angle = angleL
        )
        val poseR = BudPose(
            isLeft = false,
            x = cx + cos(angleR) * orbitRx,
            y = cy + sin(angleR) * orbitRy + liftOffset,
            z = sin(angleR),
            angle = angleR
        )

        // Painter's algorithm: draw back earbud first, closer earbud on top
        val ordered = if (poseL.z < poseR.z) listOf(poseL, poseR) else listOf(poseR, poseL)
        for (p in ordered) {
            val depthScale = 0.90f + 0.14f * ((p.z + 1f) * 0.5f)
            val facingCos = cos(p.angle)
            drawSingleEarbud3D(canvas, p.x, p.y, u * depthScale, facingCos, p.isLeft, pal)
        }
    }

    private fun drawSingleEarbud3D(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        u: Float,
        facingCos: Float,
        isLeft: Boolean,
        pal: Palette
    ) {
        canvas.save()
        canvas.translate(cx, cy)

        // Subtle dynamic tilt like Apple's AirPods showcase
        val tilt = (if (isLeft) -7f else 7f) * (0.4f + 0.6f * abs(facingCos))
        canvas.rotate(tilt)

        val stemW = u * (0.17f + 0.05f * abs(facingCos))
        val stemH = u * 1.12f
        val stemTop = -u * 0.34f

        // 1. Angled Ergonomic Stem (SoundPEATS C30 metallic-accented blade stem)
        rect.set(-stemW * 0.5f, stemTop, stemW * 0.5f, stemTop + stemH)
        paint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.top,
            intArrayOf(pal.budDark, pal.budLight, pal.budMid, pal.budDark),
            floatArrayOf(0f, 0.32f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, stemW * 0.48f, stemW * 0.48f, paint)

        // SoundPEATS metallic accent stripe along outer stem face
        val accentAlpha = (abs(facingCos) * 230).toInt().coerceIn(50, 230)
        paint.shader = null
        paint.color = Color.argb(
            accentAlpha,
            Color.red(pal.accentMetal),
            Color.green(pal.accentMetal),
            Color.blue(pal.accentMetal)
        )
        val stripeW = stemW * 0.24f
        rect.set(-stripeW * 0.5f, stemTop + stemH * 0.16f, stripeW * 0.5f, stemTop + stemH * 0.72f)
        canvas.drawRoundRect(rect, stripeW * 0.5f, stripeW * 0.5f, paint)

        // Metallic charging contact tip at bottom of stem
        paint.color = pal.accentMetal
        rect.set(-stemW * 0.36f, stemTop + stemH - u * 0.08f, stemW * 0.36f, stemTop + stemH)
        canvas.drawRoundRect(rect, u * 0.04f, u * 0.04f, paint)

        // 2. Acoustic Earbud Head (3D sphere-ellipsoid projection)
        val dir = if (facingCos >= 0f) 1f else -1f
        val headOffsetX = dir * u * 0.20f * abs(facingCos)
        val headCx = headOffsetX
        val headCy = -u * 0.30f
        val headRx = u * (0.28f + 0.11f * abs(facingCos))
        val headRy = u * 0.30f

        paint.shader = RadialGradient(
            headCx - headRx * 0.28f, headCy - headRy * 0.32f, headRx * 1.45f,
            intArrayOf(pal.budLight, pal.budMid, pal.budDark),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        rect.set(headCx - headRx, headCy - headRy, headCx + headRx, headCy + headRy)
        canvas.drawOval(rect, paint)

        // 3. Soft Silicone In-Ear Tip (visible proportionally to 3D yaw angle)
        val tipShift = dir * (headRx * 0.85f)
        val tipRx = u * (0.14f + 0.08f * abs(facingCos))
        val tipRy = u * 0.22f
        paint.shader = RadialGradient(
            headCx + tipShift - tipRx * 0.2f, headCy - tipRy * 0.2f, tipRy * 1.3f,
            pal.budMid, pal.tipColor, Shader.TileMode.CLAMP
        )
        rect.set(
            headCx + tipShift - tipRx,
            headCy - tipRy + u * 0.02f,
            headCx + tipShift + tipRx,
            headCy + tipRy + u * 0.02f
        )
        canvas.drawOval(rect, paint)

        // 4. Glossy specular highlight dot on earbud dome
        paint.shader = null
        paint.color = Color.argb(120, 255, 255, 255)
        canvas.drawOval(
            headCx - headRx * 0.45f,
            headCy - headRy * 0.55f,
            headCx - headRx * 0.05f,
            headCy - headRy * 0.22f,
            paint
        )

        // Subtle acoustic mesh vent pill
        paint.color = Color.argb(145, 0, 0, 0)
        canvas.drawRoundRect(
            headCx - u * 0.06f,
            headCy + u * 0.02f,
            headCx + u * 0.06f,
            headCy + u * 0.10f,
            u * 0.04f,
            u * 0.04f,
            paint
        )

        canvas.restore()
    }
}
