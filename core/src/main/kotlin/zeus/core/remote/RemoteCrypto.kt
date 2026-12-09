package zeus.core.remote

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Senha do acesso remoto guardada no PC. Não é a senha: é o verificador SRP (g^x mod N), que
 * permite conferir quem conecta sem guardar nada que sirva para entrar.
 */
class RemoteCredentials(val salt: ByteArray, val iterations: Int, val verifier: ByteArray) {
    fun encode(): String = listOf(hex(salt), iterations.toString(), hex(verifier)).joinToString(":")

    companion object {
        const val MIN_PASSWORD = 8

        fun create(password: String, iterations: Int = RemoteCrypto.PBKDF2_ITERATIONS): RemoteCredentials {
            val salt = RemoteCrypto.random(16)
            val key = RemoteCrypto.passwordKey(password, salt, iterations)
            return RemoteCredentials(salt, iterations, Srp.verifier(salt, key))
        }

        fun decode(s: String?): RemoteCredentials? = runCatching {
            val p = s!!.split(':')
            RemoteCredentials(unhex(p[0]), p[1].toInt(), unhex(p[2]))
        }.getOrNull()
    }
}

/**
 * Chave derivada da senha (PBKDF2) para um PC específico. O visualizador guarda isto em vez da
 * senha; só vale enquanto a senha do PC não mudar (o sal muda junto).
 */
class SavedRemoteKey(val salt: ByteArray, val iterations: Int, val key: ByteArray) {
    fun encode(): String = listOf(hex(salt), iterations.toString(), hex(key)).joinToString(":")

    companion object {
        fun decode(s: String?): SavedRemoteKey? = runCatching {
            val p = s!!.split(':')
            SavedRemoteKey(unhex(p[0]), p[1].toInt(), unhex(p[2]))
        }.getOrNull()
    }
}

internal fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
internal fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

object RemoteCrypto {
    const val PBKDF2_ITERATIONS = 120_000
    private val rng = SecureRandom()

    fun random(n: Int): ByteArray = ByteArray(n).also { rng.nextBytes(it) }

    fun passwordKey(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun sha256(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        for (p in parts) md.update(p)
        return md.digest()
    }

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        for (p in parts) mac.update(p)
        return mac.doFinal()
    }

    /** HKDF-SHA256 (RFC 5869). */
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmac(salt, ikm)
        val out = ByteArrayOutputStream()
        var t = ByteArray(0)
        var i = 1
        while (out.size() < length) {
            t = hmac(prk, t, info, byteArrayOf(i.toByte()))
            out.write(t)
            i++
        }
        return out.toByteArray().copyOf(length)
    }

    fun equal(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)
}

/**
 * SRP-6a (RFC 5054) com SHA-256 e o grupo de 2048 bits do RFC 3526. É uma troca de chaves por
 * senha: quem está no meio do caminho não consegue testar senhas fora da conexão, e o PC guarda
 * só o verificador.
 */
object Srp {
    val N = BigInteger(
        ("FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DD" +
            "EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED" +
            "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F" +
            "83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B" +
            "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA0510" +
            "15728E5A8AACAA68FFFFFFFFFFFFFFFF"),
        16,
    )
    val g: BigInteger = BigInteger.valueOf(2) // BigInteger.TWO não existe no Android 10
    private val nLen = (N.bitLength() + 7) / 8
    private val k: BigInteger = num(RemoteCrypto.sha256(pad(N), pad(g)))
    private val rng = SecureRandom()

    fun pad(v: BigInteger): ByteArray {
        val b = v.toByteArray()
        return when {
            b.size == nLen -> b
            b.size > nLen -> b.copyOfRange(b.size - nLen, b.size)
            else -> ByteArray(nLen - b.size) + b
        }
    }

    private fun num(b: ByteArray) = BigInteger(1, b)

    private fun x(salt: ByteArray, key: ByteArray) = num(RemoteCrypto.sha256(salt, RemoteCrypto.sha256(key)))

    fun verifier(salt: ByteArray, key: ByteArray): ByteArray = pad(g.modPow(x(salt, key), N))

    private fun secret(): BigInteger = BigInteger(256, rng).setBit(255)

    private fun u(a: BigInteger, b: BigInteger) = num(RemoteCrypto.sha256(pad(a), pad(b)))

    /** Lado de quem conecta. */
    class Client {
        private val a = secret()
        val publicA: BigInteger = g.modPow(a, N)

        /** Segredo compartilhado K. */
        fun session(salt: ByteArray, key: ByteArray, publicB: BigInteger): ByteArray {
            if (publicB.mod(N).signum() == 0) throw IOException("Resposta inválida do PC")
            val u = u(publicA, publicB)
            if (u.signum() == 0) throw IOException("Resposta inválida do PC")
            val x = x(salt, key)
            val base = publicB.subtract(k.multiply(g.modPow(x, N))).mod(N)
            val s = base.modPow(a.add(u.multiply(x)), N)
            return RemoteCrypto.sha256(pad(s))
        }
    }

    /** Lado do PC acessado. */
    class Server(verifier: ByteArray) {
        private val v = num(verifier)
        private val b = secret()
        val publicB: BigInteger = k.multiply(v).add(g.modPow(b, N)).mod(N)

        fun session(publicA: BigInteger): ByteArray {
            if (publicA.mod(N).signum() == 0) throw IOException("Pedido inválido")
            val u = u(publicA, publicB)
            if (u.signum() == 0) throw IOException("Pedido inválido")
            val s = publicA.multiply(v.modPow(u, N)).mod(N).modPow(b, N)
            return RemoteCrypto.sha256(pad(s))
        }
    }
}

/**
 * Canal cifrado com AES-256-GCM. Cada registro: int tamanho (em claro, autenticado) + texto
 * cifrado de [tipo, dados]. O nonce é o contador de registros de cada sentido.
 */
class SecureChannel(
    input: InputStream,
    output: OutputStream,
    sendKey: ByteArray,
    recvKey: ByteArray,
) {
    private val inp = DataInputStream(input)
    private val out = DataOutputStream(output)
    private val sendKey = SecretKeySpec(sendKey, "AES")
    private val recvKey = SecretKeySpec(recvKey, "AES")
    private val sendCipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val recvCipher = Cipher.getInstance("AES/GCM/NoPadding")
    private var sendCounter = 0L
    private var recvCounter = 0L

    class Record(val type: Int, val data: ByteArray)

    private fun iv(counter: Long): ByteArray {
        val iv = ByteArray(12)
        for (i in 0 until 8) iv[4 + i] = (counter ushr (56 - 8 * i)).toByte()
        return iv
    }

    private fun lenBytes(n: Int) = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())

    fun send(type: Int, data: ByteArray, off: Int = 0, len: Int = data.size) {
        synchronized(this) {
            val total = len + 1 + 16
            sendCipher.init(Cipher.ENCRYPT_MODE, sendKey, GCMParameterSpec(128, iv(sendCounter++)))
            sendCipher.updateAAD(lenBytes(total))
            val ct = ByteArray(total)
            var n = sendCipher.update(byteArrayOf(type.toByte()), 0, 1, ct, 0)
            n += sendCipher.update(data, off, len, ct, n)
            n += sendCipher.doFinal(ct, n)
            out.writeInt(total)
            out.write(ct, 0, n)
            out.flush()
        }
    }

    /** Bloqueia até o próximo registro. Lança IOException se a conexão cair ou os dados forem adulterados. */
    fun receive(): Record {
        val total = try { inp.readInt() } catch (e: EOFException) { throw EOFException("Conexão encerrada") }
        if (total < 17 || total > MAX_RECORD) throw IOException("Registro inválido ($total bytes)")
        val ct = ByteArray(total)
        inp.readFully(ct)
        val plain = try {
            recvCipher.init(Cipher.DECRYPT_MODE, recvKey, GCMParameterSpec(128, iv(recvCounter++)))
            recvCipher.updateAAD(lenBytes(total))
            recvCipher.doFinal(ct)
        } catch (e: Exception) {
            throw IOException("Dados adulterados ou chave errada", e)
        }
        return Record(plain[0].toInt() and 0xff, plain.copyOfRange(1, plain.size))
    }

    companion object {
        const val MAX_RECORD = 64 shl 20
    }
}
