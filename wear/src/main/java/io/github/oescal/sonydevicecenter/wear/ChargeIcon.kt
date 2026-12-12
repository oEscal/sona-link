package io.github.oescal.sonydevicecenter.wear

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

@Composable
internal fun ChargeIcon(percent: Int, color: Color) {
    Canvas(Modifier.size(24.dp, 13.dp)) {
        val unit = size.width / 24
        drawRoundRect(color, Offset(unit, unit), Size(19 * unit, 11 * unit), CornerRadius(2 * unit), Stroke(1.5f * unit))
        drawRect(color, Offset(22 * unit, 4 * unit), Size(2 * unit, 5 * unit))
        drawRect(color, Offset(3 * unit, 3 * unit), Size(15 * unit * percent.coerceIn(0, 100) / 100, 7 * unit))
    }
}
