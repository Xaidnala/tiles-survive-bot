package online.dtrade.tilesbot

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import online.dtrade.tilesbot.core.TaskState
import kotlin.math.min

/** The run as a patch of game map: one tile per task, in running order. */
class TileBoard(c: Context) : View(c) {
    private var states = listOf<TaskState>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        color = c.getColor(R.color.tile_mark)
    }
    private val path = Path()
    private val dp = resources.displayMetrics.density

    fun show(new: List<TaskState>) {
        if (new == states) return
        val resize = new.size != states.size
        states = new
        val done = new.count { it == TaskState.DONE }
        contentDescription = "$done of ${new.size} tasks done"
        if (resize) requestLayout()
        invalidate()
    }

    /** Rows of 5 and 4 tiles, as an isometric map is laid out. */
    private fun rows(): List<Int> {
        val out = ArrayList<Int>()
        var left = states.size
        while (left > 0) { val n = min(left, if (out.size % 2 == 0) 5 else 4); out.add(n); left -= n }
        return out
    }

    private fun half(w: Int) = min(w, (340 * dp).toInt()) / 10f

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val a = half(w)
        val n = rows().size
        setMeasuredDimension(w, if (n == 0) 0 else ((n + 1) * a * 0.56f + a * 0.5f + 8 * dp).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val a = half(width); val b = a * 0.56f
        val x0 = (width - a * 10) / 2
        var i = 0
        for ((r, n) in rows().withIndex()) for (k in 0 until n) {
            val s = states[i++]
            val cx = x0 + a * (1 + 2 * k + if (r % 2 == 1) 1 else 0)
            val lift = if (s == TaskState.RUNNING) 6 * dp else 0f
            tile(canvas, cx, 6 * dp + b * (r + 1) - lift, a - 1.5f * dp, b - 0.9f * dp, a * 0.28f + lift, s)
        }
    }

    private fun tile(c: Canvas, x: Float, y: Float, a: Float, b: Float, depth: Float, s: TaskState) {
        val top = context.getColor(when (s) {
            TaskState.DONE, TaskState.RUNNING -> R.color.tile_done
            TaskState.SKIPPED -> R.color.tile_skip
            TaskState.WAITING -> R.color.tile_wait
        })
        face(c, shade(top, 0.72f), x - a, y, x, y + b, x, y + b + depth, x - a, y + depth)
        face(c, shade(top, 0.56f), x + a, y, x, y + b, x, y + b + depth, x + a, y + depth)
        face(c, top, x, y - b, x + a, y, x, y + b, x - a, y)
        mark.strokeWidth = a * 0.11f
        val m = a * 0.24f
        when (s) { // never by colour alone
            TaskState.DONE -> { c.drawLine(x - m, y, x - m * 0.2f, y + m * 0.6f, mark); c.drawLine(x - m * 0.2f, y + m * 0.6f, x + m, y - m * 0.6f, mark) }
            TaskState.SKIPPED -> c.drawLine(x - m, y, x + m, y, mark)
            TaskState.RUNNING -> for (d in -1..1) c.drawPoint(x + d * m, y, mark)
            TaskState.WAITING -> {}
        }
    }

    private fun face(c: Canvas, color: Int, vararg p: Float) {
        path.rewind(); path.moveTo(p[0], p[1])
        for (i in 2 until p.size step 2) path.lineTo(p[i], p[i + 1])
        path.close(); fill.color = color; c.drawPath(path, fill)
    }

    private fun shade(c: Int, f: Float) =
        Color.rgb((Color.red(c) * f).toInt(), (Color.green(c) * f).toInt(), (Color.blue(c) * f).toInt())
}
