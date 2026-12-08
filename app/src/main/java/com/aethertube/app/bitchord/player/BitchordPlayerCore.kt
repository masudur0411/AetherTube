package com.aethertube.app.bitchord.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import com.aethertube.app.highResMusicThumbnail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Ported from BitChord (github.com/kushagrasinghx/BitChord), the same source
 * the music home and the lyrics engine were ported from in 0.0.12.
 *   sharedUi/.../ui/player/PlayerHost.kt   -> CanvasArtworkPlayer, CanvasVideoSpec,
 *                                             CanvasContentMode, SystemVolume, AudioOutput*
 *   sharedUi/.../ui/player/PlayerState.kt  -> PlayerScrub, PlayerVolume
 *   app/.../ui/player/AndroidPlayerHost.kt -> MusicStreamVolume, output refresh cadence
 * Adapted for AetherTube: one platform, no PlayerPlatform indirection, no canvas
 * clip lookup backend (AetherTube plays YouTube sources; the host answers null and
 * the player draws the still artwork), no cast / watch / DAC volume paths.
 */

/** How a looping clip fills the bounds supplied by its caller (PlayerHost.kt). */
enum class CanvasContentMode { CROP, FIT_PORTRAIT }

/** A resolved canvas clip. AetherTube's host never resolves one; the type is kept so the player port keeps its shape. */
data class CanvasArtwork(
    val videoUrl: String,
    val source: String,
)

/** Everything [CanvasArtworkPlayer] is asked (PlayerHost.kt), trimmed to what AetherTube's engine drives. */
class CanvasVideoSpec(
    val canvas: CanvasArtwork,
    val isPlaying: Boolean,
    val contentMode: CanvasContentMode,
    val presentationAlpha: () -> Float,
    val onRenderedChanged: (Boolean) -> Unit,
)

/**
 * The looping video that plays over a track's cover art (PlayerHost.kt).
 * BitChord resolves a clip through CanvasRepository; AetherTube has no canvas
 * catalogue to search, so the host's [BitchordHost.canvasFor] answers null and
 * the caller falls back to the still artwork. The port keeps the component so
 * the player screen is shaped like BitChord's.
 */
@Composable
fun CanvasArtworkPlayer(
    canvas: CanvasArtwork?,
    isPlaying: Boolean,
    artworkUrl: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentMode: CanvasContentMode = CanvasContentMode.CROP,
    presentationAlpha: () -> Float = { 1f },
    onRenderedChanged: (Boolean) -> Unit = {},
) {
    if (canvas != null) {
        // A resolved clip would decode here (AndroidCanvasVideo in BitChord's
        // app module). Nothing resolves one in AetherTube; unreachable by design.
        onRenderedChanged(false)
    }
    AsyncImage(
        model = ImageRequest.Builder(LocalContext.current).data(artworkUrl).build(),
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier.alpha(presentationAlpha()),
    )
}

enum class AudioOutputKind { PHONE, WIRED, USB, BLUETOOTH, HDMI, OTHER }

data class AudioOutputDevice(
    val id: Int,
    val name: String,
    val kind: AudioOutputKind,
    val isActive: Boolean = false,
)

/**
 * The outputs this phone can play music through (AudioOutput.kt). The
 * framework's AudioDeviceCallback is followed by the plug and Bluetooth
 * broadcasts, each with a short settle re-read, because a headset is
 * announced while its profile is still negotiating. Simplified from
 * BitChord's: no AudioRouting selection and no cast/watch rows, and the
 * active row is marked from Android's own routing read.
 */
@Composable
fun rememberAudioOutputs(): List<AudioOutputDevice> {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var outputs by remember(manager) { mutableStateOf(readOutputs(manager)) }
    var routeTick by remember(manager) { mutableStateOf(0) }

    DisposableEffect(manager) {
        val handler = Handler(Looper.getMainLooper())
        fun refreshSoon() {
            routeTick++
            outputs = readOutputs(manager)
            SETTLE_MS.forEach { delayMs -> handler.postDelayed({ outputs = readOutputs(manager) }, delayMs) }
        }
        refreshSoon()

        val deviceCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = refreshSoon()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = refreshSoon()
        }
        manager.registerAudioDeviceCallback(deviceCallback, handler)

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = refreshSoon()
        }
        val filter = IntentFilter().apply {
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            addAction(AudioManager.ACTION_HEADSET_PLUG)
            addAction(AudioManager.ACTION_HDMI_AUDIO_PLUG)
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }

        onDispose {
            manager.unregisterAudioDeviceCallback(deviceCallback)
            runCatching { context.unregisterReceiver(receiver) }
            handler.removeCallbacksAndMessages(null)
        }
    }

    return outputs
}

private val SETTLE_MS = listOf(150L, 500L, 1_200L)

private fun readOutputs(manager: AudioManager): List<AudioOutputDevice> {
    val devices = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    val rows = mutableListOf<AudioOutputDevice>()
    // "This phone" first: the built-in speaker and receiver, the way the
    // screenshots show it, always present and marked active while no other
    // route is connected.
    val builtIn = devices.filter {
        it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
            it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
    }
    val wired = devices.filter {
        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
    }
    val usb = devices.filter { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY }
    val bt = devices.filter {
        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
    }
    val hdmi = devices.filter { it.type == AudioDeviceInfo.TYPE_HDMI }
    rows.add(AudioOutputDevice(id = 0, name = "This phone", kind = AudioOutputKind.PHONE, isActive = wired.isEmpty() && usb.isEmpty() && bt.isEmpty() && hdmi.isEmpty()))
    wired.forEach { rows.add(AudioOutputDevice(it.id, it.productName?.toString().ifBlankFallback("Wired headphones"), AudioOutputKind.WIRED, isActive = true)) }
    usb.forEach { rows.add(AudioOutputDevice(it.id, it.productName?.toString().ifBlankFallback("USB device"), AudioOutputKind.USB, isActive = true)) }
    bt.forEach { rows.add(AudioOutputDevice(it.id, it.productName?.toString().ifBlankFallback("Bluetooth"), AudioOutputKind.BLUETOOTH, isActive = true)) }
    hdmi.forEach { rows.add(AudioOutputDevice(it.id, it.productName?.toString().ifBlankFallback("HDMI"), AudioOutputKind.HDMI, isActive = true)) }
    return rows
}

private fun String?.ifBlankFallback(fallback: String): String =
    if (isNullOrBlank()) fallback else this

/** The music stream's level, as Android reports it. Ported with the volume bar. */
class MusicStreamVolume(context: Context) {
    private val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

    fun current(): Float = runCatching {
        manager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }.getOrDefault(0.5f)

    fun set(fraction: Float) {
        val level = (fraction.coerceIn(0f, 1f) * max + 0.5f).toInt().coerceIn(0, max)
        runCatching { manager.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0) }
    }
}

/** The volume bar's state: drags move instantly, system changes tween in. */
class PlayerVolume(private val scope: CoroutineScope, private val stream: MusicStreamVolume) {
    val level = Animatable(stream.current())
    var dragging by mutableStateOf(false)
        private set
    private var sync: Job? = null

    init {
        scope.launch {
            snapshotFlow { stream.current() }.collect { v ->
                if (!dragging) {
                    sync?.cancel()
                    sync = scope.launch { level.animateTo(v, spring(stiffness = 190f)) }
                }
            }
        }
    }

    fun drag(value: Float) {
        dragging = true
        scope.launch { level.snapTo(value.coerceIn(0f, 1f)) }
    }

    fun release() {
        dragging = false
        stream.set(level.value)
    }
}

@Composable
fun rememberPlayerVolume(scope: CoroutineScope, stream: MusicStreamVolume): PlayerVolume =
    remember { PlayerVolume(scope, stream) }

/** The seekbar's state: a drag holds the thumb still, the release seeks. */
class PlayerScrub(private val position: () -> Long, private val durationMs: Long) {
    private val held = mutableFloatStateOf(0f)
    var holding by mutableStateOf(false)
        private set

    fun shown(positionMs: Long, duration: Long): Float =
        if (holding) held.floatValue else (positionMs.toFloat() / duration.coerceAtLeast(1L)).coerceIn(0f, 1f)

    fun drag(fraction: Float) {
        holding = true
        held.floatValue = fraction.coerceIn(0f, 1f)
    }

    fun release(onCommit: (Float) -> Unit) {
        if (!holding) return
        holding = false
        onCommit(held.floatValue)
    }
}

@Composable
fun rememberPlayerScrub(
    trackId: String,
    position: () -> Long,
    durationMs: Long,
): PlayerScrub = remember(trackId) { PlayerScrub(position, durationMs) }
