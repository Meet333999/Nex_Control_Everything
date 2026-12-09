package com.nexusremote.tvapp.server

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.nexusremote.core.network.DiscoveryBeacon
import com.nexusremote.core.network.DiscoveryProbe
import com.nexusremote.core.network.ProtocolConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface

/**
 * Broadcasts NEXUS_BEACON on LAN (UDP 48777), replies to NEXUS_PROBE packets,
 * joins multicast explicitly per Wi-Fi/Ethernet interface (for Android 9 TV),
 * and registers an NSD (_nexusremote._tcp.) service for zero-config discovery.
 */
class TvLanBeaconServer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val identity: TvTlsIdentity
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var beaconJob: Job? = null
    private var probeListenJob: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    @Volatile private var rxSocket: MulticastSocket? = null

    private var nsdManager: NsdManager? = null
    private var nsdRegListener: NsdManager.RegistrationListener? = null

    private fun buildBeaconBytes(): ByteArray {
        val beacon = DiscoveryBeacon(
            proto = ProtocolConstants.PROTOCOL_VERSION,
            type = "NEXUS_BEACON",
            hostId = identity.hostId,
            hostName = identity.hostName,
            osVersion = "Android TV",
            wsPort = ProtocolConstants.CONTROL_PORT,
            certFingerprint = identity.certFingerprint,
            pairingRequired = true,
            capabilities = listOf("input", "screen", "files", "tv", "browser")
        )
        return json.encodeToString(beacon).toByteArray(Charsets.UTF_8)
    }

    fun start() {
        if (beaconJob?.isActive == true) return
        runCatching {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifi?.createMulticastLock("nexus_tv_beacon")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }

        registerNsdService()

        probeListenJob = scope.launch(Dispatchers.IO) {
            val buf = ByteArray(4096)
            try {
                val sock = MulticastSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(ProtocolConstants.DISCOVERY_PORT))
                }
                val group = InetAddress.getByName(ProtocolConstants.DISCOVERY_MULTICAST_ADDR)
                runCatching { sock.joinGroup(group) }
                runCatching {
                    val nics = NetworkInterface.getNetworkInterfaces()
                    while (nics.hasMoreElements()) {
                        val nic = nics.nextElement()
                        if (nic.isUp && !nic.isLoopback && !nic.isVirtual) {
                            runCatching {
                                sock.joinGroup(InetSocketAddress(group, ProtocolConstants.DISCOVERY_PORT), nic)
                            }
                        }
                    }
                }
                rxSocket = sock

                while (isActive) {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    val text = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8)
                    val probe = runCatching { json.decodeFromString<DiscoveryProbe>(text) }.getOrNull() ?: continue
                    if (probe.type == "NEXUS_PROBE") {
                        val payload = buildBeaconBytes()
                        runCatching {
                            sock.send(DatagramPacket(payload, payload.size, pkt.socketAddress))
                        }
                    }
                }
            } catch (_: Throwable) {
                // Closed on stop
            }
        }

        beaconJob = scope.launch(Dispatchers.IO) {
            DatagramSocket().use { txSocket ->
                txSocket.broadcast = true
                while (isActive) {
                    val payload = buildBeaconBytes()
                    val targets = buildSet {
                        add(InetAddress.getByName(ProtocolConstants.DISCOVERY_MULTICAST_ADDR))
                        add(InetAddress.getByName("255.255.255.255"))
                        runCatching {
                            val ifaces = NetworkInterface.getNetworkInterfaces()
                            while (ifaces.hasMoreElements()) {
                                val iface = ifaces.nextElement()
                                if (!iface.isUp || iface.isLoopback) continue
                                iface.interfaceAddresses.forEach { ia ->
                                    ia.broadcast?.let { add(it) }
                                }
                            }
                        }
                    }

                    targets.forEach { addr ->
                        runCatching {
                            txSocket.send(
                                DatagramPacket(payload, payload.size, addr, ProtocolConstants.DISCOVERY_PORT)
                            )
                        }
                    }
                    delay(2500L)
                }
            }
        }
    }

    private fun registerNsdService() {
        runCatching {
            val mgr = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = mgr
            val info = NsdServiceInfo().apply {
                serviceName = "NexusTV-${identity.hostId.take(6)}"
                serviceType = "_nexusremote._tcp."
                port = ProtocolConstants.CONTROL_PORT
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            }
            nsdRegListener = listener
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun stop() {
        beaconJob?.cancel()
        beaconJob = null
        probeListenJob?.cancel()
        probeListenJob = null
        nsdRegListener?.let { l -> runCatching { nsdManager?.unregisterService(l) } }
        nsdRegListener = null
        runCatching { rxSocket?.close() }
        rxSocket = null
        runCatching { multicastLock?.release() }
        multicastLock = null
    }
}
