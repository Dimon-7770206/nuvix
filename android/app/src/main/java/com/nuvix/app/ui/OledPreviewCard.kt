package com.nuvix.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvix.app.oled.OledPreviewFormatter
import com.nuvix.app.ui.theme.NuvixOledPixel
import com.nuvix.app.ui.theme.NuvixOutline
import com.nuvix.app.ui.theme.NuvixSurface
import com.nuvix.app.ui.theme.NuvixSurfaceVariant
import com.nuvix.app.ui.theme.NuvixTextSecondary

@Composable
fun OledPreviewCard(
    lines: List<String>,
    scrollPosition: Int,
    onScrollUp: () -> Unit,
    onScrollDown: () -> Unit,
    modifier: Modifier = Modifier
) {
    val totalLines = lines.size.coerceAtLeast(1)
    val maxScroll = (totalLines - OledPreviewFormatter.VISIBLE_LINES).coerceAtLeast(0)
    val clampedScroll = scrollPosition.coerceIn(0, maxScroll)
    val firstLineDisplay = (clampedScroll + 1).coerceAtMost(totalLines)
    val lastLineDisplay = (clampedScroll + OledPreviewFormatter.VISIBLE_LINES).coerceAtMost(totalLines)

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = NuvixSurface),
        border = androidx.compose.foundation.BorderStroke(1.dp, NuvixOutline)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Прев’ю OLED 128×64",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Рядки $firstLineDisplay–$lastLineDisplay із $totalLines (по 5 на екран)",
                        style = MaterialTheme.typography.bodySmall,
                        color = NuvixTextSecondary
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalIconButton(
                        onClick = onScrollUp,
                        enabled = clampedScroll > 0,
                        modifier = Modifier.size(34.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = NuvixSurfaceVariant
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowUp,
                            contentDescription = "Прокрутити вгору"
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    FilledTonalIconButton(
                        onClick = onScrollDown,
                        enabled = clampedScroll < maxScroll,
                        modifier = Modifier.size(34.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = NuvixSurfaceVariant
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Прокрутити вниз"
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Імітація фізичного OLED-дисплея SSD1306
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF04060A))
                    .border(
                        width = 1.5.dp,
                        color = Color(0xFF1F2A3E),
                        shape = RoundedCornerShape(12.dp)
                    )
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for (i in 0 until OledPreviewFormatter.VISIBLE_LINES) {
                        val lineIndex = clampedScroll + i
                        val lineText = lines.getOrNull(lineIndex) ?: " "
                        Text(
                            text = lineText.ifEmpty { " " },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 16.sp,
                            lineHeight = 20.sp,
                            letterSpacing = 0.4.sp,
                            color = if (lineIndex < lines.size && lineText.isNotBlank()) {
                                NuvixOledPixel
                            } else {
                                Color.Transparent
                            },
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip
                        )
                    }
                }
            }
        }
    }
}
