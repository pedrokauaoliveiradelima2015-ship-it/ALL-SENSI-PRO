package com.allsensi.pro

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.hypot

class TouchLabView(context: Context) : View(context) {
    private val points = mutableMapOf<Int, PointF>()
    private val trail = mutableListOf<PointF>()
    private var lastSampleTime = 0L
    private var avgDt = 0.0
    private var liveHz = 0
    private var peakHz = 0
    private var maxFingers = 0
    private var lastX = 0f
    private var lastY = 0f
    private var swipeSpeed = 0f
    private var swipeAngle = 0f

    private val gridPaint = Paint().apply { color = Color.parseColor("#241509"); strokeWidth = 2f }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF6B00"); strokeWidth = 6f; style = Paint.Style.STROKE
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF9500"); strokeWidth = 4f; style = Paint.Style.STROKE
    }
    private val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 34f; typeface = Typeface.MONOSPACE
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFBE73"); textSize = 27f; typeface = Typeface.MONOSPACE
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val id = event.getPointerId(idx)
                points[id] = PointF(event.getX(idx), event.getY(idx))
                if (points.size > maxFingers) maxFingers = points.size
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    trail.clear()
                    lastX = event.x; lastY = event.y
                    lastSampleTime = event.eventTime
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (h in 0 until event.historySize) {
                    recordSample(event.getHistoricalEventTime(h))
                }
                recordSample(event.eventTime)

                for (i in 0 until event.pointerCount) {
                    points[event.getPointerId(i)] = PointF(event.getX(i), event.getY(i))
                }
                val dt = (event.eventTime - lastSampleTime).coerceAtLeast(1L)
                val dx = event.x - lastX
                val dy = event.y - lastY
                val dist = hypot(dx, dy)
                if (dist > 2f) {
                    swipeSpeed = dist / dt.toFloat()
                    swipeAngle = Math.toDegrees(atan2(-dy.toDouble(), dx.toDouble())).toFloat()
                    lastX = event.x; lastY = event.y
                }
                trail.add(PointF(event.x, event.y))
                if (trail.size > 40) trail.removeAt(0)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                points.remove(event.getPointerId(event.actionIndex))
            }
            MotionEvent.ACTION_CANCEL -> points.clear()
        }
        invalidate()
        return true
    }

    private fun recordSample(t: Long) {
        if (lastSampleTime > 0L && t > lastSampleTime) {
            val dt = (t - lastSampleTime).toDouble()
            avgDt = if (avgDt == 0.0) dt else (avgDt * 0.85 + dt * 0.15)
            liveHz = (1000.0 / avgDt).toInt().coerceIn(1, 1000)
            if (liveHz > peakHz) peakHz = liveHz
        }
        lastSampleTime = t
    }

    fun resetMetrics() {
        liveHz = 0; peakHz = 0; maxFingers = 0; avgDt = 0.0
        swipeSpeed = 0f; swipeAngle = 0f; trail.clear(); points.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.parseColor("#0A0A0A"))
        val step = 70f
        var x = 0f
        while (x < width) { canvas.drawLine(x, 0f, x, height.toFloat(), gridPaint); x += step }
        var y = 0f
        while (y < height) { canvas.drawLine(0f, y, width.toFloat(), y, gridPaint); y += step }

        if (trail.size > 1) {
            val p = Path().apply {
                moveTo(trail[0].x, trail[0].y)
                for (i in 1 until trail.size) lineTo(trail[i].x, trail[i].y)
            }
            canvas.drawPath(p, trailPaint)
        }

        points.forEach { (id, pt) ->
            canvas.drawCircle(pt.x, pt.y, 48f, ringPaint)
            canvas.drawText("D${id + 1}", pt.x - 16f, pt.y - 58f, subPaint)
        }

        canvas.drawText("TOUCH RATE: $liveHz Hz (PICO: $peakHz Hz)", 24f, 44f, txtPaint)
        canvas.drawText("DEDOS ATIVOS: ${points.size} (MÁX: $maxFingers)", 24f, 84f, subPaint)
        canvas.drawText("PUXADA: %.2f px/ms • ÂNGULO: %.0f°".format(swipeSpeed, swipeAngle), 24f, 122f, subPaint)
        if (points.isEmpty() && trail.isEmpty()) {
            canvas.drawText("Arraste rápido ou toque com vários dedos aqui", 24f, height / 2f, subPaint)
        }
    }
}
