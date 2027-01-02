package dev.tvapkpush

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

class UiIcon(private val kind: Kind, color: Int) : Drawable() {
    enum class Kind { DEVICES, FILE, CHEVRON, MORE, INFO, CHECK, CIRCLE, HELP, RETRY, PUSH, APPS, SEARCH, DOWNLOAD, CLOSE, PLUS,
        TOOLS, REMOTE, CAMERA, PROCESS, FOLDER, LOGS, TERMINAL, POWER, TICK, SCAN,
        UPLOAD, COPY, PLAY, STOP, DISABLE, DELETE }

    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        strokeWidth = 1.7f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path().apply {
        when (kind) {
            Kind.TICK -> {
                moveTo(4f, 12f); lineTo(10f, 18f); lineTo(20f, 5f)
            }
            Kind.SCAN -> {
                addCircle(12f, 12f, 1.6f, Path.Direction.CW)
                addArc(6f, 6f, 18f, 18f, -48f, 96f)
                addArc(6f, 6f, 18f, 18f, 132f, 96f)
                addArc(2f, 2f, 22f, 22f, -48f, 96f)
                addArc(2f, 2f, 22f, 22f, 132f, 96f)
            }
            Kind.TOOLS -> {
                addRoundRect(2f, 7f, 22f, 20f, 2f, 2f, Path.Direction.CW)
                moveTo(8f, 7f); lineTo(8f, 4f); lineTo(16f, 4f); lineTo(16f, 7f)
                moveTo(2f, 12f); lineTo(22f, 12f)
                moveTo(8f, 11f); lineTo(8f, 14f); moveTo(16f, 11f); lineTo(16f, 14f)
            }
            Kind.REMOTE -> {
                addRoundRect(6f, 1.5f, 18f, 22.5f, 4f, 4f, Path.Direction.CW)
                addCircle(12f, 8f, 3f, Path.Direction.CW)
                moveTo(10f, 15f); lineTo(10f, 18f)
                moveTo(14f, 15f); lineTo(14f, 18f)
            }
            Kind.CAMERA -> {
                moveTo(2f, 9f); lineTo(2f, 6f); quadTo(2f, 3f, 5f, 3f); lineTo(9f, 3f)
                moveTo(15f, 3f); lineTo(19f, 3f); quadTo(22f, 3f, 22f, 6f); lineTo(22f, 9f)
                moveTo(2f, 15f); lineTo(2f, 18f); quadTo(2f, 21f, 5f, 21f); lineTo(9f, 21f)
                moveTo(15f, 21f); lineTo(19f, 21f); quadTo(22f, 21f, 22f, 18f); lineTo(22f, 15f)
                addCircle(12f, 12f, 4f, Path.Direction.CW)
            }
            Kind.PROCESS -> {
                moveTo(2f, 12f); lineTo(6f, 12f); lineTo(9f, 4f); lineTo(14f, 20f)
                lineTo(17f, 12f); lineTo(22f, 12f)
            }
            Kind.FOLDER -> {
                moveTo(2f, 7f); quadTo(2f, 4f, 5f, 4f); lineTo(9f, 4f); lineTo(12f, 7f)
                lineTo(20f, 7f); quadTo(22f, 7f, 22f, 9f); lineTo(22f, 18f)
                quadTo(22f, 20f, 20f, 20f); lineTo(4f, 20f); quadTo(2f, 20f, 2f, 18f); close()
                moveTo(2f, 10f); lineTo(22f, 10f)
            }
            Kind.LOGS -> {
                for (y in listOf(5f, 12f, 19f)) {
                    moveTo(3f, y); lineTo(4f, y); moveTo(9f, y); lineTo(21f, y)
                }
            }
            Kind.TERMINAL -> {
                addRoundRect(2f, 4f, 22f, 20f, 3f, 3f, Path.Direction.CW)
                moveTo(6f, 9f); lineTo(9f, 12f); lineTo(6f, 15f)
                moveTo(13f, 15f); lineTo(18f, 15f)
            }
            Kind.POWER -> {
                addArc(3f, 3f, 21f, 21f, -55f, 290f)
                moveTo(12f, 2f); lineTo(12f, 11f)
            }
            Kind.DEVICES -> {
                moveTo(12f, 17.5f); lineTo(4f, 17.5f); quadTo(2f, 17.5f, 2f, 15.5f)
                lineTo(2f, 5.5f); quadTo(2f, 3.5f, 4f, 3.5f); lineTo(19f, 3.5f)
                quadTo(21f, 3.5f, 21f, 5.5f); lineTo(21f, 7f)
                moveTo(9f, 17.5f); lineTo(9f, 21f); moveTo(6f, 21f); lineTo(12f, 21f)
                addRoundRect(15f, 10f, 23f, 22f, 1.5f, 1.5f, Path.Direction.CW)
                moveTo(18f, 19.5f); lineTo(20f, 19.5f)
            }
            Kind.FILE -> {
                moveTo(6f, 2f); lineTo(14f, 2f); lineTo(20f, 8f); lineTo(20f, 20f)
                quadTo(20f, 22f, 18f, 22f); lineTo(6f, 22f); quadTo(4f, 22f, 4f, 20f)
                lineTo(4f, 4f); quadTo(4f, 2f, 6f, 2f)
                moveTo(14f, 2f); lineTo(14f, 8f); lineTo(20f, 8f)
                moveTo(8f, 13f); lineTo(16f, 13f); moveTo(8f, 17f); lineTo(13f, 17f)
            }
            Kind.CHEVRON -> { moveTo(9f, 6f); lineTo(15f, 12f); lineTo(9f, 18f) }
            Kind.INFO -> {
                addCircle(12f, 12f, 9f, Path.Direction.CW)
                moveTo(12f, 11f); lineTo(12f, 17f)
                moveTo(12f, 7.2f); lineTo(12f, 7.3f)
            }
            Kind.CHECK -> {
                addCircle(12f, 12f, 9f, Path.Direction.CW)
                moveTo(7.5f, 12f); lineTo(10.5f, 15f); lineTo(16.5f, 9f)
            }
            Kind.CIRCLE -> addCircle(12f, 12f, 9f, Path.Direction.CW)
            Kind.HELP -> {
                addCircle(12f, 12f, 9f, Path.Direction.CW)
                moveTo(9f, 8.5f); cubicTo(9f, 5.5f, 15f, 5.5f, 15f, 9f)
                cubicTo(15f, 11.5f, 12f, 11f, 12f, 14f)
                moveTo(12f, 17f); lineTo(12f, 17.1f)
            }
            Kind.RETRY -> {
                moveTo(4f, 10f); cubicTo(5f, 4f, 13f, 1.5f, 18f, 6f)
                cubicTo(23f, 10.5f, 20f, 20f, 13f, 20f)
                cubicTo(9f, 20f, 6.5f, 18f, 5.5f, 16f)
                moveTo(4f, 4f); lineTo(4f, 10f); lineTo(10f, 10f)
            }
            Kind.PUSH -> {
                moveTo(13f, 6.5f); lineTo(13f, 4f); quadTo(13f, 2f, 11f, 2f)
                lineTo(5f, 2f); quadTo(3f, 2f, 3f, 4f); lineTo(3f, 20f)
                quadTo(3f, 22f, 5f, 22f); lineTo(11f, 22f); quadTo(13f, 22f, 13f, 20f)
                lineTo(13f, 16.5f)
                moveTo(7f, 18.5f); lineTo(9f, 18.5f)
                moveTo(9f, 11.5f); lineTo(21f, 11.5f)
                moveTo(17f, 7.5f); lineTo(21f, 11.5f); lineTo(17f, 15.5f)
            }
            Kind.APPS -> {
                addRoundRect(3f, 3f, 10f, 10f, 2f, 2f, Path.Direction.CW)
                addRoundRect(14f, 3f, 21f, 10f, 2f, 2f, Path.Direction.CW)
                addRoundRect(3f, 14f, 10f, 21f, 2f, 2f, Path.Direction.CW)
                addRoundRect(14f, 14f, 21f, 21f, 2f, 2f, Path.Direction.CW)
            }
            Kind.SEARCH -> {
                addCircle(10.5f, 10.5f, 6.5f, Path.Direction.CW)
                moveTo(15.5f, 15.5f); lineTo(21f, 21f)
            }
            Kind.COPY -> {
                addRoundRect(8f, 8f, 21f, 21f, 2f, 2f, Path.Direction.CW)
                moveTo(5f, 16f); lineTo(3f, 16f); lineTo(3f, 3f); lineTo(16f, 3f); lineTo(16f, 5f)
            }
            Kind.PLAY -> { moveTo(6f, 3f); lineTo(20f, 12f); lineTo(6f, 21f); close() }
            Kind.STOP -> addRoundRect(4f, 4f, 20f, 20f, 3f, 3f, Path.Direction.CW)
            Kind.DISABLE -> {
                addCircle(12f, 12f, 9f, Path.Direction.CW)
                moveTo(6f, 6f); lineTo(18f, 18f)
            }
            Kind.DELETE -> {
                moveTo(3f, 6f); lineTo(21f, 6f)
                moveTo(9f, 6f); lineTo(9f, 3f); lineTo(15f, 3f); lineTo(15f, 6f)
                moveTo(5f, 6f); lineTo(6f, 21f); lineTo(18f, 21f); lineTo(19f, 6f)
                moveTo(10f, 10f); lineTo(10f, 17f); moveTo(14f, 10f); lineTo(14f, 17f)
            }
            Kind.DOWNLOAD, Kind.UPLOAD -> {
                moveTo(12f, 3f); lineTo(12f, 15f)
                if (kind == Kind.UPLOAD) {
                    moveTo(7f, 8f); lineTo(12f, 3f); lineTo(17f, 8f)
                } else {
                    moveTo(7f, 10f); lineTo(12f, 15f); lineTo(17f, 10f)
                }
                moveTo(4f, 15f); lineTo(4f, 19f); quadTo(4f, 21f, 6f, 21f)
                lineTo(18f, 21f); quadTo(20f, 21f, 20f, 19f); lineTo(20f, 15f)
            }
            Kind.CLOSE -> { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }
            Kind.PLUS -> { moveTo(5f, 12f); lineTo(19f, 12f); moveTo(12f, 5f); lineTo(12f, 19f) }
            Kind.MORE -> Unit
        }
    }

    override fun draw(canvas: Canvas) {
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        if (kind == Kind.MORE) {
            pen.style = Paint.Style.FILL
            canvas.drawCircle(5f, 12f, 1.6f, pen)
            canvas.drawCircle(12f, 12f, 1.6f, pen)
            canvas.drawCircle(19f, 12f, 1.6f, pen)
        } else canvas.drawPath(path, pen)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { pen.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { pen.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Drawable 兼容接口")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
