package com.aethertube.app.bitchord.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Ported from BitChord (github.com/kushagrasinghx/BitChord),
 * sharedUi/.../ui/player/AudioOutputSheet.kt — the output drawer: "This phone"
 * first, then the wired, USB and Bluetooth routes this device offers, the one
 * playing marked. Adapted: Android routes audio between outputs on its own,
 * and AetherTube has no cast / watch / DAC rows to list.
 */
@Composable
fun BitchordOutputSheet(onDismiss: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val outputs = rememberAudioOutputs()

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onDismiss() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.55f)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(c.surface)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { Unit }
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Output",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = c.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "Close output list",
                    tint = c.onSurfaceVariant,
                    modifier = Modifier
                        .size(22.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onDismiss() },
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Android switches between these on its own when one connects.",
                fontSize = 11.5.sp,
                color = c.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            LazyColumn {
                items(outputs, key = { it.id }) { output ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .padding(horizontal = 4.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            when (output.kind) {
                                AudioOutputKind.PHONE -> Icons.Rounded.Speaker
                                else -> Icons.Rounded.Headphones
                            },
                            contentDescription = null,
                            tint = c.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            output.name,
                            fontSize = 13.5.sp,
                            fontWeight = if (output.isActive) FontWeight.Bold else FontWeight.Medium,
                            color = if (output.isActive) c.primary else c.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        if (output.isActive) {
                            Text("Playing", fontSize = 11.sp, color = c.primary)
                        }
                    }
                }
            }
        }
    }
}
