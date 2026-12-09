package zeus.android.ui

/**
 * Histórico de versões exibido em "Sobre". Ao lançar uma versão, adicione a entrada aqui
 * (mais nova primeiro) e atualize o CHANGELOG.md.
 */
data class ChangelogEntry(val version: String, val date: String, val notes: List<String>)

val CHANGELOG = listOf(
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
