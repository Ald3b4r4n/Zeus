package zeus.core

/** Identidade deste aparelho na rede. */
data class DeviceIdentity(
    val id: String,
    val name: String,
    val platform: String,
)

object Platforms {
    const val ANDROID = "android"
    const val WINDOWS = "windows"
    const val LINUX = "linux"
    const val MAC = "mac"

    fun currentDesktop(): String {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        return when {
            os.contains("win") -> WINDOWS
            os.contains("mac") -> MAC
            else -> LINUX
        }
    }
}

/** Aparelho encontrado na rede (ou adicionado manualmente pelo IP). */
data class Peer(
    val id: String,
    val name: String,
    val platform: String,
    val host: String,
    val port: Int = Protocol.TCP_PORT,
    val manual: Boolean = false,
    val lastSeen: Long = System.currentTimeMillis(),
)

data class OfferFile(val path: String, val size: Long)

/** Pedido de envio recebido, aguardando o usuário aceitar ou recusar. */
data class IncomingOffer(
    val id: Long,
    val senderId: String,
    val senderName: String,
    val senderPlatform: String,
    val senderHost: String,
    val files: List<OfferFile>,
) {
    val totalBytes: Long = files.sumOf { it.size }
    val title: String = describeFiles(files.map { it.path })
}

enum class Direction { SEND, RECEIVE }

enum class TransferStatus {
    /** Remetente aguardando o destinatário aceitar. */
    WAITING,
    RUNNING,
    DONE,
    FAILED,
    CANCELLED,
    REJECTED,
    /** Parada no meio: os pedaços já recebidos ficam guardados e a transferência continua de onde parou. */
    PAUSED;

    val finished: Boolean get() = this == DONE || this == FAILED || this == CANCELLED || this == REJECTED
    /** Usando a rede agora (aguardando aceite ou transferindo). */
    val active: Boolean get() = this == WAITING || this == RUNNING
}

data class TransferSnapshot(
    val id: Long,
    val direction: Direction,
    val peerName: String,
    val title: String,
    val fileCount: Int,
    val totalBytes: Long,
    val bytesDone: Long,
    val status: TransferStatus,
    /** Velocidade instantânea suavizada, em bytes/s. */
    val speed: Double,
    /** Velocidade média desde o início dos dados, em bytes/s. */
    val averageSpeed: Double,
    val streams: Int,
    val startedAt: Long,
    val finishedAt: Long?,
    val error: String?,
    val savedTo: String?,
    /** Situação atual em texto (ex.: "Pausado por você", "Conexão perdida. Tentando de novo…"). */
    val note: String? = null,
    /** Pode ser pausada e retomada (os dois aparelhos com Zeus 1.2.0 ou superior). */
    val resumable: Boolean = false,
) {
    val progress: Float get() = if (totalBytes <= 0) (if (status == TransferStatus.DONE) 1f else 0f) else (bytesDone.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
    val etaSeconds: Long?
        get() {
            if (status != TransferStatus.RUNNING || speed < 1) return null
            return ((totalBytes - bytesDone) / speed).toLong()
        }
}

sealed interface NodeEvent {
    data class OfferReceived(val offer: IncomingOffer) : NodeEvent
    data class OfferClosed(val offerId: Long) : NodeEvent
    data class TransferFinished(val transfer: TransferSnapshot) : NodeEvent
}

fun describeFiles(paths: List<String>): String {
    if (paths.isEmpty()) return "Nenhum arquivo"
    val roots = paths.map { it.substringBefore('/') }.distinct()
    return when {
        paths.size == 1 -> paths[0].substringAfterLast('/')
        roots.size == 1 -> "${roots[0]} (${Format.count(paths.size, "arquivo", "arquivos")})"
        else -> "${paths[0].substringAfterLast('/')} e mais ${paths.size - 1}"
    }
}

object Format {
    /**
     * Números sempre no padrão brasileiro (1,5 GB), independente do idioma do sistema. A vírgula é
     * posta à mão: o Java embutido no instalador do Windows não traz os dados de idioma pt-BR.
     */
    private fun dec(v: Double, digits: Int): String = String.format(java.util.Locale.ROOT, "%.${digits}f", v).replace('.', ',')

    /** "1 arquivo", "3 arquivos". */
    fun count(n: Int, singular: String, plural: String): String = "$n ${if (n == 1) singular else plural}"

    fun bytes(b: Long): String {
        if (b < 1024) return "$b B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var v = b / 1024.0
        var i = 0
        while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
        return if (v >= 100) "${dec(v, 0)} ${units[i]}" else "${dec(v, 1)} ${units[i]}"
    }

    fun speed(bps: Double): String = if (bps <= 0) "—" else bytes(bps.toLong()) + "/s"

    fun duration(seconds: Long): String = when {
        seconds < 60 -> "${seconds}s"
        seconds < 3600 -> "${seconds / 60}min ${seconds % 60}s"
        else -> "${seconds / 3600}h ${(seconds % 3600) / 60}min"
    }
}
