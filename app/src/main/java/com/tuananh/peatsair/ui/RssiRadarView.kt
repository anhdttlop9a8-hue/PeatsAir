package com.tuananh.peatsair.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/**
 * Live BLE RSSI Kalman Proximity Radar for finding a lost SoundPEATS C30 earbud.
 * Smoothly shifts from cool blue (far) -> amber (warm) -> vibrant emerald (right next to you).
 */
class RssiRadarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var proximityHeat: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var activeScanning: Boolean = false
        set(value) {
            field = value
            if (value) postInvalidateOnAnimation() else invalidate()
        }

    private var pulse = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val maxR = min(cx, cy) - 8f
        if (maxR <= 10f) return

        val tint = when {
            proximityHeat >= 0.72f -> Color.parseColor("#34C759")
            proximityHeat >= 0.42f -> Color.parseColor("#FF9500")
            else -> Color.parseColor("#007AFF")
        }

        // Static concentric grid rings
        ringPaint.color = Color.argb(38, 15, 23, 42)
        ringPaint.strokeWidth = 2f
        for (i in 1..3) {
            canvas.drawCircle(cx, cy, maxR * (i / 3f), ringPaint)
        }

        // Animated sonar pulse waves when scanning
        if (activeScanning) {
            pulse = (pulse + 0.014f) % 1f
            for (k in 0..1) {
                val p = (pulse + k * 0.5f) % 1f
                val r = maxR * (0.18f + 0.82f * p)
                val alpha = ((1f - p) * 165).toInt()
                ringPaint.color = Color.argb(alpha, Color.red(tint), Color.green(tint), Color.blue(tint))
                ringPaint.strokeWidth = 4f * (1f - p * 0.5f)
                canvas.drawCircle(cx, cy, r, ringPaint)
            }
        }

        // Inner heat core proportional to Kalman proximity
        val coreR = maxR * (0.20f + 0.65f * proximityHeat)
        paint.shader = RadialGradient(
            cx, cy, coreR.coerceAtLeast(12f),
            intArrayOf(
                Color.argb(190, Color.red(tint), Color.green(tint), Color.blue(tint)),
                Color.argb(40, Color.red(tint), Color.green(tint), Color.blue(tint)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, coreR, paint)
        paint.shader = null

        paint.color = tint
        canvas.drawCircle(cx, cy, 12f, paint)

        if (activeScanning) {
            postInvalidateOnAnimation()
        }
    }
}
