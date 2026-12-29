package com.nuvix.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvix.app.ble.EyeMode
import com.nuvix.app.oled.OledPreviewFormatter
import com.nuvix.app.ui.theme.NuvixAccent
import com.nuvix.app.ui.theme.NuvixOledPixel
import com.nuvix.app.ui.theme.NuvixOutline
import com.nuvix.app.ui.theme.NuvixSurface
import com.nuvix.app.ui.theme.NuvixSurfaceVariant
import com.nuvix.app.ui.theme.NuvixTextSecondary
import kotlinx.coroutines.delay
import kotlin.math.sin
import kotlin.random.Random

private val OledBackgroundColor = Color(0xFF04060A)

@Composable
fun OledPreviewCard(
    lines: List<String>,
    scrollPosition: Int,
    isEyesMode: Boolean,
    eyeMode: EyeMode,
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
        border = BorderStroke(1.dp, NuvixOutline)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "OLED 128×64 Preview",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (isEyesMode) {
                            "Robot Eyes · ${eyeMode.label}"
                        } else {
                            "Lines $firstLineDisplay–$lastLineDisplay of $totalLines (5 per screen)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isEyesMode) NuvixAccent else NuvixTextSecondary
                    )
                }

                if (!isEyesMode) {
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
                                contentDescription = "Scroll up"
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
                                contentDescription = "Scroll down"
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Physical SSD1306 OLED screen mockup
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(OledBackgroundColor)
                    .border(
                        width = 1.5.dp,
                        color = if (isEyesMode) NuvixAccent.copy(alpha = 0.55f) else Color(0xFF1F2A3E),
                        shape = RoundedCornerShape(12.dp)
                    )
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isEyesMode) {
                    RobotEyesPreviewCanvas(
                        mode = eyeMode,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(2f)
                    )
                } else {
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
}

@Composable
private fun RobotEyesPreviewCanvas(
    mode: EyeMode,
    modifier: Modifier = Modifier
) {
    var activeMood by remember(mode) {
        mutableStateOf(if (mode == EyeMode.AUTO) EyeMode.NORMAL else mode)
    }
    var gazeX by remember { mutableFloatStateOf(0f) }
    var gazeY by remember { mutableFloatStateOf(0f) }
    var targetGazeX by remember { mutableFloatStateOf(0f) }
    var targetGazeY by remember { mutableFloatStateOf(0f) }
    var openL by remember { mutableFloatStateOf(1f) }
    var openR by remember { mutableFloatStateOf(1f) }
    var isBlinking by remember { mutableStateOf(false) }
    var bobY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(mode) {
        val autoPool = listOf(
            EyeMode.NORMAL,
            EyeMode.NORMAL,
            EyeMode.HAPPY,
            EyeMode.SURPRISED,
            EyeMode.SLEEPY,
            EyeMode.WINK
        )
        var now = 0L
        var nextBlink = 1_400L
        var blinkStart = 0L
        var doubleBlink = false
        var nextGaze = 900L
        var nextMood = 5_000L
        var winkStart = 0L

        while (true) {
            if (mode == EyeMode.AUTO && now >= nextMood) {
                var next = autoPool.random()
                if (next == activeMood && next != EyeMode.NORMAL) next = EyeMode.NORMAL
                activeMood = next
                winkStart = now
                nextMood = now + if (next == EyeMode.NORMAL) Random.nextLong(4_500L, 7_000L) else Random.nextLong(3_200L, 5_000L)
            }

            if (now >= nextGaze) {
                when (activeMood) {
                    EyeMode.SURPRISED -> {
                        targetGazeX = Random.nextInt(-3, 4).toFloat()
                        targetGazeY = Random.nextInt(-3, 3).toFloat()
                        nextGaze = now + Random.nextLong(600L, 1_200L)
                    }
                    EyeMode.SLEEPY -> {
                        targetGazeX = Random.nextInt(-4, 5).toFloat()
                        targetGazeY = 3f
                        nextGaze = now + Random.nextLong(2_000L, 3_500L)
                    }
                    EyeMode.HAPPY -> {
                        targetGazeX = Random.nextInt(-4, 5).toFloat()
                        targetGazeY = -2f
                        nextGaze = now + Random.nextLong(1_500L, 2_500L)
                    }
                    else -> {
                        if (Random.nextInt(10) < 3) {
                            targetGazeX = 0f
                            targetGazeY = 0f
                        } else {
                            targetGazeX = Random.nextInt(-10, 11).toFloat()
                            targetGazeY = Random.nextInt(-6, 7).toFloat()
                        }
                        nextGaze = now + Random.nextLong(900L, 2_200L)
                    }
                }
            }

            gazeX += (targetGazeX - gazeX) * 0.22f
            gazeY += (targetGazeY - gazeY) * 0.22f

            var targetOpenL = 1f
            var targetOpenR = 1f
            when (activeMood) {
                EyeMode.SURPRISED -> {
                    targetOpenL = 1.24f
                    targetOpenR = 1.24f
                }
                EyeMode.SLEEPY -> {
                    targetOpenL = 0.44f
                    targetOpenR = 0.44f
                }
                EyeMode.HAPPY -> {
                    targetOpenL = 0.96f
                    targetOpenR = 0.96f
                }
                EyeMode.WINK -> {
                    val phase = (now - winkStart) % 2_600L
                    targetOpenL = 1.02f
                    targetOpenR = if (phase < 1_100L) 0.14f else 1.02f
                }
                else -> Unit
            }

            if (!isBlinking && now >= nextBlink && activeMood != EyeMode.WINK) {
                isBlinking = true
                blinkStart = now
                if (!doubleBlink && Random.nextInt(5) == 0) {
                    doubleBlink = true
                }
            }

            if (isBlinking) {
                val elapsed = now - blinkStart
                if (elapsed < 85L) {
                    targetOpenL = 0.08f
                    targetOpenR = 0.08f
                } else if (elapsed >= 195L) {
                    isBlinking = false
                    if (doubleBlink) {
                        doubleBlink = false
                        nextBlink = now + 170L
                    } else {
                        nextBlink = now + if (activeMood == EyeMode.SLEEPY) {
                            Random.nextLong(1_800L, 3_200L)
                        } else {
                            Random.nextLong(2_400L, 5_000L)
                        }
                    }
                }
            }

            openL += (targetOpenL - openL) * 0.42f
            openR += (targetOpenR - openR) * 0.42f

            bobY = sin(now * if (activeMood == EyeMode.HAPPY) 0.006f else 0.0022f) *
                if (activeMood == EyeMode.HAPPY) 2.2f else 1.1f

            delay(33L)
            now += 33L
        }
    }

    Canvas(modifier = modifier) {
        val sx = size.width / 128f
        val sy = size.height / 64f

        val baseW = when (activeMood) {
            EyeMode.SURPRISED -> 38f
            else -> 36f
        }
        val baseH = when (activeMood) {
            EyeMode.SURPRISED -> 36f
            EyeMode.SLEEPY -> 32f
            else -> 34f
        }

        val centerY = 32f + gazeY + bobY
        val leftCX = 37f + gazeX
        val rightCX = 91f + gazeX

        val leftW = baseW + if (gazeX < -4f) 2f else 0f
        val rightW = baseW + if (gazeX > 4f) 2f else 0f
        val leftH = (baseH * openL).coerceIn(3f, 50f)
        val rightH = (baseH * openR).coerceIn(3f, 50f)

        val leftX = leftCX - leftW / 2f
        val leftY = centerY - leftH / 2f
        val rightX = rightCX - rightW / 2f
        val rightY = centerY - rightH / 2f

        val radius = if (activeMood == EyeMode.HAPPY && !isBlinking) 11f else 9f
        val maxRL = (minOf(leftW, leftH) / 2f)
        val maxRR = (minOf(rightW, rightH) / 2f)

        drawRoundRect(
            color = NuvixOledPixel,
            topLeft = Offset(leftX * sx, leftY * sy),
            size = Size(leftW * sx, leftH * sy),
            cornerRadius = CornerRadius(minOf(radius, maxRL) * sx, minOf(radius, maxRL) * sy)
        )
        drawRoundRect(
            color = NuvixOledPixel,
            topLeft = Offset(rightX * sx, rightY * sy),
            size = Size(rightW * sx, rightH * sy),
            cornerRadius = CornerRadius(minOf(radius, maxRR) * sx, minOf(radius, maxRR) * sy)
        )

        if (activeMood == EyeMode.HAPPY && !isBlinking) {
            drawCircle(
                color = OledBackgroundColor,
                radius = 22f * sy,
                center = Offset(leftCX * sx, (centerY + 18f) * sy)
            )
            drawCircle(
                color = OledBackgroundColor,
                radius = 22f * sy,
                center = Offset(rightCX * sx, (centerY + 18f) * sy)
            )
        } else {
            if (activeMood == EyeMode.SLEEPY) {
                drawRect(
                    color = OledBackgroundColor,
                    topLeft = Offset((leftX - 1f) * sx, (leftY - 2f) * sy),
                    size = Size((leftW + 2f) * sx, (leftH / 3f + 2f) * sy)
                )
                drawRect(
                    color = OledBackgroundColor,
                    topLeft = Offset((rightX - 1f) * sx, (rightY - 2f) * sy),
                    size = Size((rightW + 2f) * sx, (rightH / 3f + 2f) * sy)
                )
            }
            if (activeMood == EyeMode.WINK && openR < 0.35f) {
                drawCircle(
                    color = OledBackgroundColor,
                    radius = 12f * sy,
                    center = Offset(rightCX * sx, (centerY + 10f) * sy)
                )
                drawRoundRect(
                    color = NuvixOledPixel,
                    topLeft = Offset((rightCX - 16f) * sx, (centerY - 3f) * sy),
                    size = Size(32f * sx, 6f * sy),
                    cornerRadius = CornerRadius(3f * sx, 3f * sy)
                )
            }
        }
    }
}
