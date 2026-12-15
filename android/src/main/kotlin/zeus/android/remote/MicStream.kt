package zeus.android.remote

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import zeus.core.remote.AudioChunks
import zeus.core.remote.RemoteProtocol
import zeus.core.remote.RemoteViewer
import zeus.core.remote.ViewerMsg

/** Manda a voz do celular para o PC, sem tratamento: quem transcreve é o programa aberto lá. */
internal object MicStream {
    /** 40 ms por pedaço: pouco atraso sem encher a rede de mensagens. */
    private const val CHUNK = RemoteProtocol.MIC_RATE * 2 * 40 / 1000

    /**
     * Grava até [keep] dizer não ou a conexão cair (sair do app fecha a conexão, então o microfone nunca
     * fica aberto em segundo plano). Bloqueia: chamar fora da thread da tela, com a permissão já dada.
     */
    @SuppressLint("MissingPermission")
    fun run(viewer: RemoteViewer, keep: () -> Boolean, onLevel: (Float) -> Unit) {
        val format = AudioFormat.ENCODING_PCM_16BIT
        val min = AudioRecord.getMinBufferSize(RemoteProtocol.MIC_RATE, AudioFormat.CHANNEL_IN_MONO, format)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, RemoteProtocol.MIC_RATE, AudioFormat.CHANNEL_IN_MONO, format,
            maxOf(min, RemoteProtocol.MIC_RATE), // pelo menos 500 ms de folga
        )
        try {
            check(rec.state == AudioRecord.STATE_INITIALIZED) { "microfone indisponível" }
            rec.startRecording()
            check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "microfone em uso por outro app" }
            val buf = ByteArray(CHUNK)
            while (keep() && viewer.state.value is RemoteViewer.State.Connected) {
                val n = rec.read(buf, 0, buf.size)
                check(n >= 0) { "gravação interrompida" }
                if (n == 0) continue
                val pcm = buf.copyOf(n)
                viewer.send(ViewerMsg.Audio(pcm))
                onLevel((AudioChunks.rms(pcm) / 5000.0).coerceIn(0.0, 1.0).toFloat())
            }
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
    }
}
