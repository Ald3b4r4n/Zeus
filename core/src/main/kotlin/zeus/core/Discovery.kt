package zeus.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** Endereço IPv4 local com o broadcast da sub-rede. */
data class LocalAddress(val interfaceName: String, val address: String, val broadcast: InetAddress?)

object NetworkInfo {
    fun localAddresses(): List<LocalAddress> {
        val out = ArrayList<LocalAddress>()
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull().orEmpty()
        for (ni in ifaces) {
            val ok = runCatching { ni.isUp && !ni.isLoopback }.getOrDefault(false)
            if (!ok) continue
            for (ia in ni.interfaceAddresses) {
                val addr = ia.address
                if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                    out += LocalAddress(ni.displayName ?: ni.name, addr.hostAddress, ia.broadcast)
                }
            }
        }
        // Endereços de rede doméstica primeiro (192.168.x / 10.x), adaptadores virtuais por último.
        return out.sortedWith(compareBy<LocalAddress> { virtualScore(it.interfaceName) }.thenBy { lanScore(it.address) })
    }

    /** Endereço do Tailscale (100.64.0.0/10, CGNAT usado pela VPN). */
    fun isTailscale(ip: String): Boolean {
        val p = ip.split('.')
        if (p.size != 4 || p[0] != "100") return false
        val second = p[1].toIntOrNull() ?: return false
        return second in 64..127
    }

    private fun lanScore(ip: String) = when {
        ip.startsWith("192.168.") -> 0
        ip.startsWith("10.") -> 1
        ip.startsWith("172.") -> 2
        else -> 3
    }

    private fun virtualScore(name: String): Int {
        val n = name.lowercase()
        val virtual = listOf("virtual", "vmware", "vbox", "hyper-v", "vethernet", "wsl", "docker", "tailscale", "zerotier", "vpn", "tap", "tun", "loopback", "bluetooth")
        return if (virtual.any { n.contains(it) }) 1 else 0
    }
}

/**
 * Descoberta por broadcast UDP. Cada aparelho anuncia "HELLO" a cada 2 s em todas as
 * sub-redes e responde a "PROBE". Formato: ZEUS|1|TIPO|id|portaTcp|plataforma|nome
 */
class Discovery(
    private val identity: () -> DeviceIdentity,
    private val tcpPort: () -> Int,
    private val udpPort: Int = Protocol.UDP_PORT,
) {
    private val _peers = MutableStateFlow<List<Peer>>(emptyList())
    val peers: StateFlow<List<Peer>> = _peers.asStateFlow()

    private val discovered = ConcurrentHashMap<String, Peer>()
    private val manual = ConcurrentHashMap<String, Peer>()
    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var running = false
    /** Endereços extras sondados a cada ciclo (ex.: aparelhos do Tailscale, que não recebem broadcast). */
    @Volatile var extraTargets: List<String> = emptyList()

    fun start() {
        if (running) return
        val s = DatagramSocket(null).apply {
            reuseAddress = true
            broadcast = true
            bind(InetSocketAddress(udpPort))
        }
        socket = s
        running = true
        thread(name = "zeus-discovery-rx", isDaemon = true) { receiveLoop(s) }
        thread(name = "zeus-discovery-tx", isDaemon = true) { announceLoop(s) }
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
        discovered.clear()
        publish()
    }

    /** Força um novo anúncio imediato (ex.: rede mudou). */
    fun refresh() {
        thread(isDaemon = true) { broadcast("PROBE") }
    }

    fun addManual(host: String) {
        val h = host.trim()
        if (h.isEmpty()) return
        val (addr, port) = parseHost(h)
        manual[addr] = Peer(id = "manual:$addr", name = addr, platform = "", host = addr, port = port, manual = true)
        publish()
        thread(isDaemon = true) { runCatching { send("PROBE", InetAddress.getByName(addr)) } }
    }

    fun removeManual(host: String) {
        manual.remove(host)
        publish()
    }

    private fun parseHost(h: String): Pair<String, Int> {
        val idx = h.lastIndexOf(':')
        if (idx > 0 && h.count { it == ':' } == 1) {
            val port = h.substring(idx + 1).toIntOrNull()
            if (port != null) return h.substring(0, idx) to port
        }
        return h to Protocol.TCP_PORT
    }

    private fun message(type: String): ByteArray {
        val me = identity()
        val name = me.name.replace('\n', ' ')
        return "ZEUS|1|$type|${me.id}|${tcpPort()}|${me.platform}|$name".toByteArray(Charsets.UTF_8)
    }

    private fun send(type: String, to: InetAddress) {
        val s = socket ?: return
        val data = message(type)
        s.send(DatagramPacket(data, data.size, to, udpPort))
    }

    private fun broadcast(type: String) {
        val targets = LinkedHashSet<InetAddress>()
        for (a in NetworkInfo.localAddresses()) a.broadcast?.let { targets += it }
        runCatching { targets += InetAddress.getByName("255.255.255.255") }
        for (t in targets) runCatching { send(type, t) }
        // Pede resposta também dos aparelhos adicionados pelo IP (redes que bloqueiam broadcast).
        for (m in manual.values) runCatching { send("PROBE", InetAddress.getByName(m.host)) }
        for (h in extraTargets) runCatching { send("PROBE", InetAddress.getByName(h)) }
    }

    private fun announceLoop(s: DatagramSocket) {
        var first = true
        while (!s.isClosed) {
            broadcast(if (first) "PROBE" else "HELLO")
            first = false
            val now = System.currentTimeMillis()
            if (discovered.values.removeIf { now - it.lastSeen > 9_000 }) publish()
            try { Thread.sleep(2_000) } catch (_: InterruptedException) { return }
        }
    }

    private fun receiveLoop(s: DatagramSocket) {
        val buf = ByteArray(2048)
        while (!s.isClosed) {
            val packet = DatagramPacket(buf, buf.size)
            try {
                s.receive(packet)
            } catch (e: SocketException) {
                if (s.isClosed) return else continue
            } catch (e: Exception) {
                continue
            }
            val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
            val parts = text.split('|', limit = 7)
            if (parts.size < 7 || parts[0] != "ZEUS" || parts[1] != "1") continue
            val type = parts[2]
            val id = parts[3]
            if (id == identity().id) continue
            val port = parts[4].toIntOrNull() ?: continue
            val host = packet.address.hostAddress
            val peer = Peer(id = id, name = parts[6].ifBlank { host }, platform = parts[5], host = host, port = port)
            val known = discovered[id]
            if (known != null && NetworkInfo.isTailscale(host) && !NetworkInfo.isTailscale(known.host) &&
                System.currentTimeMillis() - known.lastSeen < 6_000
            ) {
                // Mesmo aparelho na rede local e no Tailscale: a rede local é mais rápida.
                if (type == "PROBE") runCatching { send("HELLO", packet.address) }
                continue
            }
            val old = discovered.put(id, peer)
            if (old == null || old.host != peer.host || old.name != peer.name || old.port != peer.port) publish()
            if (type == "PROBE") runCatching { send("HELLO", packet.address) }
        }
    }

    private fun publish() {
        val found = discovered.values.sortedBy { it.name.lowercase() }
        val foundHosts = found.map { it.host }.toSet()
        val manualOnly = manual.values.filter { it.host !in foundHosts }.sortedBy { it.host }
        _peers.value = found + manualOnly
    }
}
