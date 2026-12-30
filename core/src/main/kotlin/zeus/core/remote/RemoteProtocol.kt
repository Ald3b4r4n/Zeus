package zeus.core.remote

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/**
 * Acesso remoto (Zeus 2.0). Usa a mesma porta TCP das transferências, com o tipo de conexão
 * [zeus.core.Protocol.TYPE_REMOTE]. Depois do cabeçalho Zeus:
 *
 *  Visualizador -> PC: byte versão, str id, str nome, str plataforma, bytes A (SRP)
 *  PC -> visualizador: byte situação; se OK: str id, str nome, bytes sal, int iterações, bytes B
 *                      se BLOQUEADO: long segundos; outros: str motivo
 *  Visualizador -> PC: bytes M1 = HMAC(K, "C" | transcrição)
 *  PC -> visualizador: byte OK + bytes M2 = HMAC(K, "S" | transcrição)  ou  byte FALHA + str motivo
 *
 * A partir daí tudo vai em [SecureChannel] (AES-256-GCM) com as chaves HKDF(K, transcrição).
 * Mensagens: [HostMsg] (PC -> visualizador) e [ViewerMsg] (visualizador -> PC).
 */
object RemoteProtocol {
    const val VERSION: Byte = 1

    const val HELLO_OK: Byte = 1
    const val HELLO_DISABLED: Byte = 2
    const val HELLO_LOCKED: Byte = 3
    const val HELLO_NO_PASSWORD: Byte = 4
    const val HELLO_BUSY: Byte = 5

    const val AUTH_OK: Byte = 1
    const val AUTH_FAIL: Byte = 0

    /** Tentativas erradas seguidas antes de bloquear. */
    const val MAX_FAILURES = 5
    const val LOCK_MS = 5 * 60_000L
    const val AUTH_TIMEOUT_MS = 30_000L
    /** Sem nenhuma mensagem por esse tempo, a conexão é dada como perdida. */
    const val IDLE_TIMEOUT_MS = 15_000L
    const val PING_INTERVAL_MS = 2_000L
    const val MAX_TEXT = 4 shl 20
    /** Voz do celular: PCM 16 bits mono nesta taxa (a que os transcritores de voz usam). */
    const val MIC_RATE = 16_000
    /** Maior pedaço de voz aceito (2 s). */
    const val MAX_AUDIO = MIC_RATE * 2 * 2

    // Formatos de imagem de um retângulo.
    const val IMG_JPEG: Byte = 1
    const val IMG_PNG: Byte = 2

    // Botões do mouse.
    const val BTN_LEFT = 0
    const val BTN_RIGHT = 1
    const val BTN_MIDDLE = 2

    // Formas do cursor.
    /** Ações de sistema ([ViewerMsg.Action]). */
    const val ACTION_LOCK = 1
    const val ACTION_RESTART = 2
    const val ACTION_SHUTDOWN = 3
    const val ACTION_SIGN_OUT = 4

    const val CURSOR_ARROW = 0
    const val CURSOR_TEXT = 1
    const val CURSOR_HAND = 2
    const val CURSOR_WAIT = 3
    const val CURSOR_RESIZE_H = 4
    const val CURSOR_RESIZE_V = 5
    const val CURSOR_RESIZE_D1 = 6
    const val CURSOR_RESIZE_D2 = 7
    const val CURSOR_MOVE = 8
    const val CURSOR_CROSS = 9

    // Situação do PC.
    const val STATUS_OK = 0
    /** Tela de bloqueio, UAC ou outra tela protegida do Windows, sem o serviço "Acesso antes do login" para alcançá-la. */
    const val STATUS_SECURE_DESKTOP = 1

    fun transcript(
        viewerId: String, hostId: String, salt: ByteArray, iterations: Int,
        a: ByteArray, b: ByteArray,
    ): ByteArray = RemoteCrypto.sha256(
        "zeus-remote-1".toByteArray(), viewerId.toByteArray(), hostId.toByteArray(), salt,
        iterations.toString().toByteArray(), a, b,
    )
}

/** Teclas virtuais do Windows usadas pelos visualizadores. */
object Vk {
    const val BACK = 0x08
    const val TAB = 0x09
    const val RETURN = 0x0D
    const val SHIFT = 0x10
    const val CONTROL = 0x11
    const val MENU = 0x12 // Alt
    const val PAUSE = 0x13
    const val CAPITAL = 0x14
    const val ESCAPE = 0x1B
    const val SPACE = 0x20
    const val PRIOR = 0x21
    const val NEXT = 0x22
    const val END = 0x23
    const val HOME = 0x24
    const val LEFT = 0x25
    const val UP = 0x26
    const val RIGHT = 0x27
    const val DOWN = 0x28
    const val SNAPSHOT = 0x2C
    const val INSERT = 0x2D
    const val DELETE = 0x2E
    const val LWIN = 0x5B
    const val APPS = 0x5D
    const val F1 = 0x70
    const val BROWSER_BACK = 0xA6
    const val BROWSER_FORWARD = 0xA7
    const val MEDIA_NEXT = 0xB0
    const val MEDIA_PREV = 0xB1
    const val MEDIA_PLAY_PAUSE = 0xB3
    const val OEM_PLUS = 0xBB
    const val OEM_MINUS = 0xBD
    const val OEM_PERIOD = 0xBE
    const val VOLUME_MUTE = 0xAD
    const val VOLUME_DOWN = 0xAE
    const val VOLUME_UP = 0xAF
}

/** Um item de pasta do PC. [modified] em ms desde 1970. */
data class RemoteFile(val name: String, val path: String, val dir: Boolean, val size: Long, val modified: Long)

/** Itens por pasta enviados no máximo (pastas enormes são cortadas). */
const val MAX_DIR_ENTRIES = 5000

data class RemoteScreen(val index: Int, val name: String, val x: Int, val y: Int, val width: Int, val height: Int, val primary: Boolean)

data class ImageRect(val x: Int, val y: Int, val width: Int, val height: Int, val format: Byte, val data: ByteArray)

sealed class HostMsg {
    /** Monitores do PC e o tamanho da imagem enviada. */
    data class Info(val hostName: String, val screens: List<RemoteScreen>, val current: Int, val width: Int, val height: Int) : HostMsg()
    /** Pedaços da tela que mudaram. [width]x[height] é o tamanho da imagem inteira. */
    class Frame(val seq: Int, val width: Int, val height: Int, val rects: List<ImageRect>) : HostMsg()
    data class Cursor(val x: Int, val y: Int, val shape: Int, val visible: Boolean) : HostMsg()
    data class Clipboard(val text: String) : HostMsg()
    data class Status(val code: Int, val message: String) : HostMsg()
    data class Pong(val time: Long) : HostMsg()
    /**
     * Conteúdo de uma pasta do PC, resposta a [ViewerMsg.ListDir]. [path] vazio = início (pastas do
     * usuário e unidades). [parent] null = não há pasta acima. [error] preenchido = não deu para abrir.
     */
    data class DirList(val req: Int, val path: String, val parent: String?, val entries: List<RemoteFile>, val error: String?) : HostMsg()
    /** Aviso curto para mostrar a quem acessa ("Enviando 3 arquivos…"). */
    data class Notice(val text: String) : HostMsg()
    /** Resposta a [ViewerMsg.Mic]: [on] = a voz está entrando no PC; [error] = por que não deu. */
    data class MicState(val on: Boolean, val error: String?) : HostMsg()
    /** Resposta a [ViewerMsg.Gamepad]: [on] = o controle está conectado no PC; [error] = por que não deu. */
    data class GamepadState(val on: Boolean, val error: String?) : HostMsg()

    fun encode(): Pair<Int, ByteArray> {
        val bos = ByteArrayOutputStream()
        val o = DataOutputStream(bos)
        val type = when (this) {
            is Info -> {
                o.writeUTF(hostName); o.writeInt(screens.size)
                for (s in screens) { o.writeInt(s.index); o.writeUTF(s.name); o.writeInt(s.x); o.writeInt(s.y); o.writeInt(s.width); o.writeInt(s.height); o.writeBoolean(s.primary) }
                o.writeInt(current); o.writeInt(width); o.writeInt(height)
                1
            }
            is Frame -> {
                o.writeInt(seq); o.writeInt(width); o.writeInt(height); o.writeInt(rects.size)
                for (r in rects) { o.writeInt(r.x); o.writeInt(r.y); o.writeInt(r.width); o.writeInt(r.height); o.writeByte(r.format.toInt()); o.writeInt(r.data.size); o.write(r.data) }
                2
            }
            is Cursor -> { o.writeInt(x); o.writeInt(y); o.writeInt(shape); o.writeBoolean(visible); 3 }
            is Clipboard -> { writeText(o, text); 4 }
            is Status -> { o.writeInt(code); o.writeUTF(message); 5 }
            is Pong -> { o.writeLong(time); 6 }
            is DirList -> {
                o.writeInt(req); o.writeUTF(path); o.writeBoolean(parent != null); if (parent != null) o.writeUTF(parent)
                o.writeInt(entries.size)
                for (e in entries) { o.writeUTF(e.name); o.writeUTF(e.path); o.writeBoolean(e.dir); o.writeLong(e.size); o.writeLong(e.modified) }
                o.writeBoolean(error != null); if (error != null) o.writeUTF(error)
                7
            }
            is Notice -> { o.writeUTF(text); 8 }
            is MicState -> { o.writeBoolean(on); o.writeBoolean(error != null); if (error != null) o.writeUTF(error); 9 }
            is GamepadState -> { o.writeBoolean(on); o.writeBoolean(error != null); if (error != null) o.writeUTF(error); 10 }
        }
        o.flush()
        return type to bos.toByteArray()
    }

    companion object {
        fun decode(type: Int, data: ByteArray): HostMsg? {
            val i = DataInputStream(ByteArrayInputStream(data))
            return when (type) {
                1 -> {
                    val name = i.readUTF()
                    val n = i.readInt().also { check(it in 0..64) }
                    val screens = List(n) { RemoteScreen(i.readInt(), i.readUTF(), i.readInt(), i.readInt(), i.readInt(), i.readInt(), i.readBoolean()) }
                    Info(name, screens, i.readInt(), i.readInt(), i.readInt())
                }
                2 -> {
                    val seq = i.readInt(); val w = i.readInt(); val h = i.readInt()
                    val n = i.readInt().also { check(it in 0..100_000) }
                    val rects = List(n) {
                        val x = i.readInt(); val y = i.readInt(); val rw = i.readInt(); val rh = i.readInt(); val f = i.readByte()
                        val len = i.readInt().also { check(it in 0..SecureChannel.MAX_RECORD) }
                        ImageRect(x, y, rw, rh, f, ByteArray(len).also { b -> i.readFully(b) })
                    }
                    Frame(seq, w, h, rects)
                }
                3 -> Cursor(i.readInt(), i.readInt(), i.readInt(), i.readBoolean())
                4 -> Clipboard(readText(i))
                5 -> Status(i.readInt(), i.readUTF())
                6 -> Pong(i.readLong())
                7 -> {
                    val req = i.readInt(); val path = i.readUTF(); val parent = if (i.readBoolean()) i.readUTF() else null
                    val n = i.readInt().also { check(it in 0..MAX_DIR_ENTRIES) }
                    val entries = List(n) { RemoteFile(i.readUTF(), i.readUTF(), i.readBoolean(), i.readLong(), i.readLong()) }
                    DirList(req, path, parent, entries, if (i.readBoolean()) i.readUTF() else null)
                }
                8 -> Notice(i.readUTF())
                9 -> MicState(i.readBoolean(), if (i.readBoolean()) i.readUTF() else null)
                10 -> GamepadState(i.readBoolean(), if (i.readBoolean()) i.readUTF() else null)
                else -> null // versão mais nova: ignora
            }
        }
    }
}

sealed class ViewerMsg {
    /** Limites da imagem que o visualizador quer receber (qualidade JPEG 1..100). */
    data class Config(val maxWidth: Int, val maxHeight: Int, val quality: Int, val fps: Int) : ViewerMsg()
    data class Ack(val seq: Int) : ViewerMsg()
    /** Posição absoluta, em pixels da imagem recebida. */
    data class MouseMove(val x: Int, val y: Int) : ViewerMsg()
    data class MouseButton(val button: Int, val down: Boolean) : ViewerMsg()
    /** Rolagem em unidades do Windows (120 = um "clique" da roda). */
    data class Wheel(val dx: Int, val dy: Int) : ViewerMsg()
    data class Key(val vk: Int, val down: Boolean) : ViewerMsg()
    data class Text(val text: String) : ViewerMsg()
    data class Clipboard(val text: String) : ViewerMsg()
    data class SelectScreen(val index: Int) : ViewerMsg()
    object Refresh : ViewerMsg()
    data class Ping(val time: Long) : ViewerMsg()
    /** Ação do sistema no PC ([RemoteProtocol.ACTION_LOCK] etc.). PCs com Zeus anterior ao 2.0.3 ignoram. */
    data class Action(val code: Int) : ViewerMsg()
    /** Pede o conteúdo de uma pasta do PC ("" = início). Resposta: [HostMsg.DirList] com o mesmo [req]. */
    data class ListDir(val req: Int, val path: String) : ViewerMsg()
    /** O PC manda estes arquivos/pastas para quem acessa, pela transferência normal do Zeus. */
    data class Fetch(val paths: List<String>) : ViewerMsg()
    /** Abre o arquivo ou pasta no PC (como dar dois cliques). */
    data class OpenPath(val path: String) : ViewerMsg()
    /** Os próximos arquivos que quem acessa mandar ao PC vão para [path] ("" = pasta de recebidos). */
    data class UploadTo(val path: String) : ViewerMsg()
    /**
     * Pede o texto copiado no PC; com [copyFirst], o PC antes copia o que estiver selecionado (Ctrl+C).
     * Resposta: [HostMsg.Clipboard], ou [HostMsg.Notice] quando não há texto.
     */
    data class GetClipboard(val copyFirst: Boolean) : ViewerMsg()
    /** Cola [text] onde estiver o cursor de texto no PC (área de transferência + Ctrl+V). */
    data class PasteText(val text: String) : ViewerMsg()
    /** Liga ou desliga o microfone do celular no PC. Resposta: [HostMsg.MicState]. PCs antes do 2.4.0 ignoram. */
    data class Mic(val on: Boolean) : ViewerMsg()
    /** Pedaço de voz ([RemoteProtocol.MIC_RATE] Hz, 16 bits, mono, little-endian). */
    class Audio(val pcm: ByteArray) : ViewerMsg()
    /** Conecta ou desconecta um controle de Xbox no PC. Resposta: [HostMsg.GamepadState]. PCs antes do 2.5.0 ignoram. */
    data class Gamepad(val on: Boolean) : ViewerMsg()
    /** Estado completo do controle, a cada mudança. */
    data class PadInput(val state: PadState) : ViewerMsg()

    fun encode(): Pair<Int, ByteArray> {
        val bos = ByteArrayOutputStream()
        val o = DataOutputStream(bos)
        val type = when (this) {
            is Config -> { o.writeInt(maxWidth); o.writeInt(maxHeight); o.writeInt(quality); o.writeInt(fps); 20 }
            is Ack -> { o.writeInt(seq); 21 }
            is MouseMove -> { o.writeInt(x); o.writeInt(y); 22 }
            is MouseButton -> { o.writeInt(button); o.writeBoolean(down); 23 }
            is Wheel -> { o.writeInt(dx); o.writeInt(dy); 24 }
            is Key -> { o.writeInt(vk); o.writeBoolean(down); 25 }
            is Text -> { writeText(o, text); 26 }
            is Clipboard -> { writeText(o, text); 27 }
            is SelectScreen -> { o.writeInt(index); 28 }
            Refresh -> 29
            is Ping -> { o.writeLong(time); 30 }
            is Action -> { o.writeInt(code); 31 }
            is ListDir -> { o.writeInt(req); o.writeUTF(path); 32 }
            is Fetch -> { o.writeInt(paths.size); paths.forEach { o.writeUTF(it) }; 33 }
            is OpenPath -> { o.writeUTF(path); 34 }
            is UploadTo -> { o.writeUTF(path); 35 }
            is GetClipboard -> { o.writeBoolean(copyFirst); 36 }
            is PasteText -> { writeText(o, text); 37 }
            is Mic -> { o.writeBoolean(on); 38 }
            is Audio -> { require(pcm.size <= RemoteProtocol.MAX_AUDIO) { "áudio longo demais" }; o.write(pcm); 39 }
            is Gamepad -> { o.writeBoolean(on); 40 }
            is PadInput -> {
                o.writeShort(state.buttons); o.writeByte(state.lt); o.writeByte(state.rt)
                o.writeShort(state.lx); o.writeShort(state.ly); o.writeShort(state.rx); o.writeShort(state.ry)
                41
            }
        }
        o.flush()
        return type to bos.toByteArray()
    }

    companion object {
        fun decode(type: Int, data: ByteArray): ViewerMsg? {
            val i = DataInputStream(ByteArrayInputStream(data))
            return when (type) {
                20 -> Config(i.readInt(), i.readInt(), i.readInt(), i.readInt())
                21 -> Ack(i.readInt())
                22 -> MouseMove(i.readInt(), i.readInt())
                23 -> MouseButton(i.readInt(), i.readBoolean())
                24 -> Wheel(i.readInt(), i.readInt())
                25 -> Key(i.readInt(), i.readBoolean())
                26 -> Text(readText(i))
                27 -> Clipboard(readText(i))
                28 -> SelectScreen(i.readInt())
                29 -> Refresh
                30 -> Ping(i.readLong())
                31 -> Action(i.readInt())
                32 -> ListDir(i.readInt(), i.readUTF())
                33 -> Fetch(List(i.readInt().also { check(it in 0..10_000) }) { i.readUTF() })
                34 -> OpenPath(i.readUTF())
                35 -> UploadTo(i.readUTF())
                36 -> GetClipboard(i.readBoolean())
                37 -> PasteText(readText(i))
                38 -> Mic(i.readBoolean())
                39 -> if (data.size > RemoteProtocol.MAX_AUDIO) throw IOException("áudio inválido") else Audio(data)
                40 -> Gamepad(i.readBoolean())
                41 -> PadInput(PadState(
                    i.readUnsignedShort(), i.readUnsignedByte(), i.readUnsignedByte(),
                    i.readShort().toInt(), i.readShort().toInt(), i.readShort().toInt(), i.readShort().toInt(),
                ))
                else -> null
            }
        }
    }
}

private fun writeText(o: DataOutputStream, s: String) {
    val b = s.toByteArray(Charsets.UTF_8)
    require(b.size <= RemoteProtocol.MAX_TEXT) { "texto longo demais" }
    o.writeInt(b.size)
    o.write(b)
}

private fun readText(i: DataInputStream): String {
    val n = i.readInt()
    if (n < 0 || n > RemoteProtocol.MAX_TEXT) throw IOException("texto inválido")
    return String(ByteArray(n).also { i.readFully(it) }, Charsets.UTF_8)
}

internal fun DataOutputStream.writeBlob(b: ByteArray) { writeInt(b.size); write(b) }
internal fun DataInputStream.readBlob(max: Int = 4096): ByteArray {
    val n = readInt()
    if (n < 0 || n > max) throw IOException("campo inválido")
    return ByteArray(n).also { readFully(it) }
}
