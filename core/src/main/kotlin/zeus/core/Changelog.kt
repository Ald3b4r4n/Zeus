package zeus.core

/**
 * Histórico de versões exibido em "Sobre" (PC e Android). Ao lançar uma versão, adicione a
 * entrada aqui (mais nova primeiro) e atualize o CHANGELOG.md.
 */
data class ChangelogEntry(val version: String, val date: String, val notes: List<String>)

val CHANGELOG = listOf(
    ChangelogEntry(
        "1.4.0", "2026-12-09",
        listOf(
            "PC: atualização pelo próprio app. Ao abrir, o Zeus avisa quando sai versão nova; em Atualizar ele baixa o instalador do GitHub, confere o SHA-256, fecha, instala por cima e abre de novo.",
            "PC: transferências em andamento são pausadas antes de atualizar e continuam sozinhas depois.",
            "PC: nova tela Sobre (ⓘ), com versão, novidades e contato do desenvolvedor.",
        ),
    ),
    ChangelogEntry(
        "1.3.0", "2026-12-09",
        listOf(
            "Novo botão Galeria (fotos e vídeos) ao enviar: abre o seletor de fotos do Android, com álbuns e câmera, sem precisar procurar na raiz do armazenamento.",
            "Escolha a pasta de recebidos em Configurações ou em Alterar no próprio pedido. Sem escolha, continua em Download/Zeus.",
            "PC: Alterar a pasta de recebidos direto no pedido de recebimento.",
        ),
    ),
    ChangelogEntry(
        "1.2.0", "2026-12-09",
        listOf(
            "Pausar e continuar transferências, dos dois lados (botões ⏸ e ▶ no cartão da transferência).",
            "Continua de onde parou: só os pedaços que faltam são enviados de novo, mesmo depois de fechar o app.",
            "Queda do Wi-Fi não perde mais a transferência: ela pausa e o Zeus tenta de novo sozinho até o outro aparelho voltar.",
            "Atualizar o Zeus no meio de uma transferência: ela pausa antes de instalar e continua sozinha depois da atualização.",
        ),
    ),
    ChangelogEntry(
        "1.1.0", "2026-12-09",
        listOf(
            "Atualização pelo próprio app: em Sobre, toque em Baixar e instalar quando sair versão nova. O Zeus baixa o APK do GitHub, confere o SHA-256 e a assinatura e abre o instalador do Android.",
            "Ao abrir, o Zeus verifica se há versão nova e avisa na tela inicial.",
            "Nova tela Sobre, com versão, novidades e contato do desenvolvedor.",
            "PC: o botão de escolher agora aceita pastas inteiras (com subpastas) junto com arquivos.",
        ),
    ),
    ChangelogEntry(
        "1.0.2", "2026-12-09",
        listOf("PC: abrir o Zeus de novo traz para frente a janela que já está aberta, em vez do erro da porta 52525."),
    ),
    ChangelogEntry(
        "1.0.1", "2026-12-09",
        listOf(
            "Novo ícone do app e logo no cabeçalho.",
            "Ícone adaptativo cabe inteiro na máscara redonda (HyperOS/MIUI).",
            "Números no padrão brasileiro e plurais corretos.",
        ),
    ),
    ChangelogEntry(
        "1.0.0", "2026-12-08",
        listOf(
            "Primeira versão: transferência PC ↔ Android pela rede local, nos dois sentidos, sem limite de tamanho.",
            "Várias conexões em paralelo, descoberta automática e opção de adicionar pelo IP.",
            "Envio de pastas preservando subpastas e \"Compartilhar → Zeus\".",
        ),
    ),
)
