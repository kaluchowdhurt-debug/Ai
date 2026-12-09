package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.StudioObsidian

@Composable
fun ElectronAvatarBadge(
    size: Dp = 26.dp,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.size(size),
        shape = CircleShape,
        color = StudioObsidian,
        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f))
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_electron_logo_1796807463601),
            contentDescription = "Electron AI",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
        )
    }
}

@Composable
fun ElectronAtomSymbol(
    tint: Color,
    modifier: Modifier = Modifier.size(18.dp)
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.5f
        val stroke = Stroke(width = (w * 0.085f).coerceAtLeast(1.3f))
        val ovalW = w * 0.88f
        val ovalH = h * 0.36f
        val topLeft = Offset(cx - ovalW * 0.5f, cy - ovalH * 0.5f)
        val ovalSize = Size(ovalW, ovalH)

        rotate(degrees = 0f, pivot = Offset(cx, cy)) {
            drawOval(color = tint, topLeft = topLeft, size = ovalSize, style = stroke)
        }
        rotate(degrees = 60f, pivot = Offset(cx, cy)) {
            drawOval(color = tint, topLeft = topLeft, size = ovalSize, style = stroke)
        }
        rotate(degrees = 120f, pivot = Offset(cx, cy)) {
            drawOval(color = tint, topLeft = topLeft, size = ovalSize, style = stroke)
        }
        drawCircle(
            color = tint,
            radius = w * 0.13f,
            center = Offset(cx, cy)
        )
    }
}
