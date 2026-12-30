package app.zappwerk.remote.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.automirrored.rounded.Input
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import app.zappwerk.core.Brand
import app.zappwerk.core.Key
import app.zappwerk.core.Status
import app.zappwerk.core.TvException
import app.zappwerk.core.TvDevice
import app.zappwerk.remote.R
import app.zappwerk.remote.Settings
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@Composable
fun RemoteScreen(
    device: TvDevice, status: Status, settings: Settings, demoAction: String,
    errors: Flow<TvException>, actions: RemoteActions,
) {
    // Lives outside the controls so that a brief reconnect does not discard what was typed.
    var showText by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val refused = stringResource(R.string.err_command)
    val disabled = stringResource(R.string.err_disabled_body)
    LaunchedEffect(errors) {
        errors.collect {
            snackbar.currentSnackbarData?.dismiss()
            launch { snackbar.showSnackbar(if (it is TvException.RemoteDisabled) disabled else refused) }
        }
    }
    val haptic = LocalHapticFeedback.current
    val press: (Key) -> Unit = { key ->
        if (settings.haptics) haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
        actions.press(key)
    }

    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Column(Modifier.fillMaxSize()) {
            TopBar(device, status, demoAction, press, actions.close)
            if (status is Status.Connected) Controls(status, settings, press, actions) { showText = true } else StatusPanel(device, status, actions)
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
    if (showText) {
        TextDialog(
            R.string.keyboard, R.string.text, "", R.string.send, { showText = false },
            hint = stringResource(R.string.keyboard_hint),
        ) {
            actions.type(it)
            showText = false
        }
    }
}

@Composable
private fun TopBar(device: TvDevice, status: Status, demoAction: String, press: (Key) -> Unit, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.devices_title)) }
        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            Text(device.displayName(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = when {
                device.brand == Brand.DEMO && demoAction.isNotEmpty() -> demoAction
                status is Status.Connected -> stringResource(R.string.connected)
                status is Status.Failed || status is Status.Idle -> stringResource(R.string.not_connected)
                else -> stringResource(R.string.connecting)
            }
            Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        if (status is Status.Connected && Key.POWER in status.keys) {
            HoldKey(R.string.key_power, { press(Key.POWER) }, Modifier.size(52.dp), CircleShape, PowerRed, repeats = false) {
                Icon(Icons.Rounded.PowerSettingsNew, null, tint = Color.White)
            }
        }
    }
}

// --- Controls -----------------------------------------------------------------------------------

@Composable
private fun Controls(status: Status.Connected, settings: Settings, press: (Key) -> Unit, actions: RemoteActions, onText: () -> Unit) {
    var showNumbers by rememberSaveable { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val sideBySide = maxWidth > maxHeight && maxHeight < 560.dp
        val lower: @Composable ColumnScope.() -> Unit = {
            NavigationRow(status.keys, press)
            MiddleBlock(status, press, { showNumbers = true }, onText)
            MediaRow(status.keys, press)
        }
        if (sideBySide) {
            Row(Modifier.widthIn(max = 900.dp).fillMaxSize().padding(horizontal = 20.dp), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                    Pad(min(this@BoxWithConstraints.maxHeight - 72.dp, 300.dp), settings.touchpad, press, actions.toggleTouchpad)
                    AppRow(status, actions, PaddingValues(0.dp))
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp), content = lower)
            }
        } else {
            val pad = min(min(maxWidth - 40.dp, 330.dp), maxHeight * 0.42f)
            Column(
                Modifier.widthIn(max = 480.dp).fillMaxWidth().height(maxHeight).verticalScroll(rememberScrollState()).padding(top = 12.dp, bottom = 16.dp),
                Arrangement.SpaceBetween, Alignment.CenterHorizontally,
            ) {
                Pad(pad, settings.touchpad, press, actions.toggleTouchpad)
                Spacer(Modifier.height(14.dp))
                Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(14.dp), content = lower)
                Spacer(Modifier.height(14.dp))
                AppRow(status, actions, PaddingValues(horizontal = 20.dp))
            }
        }
    }

    if (showNumbers) NumberSheet(status.keys, press) { showNumbers = false }
}

@Composable
private fun Pad(size: Dp, touchpad: Boolean, press: (Key) -> Unit, toggle: () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (touchpad) Touchpad(size, press) else Dpad(size, press)
        IconButton(toggle, Modifier.align(Alignment.TopEnd).padding(end = 12.dp)) {
            Icon(
                if (touchpad) Icons.Rounded.Gamepad else Icons.Rounded.TouchApp,
                stringResource(if (touchpad) R.string.use_dpad else R.string.use_touchpad),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Dpad(size: Dp, press: (Key) -> Unit) {
    Box(Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer)) {
        val long = size * 0.6f
        val short = size * 0.3f
        val none = Color.Transparent
        val square = RoundedCornerShape(0.dp)
        val tint = MaterialTheme.colorScheme.onSurface
        @Composable
        fun arrow(icon: ImageVector) = Icon(icon, null, Modifier.size(38.dp), tint = tint)
        HoldKey(R.string.key_up, { press(Key.UP) }, Modifier.align(Alignment.TopCenter).size(long, short), square, none) { arrow(Icons.Rounded.KeyboardArrowUp) }
        HoldKey(R.string.key_down, { press(Key.DOWN) }, Modifier.align(Alignment.BottomCenter).size(long, short), square, none) { arrow(Icons.Rounded.KeyboardArrowDown) }
        @Suppress("DEPRECATION")
        HoldKey(R.string.key_left, { press(Key.LEFT) }, Modifier.align(Alignment.CenterStart).size(short, long), square, none) { arrow(Icons.Rounded.KeyboardArrowLeft) }
        @Suppress("DEPRECATION")
        HoldKey(R.string.key_right, { press(Key.RIGHT) }, Modifier.align(Alignment.CenterEnd).size(short, long), square, none) { arrow(Icons.Rounded.KeyboardArrowRight) }
        HoldKey(R.string.key_ok, { press(Key.OK) }, Modifier.align(Alignment.Center).size(size * 0.38f), CircleShape, Signal, repeats = false) {
            Text(stringResource(R.string.key_ok), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = OnSignal)
        }
    }
}

/** Swipes become arrow keys, which every TV understands, unlike a mouse pointer. */
@Composable
private fun Touchpad(size: Dp, press: (Key) -> Unit) {
    val current by rememberUpdatedState(press)
    val hint = stringResource(R.string.touchpad_hint)
    Box(
        Modifier.size(size).clip(RoundedCornerShape(36.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .semantics { contentDescription = hint; onClick { current(Key.OK); true } }
            .pointerInput(Unit) { detectTapGestures { current(Key.OK) } }
            .pointerInput(Unit) {
                val step = 44.dp.toPx()
                var travelled = Offset.Zero
                detectDragGestures(onDragStart = { travelled = Offset.Zero }) { change, amount ->
                    change.consume()
                    travelled += amount
                    if (maxOf(abs(travelled.x), abs(travelled.y)) >= step) {
                        current(
                            if (abs(travelled.x) > abs(travelled.y)) {
                                if (travelled.x > 0) Key.RIGHT else Key.LEFT
                            } else {
                                if (travelled.y > 0) Key.DOWN else Key.UP
                            },
                        )
                        travelled = Offset.Zero
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(hint, Modifier.padding(24.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NavigationRow(keys: Set<Key>, press: (Key) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    WideKey(R.string.key_back, Icons.AutoMirrored.Rounded.ArrowBack, Key.BACK in keys) { press(Key.BACK) }
    WideKey(R.string.key_home, Icons.Rounded.Home, Key.HOME in keys) { press(Key.HOME) }
    WideKey(R.string.key_menu, Icons.Rounded.Menu, Key.MENU in keys) { press(Key.MENU) }
}

@Composable
private fun MiddleBlock(status: Status.Connected, press: (Key) -> Unit, onNumbers: () -> Unit, onText: () -> Unit) {
    val hasVolume = Key.VOLUME_UP in status.keys
    val hasChannel = Key.CHANNEL_UP in status.keys
    val hasNumbers = Key.NUM_0 in status.keys
    if (!hasVolume && !hasChannel) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.no_volume), Modifier.weight(1f).padding(end = 12.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HoldKey(R.string.keyboard, onText, Modifier.size(96.dp, 52.dp), repeats = false) { Icon(Icons.Rounded.Keyboard, null) }
        }
        return
    }
    Row(Modifier.height(if (hasNumbers) 172.dp else 112.dp), Arrangement.spacedBy(10.dp)) {
        Rocker(R.string.key_volume, R.string.key_volume_up, R.string.key_volume_down, Icons.Rounded.Add, Icons.Rounded.Remove, { press(Key.VOLUME_UP) }, { press(Key.VOLUME_DOWN) })
        Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(10.dp)) {
            val cell = Modifier.fillMaxWidth().weight(1f)
            HoldKey(R.string.key_mute, { press(Key.MUTE) }, cell, repeats = false) { Icon(Icons.AutoMirrored.Rounded.VolumeOff, null) }
            if (hasNumbers) HoldKey(R.string.numbers, onNumbers, cell, repeats = false) { Icon(Icons.Rounded.Dialpad, null) }
            HoldKey(R.string.keyboard, onText, cell, repeats = false) { Icon(Icons.Rounded.Keyboard, null) }
        }
        Rocker(R.string.key_channel, R.string.key_channel_up, R.string.key_channel_down, Icons.Rounded.KeyboardArrowUp, Icons.Rounded.KeyboardArrowDown, { press(Key.CHANNEL_UP) }, { press(Key.CHANNEL_DOWN) })
    }
}

@Composable
private fun RowScope.Rocker(
    @StringRes label: Int, @StringRes upLabel: Int, @StringRes downLabel: Int,
    up: ImageVector, down: ImageVector, onUp: () -> Unit, onDown: () -> Unit,
) {
    Column(
        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceContainer),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val half = Modifier.fillMaxWidth().weight(1f)
        val square = RoundedCornerShape(0.dp)
        HoldKey(upLabel, onUp, half, square, Color.Transparent) { Icon(up, null, Modifier.size(30.dp)) }
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        HoldKey(downLabel, onDown, half, square, Color.Transparent) { Icon(down, null, Modifier.size(30.dp)) }
    }
}

@Composable
private fun MediaRow(keys: Set<Key>, press: (Key) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    WideKey(R.string.key_rewind, Icons.Rounded.FastRewind, Key.REWIND in keys, repeats = true) { press(Key.REWIND) }
    WideKey(R.string.key_play, Icons.Rounded.PlayArrow, Key.PLAY_PAUSE in keys) { press(Key.PLAY_PAUSE) }
    WideKey(R.string.key_forward, Icons.Rounded.FastForward, Key.FORWARD in keys, repeats = true) { press(Key.FORWARD) }
}

@Composable
private fun AppRow(status: Status.Connected, actions: RemoteActions, padding: PaddingValues) {
    LazyRow(Modifier.fillMaxWidth(), contentPadding = padding, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(status.apps, key = { it.ids.first() }) { app ->
            Surface({ actions.launch(app) }, shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                Text(
                    app.name, Modifier.padding(horizontal = 18.dp, vertical = 13.dp),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NumberSheet(keys: Set<Key>, press: (Key) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        NumberPad(keys, press)
    }
}

@Composable
fun NumberPad(keys: Set<Key>, press: (Key) -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp, 0.dp, 20.dp, 24.dp), Arrangement.spacedBy(10.dp)) {
        val raised = MaterialTheme.colorScheme.surfaceContainerHighest
        val digits = Key.entries.filter { it.digit != null }
        @Composable
        fun RowScope.digit(key: Key) = Surface(
            { press(key) }, Modifier.weight(1f).height(58.dp), enabled = key in keys,
            shape = RoundedCornerShape(20.dp), color = raised,
        ) { Box(contentAlignment = Alignment.Center) { Text("${key.digit}", style = MaterialTheme.typography.headlineSmall) } }
        (1..9).chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { digit(digits[it]) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            WideKey(R.string.key_guide, null, Key.GUIDE in keys, color = raised) { press(Key.GUIDE) }
            digit(digits[0])
            WideKey(R.string.key_info, null, Key.INFO in keys, color = raised) { press(Key.INFO) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val colours = listOf(
                Triple(Key.RED, R.string.key_red, Color(0xFFD93A2B)), Triple(Key.GREEN, R.string.key_green, Color(0xFF2E9E4F)),
                Triple(Key.YELLOW, R.string.key_yellow, Color(0xFFF2C200)), Triple(Key.BLUE, R.string.key_blue, Color(0xFF2F6FDB)),
            )
            colours.forEach { (key, label, colour) ->
                HoldKey(label, { press(key) }, Modifier.weight(1f).height(48.dp), RoundedCornerShape(16.dp), colour, repeats = false) {}
            }
        }
        Row { WideKey(R.string.key_source, Icons.AutoMirrored.Rounded.Input, Key.SOURCE in keys, showLabel = true, color = raised) { press(Key.SOURCE) } }
    }
}

@Composable
private fun RowScope.WideKey(
    @StringRes label: Int, icon: ImageVector?, enabled: Boolean, repeats: Boolean = false, showLabel: Boolean = icon == null,
    color: Color = MaterialTheme.colorScheme.surfaceContainer, onPress: () -> Unit,
) {
    if (!enabled) return
    HoldKey(label, onPress, Modifier.weight(1f).height(56.dp), color = color, repeats = repeats) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Icon(icon, null)
            if (icon != null && showLabel) Spacer(Modifier.width(8.dp))
            if (showLabel) Text(stringResource(label), style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/** A key that fires on touch-down and, like a real remote, repeats while held. */
@Composable
private fun HoldKey(
    @StringRes label: Int,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(20.dp),
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    repeats: Boolean = true,
    content: @Composable () -> Unit,
) {
    val action by rememberUpdatedState(onPress)
    val scope = rememberCoroutineScope()
    var down by remember { mutableStateOf(false) }
    val name = stringResource(label)
    val pressed = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    Box(
        modifier.clip(shape).background(color).background(if (down) pressed else Color.Transparent)
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = name; onClick { action(); true } }
            .pointerInput(repeats) {
                detectTapGestures(onPress = {
                    down = true
                    action()
                    val repeating = if (repeats) scope.launch {
                        delay(420)
                        while (true) {
                            action()
                            delay(130)
                        }
                    } else null
                    try {
                        tryAwaitRelease()
                    } finally {
                        repeating?.cancel()
                        down = false
                    }
                })
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

// --- Connecting, pairing, errors ----------------------------------------------------------------

@Composable
private fun StatusPanel(device: TvDevice, status: Status, actions: RemoteActions) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 40.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally,
    ) {
        when (status) {
            is Status.ConfirmOnTv -> {
                CircularProgressIndicator()
                Message(R.string.confirm_title, R.string.confirm_body)
            }
            is Status.EnterCode -> CodeEntry(status, actions.submitCode)
            is Status.Failed -> Failure(device, status.error, actions)
            else -> {
                CircularProgressIndicator()
                Text(stringResource(R.string.connecting), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun Message(@StringRes title: Int, @StringRes body: Int) {
    Text(stringResource(title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    Text(
        stringResource(body), Modifier.widthIn(max = 420.dp), style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
    )
}

@Composable
private fun CodeEntry(status: Status.EnterCode, submit: (String) -> Unit) {
    var code by rememberSaveable(status) { mutableStateOf("") }
    Text(stringResource(R.string.code_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    OutlinedTextField(
        code,
        { input -> code = input.uppercase().filter { if (status.hex) it in '0'..'9' || it in 'A'..'F' else it in '0'..'9' }.take(status.length) },
        Modifier.widthIn(max = 280.dp).fillMaxWidth(),
        label = { Text(stringResource(R.string.code_label)) }, singleLine = true, isError = status.previousWasWrong,
        supportingText = if (status.previousWasWrong) ({ Text(stringResource(R.string.code_wrong)) }) else null,
        textStyle = MaterialTheme.typography.headlineMedium.copy(textAlign = TextAlign.Center),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false,
            keyboardType = if (status.hex) KeyboardType.Ascii else KeyboardType.Number,
        ),
    )
    Button({ submit(code) }, Modifier.widthIn(max = 280.dp).fillMaxWidth().height(52.dp), enabled = code.length == status.length) {
        Text(stringResource(R.string.pair))
    }
}

@Composable
private fun Failure(device: TvDevice, error: TvException, actions: RemoteActions) {
    val pairs = device.brand != Brand.ROKU && device.brand != Brand.DEMO
    val (title, body) = when (error) {
        is TvException.PairingRejected, is TvException.PairingCancelled, is TvException.CommandFailed ->
            R.string.err_rejected to R.string.err_rejected_body
        is TvException.IdentityChanged -> R.string.err_identity to R.string.err_identity_body
        is TvException.RemoteDisabled -> R.string.err_disabled to R.string.err_disabled_body
        is TvException.Unreachable -> R.string.err_unreachable to R.string.err_unreachable_body
    }
    Message(title, body)
    Spacer(Modifier.height(4.dp))
    val wide = Modifier.widthIn(max = 320.dp).fillMaxWidth().height(52.dp)
    val text = MaterialTheme.colorScheme.onSurface
    if (error is TvException.Unreachable && device.mac != null) {
        Button({ actions.press(Key.POWER) }, wide) { Text(stringResource(R.string.wake)) }
        OutlinedButton(actions.retry, wide) { Text(stringResource(R.string.retry), color = text) }
    } else if (error !is TvException.IdentityChanged) {
        Button(actions.retry, wide) { Text(stringResource(R.string.retry)) }
    }
    if (pairs) OutlinedButton(actions.pairAgain, wide) { Text(stringResource(R.string.pair_again), color = text) }
}
