package zeus.core

/**
 * Histórico de versões exibido em "Sobre" (PC e Android). Ao lançar uma versão, adicione a
 * entrada aqui (mais nova primeiro) e atualize o CHANGELOG.md.
 */
data class ChangelogEntry(val version: String, val date: String, val notes: List<String>)

val CHANGELOG = listOf(
    ChangelogEntry(
        "2.7.0", "2026-12-30",
        listOf(
            "PC: novo \"Enviar com Zeus\" no botão direito do Explorador de Arquivos. Selecione arquivos e pastas, clique e escolha o aparelho. Funciona com o Zeus aberto ou fechado.",
            "PC: no Windows 11, autorize uma vez na faixa amarela do Zeus (pede administrador) para o item aparecer direto no menu. Sem isso, ele fica em \"Mostrar mais opções\". No Windows 10 já aparece no menu.",
            "PC: o item pode ser desligado em Configurações.",
            "PC: corrigido o \"Acesso antes do login\", que não ligava pelo app quando o nome da conta do Windows tem espaço.",
        ),
    ),
    ChangelogEntry(
        "2.6.0", "2026-12-30",
        listOf(
            "Acesso antes do login: com a nova opção ligada em Acesso remoto, o PC aceita acesso assim que liga, antes de alguém entrar no Windows. Você vê a tela de login pelo Zeus, digita a senha ou o PIN e entra.",
            "Acesso remoto: a tela de bloqueio e as janelas de permissão de administrador (UAC) também aparecem e aceitam toque e teclado. O Zeus passa para elas e volta sozinho.",
            "Acesso remoto: o PC continua acessível com o Zeus fechado e depois de sair da conta do Windows.",
            "A opção vem desligada e pede permissão de administrador na tela do PC, uma vez. Com o Tailscale instalado, o Zeus o deixa ativo antes do login, para funcionar também fora de casa.",
            "Acesso remoto: quem foi desconectado em \"Encerrar acesso\" no PC não volta mais sozinho.",
        ),
    ),
    ChangelogEntry(
        "2.5.0", "2026-12-19",
        listOf(
            "Acesso remoto: novo 🎮 Gamepad. O celular deita sozinho e vira um controle de Xbox por cima da tela do PC, com todos os botões, gatilhos e analógicos. Os jogos do PC veem um controle de Xbox 360 de verdade.",
            "Acesso remoto: se a conexão cair ou você sair do app, o PC solta todos os comandos do gamepad e desconecta o controle.",
            "Acesso remoto: painel do Mouse mais compacto, sem botão cortado. Ele não abre mais junto com as duas linhas de teclas, e a tela do PC aparece bem maior.",
            "PC: em Acesso remoto, o Zeus mostra se o gamepad está pronto. Ele usa o ViGEmBus, gratuito, instalado à parte.",
        ),
    ),
    ChangelogEntry(
        "2.4.0", "2026-12-15",
        listOf(
            "Acesso remoto: novo botão 🎤 Microfone. Você fala no celular e os programas do PC ouvem como se fosse o microfone dele (gravar áudio, ditado por voz, reuniões).",
            "Acesso remoto: ao ligar, o Zeus troca o microfone padrão do Windows pelo virtual e devolve o seu ao desligar ou sair.",
            "PC: em Acesso remoto, o Zeus mostra se o microfone virtual está pronto. Ele usa o VB-CABLE, gratuito, instalado à parte.",
        ),
    ),
    ChangelogEntry(
        "2.3.0", "2026-12-15",
        listOf(
            "Acesso remoto: o ponteiro do mouse agora vai direto para onde você toca e anda junto do dedo. Este é o novo modo padrão; não é preciso mais buscar o ponteiro pela tela.",
            "Acesso remoto: dois toques rápidos no mesmo lugar viram clique duplo com mais precisão. Para arrastar algo, toque e, logo em seguida, toque de novo e arraste.",
            "Acesso remoto: o modo touchpad continua disponível. O botão 👆 Dedo / ↔ Touchpad, na barra de cima, troca entre os dois com um toque.",
        ),
    ),
    ChangelogEntry(
        "2.2.2", "2026-12-14",
        listOf(
            "Acesso remoto: ao trocar para outro app e voltar, o mouse, o teclado e os painéis voltam a funcionar sem precisar fechar o Zeus. O zoom, o painel aberto e a pasta dos Arquivos continuam como estavam.",
            "Acesso remoto: os arquivos enviados com \"Enviar do celular para esta pasta\" vão mesmo para a pasta aberta (podiam cair na pasta de recebidos).",
        ),
    ),
    ChangelogEntry(
        "2.2.1", "2026-12-14",
        listOf(
            "Acesso remoto: no modo toque direto, o cursor aparece na hora e exatamente no ponto onde o dedo tocou, sem esperar a rede e sem voltar para a posição antiga.",
            "Acesso remoto: no modo toque direto, tocar nas faixas pretas em volta da tela do PC não clica mais na borda dela.",
            "Nova tela Sobre, no padrão do Nephalem, Vortex e Zipt, no celular e no PC.",
        ),
    ),
    ChangelogEntry(
        "2.2.0", "2026-12-14",
        listOf(
            "Acesso remoto: a barra de cima não fica mais cortada pela câmera e pelos cantos da tela; em telas estreitas os botões rolam para o lado.",
            "Acesso remoto: novo 📷 Print, que salva a tela do PC na Galeria do celular (Imagens/Zeus).",
            "Acesso remoto: novo 📋 Texto, para copiar o texto selecionado no PC para o celular e colar o texto copiado no celular em qualquer campo do PC.",
        ),
    ),
    ChangelogEntry(
        "2.1.1", "2026-12-09",
        listOf(
            "Acesso remoto: se a resolução do PC mudar ou um monitor for ligado ou desligado durante o acesso, a imagem se ajusta sozinha (antes ficava cortada ou distorcida).",
            "Acesso remoto: correção rara na lista de quem está acessando quando dois aparelhos entram ao mesmo tempo.",
            "Transferências: se quem envia cancelar no mesmo instante em que a conexão cai, quem recebe agora cancela e apaga os pedaços, em vez de ficar pausado esperando.",
            "Textos da tela Sobre atualizados para o acesso remoto e o Tailscale.",
        ),
    ),
    ChangelogEntry(
        "2.1.0", "2026-12-09",
        listOf(
            "Acesso remoto: novo gerenciador de arquivos do PC no celular (📁 Arquivos). Navegue pelas pastas do PC, baixe arquivos e pastas para o celular, abra um arquivo no PC ou mande arquivos do celular direto para a pasta aberta.",
            "Os arquivos baixados do PC entram no celular sem pedir confirmação enquanto o acesso estiver aberto.",
            "PC: menu Energia na janela de acesso a outro PC (bloquear, reiniciar, desligar, sair da conta).",
        ),
    ),
    ChangelogEntry(
        "2.0.3", "2026-12-09",
        listOf(
            "Acesso remoto: o Voltar do celular volta no PC (pasta ou página anterior), e há um botão Voltar na barra.",
            "Nova barra de cima com Sair, Voltar, Teclado, Mouse, Atalhos e Mais.",
            "Painel Mouse: botões Esquerdo, Meio e Direito que seguram enquanto o dedo está neles, rolagem, clique duplo e \"próximo toque = botão direito\".",
            "Painel Atalhos com mais de 50 atalhos por categoria: pastas, edição, janelas, navegador, sistema e mídia.",
            "Bloquear, reiniciar, desligar ou sair da conta do PC (com confirmação).",
            "Digitar ou ditar um texto no celular e enviar de uma vez; botões de volume do celular podem controlar o volume do PC.",
        ),
    ),
    ChangelogEntry(
        "2.0.2", "2026-12-09",
        listOf(
            "Acesso remoto: a pinça dá zoom exatamente onde estão os dedos, e mover os dois dedos durante a pinça arrasta a imagem.",
            "Dois dedos agora distinguem zoom de rolagem; a rolagem tem inércia, como no celular.",
            "Cursor maior e com contorno, cursor de texto, vibração ao segurar (botão direito) e ao começar a arrastar.",
            "Nova barra de teclas: Ctrl/Alt/Shift/Win valem para a próxima tecla ou ficam presos (dois toques), Enter, apagar, F1–F12 e atalhos prontos (copiar, colar, desfazer, Alt+Tab, fechar janela, área de trabalho, volume…).",
            "Imagem mais fluida em redes com atraso (Tailscale, 4G/5G): mais quadros a caminho quando a rede aguenta e qualidade que cai sozinha quando ela congestiona.",
            "Qualidade automática reavalia ao trocar entre Wi-Fi e dados móveis; botão Ajustar volta o zoom ao normal.",
        ),
    ),
    ChangelogEntry(
        "2.0.1", "2026-12-09",
        listOf(
            "Android: corrigido o fechamento do app ao abrir o acesso remoto, assim que a tela do PC aparecia.",
        ),
    ),
    ChangelogEntry(
        "2.0.0", "2026-12-09",
        listOf(
            "Acesso remoto: veja e controle o PC pelo celular ou por outro PC, com mouse, teclado, rolagem, vários monitores e área de transferência compartilhada.",
            "De qualquer rede, inclusive 4G/5G, usando o Tailscale (gratuito). Os aparelhos do Tailscale aparecem sozinhos na lista.",
            "Sem limite de tempo: a sessão não cai sozinha e, se a rede oscilar, reconecta sozinha.",
            "Protegido por senha (SRP, a senha nunca trafega) e criptografado de ponta a ponta (AES-256-GCM). Bloqueia depois de 5 senhas erradas.",
            "No celular: modo touchpad ou toque direto, pinça para zoom, teclado com acentos, Ctrl/Alt/Win/F1–F12 e economia de dados automática no 4G/5G.",
            "PC: \"Iniciar com o Windows\" para deixar o PC sempre pronto para ser acessado; aviso e botão para encerrar quando alguém está acessando.",
        ),
    ),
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
