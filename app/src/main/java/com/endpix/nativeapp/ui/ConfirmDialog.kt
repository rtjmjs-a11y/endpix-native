package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 通用删除/破坏性操作二次确认面板（扁平 Ep 风格）。
 * EpConfirmDialog = 全屏 Dialog + EpConfirmPanel；已在 Dialog 内部时可单独复用 EpConfirmPanel 叠加。
 */
@Composable
fun EpConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String = i18n("确认删除", "Delete", "Hapus", "Удалить"),
    cancelLabel: String = i18n("取消", "Cancel", "Batal", "Отмена"),
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            EpConfirmPanel(
                title = title,
                message = message,
                confirmLabel = confirmLabel,
                cancelLabel = cancelLabel,
                onDismiss = onDismiss,
                onConfirm = onConfirm,
                modifier = Modifier.align(Alignment.Center)
            )
        }
    }
}

@Composable
fun EpConfirmPanel(
    title: String,
    message: String,
    confirmLabel: String,
    cancelLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.width(290.dp)
            .epMenuBackground(RoundedCornerShape(6.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            .clickable(interactionSource = null, indication = null) { }
            .padding(12.dp)
    ) {
        Text(title, color = Ep.Danger, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        Text(message, color = Ep.Text, fontSize = 9.sp, lineHeight = 13.sp)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            EpConfirmBtn(cancelLabel, danger = false, onClick = onDismiss)
            Spacer(Modifier.width(8.dp))
            EpConfirmBtn(confirmLabel, danger = true, onClick = onConfirm)
        }
    }
}

@Composable
private fun EpConfirmBtn(label: String, danger: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(26.dp)
            .background(
                if (danger) Ep.Danger.copy(alpha = 0.16f) else Ep.Panel2,
                RoundedCornerShape(3.dp)
            )
            .border(1.dp, if (danger) Ep.Danger else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (danger) Ep.DangerSoft else Ep.Text,
            fontSize = 9.5.sp,
            fontWeight = if (danger) FontWeight.Medium else FontWeight.Normal
        )
    }
}
