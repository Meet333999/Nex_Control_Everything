package com.nexusremote.remotecontrol

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.ui.theme.NexusColors

@Composable
fun KeyboardScreen(connection: NexusConnectionManager) {
    val context = LocalContext.current
    var ctrlActive by remember { mutableStateOf(false) }
    var shiftActive by remember { mutableStateOf(false) }
    var altActive by remember { mutableStateOf(false) }
    var winActive by remember { mutableStateOf(false) }
    var showFunctionRow by remember { mutableStateOf(false) }
    var textInputBuffer by remember { mutableStateOf("") }
    var clipboardPreview by remember { mutableStateOf<String?>(null) }

    fun currentModifiers(): Int {
        var m = 0
        if (ctrlActive) m = m or 0x01
        if (shiftActive) m = m or 0x02
        if (altActive) m = m or 0x04
        if (winActive) m = m or 0x08
        return m
    }

    fun sendKeyAndResetMods(vk: Int, rune: String? = null) {
        val mods = currentModifiers()
        connection.sendKey(vkCode = vk, modifiers = mods, action = 3, textRune = if (mods == 0) rune else null)
        ctrlActive = false
        shiftActive = false
        altActive = false
        winActive = false
    }

    if (clipboardPreview != null) {
        AlertDialog(
            onDismissRequest = { clipboardPreview = null },
            title = { Text("Send Clipboard to PC?") },
            text = { Text(clipboardPreview!!.take(300)) },
            confirmButton = {
                Button(onClick = {
                    connection.sendClipboard(clipboardPreview!!)
                    clipboardPreview = null
                }) { Text("Send") }
            },
            dismissButton = {
                TextButton(onClick = { clipboardPreview = null }) { Text("Cancel") }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Remote Keyboard", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { showFunctionRow = !showFunctionRow }) {
                    Text(if (showFunctionRow) "Hide F1-F12" else "F1-F12")
                }
                OutlinedButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                    if (!text.isNullOrEmpty()) clipboardPreview = text
                }) {
                    Text("Clipboard")
                }
            }
        }

        // Direct IME text sender (never stores or logs text)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = textInputBuffer,
                onValueChange = { newVal ->
                    if (newVal.length > textInputBuffer.length) {
                        val added = newVal.substring(textInputBuffer.length)
                        connection.sendKey(vkCode = 0, modifiers = 0, action = 3, textRune = added)
                    } else if (newVal.length < textInputBuffer.length) {
                        connection.sendKey(vkCode = 0x08, modifiers = 0, action = 3)
                    }
                    textInputBuffer = newVal
                },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Type using phone keyboard...") }
            )
            Button(
                onClick = {
                    textInputBuffer = ""
                    connection.sendKey(vkCode = 0x0D, modifiers = 0, action = 3)
                },
                modifier = Modifier.height(54.dp)
            ) { Text("Enter") }
        }

        // Quick shortcut bar
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val shortcuts = listOf(
                "Ctrl+C" to { connection.sendKey(0x43, 0x01, 3) },
                "Ctrl+V" to { connection.sendKey(0x56, 0x01, 3) },
                "Ctrl+Z" to { connection.sendKey(0x5A, 0x01, 3) },
                "Alt+Tab" to { connection.sendKey(0x09, 0x04, 3) },
                "Win+D" to { connection.sendKey(0x44, 0x08, 3) },
                "Esc" to { connection.sendKey(0x1B, 0, 3) },
                "Tab" to { connection.sendKey(0x09, 0, 3) },
                "Del" to { connection.sendKey(0x2E, 0, 3) }
            )
            items(shortcuts) { (label, action) ->
                OutlinedButton(onClick = action, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                    Text(label)
                }
            }
        }

        if (showFunctionRow) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                items((1..12).toList()) { fn ->
                    Button(
                        onClick = { sendKeyAndResetMods(0x6F + fn) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
                    ) { Text("F$fn") }
                }
            }
        }

        // Modifier toggles
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ModToggleButton("Ctrl", ctrlActive, Modifier.weight(1f)) { ctrlActive = !ctrlActive }
            ModToggleButton("Shift", shiftActive, Modifier.weight(1f)) { shiftActive = !shiftActive }
            ModToggleButton("Alt", altActive, Modifier.weight(1f)) { altActive = !altActive }
            ModToggleButton("Win", winActive, Modifier.weight(1f)) { winActive = !winActive }
        }

        // Number row
        KeyRow(listOf("1" to 0x31, "2" to 0x32, "3" to 0x33, "4" to 0x34, "5" to 0x35, "6" to 0x36, "7" to 0x37, "8" to 0x38, "9" to 0x39, "0" to 0x30)) { label, vk ->
            sendKeyAndResetMods(vk, if (shiftActive) null else label)
        }
        // QWERTY rows
        KeyRow(listOf("Q" to 0x51, "W" to 0x57, "E" to 0x45, "R" to 0x52, "T" to 0x54, "Y" to 0x59, "U" to 0x55, "I" to 0x49, "O" to 0x4F, "P" to 0x50)) { label, vk ->
            sendKeyAndResetMods(vk, if (shiftActive) label else label.lowercase())
        }
        KeyRow(listOf("A" to 0x41, "S" to 0x53, "D" to 0x44, "F" to 0x46, "G" to 0x47, "H" to 0x48, "J" to 0x4A, "K" to 0x4B, "L" to 0x4C)) { label, vk ->
            sendKeyAndResetMods(vk, if (shiftActive) label else label.lowercase())
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("Z" to 0x5A, "X" to 0x58, "C" to 0x43, "V" to 0x56, "B" to 0x42, "N" to 0x4E, "M" to 0x4D).forEach { (label, vk) ->
                Button(
                    onClick = { sendKeyAndResetMods(vk, if (shiftActive) label else label.lowercase()) },
                    modifier = Modifier.weight(1f).height(46.dp),
                    contentPadding = PaddingValues(0.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
                ) { Text(label) }
            }
            Button(
                onClick = { sendKeyAndResetMods(0x08) },
                modifier = Modifier.weight(1.5f).height(46.dp),
                contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfacePressed)
            ) { Text("⌫") }
        }

        // Space + Enter + Arrows
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(
                onClick = { sendKeyAndResetMods(0x20, " ") },
                modifier = Modifier.weight(2.4f).height(48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
            ) { Text("Space") }
            Button(
                onClick = { sendKeyAndResetMods(0x25) },
                modifier = Modifier.weight(0.7f).height(48.dp),
                contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
            ) { Text("←") }
            Button(
                onClick = { sendKeyAndResetMods(0x26) },
                modifier = Modifier.weight(0.7f).height(48.dp),
                contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
            ) { Text("↑") }
            Button(
                onClick = { sendKeyAndResetMods(0x28) },
                modifier = Modifier.weight(0.7f).height(48.dp),
                contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
            ) { Text("↓") }
            Button(
                onClick = { sendKeyAndResetMods(0x27) },
                modifier = Modifier.weight(0.7f).height(48.dp),
                contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
            ) { Text("→") }
            Button(
                onClick = { sendKeyAndResetMods(0x0D) },
                modifier = Modifier.weight(1.2f).height(48.dp)
            ) { Text("↵") }
        }
    }
}

@Composable
private fun ModToggleButton(label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.height(44.dp),
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (active) NexusColors.AccentBlue else NexusColors.SurfaceElevated
        )
    ) { Text(label) }
}

@Composable
private fun KeyRow(keys: List<Pair<String, Int>>, onKey: (String, Int) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        keys.forEach { (label, vk) ->
            Button(
                onClick = { onKey(label, vk) },
                modifier = Modifier.weight(1f).height(46.dp),
                contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
            ) { Text(label) }
        }
    }
}
