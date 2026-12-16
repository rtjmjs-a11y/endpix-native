package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF

/**
 * 平铺化角色标记的图形图标图集(纯 android.graphics 绘制, 不使用文字/Compose).
 *
 * 图集为 4×4 网格, 每格 96×96 px, 共 13 个图标, 按 role index 0..12 顺序排布(从左到右、从上到下):
 *   0      = 中间(靶心: 圆环 + 中心圆点)
 *   1..4   = 上 / 右 / 下 / 左 粗体块状箭头
 *   5..8   = 左上 / 右上 / 左下 / 右下 外角(凸出的 L 形圆角折角, 折角朝向对应角)
 *   9..12  = 左上 / 右上 / 左下 / 右下 内角(向对应角开口的内凹 1/4 圆弧带)
 *
 * 所有图标: 白色填充 + 深色(0xCC000000)圆角描边, 居中于 96×96 格内(边距约 12–16px),
 * 缩小到 20–30px 的屏幕格子时仍可辨认.
 */
object TilingMarkerIcons {
    const val COLS = 4
    const val ROWS = 4
    const val CELL = 96

    private const val INK = 0xFFFFFFFF.toInt()
    private const val OUTLINE = 0xCC000000.toInt()
    private const val OUTLINE_W = 7f

    // 线形图标(外角折角/内角圆弧)用双笔绘制: 先画深色外带, 再压白色内芯.
    // 深色外带 26 - 白色内芯 12 => 每侧 7px 深色描边, 中间 12px 白色, 与多边形描边观感一致.
    private const val LINE_DARK_W = 26f
    private const val LINE_INK_W = 12f

    private const val CX = 48f
    private const val CY = 48f

    fun buildAtlas(): Bitmap {
        val atlas = Bitmap.createBitmap(COLS * CELL, ROWS * CELL, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(atlas)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = INK
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = OUTLINE
            strokeWidth = OUTLINE_W
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val lineDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = OUTLINE
            strokeWidth = LINE_DARK_W
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val lineInk = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = INK
            strokeWidth = LINE_INK_W
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        // 外角(左上基准): 凸出的 L 形折角, 折角在左上, 两臂分别沿上边/左边展开
        val outerCorner = Path().apply {
            moveTo(68f, 29f)
            lineTo(29f, 29f)
            lineTo(29f, 68f)
        }
        // 内角(左上基准): 内凹 1/4 圆弧, 圆心在左上角方向, 弧带向该角开口
        val innerCorner = Path().apply {
            addArc(RectF(-19f, -19f, 71f, 71f), 0f, 90f)
        }

        for (role in 0..12) {
            val col = role % COLS
            val row = role / COLS
            val save = canvas.save()
            canvas.translate((col * CELL).toFloat(), (row * CELL).toFloat())
            when (role) {
                0 -> drawCenter(canvas, fill, stroke)
                1 -> drawArrow(canvas, fill, stroke, 0f)
                2 -> drawArrow(canvas, fill, stroke, 90f)
                3 -> drawArrow(canvas, fill, stroke, 180f)
                4 -> drawArrow(canvas, fill, stroke, 270f)
                5 -> drawCorner(canvas, outerCorner, lineDark, lineInk, false, false)
                6 -> drawCorner(canvas, outerCorner, lineDark, lineInk, true, false)
                7 -> drawCorner(canvas, outerCorner, lineDark, lineInk, false, true)
                8 -> drawCorner(canvas, outerCorner, lineDark, lineInk, true, true)
                9 -> drawCorner(canvas, innerCorner, lineDark, lineInk, false, false)
                10 -> drawCorner(canvas, innerCorner, lineDark, lineInk, true, false)
                11 -> drawCorner(canvas, innerCorner, lineDark, lineInk, false, true)
                12 -> drawCorner(canvas, innerCorner, lineDark, lineInk, true, true)
            }
            canvas.restoreToCount(save)
        }
        return atlas
    }

    /** 0 = 中间: 靶心(圆环 + 中心圆点). */
    private fun drawCenter(canvas: Canvas, fill: Paint, stroke: Paint) {
        val ring = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addCircle(CX, CY, 31.5f, Path.Direction.CW)
            addCircle(CX, CY, 18f, Path.Direction.CW)
        }
        canvas.drawPath(ring, fill)
        canvas.drawPath(ring, stroke)

        val dot = Path().apply { addCircle(CX, CY, 9f, Path.Direction.CW) }
        canvas.drawPath(dot, fill)
        canvas.drawPath(dot, stroke)
    }

    /** 1..4 = 方向箭头: 以向上箭头为基准绕格子中心顺时针旋转 0/90/180/270 度. */
    private fun drawArrow(canvas: Canvas, fill: Paint, stroke: Paint, rotation: Float) {
        val save = canvas.save()
        canvas.rotate(rotation, CX, CY)
        val arrow = Path().apply {
            moveTo(48f, 16f)   // 箭尖
            lineTo(79f, 47f)   // 箭头右底角
            lineTo(61f, 47f)   // 箭杆右上
            lineTo(61f, 80f)   // 箭杆右下
            lineTo(35f, 80f)   // 箭杆左下
            lineTo(35f, 47f)   // 箭杆左上
            lineTo(17f, 47f)   // 箭头左底角
            close()
        }
        canvas.drawPath(arrow, fill)
        canvas.drawPath(arrow, stroke)
        canvas.restoreToCount(save)
    }

    /** 5..12 = 内外角图标: 以左上角造型为基准, 按需水平/垂直镜像到其余三角. */
    private fun drawCorner(
        canvas: Canvas,
        path: Path,
        lineDark: Paint,
        lineInk: Paint,
        mirrorX: Boolean,
        mirrorY: Boolean,
    ) {
        val save = canvas.save()
        if (mirrorX || mirrorY) {
            canvas.translate(
                if (mirrorX) CELL.toFloat() else 0f,
                if (mirrorY) CELL.toFloat() else 0f,
            )
            canvas.scale(
                if (mirrorX) -1f else 1f,
                if (mirrorY) -1f else 1f,
            )
        }
        canvas.drawPath(path, lineDark)
        canvas.drawPath(path, lineInk)
        canvas.restoreToCount(save)
    }
}
