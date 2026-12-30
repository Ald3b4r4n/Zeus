# Changelog

## 2.7.0 — 2026-12-30

- PC: novo "Enviar com Zeus" no botão direito do Explorador de Arquivos. Selecione arquivos e pastas, clique e escolha o aparelho. Funciona com o Zeus aberto ou fechado.
- PC: no Windows 11, autorize uma vez na faixa amarela do Zeus (pede administrador) para o item aparecer direto no menu. Sem isso, ele fica em "Mostrar mais opções". No Windows 10 já aparece no menu.
- PC: o item pode ser desligado em Configurações.
- PC: corrigido o "Acesso antes do login", que não ligava pelo app quando o nome da conta do Windows tem espaço.

## 2.6.0 — 2026-12-30

- Acesso antes do login: com a nova opção ligada em Acesso remoto, o PC aceita acesso assim que liga, antes de alguém entrar no Windows. Você vê a tela de login pelo Zeus, digita a senha ou o PIN e entra.
- Acesso remoto: a tela de bloqueio e as janelas de permissão de administrador (UAC) também aparecem e aceitam toque e teclado. O Zeus passa para elas e volta sozinho.
- Acesso remoto: o PC continua acessível com o Zeus fechado e depois de sair da conta do Windows.
- A opção vem desligada e pede permissão de administrador na tela do PC, uma vez. Com o Tailscale instalado, o Zeus o deixa ativo antes do login, para funcionar também fora de casa.
- Acesso remoto: quem foi desconectado em "Encerrar acesso" no PC não volta mais sozinho.

## 2.5.0 — 2026-12-19

- Acesso remoto: novo 🎮 Gamepad. O celular deita sozinho e vira um controle de Xbox por cima da tela do PC, com todos os botões, gatilhos e analógicos. Os jogos do PC veem um controle de Xbox 360 de verdade.
- Acesso remoto: se a conexão cair ou você sair do app, o PC solta todos os comandos do gamepad e desconecta o controle.
- Acesso remoto: painel do Mouse mais compacto, sem botão cortado. Ele não abre mais junto com as duas linhas de teclas, e a tela do PC aparece bem maior.
- PC: em Acesso remoto, o Zeus mostra se o gamepad está pronto. Ele usa o ViGEmBus, gratuito, instalado à parte.

## 2.4.0 — 2026-12-15

- Acesso remoto: novo botão 🎤 Microfone. Você fala no celular e os programas do PC ouvem como se fosse o microfone dele (gravar áudio, ditado por voz, reuniões).
- Acesso remoto: ao ligar, o Zeus troca o microfone padrão do Windows pelo virtual e devolve o seu ao desligar ou sair.
- PC: em Acesso remoto, o Zeus mostra se o microfone virtual está pronto. Ele usa o VB-CABLE, gratuito, instalado à parte.

## 2.3.0 — 2026-12-15

- Acesso remoto: o ponteiro do mouse agora vai direto para onde você toca e anda junto do dedo. Este é o novo modo padrão; não é preciso mais buscar o ponteiro pela tela.
- Acesso remoto: dois toques rápidos no mesmo lugar viram clique duplo com mais precisão. Para arrastar algo, toque e, logo em seguida, toque de novo e arraste.
- Acesso remoto: o modo touchpad continua disponível. O botão 👆 Dedo / ↔ Touchpad, na barra de cima, troca entre os dois com um toque.

## 2.2.2 — 2026-12-14

- Acesso remoto: ao trocar para outro app e voltar, o mouse, o teclado e os painéis voltam a funcionar sem precisar fechar o Zeus. O zoom, o painel aberto e a pasta dos Arquivos continuam como estavam.
- Acesso remoto: os arquivos enviados com "Enviar do celular para esta pasta" vão mesmo para a pasta aberta (podiam cair na pasta de recebidos).

## 2.2.1 — 2026-12-14

- Acesso remoto: no modo toque direto, o cursor aparece na hora e exatamente no ponto onde o dedo tocou, sem esperar a rede e sem voltar para a posição antiga.
- Acesso remoto: no modo toque direto, tocar nas faixas pretas em volta da tela do PC não clica mais na borda dela.
- Nova tela Sobre, no padrão do Nephalem, Vortex e Zipt, no celular e no PC.

## 2.2.0 — 2026-12-14

- Acesso remoto: a barra de cima não fica mais cortada pela câmera e pelos cantos da tela; em telas estreitas os botões rolam para o lado.
- Acesso remoto: novo 📷 Print, que salva a tela do PC na Galeria do celular (Imagens/Zeus).
- Acesso remoto: novo 📋 Texto, para copiar o texto selecionado no PC para o celular e colar o texto copiado no celular em qualquer campo do PC.

## 2.1.1 — 2026-12-09

- Acesso remoto: se a resolução do PC mudar ou um monitor for ligado ou desligado durante o acesso, a imagem se ajusta sozinha (antes ficava cortada ou distorcida).
- Acesso remoto: correção rara na lista de quem está acessando quando dois aparelhos entram ao mesmo tempo.
- Transferências: se quem envia cancelar no mesmo instante em que a conexão cai, quem recebe agora cancela e apaga os pedaços, em vez de ficar pausado esperando.
- Textos da tela Sobre atualizados para o acesso remoto e o Tailscale.
- Repositório: removido um registro de travamento da JVM publicado por engano; novos ficam fora do Git.
- Nova lista de pendências em [TODO.md](TODO.md).

## 2.1.0 — 2026-12-09

- Acesso remoto: **gerenciador de arquivos do PC** no celular (📁 **Arquivos** na barra de cima).
  - Começa nas pastas do usuário (Área de Trabalho, Downloads, Documentos, Imagens, Vídeos, Músicas) e nas unidades (C:, D:…).
  - Toque numa pasta para entrar; ↑ **Acima** ou o Voltar do celular sobe uma pasta.
  - Toque num arquivo: **Baixar no celular** ou **Abrir no PC**. Segure para selecionar vários (arquivos e pastas inteiras) e baixar de uma vez.
  - **Enviar do celular para esta pasta**: os arquivos escolhidos vão direto para a pasta aberta no PC.
  - Os downloads usam a transferência normal do Zeus (rápida e com retomada) e entram no celular sem pedir confirmação enquanto o acesso estiver aberto.
- Windows: menu **Energia** na janela de acesso a outro PC (bloquear, reiniciar, desligar, sair da conta), com confirmação.
- Núcleo: o destino dos arquivos recebidos pode depender de quem envia (usado pela pasta escolhida no acesso remoto).

## 2.0.3 — 2026-12-09

- Acesso remoto (Android): o **Voltar do celular volta no PC** (Alt+←: pasta ou página anterior) em vez de fechar o acesso. Se um painel estiver aberto, ele fecha primeiro. Para sair, **✕ Sair**.
- **Barra de cima nova**: ✕ Sair, ← Voltar, ⌨ Teclado, 🖱 Mouse, ⚡ Atalhos, ⤢ Ajustar (com zoom) e ⋮ Mais.
- **Painel Mouse**: botões **Esquerdo**, **Meio** e **Direito** que ficam apertados enquanto o dedo está neles (segure Esquerdo e arraste na tela para arrastar), rolagem ▲▼, clique duplo e **“próximo toque = botão direito”**.
- **Painel Atalhos**, por categoria: navegar (voltar, avançar, pasta acima, atualizar, renomear, propriedades, nova pasta), editar, janelas (Alt+Tab, visão de tarefas, maximizar, minimizar, encaixar, mover para outro monitor), navegador (abas, tela cheia, zoom), sistema (Iniciar, pesquisar, Executar, Explorador, Configurações, Gerenciador de Tarefas, recorte de tela, histórico de cópias, emojis) e mídia (tocar/pausar, faixas, volume).
- **Energia**: bloquear, reiniciar, desligar ou sair da conta do PC, sempre com confirmação. Precisa do Zeus 2.0.3 também no PC.
- **Digitar ou ditar um texto** no celular (inclusive pelo microfone do teclado) e mandar de uma vez, com Enter opcional.
- Opção em Mais: **botões de volume do celular controlam o volume do PC**.

## 2.0.2 — 2026-12-09

- Acesso remoto (Android): a **pinça dá zoom no ponto dos dedos**, e mover os dois dedos durante a pinça arrasta a imagem. Com zoom, a imagem pode encostar nas bordas em vez de ficar sempre centralizada.
- Dois dedos agora decidem no começo do gesto entre **zoom** e **rolagem**, sem misturar os dois. A rolagem tem **inércia**.
- Cursor maior, com contorno (aparece em qualquer fundo), e cursor de texto. Vibração ao segurar (botão direito) e ao começar a arrastar.
- **Barra de teclas nova**, em duas linhas: Ctrl/Alt/Shift/Win (um toque vale para a próxima tecla; dois toques prendem até tocar de novo), Esc, Tab, Enter, ⌫, Del, setas, Home/End, PgUp/PgDn, Ins, PrtSc, F1–F12; e atalhos prontos: copiar, colar, recortar, desfazer, refazer, selecionar tudo, salvar, localizar, **Alt+Tab** (Alt fica preso: toque Tab para passar de janela), fechar janela, área de trabalho, Explorador, Executar, recorte de tela, Gerenciador de Tarefas, abas, zoom e volume. A barra aparece junto com o teclado.
- **Imagem mais fluida com atraso de rede** (Tailscale pelo relay, 4G/5G): o PC mede o tempo de ida e volta e a banda e deixa até 6 quadros a caminho quando a rede aguenta (antes eram sempre 2); quando a fila cresce, baixa a qualidade do JPEG sozinho e sobe de novo depois.
- Qualidade automática: nos dados móveis, imagem de 1600 px a 24 quadros/s (antes 1280 px a 12); reavalia ao trocar entre Wi-Fi e dados móveis. Botão **Ajustar** volta o zoom ao normal.

## 2.0.1 — 2026-12-09

- Android: corrigido o fechamento do app ao abrir o acesso remoto, assim que a tela do PC aparecia. O envio de toques, teclas e confirmações agora sai por uma thread própria (o Android não deixa usar a rede na thread da tela).

## 2.0.0 — 2026-12-09

- **Acesso remoto**: veja e controle o PC pelo celular ou por outro PC. Mouse, teclado (com acentos), rolagem, vários monitores, área de transferência compartilhada e envio de arquivos durante a sessão.
- **De qualquer rede** (inclusive 4G/5G) com o [Tailscale](https://tailscale.com): o PC lê a lista de aparelhos do Tailscale e os sonda, então o celular e o PC se encontram sozinhos mesmo fora de casa. Na rede local, o endereço local tem preferência.
- **Sem limite de tempo de sessão**. Se a rede cair, o visualizador reconecta sozinho.
- **Segurança**: senha de acesso com SRP-6a (a senha não trafega e o PC guarda só um verificador), canal cifrado com AES-256-GCM, bloqueio de 5 minutos depois de 5 senhas erradas, registro dos últimos acessos e faixa vermelha com **Encerrar acesso** enquanto alguém acessa o PC.
- **Imagem**: só os blocos que mudaram são enviados (JPEG), com controle de fluxo para não acumular atraso em rede lenta e reenvio nítido quando a tela para. Economia de dados automática nos dados móveis.
- **Android**: modo touchpad (padrão) ou toque direto, pinça para zoom, teclado virtual, barra de teclas especiais (Ctrl, Alt, Shift, Win, Esc, Tab, setas, F1–F12), colar o texto copiado no celular, Gerenciador de Tarefas e Menu Iniciar.
- **Windows**: janela de acesso a outro PC com tela cheia, escolha de monitor e de qualidade; opção **Iniciar com o Windows** (abre minimizado na bandeja).
- Limites conhecidos: a tela de bloqueio do Windows, as janelas de UAC e programas abertos como administrador não podem ser controlados (exigiria instalar o Zeus como serviço do sistema). Ver e controlar o **celular** a partir do PC fica para uma próxima versão.

## 1.4.0 — 2026-12-09

- Windows: atualização pelo próprio app. Ao abrir (e a cada 6 horas) o Zeus procura versão nova no GitHub e mostra um aviso; em **Atualizar** ele baixa o MSI, confere o SHA-256 publicado em `SHA256SUMS.txt`, fecha, instala por cima na mesma pasta e abre de novo.
- Windows: transferências em andamento são pausadas antes de atualizar e continuam sozinhas depois.
- Windows: nova tela **Sobre** (ⓘ), com versão, novidades, contato do desenvolvedor e privacidade.
- O histórico de versões do Sobre agora é o mesmo no PC e no Android.

## 1.3.0 — 2026-12-09

- Android: botão **Galeria (fotos e vídeos)** ao enviar, usando o seletor de fotos do sistema, com álbuns e câmera. Não precisa mais navegar pela raiz do armazenamento para achar fotos.
- Android: escolha a **pasta de recebidos** (Configurações → Pasta de recebidos, ou **Alterar** no próprio pedido). Sem escolha, continua em Download/Zeus. Pausar e continuar funcionam também na pasta escolhida.
- Windows: **Alterar** a pasta de recebidos direto no pedido de recebimento (antes só nas configurações).

## 1.2.0 — 2026-12-09

- Pausar e continuar transferências, no PC e no Android, dos dois lados (⏸ e ▶ no cartão da transferência).
- Continua de onde parou: só os pedaços que faltam são enviados de novo, mesmo depois de fechar o app ou reiniciar o PC (até 7 dias).
- Queda de rede ou do outro aparelho não perde mais a transferência: ela pausa e o Zeus tenta de novo sozinho até o outro lado voltar.
- Atualizar o Zeus no meio de uma transferência: ela pausa antes de instalar e continua sozinha depois (Android); fechar o Zeus no PC também só pausa.
- Protocolo v2, compatível com o Zeus 1.x (sem retomada nesse caso).
- Linha de comando: opção `--id` para manter a mesma identidade entre execuções.
- Windows: números com vírgula ("1,5 GB") também no Zeus instalado.

## 1.1.0 — 2026-12-09

- Android: atualização pelo próprio app. Em Sobre → Baixar e instalar: o Zeus baixa o APK da release no GitHub (download pelo Android, continua fora do app), confere SHA-256, pacote, versão e assinatura e abre o instalador.
- Android: ao abrir, o Zeus verifica se há versão nova e avisa na tela inicial.
- Android: nova tela Sobre (versão, atualização, novidades, desenvolvedor, privacidade).
- Windows: "Arquivos ou pastas" aceita pastas inteiras (com subpastas) junto com arquivos; o seletor lembra a última pasta usada.
## 1.0.2 — 2026-12-09

- Windows: abrir o Zeus de novo (atalho, Menu Iniciar) traz para frente a janela que já está aberta, mesmo minimizada ou na bandeja, em vez de mostrar "Não foi possível abrir a porta 52525".
## 1.0.1 — 2026-12-09

- Novo ícone do app (Android e Windows) e logo no cabeçalho; destaque azul combinando com o ícone.
- Ícone adaptativo do Android cabe inteiro na máscara redonda (HyperOS/MIUI).
- Números sempre no padrão brasileiro: "1,0 GB", "78,2 MB/s" (antes saía "1.0 GB" no Windows).
- Plurais corretos ("1 arquivo", "3 arquivos") no lugar de "arquivo(s)" e "item(ns)".
- Nome do programa sem acentos quebrados no aviso do Firewall do Windows.
- Linha de comando com acentos corretos no terminal.
## 1.0.0 — 2026-12-08

Primeira versão.

- Transferência PC ↔ Android pela rede local, nos dois sentidos, sem limite de tamanho.
- Várias conexões TCP em paralelo com envio zero-copy e gravação posicional.
- Descoberta automática por broadcast UDP e opção de adicionar pelo IP.
- Pedido de confirmação no destino, com opção de confiar sempre no aparelho.
- Envio de pastas preservando subpastas; “Compartilhar → Zeus” no Android.
- Desktop: bandeja do sistema, arrastar e soltar, liberação do Firewall do Windows, instalador MSI/EXE.
- Android: serviço em primeiro plano, notificações para aceitar/recusar, arquivos em Download/Zeus.
- CLI (`zeus send` / `zeus receive`).

