package com.nexusremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.storage.NexusDao
import com.nexusremote.core.storage.NexusSettings
import com.nexusremote.core.ui.theme.NexusColors
import com.nexusremote.gamecontroller.GameControllerScreen
import com.nexusremote.remotecontrol.KeyboardScreen
import com.nexusremote.remotecontrol.MediaControlScreen
import com.nexusremote.remotecontrol.TouchpadScreen
import com.nexusremote.screenmirroring.PhoneMirrorControlScreen
import com.nexusremote.screenmirroring.RemoteDesktopScreen

enum class ControlTab(val id: String, val label: String) {
    TOUCHPAD("touchpad", "Touchpad"),
    KEYBOARD("keyboard", "Keyboard"),
    DESKTOP("desktop", "PC Screen"),
    PHONE_MIRROR("phone_mirror", "Phone Mirror"),
    MEDIA("media", "Media"),
    GAMEPAD("gamepad", "Gamepad")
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
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(ControlTab.entries) { tab ->
                Button(
                    onClick = { onSelectTab(tab) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (selectedTab == tab) NexusColors.AccentBlue else NexusColors.SurfaceElevated
                    )
                ) {
                    Text(tab.label)
                }
            }
        }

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
