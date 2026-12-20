package com.nexusremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.storage.NexusDao
import com.nexusremote.core.storage.NexusSettings
import com.nexusremote.core.ui.components.NexusChip
import com.nexusremote.core.ui.theme.NexusColors
import com.nexusremote.gamecontroller.GameControllerScreen
import com.nexusremote.remotecontrol.KeyboardScreen
import com.nexusremote.remotecontrol.MediaControlScreen
import com.nexusremote.remotecontrol.TouchpadScreen
import com.nexusremote.screenmirroring.PhoneMirrorControlScreen
import com.nexusremote.screenmirroring.RemoteDesktopScreen

enum class ControlTab(val id: String, val label: String, val icon: ImageVector) {
    TOUCHPAD("touchpad", "Touchpad", Icons.Default.Mouse),
    KEYBOARD("keyboard", "Keyboard", Icons.Default.Keyboard),
    DESKTOP("desktop", "PC Screen", Icons.Default.Cast),
    PHONE_MIRROR("phone_mirror", "Phone Mirror", Icons.Default.PhoneAndroid),
    MEDIA("media", "Media", Icons.Default.MusicNote),
    GAMEPAD("gamepad", "Gamepad", Icons.Default.Gamepad)
}

@Composable
fun ControlsHubScreen(
    selectedTab: ControlTab,
    onSelectTab: (ControlTab) -> Unit,
    connection: NexusConnectionManager,
    dao: NexusDao,
    settings: NexusSettings,
    onUpdateSensitivity: (Float) -> Unit,
    onUpdateScrollSpeed: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(ControlTab.entries, key = { it.id }) { tab ->
                NexusChip(
                    label = tab.label,
                    icon = tab.icon,
                    selected = selectedTab == tab,
                    onClick = { onSelectTab(tab) }
                )
            }
        }
        HorizontalDivider(thickness = 1.dp, color = NexusColors.BorderSubtle)

        when (selectedTab) {
            ControlTab.TOUCHPAD -> TouchpadScreen(
                connection = connection,
                initialSensitivity = settings.touchpadSensitivity,
                initialScrollSpeed = settings.scrollSpeed,
                onSensitivityChanged = onUpdateSensitivity,
                onScrollSpeedChanged = onUpdateScrollSpeed
            )
            ControlTab.KEYBOARD -> KeyboardScreen(connection = connection)
            ControlTab.DESKTOP -> RemoteDesktopScreen(
                connection = connection,
                initialPreset = settings.streamQualityPreset,
                lowPowerMode = settings.lowPowerMode
            )
            ControlTab.PHONE_MIRROR -> PhoneMirrorControlScreen(connection = connection)
            ControlTab.MEDIA -> MediaControlScreen(connection = connection)
            ControlTab.GAMEPAD -> GameControllerScreen(connection = connection, dao = dao)
        }
    }
}
