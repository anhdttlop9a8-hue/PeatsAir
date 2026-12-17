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
 * Apple iOS 26 Peak Liquid Glass surface with AGSL optical bevel, Fresnel rim,
 * and subtle travelling prismatic Cauchy dispersion wave (API 33+).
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

    var popupHeroStyle: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var shimmerPhase: Float = 0f
        set(value) {
            field = value
            if (popupHeroStyle) invalidate()
        }

    private val density = resources.displayMetrics.density
    private val rect = RectF()
    private val clipPath = Path()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * density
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
            sh.setFloatUniform("uPopup", if (popupHeroStyle) 1f else 0f)
            sh.setFloatUniform("uPhase", shimmerPhase)
            shaderPaint.shader = sh
            canvas.drawRoundRect(rect, r, r, shaderPaint)
        } else {
            fillPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                if (popupHeroStyle) Color.argb(246, 252, 253, 255) else Color.argb(222, 255, 255, 255),
                if (popupHeroStyle) Color.argb(236, 236, 242, 251) else Color.argb(188, 241, 246, 255),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, r, r, fillPaint)
            strokePaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                Color.argb(250, 255, 255, 255),
                Color.argb(44, 15, 23, 42),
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
            uniform float uPopup;
            uniform float uPhase;

            float sdRoundBox(float2 p, float2 b, float r) {
                float2 q = abs(p) - b + float2(r);
                return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
            }

            half4 main(float2 fragCoord) {
                float2 center = uSize * 0.5;
                float2 p = fragCoord - center;
                float d = sdRoundBox(p, center, uRadius);
                if (d > 0.75) return half4(0.0);

                float2 uv = fragCoord / max(uSize, float2(1.0));

                // Pure Apple iOS 26 ceramic porcelain frosted glass body
                float3 topCol = mix(float3(0.992, 0.996, 1.0), float3(0.985, 0.991, 1.0), uPopup);
                float3 botCol = mix(float3(0.935, 0.956, 0.988), float3(0.915, 0.940, 0.978), uPopup);
                float3 base = mix(topCol, botCol, smoothstep(0.0, 1.0, uv.y));

                // Soft studio top-dome ambient reflection
                float topHalo = exp(-uv.y * 4.2) * (0.10 + 0.05 * uPopup);

                // Optical Fresnel edge & travelling rainbow Cauchy dispersion on rim
                float rimWide = smoothstep(-26.0, -1.0, d);
                float rimHairline = smoothstep(-2.8, -0.35, d);
                float angle = atan(p.y, p.x);

                float3 prism = float3(
                    0.5 + 0.5 * sin(angle * 2.0 + uPhase),
                    0.5 + 0.5 * sin(angle * 2.0 + uPhase + 2.094),
                    0.5 + 0.5 * sin(angle * 2.0 + uPhase + 4.188)
                );

                // Travelling diagonal glass sheen when popup opens
                float sheenPos = sin(uPhase * 0.65) * 0.5 + 0.5;
                float diag = (uv.x * 0.65 + uv.y * 0.35) - sheenPos;
                float sheen = exp(-diag * diag * 38.0) * uPopup * 0.045;

                // Interactive radial caustic highlight under finger
                float distTouch = length(fragCoord - uTouch);
                float caustic = exp(-distTouch * 0.011) * uPress * 0.14;

                // Subtle bottom ambient shadow inside bevel for physical 3D glass thickness
                float botShade = smoothstep(0.75, 1.0, uv.y) * rimWide * 0.045;

                float3 col = base
                    + float3(1.0) * (topHalo + sheen)
                    + prism * rimWide * (0.04 + 0.045 * uPopup + 0.05 * uPress)
                    + float3(1.0) * rimHairline * (0.38 + 0.12 * uPopup)
                    + float3(0.84, 0.93, 1.0) * caustic
                    - float3(0.18, 0.24, 0.35) * botShade;

                float edgeAA = 1.0 - smoothstep(-0.85, 0.55, d);
                float alpha = mix(0.85, 0.935, uPopup) * edgeAA;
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
                    v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(85L).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(190L).start()
                }
            }
            false
        }
    }
}
