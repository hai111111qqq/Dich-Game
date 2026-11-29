package com.example.gametranslator

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View

/** Vẽ bản dịch tiếng Việt đè lên đúng vị trí chữ Hán gốc. */
class TranslationOverlayView(ctx: Context) : View(ctx) {

    data class Item(val rect: Rect, val text: String, val lineCount: Int)

    private var items: List<Item> = emptyList()
    private val d = ctx.resources.displayMetrics.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 18, 18, 24) }
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    fun setItems(list: List<Item>) {
        items = list
        invalidate()
    }

    fun clear() = setItems(emptyList())

    fun hasItems() = items.isNotEmpty()

    override fun onDraw(canvas: Canvas) {
        val pad = 4 * d
        for (item in items) {
            val lineH = item.rect.height().toFloat() / item.lineCount.coerceAtLeast(1)
            tp.textSize = (lineH * 0.7f).coerceIn(11 * d, 20 * d)

            // Tiếng Việt dài hơn chữ Hán nên cho hộp rộng ra, canh giữa theo chữ gốc.
            val oneLine = tp.measureText(item.text) + 2 * pad
            val boxW = maxOf(item.rect.width().toFloat() + 2 * pad, minOf(oneLine, width * 0.7f))
                .coerceAtMost(width - 8 * d)
            val innerW = (boxW - 2 * pad).toInt().coerceAtLeast(1)

            val layout = StaticLayout.Builder
                .obtain(item.text, 0, item.text.length, tp, innerW)
                .build()
            val boxH = layout.height + 2 * pad

            val left = (item.rect.exactCenterX() - boxW / 2).coerceIn(0f, maxOf(0f, width - boxW))
            val top = item.rect.top.toFloat().coerceIn(0f, maxOf(0f, height - boxH))

            canvas.drawRoundRect(left, top, left + boxW, top + boxH, 6 * d, 6 * d, bg)
            canvas.save()
            canvas.translate(left + pad, top + pad)
            layout.draw(canvas)
            canvas.restore()
        }
    }
}
