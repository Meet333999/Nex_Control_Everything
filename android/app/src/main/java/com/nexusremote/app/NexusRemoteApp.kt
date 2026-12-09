package com.nexusremote.app

import android.app.Application
import androidx.room.Room
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.network.RemoteSignalingClient
import com.nexusremote.core.security.AndroidKeystoreIdentity
import com.nexusremote.core.storage.NexusRoomDatabase
import com.nexusremote.core.storage.NexusSettingsStore
import com.nexusremote.discovery.LanDiscoveryClient
import com.nexusremote.filetransfer.FileTransferRepository

class AppContainer(app: Application) {
    val identity = AndroidKeystoreIdentity(app)
    val database = Room.databaseBuilder(app, NexusRoomDatabase::class.java, "nexus_remote.db")
        .fallbackToDestructiveMigration()
        .build()
    val dao = database.dao()
    val settingsStore = NexusSettingsStore(app)
    val connection = NexusConnectionManager(identity, dao)
    val remoteSignaling = RemoteSignalingClient(identity, dao)
    val discovery = LanDiscoveryClient(app, identity.deviceId, identity.deviceName)
    val fileTransfer = FileTransferRepository(app, connection, dao)
}

class NexusRemoteApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
