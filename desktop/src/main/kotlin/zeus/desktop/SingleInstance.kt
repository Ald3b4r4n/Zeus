package zeus.desktop

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import zeus.core.Protocol
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Garante um Zeus só por usuário. A primeira cópia escuta em 127.0.0.1 (só a própria máquina);
 * abrir o Zeus de novo apenas pede para ela mostrar a janela, em vez de falhar na porta 52525.
 */
class SingleInstance(private val port: Int = Protocol.TCP_PORT + 2) { // 52527, somente loopback
    // Fila, e não um evento: o pedido que chega antes de a janela existir espera por ela.
    private val queue = Channel<List<File>>(Channel.UNLIMITED)

    /** Pedidos para mostrar a janela, com os arquivos a enviar (nenhum = só mostrar). Para um coletor só. */
    val requests: Flow<List<File>> = queue.receiveAsFlow()

    fun request(files: List<File>) {
        queue.trySend(files)
    }

    /** Entrega o pedido a uma cópia já aberta. true = ela respondeu e esta cópia deve encerrar. */
    fun notifyRunningInstance(files: List<File>): Boolean = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1500)
            s.soTimeout = 3000
            // Um caminho por linha: nomes de arquivo do Windows não têm quebra de linha.
            val message = if (files.isEmpty()) listOf(SHOW) else listOf("$SEND ${files.size}") + files.map { it.path }
            s.getOutputStream().apply { write(message.joinToString("\n", postfix = "\n").toByteArray()); flush() }
            s.getInputStream().bufferedReader().readLine() == ACK
        }
    }.getOrDefault(false)

    /** Passa a atender os pedidos vindos de novas aberturas. */
    fun listen() {
        val ss = runCatching { ServerSocket(port, 8, InetAddress.getLoopbackAddress()) }.getOrNull() ?: return
        thread(name = "zeus-single-instance", isDaemon = true) {
            while (!ss.isClosed) {
                val client = runCatching { ss.accept() }.getOrNull() ?: continue
                runCatching { client.use(::answer) }
            }
        }
    }

    private fun answer(client: Socket) {
        client.soTimeout = 3000
        val input = client.getInputStream().bufferedReader()
        val command = input.readLine() ?: return
        val files = when {
            command == SHOW -> emptyList()
            command.startsWith("$SEND ") -> List(command.substringAfter(' ').toInt()) { File(input.readLine() ?: return) }
            else -> return
        }
        request(files)
        client.getOutputStream().apply { write("$ACK\n".toByteArray()); flush() }
    }

    private companion object {
        const val SHOW = "ZEUS-SHOW"
        const val SEND = "ZEUS-SEND"
        const val ACK = "ZEUS-OK"
    }
}
