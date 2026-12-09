package com.nexusremote.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.nexusremote.core.network.ControlEnvelope
import com.nexusremote.core.network.DiscoveryBeacon
import com.nexusremote.core.network.DiscoveryProbe
import com.nexusremote.core.network.ProtocolConstants
import com.nexusremote.core.security.PinnedTlsClientFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class DiscoveredPc(
    val hostId: String,
    val hostName: String,
    val ipAddress: String,
    val port: Int,
    val certFingerprint: String,
    val osVersion: String,
    val lastSeenMs: Long
)

@Serializable
private data class HealthBeaconDto(
    val status: String = "",
    val role: String = "",
    val hostId: String = "",
    val hostName: String = "",
    val osVersion: String = "",
    val wsPort: Int = ProtocolConstants.CONTROL_PORT,
    val certFingerprint: String = ""
)

/**
 * Multi-layer LAN discovery combining:
 * 1. UDP Multicast + Directed Broadcast + Unicast Probes (port 48777)
 * 2. Android NSD / mDNS (_nexusremote._tcp.) for TV & Wi-Fi peers
 * 3. Bounded parallel /24 subnet HTTPS /health + UDP unicast sweep (bypasses router multicast/AP filtering)
 * 4. Direct manual IP probing
 */
class LanDiscoveryClient(
    private val context: Context,
    private val deviceId: String,
    private val deviceName: String
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = ControlEnvelope.json

    private val foundMap = ConcurrentHashMap<String, DiscoveredPc>()

    private val _discovered = MutableStateFlow<List<DiscoveredPc>>(emptyList())
    val discoveredPcs: StateFlow<List<DiscoveredPc>> = _discovered.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val healthClient: OkHttpClient by lazy {
        // Read-only discovery probe accepts leaf cert to read hostId/certFingerprint metadata;
        // actual WebSocket & file connections still strictly pin certFingerprint.
        PinnedTlsClientFactory.createPinnedClient("", connectTimeoutSec = 1, readTimeoutSec = 1)
            .newBuilder()
            .connectTimeout(420, TimeUnit.MILLISECONDS)
            .readTimeout(600, TimeUnit.MILLISECONDS)
            .callTimeout(800, TimeUnit.MILLISECONDS)
            .build()
    }

    private var scanJob: Job? = null
    private var nsdManager: NsdManager? = null
    private var nsdListener: NsdManager.DiscoveryListener? = null

    fun startDiscovery() {
        if (scanJob?.isActive == true) return
        _isScanning.value = true
        startNsdDiscovery()

        scanJob = scope.launch {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = wifiManager?.createMulticastLock("nexus_remote_discovery")?.apply {
                setReferenceCounted(false)
                runCatching { acquire() }
            }

            var socket: MulticastSocket? = null
            try {
                socket = MulticastSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(ProtocolConstants.DISCOVERY_PORT))
                    soTimeout = 1000
                }
                val group = InetAddress.getByName(ProtocolConstants.DISCOVERY_MULTICAST_ADDR)
                runCatching { socket.joinGroup(group) }
                // Also explicitly join on active IPv4 NICs for Android 9 TV compatibility
                runCatching {
                    val nics = NetworkInterface.getNetworkInterfaces()
                    while (nics.hasMoreElements()) {
                        val nic = nics.nextElement()
                        if (nic.isUp && !nic.isLoopback && !nic.isVirtual) {
                            runCatching { socket.joinGroup(InetSocketAddress(group, ProtocolConstants.DISCOVERY_PORT), nic) }
                        }
                    }
                }

                // 1) Multicast + broadcast UDP probe sender
                val probeJob = launch {
                    val probeBytes = json.encodeToString(DiscoveryProbe(deviceId = deviceId, deviceName = deviceName))
                        .toByteArray(Charsets.UTF_8)
                    val broadcastAddr = InetAddress.getByName("255.255.255.255")
                    while (isActive) {
                        runCatching {
                            DatagramSocket().use { s ->
                                s.broadcast = true
                                s.send(DatagramPacket(probeBytes, probeBytes.size, group, ProtocolConstants.DISCOVERY_PORT))
                                s.send(DatagramPacket(probeBytes, probeBytes.size, broadcastAddr, ProtocolConstants.DISCOVERY_PORT))
                                val nics = NetworkInterface.getNetworkInterfaces()
                                while (nics.hasMoreElements()) {
                                    val nic = nics.nextElement()
                                    if (!nic.isUp || nic.isLoopback) continue
                                    for (ifAddr in nic.interfaceAddresses) {
                                        val bcast = ifAddr.broadcast ?: continue
                                        runCatching {
                                            s.send(DatagramPacket(probeBytes, probeBytes.size, bcast, ProtocolConstants.DISCOVERY_PORT))
                                        }
                                    }
                                }
                            }
                        }
                        delay(2500)
                    }
                }

                // 2) Active /24 unicast subnet sweep (defeats Wi-Fi AP multicast/broadcast filtering)
                val sweepJob = launch {
                    while (isActive) {
                        runCatching { sweepLocalSubnets() }
                        delay(7000)
                    }
                }

                val buf = ByteArray(4096)
                while (isActive) {
                    val packet = DatagramPacket(buf, buf.size)
                    val received = runCatching {
                        socket.receive(packet)
                        true
                    }.getOrDefault(false)

                    val now = System.currentTimeMillis()
                    if (received) {
                        val raw = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val beacon = runCatching { json.decodeFromString<DiscoveryBeacon>(raw) }.getOrNull()
                        if (beacon != null && beacon.type == "NEXUS_BEACON" && beacon.hostId.isNotBlank()) {
                            val senderIp = packet.address.hostAddress ?: continue
                            recordDiscovered(
                                DiscoveredPc(
                                    hostId = beacon.hostId,
                                    hostName = beacon.hostName,
                                    ipAddress = senderIp,
                                    port = beacon.wsPort,
                                    certFingerprint = beacon.certFingerprint,
                                    osVersion = beacon.osVersion,
                                    lastSeenMs = now
                                )
                            )
                        }
                    }

                    // Keep hosts seen within last 16s (matches periodic subnet sweep + beacon interval)
                    val iterator = foundMap.entries.iterator()
                    var removed = false
                    while (iterator.hasNext()) {
                        if (now - iterator.next().value.lastSeenMs > 16_000L) {
                            iterator.remove()
                            removed = true
                        }
                    }
                    if (received || removed) {
                        publishSorted()
                    }
                }
                probeJob.cancel()
                sweepJob.cancel()
            } catch (_: Throwable) {
                // Socket stopped
            } finally {
                runCatching { socket?.close() }
                runCatching { if (lock?.isHeld == true) lock.release() }
                _isScanning.value = false
            }
        }
    }

    suspend fun probeHostByIp(rawIp: String, port: Int = ProtocolConstants.CONTROL_PORT): Result<DiscoveredPc> =
        withContext(Dispatchers.IO) {
            runCatching {
                val ip = rawIp.trim()
                require(ip.isNotBlank()) { "IP address cannot be empty" }
                val peer = fetchHealthMetadata(ip, port)
                    ?: error("No Nexus Remote host responded at $ip:$port")
                recordDiscovered(peer)
                publishSorted()
                peer
            }
        }

    private suspend fun sweepLocalSubnets() = coroutineScope {
        val prefixes = collectLocalSubnetPrefixes()
        if (prefixes.isEmpty()) return@coroutineScope

        val probeBytes = json.encodeToString(DiscoveryProbe(deviceId = deviceId, deviceName = deviceName))
            .toByteArray(Charsets.UTF_8)
        val sem = Semaphore(32)

        for ((prefix, selfHostOctet) in prefixes) {
            val tasks = (1..254).map { host ->
                async(Dispatchers.IO) {
                    if (host == selfHostOctet) return@async
                    val candidateIp = "$prefix.$host"
                    sem.withPermit {
                        // Send unicast UDP probe (fast, triggers NEXUS_BEACON reply to listening socket)
                        runCatching {
                            DatagramSocket().use { s ->
                                val addr = InetAddress.getByName(candidateIp)
                                s.send(DatagramPacket(probeBytes, probeBytes.size, addr, ProtocolConstants.DISCOVERY_PORT))
                            }
                        }
                        // Unicast TCP/HTTPS /health probe (works even when all UDP 48777 traffic is filtered)
                        fetchHealthMetadata(candidateIp, ProtocolConstants.CONTROL_PORT)?.let { found ->
                            recordDiscovered(found)
                            publishSorted()
                        }
                    }
                }
            }
            tasks.awaitAll()
        }
    }

    private fun fetchHealthMetadata(ip: String, port: Int): DiscoveredPc? {
        return runCatching {
            val req = Request.Builder().url("https://$ip:$port/health").get().build()
            healthClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val dto = json.decodeFromString<HealthBeaconDto>(body)
                if (dto.hostId.isBlank()) return null
                val resolvedOs = dto.osVersion.ifBlank {
                    if (dto.role.equals("android-tv", ignoreCase = true)) "Android TV" else "Windows PC"
                }
                DiscoveredPc(
                    hostId = dto.hostId,
                    hostName = dto.hostName.ifBlank { ip },
                    ipAddress = ip,
                    port = if (dto.wsPort > 0) dto.wsPort else port,
                    certFingerprint = dto.certFingerprint,
                    osVersion = resolvedOs,
                    lastSeenMs = System.currentTimeMillis()
                )
            }
        }.getOrNull()
    }

    private fun collectLocalSubnetPrefixes(): List<Pair<String, Int>> {
        val out = LinkedHashMap<String, Int>()
        runCatching {
            val nics = NetworkInterface.getNetworkInterfaces()
            while (nics.hasMoreElements()) {
                val nic = nics.nextElement()
                if (!nic.isUp || nic.isLoopback || nic.isVirtual) continue
                val addrs = nic.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        val parts = ip.split('.')
                        if (parts.size == 4) {
                            val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
                            val lastOctet = parts[3].toIntOrNull() ?: -1
                            out.putIfAbsent(prefix, lastOctet)
                        }
                    }
                }
            }
        }
        return out.entries.map { it.key to it.value }
    }

    private fun startNsdDiscovery() {
        runCatching {
            val mgr = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = mgr
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {}
                override fun onServiceFound(service: NsdServiceInfo) {
                    if (!service.serviceType.contains("_nexusremote")) return
                    @Suppress("DEPRECATION")
                    runCatching {
                        mgr.resolveService(service, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                            override fun onServiceResolved(resolved: NsdServiceInfo) {
                                @Suppress("DEPRECATION")
                                val hostIp = resolved.host?.hostAddress ?: return
                                val port = if (resolved.port > 0) resolved.port else ProtocolConstants.CONTROL_PORT
                                scope.launch {
                                    fetchHealthMetadata(hostIp, port)?.let { found ->
                                        recordDiscovered(found)
                                        publishSorted()
                                    }
                                }
                            }
                        })
                    }
                }
                override fun onServiceLost(service: NsdServiceInfo) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            }
            nsdListener = listener
            mgr.discoverServices("_nexusremote._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun recordDiscovered(peer: DiscoveredPc) {
        val prev = foundMap[peer.hostId]
        val mergedFp = peer.certFingerprint.ifBlank { prev?.certFingerprint.orEmpty() }
        val mergedOs = peer.osVersion.ifBlank { prev?.osVersion.orEmpty() }
        foundMap[peer.hostId] = peer.copy(
            certFingerprint = mergedFp,
            osVersion = mergedOs,
            lastSeenMs = System.currentTimeMillis()
        )
    }

    private fun publishSorted() {
        _discovered.value = foundMap.values
            .sortedWith(compareBy<DiscoveredPc> { !it.osVersion.contains("TV", ignoreCase = true) }.thenBy { it.hostName })
    }

    fun stopDiscovery() {
        scanJob?.cancel()
        scanJob = null
        nsdListener?.let { l -> runCatching { nsdManager?.stopServiceDiscovery(l) } }
        nsdListener = null
        _isScanning.value = false
    }
}
