package dev.tvapkpush

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.widget.Button
import dev.tvapkpush.play.DownloadPhase
import dev.tvapkpush.play.DownloadTask

internal class DownloadButton(context: Context) : Button(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2.5f; strokeCap = Paint.Cap.ROUND }
    private val play = Path().apply { moveTo(-3.5f, -5f); lineTo(5f, 0f); lineTo(-3.5f, 5f); close() }
    var bound: DownloadTask? = null
        private set
    private var fraction = 0f

    init {
        background = RippleDrawable(ColorStateList.valueOf(0x18007AFF), null,
            GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(AppPalette.SURFACE) })
        isAllCaps = false
        setPadding(0, 0, 0, 0)
        textSize = 14f
        setTextColor(AppPalette.BLUE)
        stateListAnimator = null
    }

    fun bind(task: DownloadTask?) {
        visibility = if (task == null) GONE else VISIBLE
        if (bound == task) return
        bound = task
        if (task == null) return
        isEnabled = task.phase.canPause || task.phase.canRetry
        alpha = if (isEnabled) 1f else .45f
        val action = when {
            task.phase.canPause -> "暂停"
            task.phase == DownloadPhase.PAUSED -> "继续"
            task.phase.canRetry -> "重试"
            task.phase == DownloadPhase.PAUSING -> "正在暂停"
            else -> "正在取消"
        }
        if (text != action) text = action
        fraction = if (task.total > 0) (task.bytes.toDouble() / task.total).coerceIn(0.0, 1.0).toFloat() else 0f
        contentDescription = "$action ${task.label}" + if (task.total > 0) "，${(fraction * 100).toInt()}%" else ""
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val task = bound ?: return
        if (task.phase.canRetry && task.phase != DownloadPhase.PAUSED) {
            super.onDraw(canvas)
            return
        }
        val saved = canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(density, density)
        paint.style = Paint.Style.STROKE
        paint.color = 0xFFDCEBFB.toInt()
        canvas.drawCircle(0f, 0f, 13f, paint)
        paint.color = AppPalette.BLUE
        val spinning = task.total <= 0 && task.phase == DownloadPhase.RUNNING
        val start = if (spinning) (SystemClock.uptimeMillis() % 1000) * .36f else -90f
        canvas.drawArc(-13f, -13f, 13f, 13f, start, if (spinning) 100f else fraction * 360f, false, paint)
        paint.style = Paint.Style.FILL
        if (task.phase == DownloadPhase.PAUSED) canvas.drawPath(play, paint)
        else canvas.drawRoundRect(-4.5f, -4.5f, 4.5f, 4.5f, 1.4f, 1.4f, paint)
        canvas.restoreToCount(saved)
        if (spinning) postInvalidateOnAnimation()
    }
}
