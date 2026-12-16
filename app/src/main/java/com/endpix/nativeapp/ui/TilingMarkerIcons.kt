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
 *   1..4   = 上 / 右 / 下 / 左 实心块状箭头
 *   5..8   = 左上 / 右上 / 左下 / 右下 外角(凸出的 L 形圆角折角, 折角朝向对应角)
 *   9..12  = 左上 / 右上 / 左下 / 右下 内角(向对应角开口的内凹 1/4 圆弧带)
 *
 * 风格: 扁平化纯白实心图形, 无任何深色描边; 用柔和阴影(白色主体下方偏移的模糊半透明剪影)
 * 提升叠在彩色半透明格子上的可读性. 图标居中于 96×96 格内(边距约 12–16px).
 */
object TilingMarkerIcons {
    const val COLS = 4
    const val ROWS = 4
    const val CELL = 96

    private const val INK = 0xFFFFFFFF.toInt()

    // 柔和阴影: 模糊半径 4, 右下偏移 (2, 3), 60% 黑, 无硬边
    private const val SHADOW_COLOR = 0x99000000.toInt()
    private const val SHADOW_RADIUS = 4f
    private const val SHADOW_DX = 2f
    private const val SHADOW_DY = 3f

    // 折角/圆弧带(实心填充)的中心线宽度
    private const val LINE_W = 22f

    private const val CX = 48f
    private const val CY = 48f

    fun buildAtlas(): Bitmap {
        val atlas = Bitmap.createBitmap(COLS * CELL, ROWS * CELL, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(atlas)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        // 唯一的绘制画笔: 纯白实心填充 + 柔和阴影(Bitmap 画布为软件渲染, 支持 shadowLayer)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = INK
            setShadowLayer(SHADOW_RADIUS, SHADOW_DX, SHADOW_DY, SHADOW_COLOR)
        }

        // 外角(左上基准): 凸出的 L 形折角(实心带), 折角在左上, 两臂分别沿上边/左边展开
        val outerCorner = ribbon(
            Path().apply {
                moveTo(71f, 28f)
                lineTo(28f, 28f)
                lineTo(28f, 71f)
            },
        )
        // 内角(左上基准): 内凹 1/4 圆弧(实心带), 圆心在左上角方向, 弧带向该角开口
        val innerCorner = ribbon(
            Path().apply {
                addArc(RectF(-19f, -19f, 71f, 71f), 0f, 90f)
            },
        )

        for (role in 0..12) {
            val col = role % COLS
            val row = role / COLS
            val save = canvas.save()
            canvas.translate((col * CELL).toFloat(), (row * CELL).toFloat())
            when (role) {
                0 -> drawCenter(canvas, ink)
                1 -> drawArrow(canvas, ink, 0f)
                2 -> drawArrow(canvas, ink, 90f)
                3 -> drawArrow(canvas, ink, 180f)
                4 -> drawArrow(canvas, ink, 270f)
                5 -> drawCorner(canvas, outerCorner, ink, false, false)
                6 -> drawCorner(canvas, outerCorner, ink, true, false)
                7 -> drawCorner(canvas, outerCorner, ink, false, true)
                8 -> drawCorner(canvas, outerCorner, ink, true, true)
                9 -> drawCorner(canvas, innerCorner, ink, false, false)
                10 -> drawCorner(canvas, innerCorner, ink, true, false)
                11 -> drawCorner(canvas, innerCorner, ink, false, true)
                12 -> drawCorner(canvas, innerCorner, ink, true, true)
            }
            canvas.restoreToCount(save)
        }
        return atlas
    }

    /** 把中心线按 LINE_W 描成实心带轮廓(仅用于生成填充路径, 最终统一用白色实心 + 阴影绘制). */
    private fun ribbon(centerline: Path): Path {
        val outline = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = LINE_W
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val filled = Path()
        outline.getFillPath(centerline, filled)
        return filled
    }

    /** 0 = 中间: 靶心(圆环 + 中心圆点). */
    private fun drawCenter(canvas: Canvas, ink: Paint) {
        val ring = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addCircle(CX, CY, 32f, Path.Direction.CW)
            addCircle(CX, CY, 18f, Path.Direction.CW)
        }
        canvas.drawPath(ring, ink)

        val dot = Path().apply { addCircle(CX, CY, 10f, Path.Direction.CW) }
        canvas.drawPath(dot, ink)
    }

    /** 1..4 = 方向箭头: 以向上箭头为基准绕格子中心顺时针旋转 0/90/180/270 度. */
    private fun drawArrow(canvas: Canvas, ink: Paint, rotation: Float) {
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
        canvas.drawPath(arrow, ink)
        canvas.restoreToCount(save)
    }

    /** 5..12 = 内外角图标: 以左上角造型为基准, 按需水平/垂直镜像到其余三角. */
    private fun drawCorner(
        canvas: Canvas,
        path: Path,
        ink: Paint,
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
        canvas.drawPath(path, ink)
        canvas.restoreToCount(save)
    }
}
