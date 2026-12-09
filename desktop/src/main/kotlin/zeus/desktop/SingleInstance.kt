package zeus.desktop

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import zeus.core.Protocol
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Garante um Zeus só por usuário. A primeira cópia escuta em 127.0.0.1 (só a própria máquina);
 * abrir o Zeus de novo apenas pede para ela mostrar a janela, em vez de falhar na porta 52525.
 */
object SingleInstance {
    private const val PORT = Protocol.TCP_PORT + 2 // 52527, somente loopback
    private const val SHOW = "ZEUS-SHOW"
    private const val ACK = "ZEUS-OK"

    private val _showRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    /** Emite quando outra abertura do Zeus pediu para mostrar a janela. */
    val showRequests: SharedFlow<Unit> = _showRequests.asSharedFlow()

    private var server: ServerSocket? = null

    /** Avisa uma cópia já aberta. true = ela respondeu e esta cópia deve encerrar. */
    fun notifyRunningInstance(): Boolean = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), PORT), 1500)
            s.soTimeout = 3000
            s.getOutputStream().apply { write("$SHOW\n".toByteArray()); flush() }
            s.getInputStream().bufferedReader().readLine() == ACK
        }
    }.getOrDefault(false)

    /** Passa a atender os pedidos de "mostrar janela" vindos de novas aberturas. */
    fun listen() {
        val ss = runCatching { ServerSocket(PORT, 8, InetAddress.getLoopbackAddress()) }.getOrNull() ?: return
        server = ss
        thread(name = "zeus-single-instance", isDaemon = true) {
            while (!ss.isClosed) {
                val client = runCatching { ss.accept() }.getOrNull() ?: continue
                runCatching {
                    client.use { c ->
                        c.soTimeout = 3000
                        if (c.getInputStream().bufferedReader().readLine() == SHOW) {
                            _showRequests.tryEmit(Unit)
                            c.getOutputStream().apply { write("$ACK\n".toByteArray()); flush() }
                        }
                    }
                }
            }
        }
    }
}
