package zeus.core

import java.io.File
import java.nio.file.Paths
import java.util.UUID
import java.util.concurrent.CompletableFuture
import kotlin.system.exitProcess

/**
 * Linha de comando sem interface (útil em servidores e para testes):
 *   zeus send <ip[:porta]> <arquivo|pasta>... [--streams N] [--id ID]
 *   zeus receive [pasta] [--port N]      (aceita tudo automaticamente)
 */
object Cli {
    @JvmStatic
    fun main(args: Array<String>) {
        // Acentos corretos no terminal: usa a codificação do console ou UTF-8 quando a saída é redirecionada.
        val charset = System.console()?.charset() ?: Charsets.UTF_8
        System.setOut(java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.out), true, charset))
        System.setErr(java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.err), true, charset))
        val streamsArg = args.indexOf("--streams").takeIf { it >= 0 }?.let { args.getOrNull(it + 1)?.toIntOrNull() }
        val portArg = args.indexOf("--port").takeIf { it >= 0 }?.let { args.getOrNull(it + 1)?.toIntOrNull() }
        // Identidade fixa: permite marcar a CLI como "Sempre aceitar" no outro aparelho.
        val idArg = args.indexOf("--id").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }?.takeIf { it.isNotBlank() }
        val positional = args.filterIndexed { i, a -> !a.startsWith("--") && (i == 0 || args[i - 1] !in setOf("--streams", "--port", "--id")) }
        val settings = object : NodeSettings {
            override val streams = (streamsArg ?: Protocol.DEFAULT_STREAMS).coerceIn(1, Protocol.MAX_STREAMS)
            override fun isTrusted(deviceId: String) = true
        }
        val me = DeviceIdentity(idArg ?: UUID.randomUUID().toString(), "Zeus CLI (${System.getenv("COMPUTERNAME") ?: "cli"})", Platforms.currentDesktop())
        when (positional.firstOrNull()) {
            "send" -> {
                if (positional.size < 3) usage()
                val hostArg = positional[1]
                val host = hostArg.substringBefore(':')
                val port = hostArg.substringAfter(':', "").toIntOrNull() ?: Protocol.TCP_PORT
                val sources = collectLocalSources(positional.drop(2).map { File(it) })
                if (sources.isEmpty()) { System.err.println("Nada para enviar"); exitProcess(1) }
                val node = ZeusNode(me, { _, _ -> error("somente envio") }, settings, tcpPort = 0, enableDiscovery = false)
                node.start() // porta livre: recebe pedidos de retomada e tenta de novo sozinho se a conexão cair
                val done = CompletableFuture<TransferSnapshot>()
                val id = node.send(Peer("cli", host, "", host, port), sources) { done.complete(it) }
                while (!done.isDone) {
                    node.transfers.value.firstOrNull { it.id == id }?.let { s ->
                        print("\r${s.status} ${Format.bytes(s.bytesDone)} / ${Format.bytes(s.totalBytes)}  ${Format.speed(s.speed)}        ")
                    }
                    Thread.sleep(500)
                }
                val r = done.get()
                println("\n${r.status}: ${Format.bytes(r.totalBytes)} · média ${Format.speed(r.averageSpeed)} · ${r.streams} conexões" + (r.error?.let { " · $it" } ?: ""))
                exitProcess(if (r.status == TransferStatus.DONE) 0 else 2)
            }
            "receive" -> {
                val dir = Paths.get(positional.getOrNull(1) ?: ".").toAbsolutePath()
                val node = ZeusNode(me, LocalDirSinkProvider { dir }, settings, tcpPort = portArg ?: Protocol.TCP_PORT)
                node.start()
                println("Recebendo em $dir · porta ${node.boundPort} · IPs: ${NetworkInfo.localAddresses().joinToString { it.address }}")
                Thread {
                    kotlinx.coroutines.runBlocking {
                        node.events.collect { e ->
                            if (e is NodeEvent.TransferFinished) {
                                val t = e.transfer
                                println("${t.status}: ${t.title} de ${t.peerName} · ${Format.bytes(t.totalBytes)} · média ${Format.speed(t.averageSpeed)}" + (t.error?.let { " · $it" } ?: ""))
                            }
                        }
                    }
                }.apply { isDaemon = true }.start()
                Thread.currentThread().join()
            }
            else -> usage()
        }
    }

    private fun usage(): Nothing {
        println("Uso:\n  zeus send <ip[:porta]> <arquivo|pasta>... [--streams N]\n  zeus receive [pasta] [--port N]")
        exitProcess(1)
    }
}
