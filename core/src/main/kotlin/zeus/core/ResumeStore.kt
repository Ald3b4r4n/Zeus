package zeus.core

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.BitSet
import java.util.Properties

/** Envio que pode ser retomado depois de reiniciar o app (os arquivos de origem são reabertos pelo locator). */
internal class SendRecord(
    val key: String,
    val peerId: String,
    val peerName: String,
    val peerPlatform: String,
    val host: String,
    val port: Int,
    val files: List<OfferFile>,
    val locators: List<String>,
    val userPaused: Boolean,
    val createdAt: Long,
)

/** Recebimento parcial: o que já chegou de cada arquivo e onde estão os parciais. */
internal class ReceiveRecord(
    val key: String,
    val senderId: String,
    val senderName: String,
    val senderHost: String,
    val senderPort: Int,
    val chunkSize: Long,
    val files: List<OfferFile>,
    val locators: Array<String?>,
    val saved: Array<String?>,
    val done: BitSet,
    val userPaused: Boolean,
    val createdAt: Long,
)

/**
 * Guarda em disco o estado das transferências pausadas/interrompidas, para continuar de onde
 * pararam mesmo depois de fechar ou atualizar o app. Sem [dir], nada é salvo (só retoma na mesma execução).
 */
internal class ResumeStore(private val dir: Path?) {

    fun saveSend(r: SendRecord) {
        val p = Properties()
        p["key"] = r.key; p["peerId"] = r.peerId; p["peerName"] = r.peerName; p["peerPlatform"] = r.peerPlatform
        p["host"] = r.host; p["port"] = r.port.toString(); p["userPaused"] = r.userPaused.toString(); p["createdAt"] = r.createdAt.toString()
        p["n"] = r.files.size.toString()
        r.files.forEachIndexed { i, f -> p["path.$i"] = f.path; p["size.$i"] = f.size.toString(); p["src.$i"] = r.locators[i] }
        write("send-${safe(r.key)}.properties", p)
    }

    fun loadSends(): List<SendRecord> = load("send-").mapNotNull { (file, p) ->
        runCatching {
            val n = p.getProperty("n").toInt()
            SendRecord(
                key = p.getProperty("key"),
                peerId = p.getProperty("peerId"),
                peerName = p.getProperty("peerName"),
                peerPlatform = p.getProperty("peerPlatform", ""),
                host = p.getProperty("host"),
                port = p.getProperty("port").toInt(),
                files = (0 until n).map { OfferFile(p.getProperty("path.$it"), p.getProperty("size.$it").toLong()) },
                locators = (0 until n).map { p.getProperty("src.$it") },
                userPaused = p.getProperty("userPaused").toBoolean(),
                createdAt = p.getProperty("createdAt").toLong(),
            )
        }.getOrElse { runCatching { Files.deleteIfExists(file) }; null }
    }

    fun deleteSend(key: String) = delete("send-${safe(key)}.properties")

    fun saveReceive(r: ReceiveRecord) {
        val p = Properties()
        p["key"] = r.key; p["senderId"] = r.senderId; p["senderName"] = r.senderName; p["senderHost"] = r.senderHost; p["senderPort"] = r.senderPort.toString()
        p["chunkSize"] = r.chunkSize.toString(); p["userPaused"] = r.userPaused.toString(); p["createdAt"] = r.createdAt.toString()
        p["done"] = Base64.getEncoder().encodeToString(r.done.toByteArray())
        p["n"] = r.files.size.toString()
        r.files.forEachIndexed { i, f ->
            p["path.$i"] = f.path; p["size.$i"] = f.size.toString()
            r.locators[i]?.let { p["part.$i"] = it }
            r.saved[i]?.let { p["saved.$i"] = it }
        }
        write(receiveName(r.senderId, r.key), p)
    }

    fun loadReceives(): List<ReceiveRecord> = load("recv-").mapNotNull { (file, p) ->
        runCatching {
            val n = p.getProperty("n").toInt()
            ReceiveRecord(
                key = p.getProperty("key"),
                senderId = p.getProperty("senderId"),
                senderName = p.getProperty("senderName"),
                senderHost = p.getProperty("senderHost"),
                senderPort = p.getProperty("senderPort", Protocol.TCP_PORT.toString()).toInt(),
                chunkSize = p.getProperty("chunkSize").toLong(),
                files = (0 until n).map { OfferFile(p.getProperty("path.$it"), p.getProperty("size.$it").toLong()) },
                locators = Array(n) { p.getProperty("part.$it") },
                saved = Array(n) { p.getProperty("saved.$it") },
                done = BitSet.valueOf(Base64.getDecoder().decode(p.getProperty("done"))),
                userPaused = p.getProperty("userPaused").toBoolean(),
                createdAt = p.getProperty("createdAt").toLong(),
            )
        }.getOrElse { runCatching { Files.deleteIfExists(file) }; null }
    }

    fun deleteReceive(senderId: String, key: String) = delete(receiveName(senderId, key))

    private fun receiveName(senderId: String, key: String) = "recv-${safe(senderId)}-${safe(key)}.properties"

    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9-]"), "_").take(80)

    @Synchronized
    private fun write(name: String, p: Properties) {
        val d = dir ?: return
        runCatching {
            Files.createDirectories(d)
            val tmp = d.resolve("$name.tmp")
            Files.newOutputStream(tmp).use { p.store(it, null) }
            Files.move(tmp, d.resolve(name), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }

    @Synchronized
    private fun delete(name: String) {
        val d = dir ?: return
        runCatching { Files.deleteIfExists(d.resolve(name)) }
    }

    @Synchronized
    private fun load(prefix: String): List<Pair<Path, Properties>> {
        val d = dir ?: return emptyList()
        if (!Files.isDirectory(d)) return emptyList()
        return Files.list(d).use { s ->
            s.filter { val n = it.fileName.toString(); n.startsWith(prefix) && n.endsWith(".properties") }.toList()
        }.mapNotNull { f ->
            runCatching { f to Properties().apply { Files.newInputStream(f).use { load(it) } } }.getOrNull()
        }
    }
}
