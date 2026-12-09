package zeus.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.StandardSocketOptions
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel

/**
 * Protocolo Zeus v1 (TCP, big-endian).
 *
 * Conexão de controle (remetente -> destinatário):
 *   int MAGIC, byte VERSION, byte TYPE_OFFER, long sessionId,
 *   str senderId, str senderName, str platform, int streamsPropostos,
 *   int nArquivos, nArquivos x (str caminhoRelativo, long tamanho)
 * Resposta: byte decisão (ACCEPT/REJECT), int streamsAceitos
 * Remetente confirma: int streamsReais
 * ... dados nas conexões de dados ...
 * Resultado final (destinatário -> remetente): byte OK/FAIL, str mensagem
 *
 * v2 (retomada), acréscimos:
 *   OFFER termina com: str chaveDeRetomada, long tamanhoDoPedaço, int portaTcpDoRemetente
 *   Resposta de aceite traz: int n, n x int índiceGlobalDoPedaçoJáRecebido
 *   Resultado pode ser PAUSED: str motivo, byte remetenteTentaDeNovoSozinho
 *   Pedaço = CHUNK_SIZE bytes de um arquivo (um quadro por pedaço); índice global segue planChunks.
 *   TYPE_CTRL: str idDeQuemPede, str chave, byte CTRL_RESUME/CTRL_CANCEL (sem resposta)
 *
 * Conexão de dados (remetente -> destinatário), N em paralelo:
 *   int MAGIC, byte VERSION, byte TYPE_DATA, long sessionId,
 *   então quadros: int índiceArquivo, long offset, int tamanho, <bytes>
 *   fim do fluxo: índiceArquivo = -1
 */
object Protocol {
    const val MAGIC: Int = 0x5A455553 // "ZEUS"
    /** v2 = v1 + retomada (chave de retomada, pedaços já recebidos, pausa e mensagens de controle). */
    const val VERSION: Byte = 2
    const val VERSION_1: Byte = 1
    const val TYPE_OFFER: Byte = 1
    const val TYPE_DATA: Byte = 2
    /** v2: pedido avulso entre aparelhos (retomar ou cancelar uma transferência pausada). */
    const val TYPE_CTRL: Byte = 3
    /** Zeus 2.0: acesso remoto (ver zeus.core.remote.RemoteProtocol). */
    const val TYPE_REMOTE: Byte = 4
    const val CTRL_RESUME: Byte = 1
    const val CTRL_CANCEL: Byte = 2

    const val DECISION_REJECT: Byte = 0
    const val DECISION_ACCEPT: Byte = 1
    const val RESULT_FAIL: Byte = 0
    const val RESULT_OK: Byte = 1
    /** v2: o destinatário pausou; segue str motivo, byte tentarDeNovoSozinho. */
    const val RESULT_PAUSED: Byte = 2

    /** Intervalo entre as tentativas automáticas de retomar uma transferência interrompida. */
    const val RETRY_INTERVAL_MS = 5_000L
    /** Transferências pausadas há mais tempo que isso são descartadas. */
    const val RESUME_MAX_AGE_MS = 7L * 24 * 3600 * 1000
    /** De quanto em quanto tempo o destinatário grava em disco os pedaços já recebidos. */
    const val RESUME_SAVE_INTERVAL_MS = 2_000L

    const val TCP_PORT = 52525
    const val UDP_PORT = 52526

    /** Tamanho de cada pedaço distribuído entre as conexões paralelas. */
    const val CHUNK_SIZE: Long = 16L shl 20
    const val DEFAULT_STREAMS = 4
    const val MAX_STREAMS = 16
    const val SOCKET_BUFFER = 4 shl 20
    const val IO_BUFFER = 2 shl 20
    const val FRAME_HEADER = 16
    const val END_OF_STREAM = -1

    const val CONNECT_TIMEOUT_MS = 6_000
    const val OFFER_TIMEOUT_MS = 120_000L
    const val HANDSHAKE_TIMEOUT_MS = 30_000L
    const val MAX_FILES = 1_000_000
    const val MAX_STRING_BYTES = 64 * 1024

    fun tuneSocket(ch: SocketChannel) {
        runCatching { ch.setOption(StandardSocketOptions.SO_SNDBUF, SOCKET_BUFFER) }
        runCatching { ch.setOption(StandardSocketOptions.SO_RCVBUF, SOCKET_BUFFER) }
        runCatching { ch.setOption(StandardSocketOptions.SO_KEEPALIVE, true) }
        runCatching { ch.setOption(StandardSocketOptions.TCP_NODELAY, true) }
    }

    fun connect(host: String, port: Int): SocketChannel {
        val ch = SocketChannel.open()
        try {
            tuneSocket(ch)
            ch.socket().connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            return ch
        } catch (e: Throwable) {
            runCatching { ch.close() }
            throw e
        }
    }
}

internal fun DataOutputStream.writeStr(s: String) {
    val bytes = s.toByteArray(Charsets.UTF_8)
    require(bytes.size <= Protocol.MAX_STRING_BYTES) { "texto longo demais" }
    writeInt(bytes.size)
    write(bytes)
}

internal fun DataInputStream.readStr(): String {
    val len = readInt()
    if (len < 0 || len > Protocol.MAX_STRING_BYTES) throw IOException("Protocolo inválido (texto de $len bytes)")
    val bytes = ByteArray(len)
    readFully(bytes)
    return String(bytes, Charsets.UTF_8)
}

internal fun SocketChannel.readFully(buf: ByteBuffer) {
    while (buf.hasRemaining()) {
        if (read(buf) < 0) throw EOFException("Conexão encerrada pelo outro dispositivo")
    }
}

internal fun SocketChannel.writeFully(buf: ByteBuffer) {
    while (buf.hasRemaining()) write(buf)
}
