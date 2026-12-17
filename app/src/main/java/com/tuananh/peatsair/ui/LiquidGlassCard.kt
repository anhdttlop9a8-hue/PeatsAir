package com.tuananh.peatsair.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout

/**
 * Apple iOS 26 Daylight Liquid Glass surface with AGSL specular refraction rim (API 33+)
 * and hardware-acceleration guard (zero software-canvas RuntimeShader crashes).
 */
class LiquidGlassCard @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    var cornerRadiusDp: Float = 26f
        set(value) {
            field = value
            invalidate()
        }

    var darkPopupStyle: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val rect = RectF()
    private val clipPath = Path()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.15f * density
    }
    private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var agslShader: RuntimeShader? = null

    private var touchX = 0.5f
    private var touchY = 0.5f
    private var pressEnergy = 0f

    init {
        setWillNotDraw(false)
        if (Build.VERSION.SDK_INT >= 33) {
            agslShader = try {
                RuntimeShader(GLASS_AGSL)
            } catch (_: Throwable) {
                null
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (width > 0 && height > 0) {
            touchX = (event.x / width).coerceIn(0f, 1f)
            touchY = (event.y / height).coerceIn(0f, 1f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    pressEnergy = 1f
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pressEnergy = 0f
                    invalidate()
                }
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val r = cornerRadiusDp * density
        rect.set(0f, 0f, w, h)

        if (Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated && agslShader != null) {
            val sh = agslShader!!
            sh.setFloatUniform("uSize", w, h)
            sh.setFloatUniform("uRadius", r)
            sh.setFloatUniform("uTouch", touchX * w, touchY * h)
            sh.setFloatUniform("uPress", pressEnergy)
            sh.setFloatUniform("uDark", if (darkPopupStyle) 1f else 0f)
            shaderPaint.shader = sh
            canvas.drawRoundRect(rect, r, r, shaderPaint)
        } else {
            fillPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                if (darkPopupStyle) Color.argb(242, 250, 252, 255) else Color.argb(218, 255, 255, 255),
                if (darkPopupStyle) Color.argb(232, 236, 241, 249) else Color.argb(182, 242, 247, 255),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, r, r, fillPaint)
            strokePaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                Color.argb(245, 255, 255, 255),
                Color.argb(46, 15, 23, 42),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, r, r, strokePaint)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        val r = cornerRadiusDp * density
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        clipPath.reset()
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clipPath)
        super.dispatchDraw(canvas)
        canvas.restoreToCount(save)
    }

    companion object {
        private const val GLASS_AGSL = """
            uniform float2 uSize;
            uniform float uRadius;
            uniform float2 uTouch;
            uniform float uPress;
            uniform float uDark;

            float sdRoundBox(float2 p, float2 b, float r) {
                float2 q = abs(p) - b + float2(r);
                return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
            }

            half4 main(float2 fragCoord) {
                float2 center = uSize * 0.5;
                float2 p = fragCoord - center;
                float d = sdRoundBox(p, center, uRadius);
                if (d > 0.5) return half4(0.0);

                float2 uv = fragCoord / max(uSize, float2(1.0));

                // Daylight frosted porcelain glass gradient (AirPods iOS 26 card aesthetic)
                float3 topCol = mix(float3(0.99, 0.995, 1.0), float3(0.98, 0.988, 1.0), uDark);
                float3 botCol = mix(float3(0.93, 0.955, 0.99), float3(0.91, 0.935, 0.975), uDark);
                float3 base = mix(topCol, botCol, smoothstep(0.0, 1.0, uv.y));

                // Edge Fresnel + subtle Cauchy rainbow dispersion near curved glass bevel
                float rim = smoothstep(-22.0, -1.0, d);
                float crispEdge = smoothstep(-3.0, -0.4, d);
                float topGlow = smoothstep(0.35, 0.0, uv.y) * 0.14;

                float angle = atan(p.y, p.x);
                float3 prism = float3(
                    0.5 + 0.5 * sin(angle * 2.0 + 0.0),
                    0.5 + 0.5 * sin(angle * 2.0 + 2.09),
                    0.5 + 0.5 * sin(angle * 2.0 + 4.18)
                );

                // Interactive radial caustic highlight under touch
                float distTouch = length(fragCoord - uTouch);
                float caustic = exp(-distTouch * 0.012) * uPress * 0.16;

                float3 col = base
                    + float3(1.0) * topGlow
                    + prism * rim * (0.045 + uPress * 0.055)
                    + float3(1.0) * crispEdge * 0.35
                    + float3(0.85, 0.93, 1.0) * caustic;

                float alpha = mix(0.84, 0.94, uDark) * (1.0 - smoothstep(-1.0, 0.5, d));
                return half4(clamp(col, 0.0, 1.0), alpha);
            }
        """
    }
}

object SpringTouch {
    fun attach(view: View) {
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(90L).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(180L).start()
                }
            }
            false
        }
    }
}
