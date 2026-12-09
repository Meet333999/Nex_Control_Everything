package com.nexusremote.core.storage

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "paired_pcs")
data class PairedPcEntity(
    @PrimaryKey val hostId: String,
    val hostName: String,
    val lastIp: String,
    val port: Int,
    val certFingerprint: String,
    val pairedAtMs: Long,
    val lastConnectedMs: Long
)

@Entity(tableName = "transfer_history")
data class TransferHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fileName: String,
    val direction: String,
    val totalBytes: Long,
    val status: String,
    val sha256: String,
    val timestampMs: Long
)

@Entity(tableName = "link_history")
data class LinkHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val hostName: String,
    val timestampMs: Long
)

@Entity(tableName = "gamepad_profiles")
data class GamepadProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val layoutJson: String,
    val sensitivity: Float = 1.0f
)
