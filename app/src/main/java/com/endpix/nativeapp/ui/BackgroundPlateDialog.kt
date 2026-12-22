package com.endpix.nativeapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

/**
 * 背景板对话框(画布/地图共用): 选择图像, 调整不透明度/缩放/偏移.
 * 图像由原生画在内容下方(棋盘/背景色之上), 不遮挡已画内容, 不参与导出.
 */
@Composable
fun BackgroundPlateDialog() {
    if (!BackgroundPlateHub.open) return
    val map = BackgroundPlateHub.editingMap
    val s = BackgroundPlateHub.state(map)
    val cw = BackgroundPlateHub.contentW.toFloat().coerceAtLeast(1f)
    val ch = BackgroundPlateHub.contentH.toFloat().coerceAtLeast(1f)
    val bmp = s.bitmap
    val img = bmp?.asImageBitmap()
    var confirmRemove by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = { BackgroundPlateHub.open = false },
        properties = DialogProperties(dismissOnClickOutside = false)
    ) {
        Column(
            Modifier.width(330.dp)
                .epMenuBackground(RoundedCornerShape(6.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                .padding(14.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    i18n("背景板 · ${if (map) i18n("地图", "Map", "Peta", "Карта") else i18n("画布", "Canvas", "Kanvas", "Холст")}", "Background board · ${if (map) i18n("地图", "Map", "Peta", "Карта") else i18n("画布", "Canvas", "Kanvas", "Холст")}", "Papan latar belakang · ${if (map) i18n("地图", "Map", "Peta", "Карта") else i18n("画布", "Canvas", "Kanvas", "Холст")}", "Фоновая доска · ${if (map) i18n("地图", "Map", "Peta", "Карта") else i18n("画布", "Canvas", "Kanvas", "Холст")}"),
                    color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    Modifier.width(26.dp).height(26.dp)
                        .background(Ep.Panel2, RoundedCornerShape(3.dp))
                        .epClickable(interactionSource = null, indication = null) {
                            BackgroundPlateHub.open = false
                        },
                    contentAlignment = Alignment.Center
                ) { EpIcon(36, Ep.DangerSoft, size = 14.dp) }
            }
            Text(
                i18n("画在内容下方，不遮挡已画内容，不参与导出。",
                    "Drawn under the artwork; does not cover it and is not exported.",
                    "Digambar di bawah karya; tidak menutupi dan tidak diekspor.", "Нарисовано под иллюстрацией; не покрывает его и не экспортируется."),
                color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 11.sp,
                modifier = Modifier.padding(top = 3.dp)
            )
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier.fillMaxWidth().height(120.dp)
                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (img != null) {
                    Image(
                        bitmap = img, contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().padding(4.dp)
                    )
                } else {
                    Text(
                        i18n("未选择背景图\n点下方「选择图像」", "No image\nTap \"Pick image\" below",
                            "Belum ada gambar\nKetuk \"Pilih gambar\"", "Нет изображения\nНажмите «Выбрать изображение» ниже."),
                        color = Ep.Sub, fontSize = 9.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                BgBtn(i18n("选择图像", "Pick image", "Pilih gambar", "Выберите изображение"), primary = true,
                    modifier = Modifier.weight(1f)) {
                    BackgroundPlateHub.onPick?.invoke(map)
                }
                BgBtn(i18n("适应画布", "Fit", "Muat", "Соответствовать"), modifier = Modifier.weight(1f)) {
                    val b = s.bitmap
                    if (b != null && b.width > 0 && b.height > 0) {
                        s.scale = minOf(cw / b.width, ch / b.height).coerceIn(0.05f, 8f)
                        s.offX = 0f
                        s.offY = 0f
                        s.on = true
                        BackgroundPlateHub.push()
                    }
                }
                BgBtn(i18n("移除", "Remove", "Hapus", "Удалять"), danger = true, modifier = Modifier.weight(1f)) {
                    confirmRemove = true
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    i18n("显示背景板", "Show plate", "Tampilkan papan", "Показать табличку"),
                    color = Ep.Text, fontSize = 10.sp, modifier = Modifier.weight(1f)
                )
                MapSettingSwitch(s.on) {
                    s.on = !s.on
                    BackgroundPlateHub.push()
                }
            }
            BgSlider(i18n("不透明度", "Opacity", "Opasitas", "Непрозрачность"), "${(s.opacity * 100f).roundToInt()}%",
                s.opacity, 0f..1f) { s.opacity = it }
            BgSlider(i18n("缩放", "Scale", "Skala", "Шкала"), "×${String.format(java.util.Locale.US, "%.2f", s.scale)}",
                s.scale, 0.05f..4f) { s.scale = it }
            BgSlider(i18n("水平偏移", "Offset X", "Geser X", "Смещение X"), "${s.offX.roundToInt()}px",
                s.offX, -cw * 0.5f..cw * 0.5f) { s.offX = it }
            BgSlider(i18n("垂直偏移", "Offset Y", "Geser Y", "Смещение Y"), "${s.offY.roundToInt()}px",
                s.offY, -ch * 0.5f..ch * 0.5f) { s.offY = it }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                BgBtn(i18n("关闭", "Close", "Tutup", "Закрывать"), primary = false, danger = true, modifier = Modifier.width(96.dp)) {
                    BackgroundPlateHub.open = false
                }
            }
        }
    }
    if (confirmRemove) {
        EpConfirmDialog(
            title = i18n("确认移除背景板", "Remove background plate?", "Hapus papan latar?", "Удалить фоновую пластину?"),
            message = i18n(
                "确定移除当前背景板图片？",
                "Remove the current background plate image?",
                "Hapus gambar papan latar saat ini?"
            , "Удалить текущее изображение фоновой пластины?"),
            confirmLabel = i18n("确认移除", "Remove", "Hapus", "Удалять"),
            onDismiss = { confirmRemove = false },
            onConfirm = {
                confirmRemove = false
                s.bitmap = null
                s.on = false
                BackgroundPlateHub.push()
            }
        )
    }
}

@Composable
private fun BgSlider(
    label: String, valueText: String, value: Float,
    range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Ep.Text, fontSize = 9.5.sp, modifier = Modifier.weight(1f))
            Text(valueText, color = Ep.Accent, fontSize = 9.sp, maxLines = 1)
        }
        Spacer(Modifier.height(2.dp))
        EpSlider(
            value = value,
            onChange = { v -> onChange(v); BackgroundPlateHub.push() },
            modifier = Modifier.fillMaxWidth(),
            valueRange = range
        )
    }
}

@Composable
private fun BgBtn(label: String, primary: Boolean = false, danger: Boolean = false,
                  modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(30.dp)
            .background(
                when {
                    danger -> Ep.Danger.copy(alpha = 0.16f)
                    primary -> Ep.Accent
                    else -> Ep.Panel2
                },
                RoundedCornerShape(3.dp)
            )
            .border(1.dp, when {
                danger -> Ep.Danger
                primary -> Ep.Accent
                else -> Ep.Line
            }, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, color = when {
                danger -> Ep.DangerSoft
                primary -> Ep.Bg
                else -> Ep.Text
            },
            fontSize = 9.5.sp, maxLines = 1, softWrap = false
        )
    }
}
