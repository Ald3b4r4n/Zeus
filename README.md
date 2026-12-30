<p align="center">
  <img src="art/zeus.png" width="128" alt="Ícone do Zeus">
</p>

<h1 align="center">Zeus</h1>

<p align="center">
  <b>Arquivos entre o celular Android e o PC na velocidade máxima da sua rede, e acesso remoto para ver e controlar o PC pelo celular.</b><br>
  Sem nuvem, sem conta, sem limite de tamanho e sem limite de tempo.
</p>

<p align="center">
  <a href="https://github.com/Ald3b4r4n/Zeus/releases/latest"><img alt="Release" src="https://img.shields.io/github/v/release/Ald3b4r4n/Zeus?label=download&color=ffc531"></a>
  <img alt="Android 10+" src="https://img.shields.io/badge/Android-10%2B-3ddc84">
  <img alt="Windows 10/11" src="https://img.shields.io/badge/Windows-10%2F11-0078d4">
  <img alt="Licença MIT" src="https://img.shields.io/badge/licen%C3%A7a-MIT-7c8cff">
</p>

---

## O que é

O Zeus faz duas coisas: **transfere arquivos** e pastas entre o celular e o PC, nos dois sentidos, e dá **acesso remoto** ao PC pelo celular (ou por outro PC), de casa ou de qualquer lugar.

### Transferência de arquivos

Pela rede local, os dois só precisam estar no **mesmo roteador**: o PC pode estar no **cabo de rede** e o celular no **Wi-Fi**, sem problema nenhum.

- ⚡ **Rápido de verdade**: várias conexões TCP em paralelo, cópia *zero-copy* (`sendfile`/`TransmitFile`) no envio e buffers grandes. O limite passa a ser o seu Wi-Fi, não o app.
- ♾️ **Sem limite de tamanho**: arquivos de 100 GB ou pastas com milhares de arquivos. Nada é carregado na memória.
- 🔁 **Nos dois sentidos**: PC → celular e celular → PC, com pastas e subpastas preservadas.
- 🔎 **Encontra sozinho**: o PC aparece no celular (e vice-versa) automaticamente. Se a rede bloquear isso, dá para adicionar pelo IP.
- ✅ **Você aprova**: todo envio pede confirmação do outro lado. Dá para marcar um aparelho como confiável.
- 📤 **Integra com o Android e o Windows**: “Compartilhar → Zeus” na Galeria e em outros apps do celular; **“Enviar com Zeus”** no botão direito dos arquivos do PC.
- ⏸️ **Pausa e retoma**: continua de onde parou, mesmo se o Wi-Fi cair, o app fechar ou o PC reiniciar.
- 🧹 **Sem lixo**: se a transferência falhar ou for cancelada, os arquivos incompletos são apagados.
- 🔄 **Atualiza pelo próprio app**, no PC e no Android, conferindo a integridade do arquivo baixado.

### Acesso remoto

Como TeamViewer e AnyDesk, mas **sem conta**, **sem limite de tempo** e de **qualquer rede** (4G/5G inclusive) com o Tailscale gratuito. Protegido por senha e criptografado.

- 👆 **Ponteiro no dedo**: o mouse vai para onde você toca e acompanha o dedo. Para alvos pequenos, um toque troca para o modo touchpad.
- 🎤 **Microfone do celular no PC**: fale no celular e os programas do PC ouvem como se fosse o microfone dele. Bom para ditar para assistentes de IA, gravar áudios e entrar em reuniões.
- 🎮 **Gamepad**: o celular vira um controle de Xbox para os jogos do PC, com a tela do jogo atrás dos botões. Bom para testar um jogo em desenvolvimento longe do PC.
- ⌨️ **Teclado completo**: acentos, Ctrl/Alt/Shift/Win, F1–F12 e mais de 50 atalhos prontos, além de digitar ou ditar um texto inteiro.
- 📁 **Arquivos do PC no celular**: navegue pelas pastas, baixe, abra no PC ou envie direto para a pasta aberta.
- 📋 **Copiar e colar** texto entre o PC e o celular, e 📷 **print** da tela do PC salvo na Galeria.
- ⚡ **Energia**: bloquear, reiniciar, desligar ou sair da conta do PC.
- 🔑 **Desde que o PC liga**: veja a tela de login do Windows, digite a senha ou o PIN pelo Zeus e entre. Vale também para a tela de bloqueio.
- 📶 **Adapta-se à rede**: baixa a qualidade sozinho quando a conexão aperta, com opção de economia de dados.

O que mudou em cada versão está no [CHANGELOG](CHANGELOG.md).

## Download

Baixe a versão mais recente em **[Releases](https://github.com/Ald3b4r4n/Zeus/releases/latest)**:

| Plataforma | Arquivo | Observação |
|---|---|---|
| Windows 10/11 (64 bits) | `Zeus-x.y.z-windows-x64.msi` ou `Zeus-x.y.z-windows-x64-setup.exe` | Instalador. Não precisa de Java (já vem embutido). |
| Android 10 ou superior | `Zeus-x.y.z-android.apk` | Permita “instalar apps desconhecidos” para o navegador/gerenciador de arquivos. |

## Como usar

### 1. No PC
1. Instale e abra o Zeus. Ele fica na **bandeja do sistema** (perto do relógio) e continua recebendo mesmo com a janela fechada. Para sair de vez, clique com o botão direito no ícone da bandeja → **Sair**.
2. Na primeira vez, o Windows pode perguntar se o Zeus pode usar a rede: marque **Redes privadas** (e **públicas**, se a sua rede de casa estiver como pública) e clique em **Permitir**.
   Se o celular não achar o PC, use o botão **Liberar** na faixa amarela (ou em ⚙️ Configurações → *Liberar Zeus no Firewall do Windows*). Ele cria as regras do firewall pedindo permissão de administrador.

### 2. No celular
1. Instale o APK e abra o Zeus. Permita as **notificações** (é por elas que você aceita arquivos com o app em segundo plano). No Android 17 ou superior, permita também o **acesso à rede local**.
2. O Zeus fica ativo com uma notificação fixa “Zeus pronto para receber”. Para desligar, toque em **Parar Zeus** na notificação.

### 3. Enviando
- **PC → celular**: escolha o celular na lista da esquerda e **arraste arquivos ou pastas para a janela** (ou use **Arquivos ou pastas**, que aceita arquivos e pastas inteiras juntos, com Ctrl/Shift para vários; ou **Escolher pasta**). Aceite no celular. Os arquivos vão para **`Download/Zeus`**, ou para a pasta que você escolher (**Alterar** no pedido ou em Configurações → Pasta de recebidos).
- **Direto do Explorador**: selecione arquivos ou pastas, clique com o botão direito → **Enviar com Zeus** e escolha o aparelho. No Windows 11, o item fica em **Mostrar mais opções** até você clicar em **Autorizar** na faixa amarela do Zeus (pede administrador uma vez).
- **Celular → PC**: toque no PC na lista → **Galeria** (fotos e vídeos, pelo seletor de fotos do Android), **Arquivos** ou **Pasta**. Ou, em qualquer app, **Compartilhar → Zeus**. Aceite no PC. Os arquivos vão para **`Downloads\Zeus`** (dá para mudar em **Alterar**, no próprio pedido, ou nas configurações).

### 4. Pausar e continuar
No cartão da transferência, **⏸ pausa** e **▶ continua**, dos dois lados (quem envia ou quem recebe). Ao continuar, só os pedaços de 16 MB que ainda faltam são enviados de novo.
- **Caiu o Wi-Fi, fechou o app ou desligou o PC?** A transferência fica pausada e o Zeus tenta de novo sozinho (a cada poucos segundos) até o outro aparelho voltar. Funciona mesmo depois de reiniciar o app, por até 7 dias.
- **Saiu atualização no meio de uma transferência?** Pode atualizar: o Zeus pausa antes de abrir o instalador e, depois da atualização, continua de onde parou.
- Cancelar (✕) apaga a parte já recebida.

### 5. Atualizações e Sobre
**PC:** ao abrir (e a cada 6 horas), o Zeus procura versão nova no GitHub e mostra um aviso no topo. Clique em **Atualizar**: ele baixa o instalador, confere o SHA-256 publicado na release, pausa as transferências em andamento, fecha, instala por cima na mesma pasta e abre de novo; as transferências continuam de onde pararam. A tela **Sobre** (ⓘ) mostra a versão, as novidades e o contato do desenvolvedor.

**Android:** ao abrir, o app procura versão nova no GitHub e avisa no topo da tela. Toque em **ⓘ → Baixar e instalar**: o Android baixa o APK (com progresso na notificação, mesmo fora do app), o Zeus confere o SHA-256 publicado na release, o pacote, a versão e a assinatura, e abre o instalador. Na primeira vez o Android pede para permitir que o Zeus instale apps. A tela **Sobre** também mostra a versão, as novidades e o contato do desenvolvedor.

### 6. Acesso remoto (controlar o PC de longe)

O Zeus mostra a tela do PC no celular (ou em outro PC) e deixa você usar mouse e teclado, como o TeamViewer e o AnyDesk, mas sem conta, sem servidor de terceiros e **sem derrubar a conexão** depois de alguns minutos.

**No PC que vai ser acessado**
1. Clique em **Acesso remoto** (no topo da janela), crie uma **senha** (mínimo 8 caracteres) e deixe **Permitir acesso a este PC** ligado.
2. Ligue **Iniciar o Zeus com o Windows**, para o PC estar sempre pronto (o Zeus abre minimizado na bandeja).
3. Para acessar também **antes de alguém entrar no Windows**, ligue **Acesso antes do login** (veja abaixo).
4. Deixe o PC ligado. Enquanto alguém acessa, aparece uma faixa vermelha com **Encerrar acesso**, e a bandeja avisa quem entrou.

**No celular (ou no outro PC)**
1. Na lista de aparelhos, toque em **Acessar** ao lado do PC (no Windows, é o ícone de tela ao lado do nome).
2. Digite a senha na primeira vez. Depois o aparelho lembra (até a senha do PC ser trocada).

**Gestos no celular**

| Gesto | O que faz |
|---|---|
| Tocar | O ponteiro vai para o ponto exato do dedo e clica |
| Arrastar um dedo | O ponteiro anda junto do dedo, sem apertar nada |
| Dois toques rápidos | Clique duplo |
| Tocar e, logo em seguida, tocar de novo e arrastar | Arrastar segurando o botão esquerdo (mover arquivo, selecionar texto) |
| Segurar, ou dois dedos tocando | Botão direito (três dedos = botão do meio) |
| Dois dedos arrastando | Rolar, com inércia (com zoom, move a imagem) |
| Pinça | Zoom no ponto dos dedos |

O botão 👆 **Dedo** / ↔ **Touchpad**, na barra de cima, troca entre **Ponteiro no dedo** (padrão, a tabela acima) e **Touchpad** (o dedo empurra o ponteiro a partir de onde ele está, bom para alvos pequenos). Em **Mais** há ainda **Arrastar ao tocar**, em que arrastar um dedo já segura o botão esquerdo.

**Barra de cima**: ✕ **Sair**, ← **Voltar** (pasta ou página anterior no PC; o botão/gesto Voltar do próprio celular faz o mesmo), ⌨ **Teclado**, 🎤 **Microfone**, 👆 **Dedo** / ↔ **Touchpad**, 🖱 **Mouse**, 🎮 **Gamepad**, ⚡ **Atalhos**, 📋 **Texto**, 📷 **Print**, 📁 **Arquivos**, ⤢ **Ajustar** (volta o zoom ao normal) e ⋮ **Mais**. Em telas estreitas os botões rolam para o lado.
- 🎤 **Microfone**: o PC passa a ouvir o celular (veja abaixo).
- 🎮 **Gamepad**: controle de Xbox na tela (veja abaixo).
- **Mouse**: botões Esquerdo, Meio e Direito que ficam apertados enquanto o dedo está neles (segure Esquerdo e arraste na tela para arrastar), rolagem ▲▼, clique duplo, **Tocar = direito** (o próximo toque na tela vale como botão direito) e **Modo** (o que o dedo faz na tela).
- **Atalhos**: mais de 50 atalhos por categoria (pastas, edição, janelas, navegador, sistema, mídia) e **Energia**: bloquear, reiniciar, desligar ou sair da conta do PC, com confirmação. Também tem **Digitar texto**: escreva ou dite no celular e mande de uma vez.
- 📁 **Arquivos**: o gerenciador de arquivos do PC. Navegue pelas pastas (Área de Trabalho, Downloads, Documentos… e as unidades), toque num arquivo para **baixar no celular** ou **abrir no PC**, segure para selecionar vários (pastas inteiras também) e use **Enviar do celular para esta pasta** para mandar arquivos direto para a pasta aberta. O Voltar do celular sobe uma pasta. Os downloads usam a transferência do Zeus (rápida e com retomada) e entram sem pedir confirmação enquanto o acesso estiver aberto.
- 📋 **Texto**: **Copiar o selecionado no PC** leva o texto para a área de transferência do celular; **Colar no PC** põe o texto copiado no celular onde estiver o cursor no PC (clique antes no campo). Se o programa não aceitar colar, use **Digitar no PC**.
- 📷 **Print**: salva a tela do PC como imagem na Galeria do celular (Imagens/Zeus). Nada fica salvo no PC. A imagem sai no tamanho da qualidade em uso.
- **Mais**: modo do toque, enviar arquivos, monitor, qualidade e “volume do celular controla o PC”.

Em **Teclado** abre o teclado do celular (acentos saem certos) junto com a **barra de teclas**:
- Linha de cima: **Ctrl, Alt, Shift, Win** (um toque vale para a próxima tecla, para fazer Ctrl+C, Win+R…; dois toques prendem a tecla até você tocar de novo), Esc, Tab, Enter, ⌫, Del, setas, Home/End, PgUp/PgDn, Ins, PrtSc, F1–F12.
- Linha de baixo: atalhos prontos (copiar, colar, recortar, desfazer, refazer, selecionar tudo, salvar, localizar, **Alt+Tab**, fechar janela, área de trabalho, Explorador, Executar, recorte de tela, Gerenciador de Tarefas, abas, zoom e volume). No Alt+Tab o Alt fica preso: toque **Tab** para passar de janela e **Alt** para escolher.

O que você copia no PC vai para a área de transferência do celular, e vice-versa. Ctrl+Alt+Del não pode ser enviado por nenhum app (o Windows reserva essa combinação); use o Gerenciador de Tarefas.

Ao trocar de app e voltar, o Zeus reconecta sozinho e mantém o zoom, o painel e a pasta abertos.

**Entrar no Windows pelo Zeus: 🔑 Acesso antes do login**

Com esta opção, o PC aceita acesso assim que liga, como no AnyDesk. No celular, toque em **Acessar**, toque na tela de login para o campo aparecer, abra o ⌨ **Teclado**, digite a senha ou o PIN do Windows e toque em **Enter**.

1. **No PC**, em **Acesso remoto**, crie a senha, deixe **Permitir acesso a este PC** ligado e ligue **Acesso antes do login**.
2. Confirme a permissão de administrador. Ela aparece só na tela do próprio PC. Quando estiver pronto, o Zeus mostra **Pronto para atender antes do login**.

Vale também para a tela de bloqueio, para as janelas de permissão de administrador (**UAC**), depois de sair da conta e com o Zeus fechado. Quando uma dessas telas aparece, a imagem pisca por um instante enquanto o serviço assume.
- Antes do login funcionam a imagem, o mouse e o teclado. Arquivos, texto copiado, microfone e gamepad voltam quando a conta estiver aberta.
- Trocou a senha de acesso remoto? Toque em **Atualizar** na mesma opção: antes disso, o acesso antes do login fica recusado.
- **Fora de casa**: se o Tailscale estiver instalado, o Zeus liga nele o modo *unattended*, para a VPN funcionar antes do login.
- Não alcança o PC suspenso ou desligado, nem o PIN que o BitLocker pede antes de o Windows abrir.
- A opção instala um serviço do Windows em `C:\Program Files\ZeusService`. **Desligue-a antes de desinstalar o Zeus**, para remover o serviço junto.

**Falar pelo celular: 🎤 Microfone**

A sua voz sai do celular e entra no PC como um microfone. O Zeus só transporta o som: quem transcreve ou grava é o programa aberto no PC.

1. **Uma vez, no PC**: instale o [VB-CABLE](https://vb-audio.com/Cable/), microfone virtual gratuito da VB-Audio (aceita doação), e reinicie o PC. O Windows só mostra um microfone aos programas se houver um driver, e é isso que o VB-CABLE faz. Em **Acesso remoto**, o Zeus do PC mostra quando está pronto. O instalador do VB-CABLE pode trocar o alto-falante e o microfone padrão do Windows: confira em *Configurações → Sistema → Som*.
2. No acesso remoto, toque em 🎤 **Microfone** e permita o uso do microfone no celular. Espere aparecer **O PC está ouvindo**.
3. Clique em gravar no programa do PC e fale. A barrinha mostra o volume da sua voz.
4. Toque em 🎤 de novo para desligar.

Enquanto está ligado, o Zeus deixa o microfone virtual (**CABLE Output**) como padrão do Windows e, ao desligar ou sair do acesso, devolve o que você usava. Se o programa tiver um microfone fixo nas configurações dele, escolha **CABLE Output** lá. Sair do Zeus desliga o microfone: ele nunca fica aberto em segundo plano.

**Jogar pelo celular: 🎮 Gamepad**

1. **Uma vez, no PC**: instale o [ViGEmBus](https://github.com/nefarius/ViGEmBus/releases/latest), driver gratuito e de código aberto que cria o controle virtual. O Windows pede permissão numa tela que não aparece no acesso remoto, então faça isso no próprio PC. O projeto foi encerrado em 2023 e não recebe mais atualizações. Em **Acesso remoto**, o Zeus do PC mostra quando está pronto.
2. No acesso remoto, toque em 🎮 **Gamepad**. O celular deita sozinho e os botões aparecem por cima da imagem.
3. Para sair, toque em **✕ Sair** ou use o Voltar do celular duas vezes.

Os jogos veem um controle de Xbox 360 com fio (XInput), com a mesma disposição: A, B, X, Y, direcional, LB/RB, LT/RT, L3/R3, View, Menu e Home.
- **Analógicos**: encoste em qualquer ponto do círculo e arraste. O centro é onde o dedo encostou.
- **Gatilhos**: encostar aperta até o fundo; arraste o dedo para baixo para aliviar.
- **A/B/X/Y**: deslize o polegar de um para o outro sem levantar; entre dois botões, aperta os dois.

O controle fica conectado enquanto o gamepad está aberto. Se a rede travar, o PC solta os comandos em até 2 segundos. A imagem tem o atraso da rede: serve bem para testar, não para jogos que exigem reflexo.

**Fora de casa (4G/5G ou outra rede): Tailscale**

O Zeus funciona na rede local. Para acessar de qualquer lugar, use o **[Tailscale](https://tailscale.com/download)**, uma VPN privada gratuita para uso pessoal que liga os seus aparelhos diretamente, com criptografia, mesmo atrás do CGNAT da operadora:
1. Instale o Tailscale **no PC** e **no celular** e entre com a **mesma conta** nos dois. No celular, deixe a VPN do Tailscale ligada.
2. Pronto. O Zeus do PC lê a lista de aparelhos do Tailscale e os chama, então o PC aparece no celular com “via Tailscale” mesmo fora de casa. Se não aparecer, use **Adicionar pelo IP** com o IP `100.x.y.z` do PC, que aparece no app do Tailscale e em **Acesso remoto** no Zeus do PC.
3. No Android, para a VPN não cair: *Configurações → Apps → Tailscale → Economia de bateria → Sem restrições*.

Nos dados móveis a qualidade automática usa imagem um pouco menor (1600 px, até 24 quadros/s); com a tela parada quase nada é enviado. O PC mede o atraso e a banda da conexão e, se a rede congestionar, baixa a qualidade sozinho até ela desafogar. Para gastar bem menos dados, use **Mais → Economia de dados**.

**Conexão direta**: se o app do Tailscale mostrar a conexão “relay” (passando pelo servidor deles), a imagem funciona, mas com mais atraso. Ligar o **UPnP** no roteador de casa costuma permitir a conexão direta com o celular no 4G/5G.

**Limites**: programas abertos **como administrador** aparecem na imagem, mas não recebem o mouse e o teclado. A **tela de bloqueio** e as janelas de **UAC** (“Deseja permitir que este app faça alterações?”) só aparecem com o **Acesso antes do login** ligado. Acessar o **celular** a partir do PC fica para uma versão futura. O que está planejado fica em [TODO.md](TODO.md).

## Velocidade: o que esperar e como tirar o máximo

O Zeus foi feito para não ser o gargalo. Nos testes de loopback do próprio projeto ele passa de 190 MB/s gravando em disco. Na prática, quem manda é o Wi-Fi do celular:

| Conexão do celular | Velocidade real típica |
|---|---|
| Wi-Fi 4 (2,4 GHz) | 3 – 10 MB/s |
| Wi-Fi 5 (5 GHz, 80 MHz) | 40 – 70 MB/s |
| Wi-Fi 6/6E (5/6 GHz, 160 MHz) | 80 – 150 MB/s |

Dicas:
- Use a rede **5 GHz ou 6 GHz** do roteador, não a de 2,4 GHz.
- Deixe o **PC no cabo**: assim o Wi-Fi fica só para o celular.
- Fique perto do roteador durante transferências grandes.
- Em ⚙️ Configurações, teste **6 a 8 conexões paralelas** em Wi-Fi 6 (o padrão é 4). Mais conexões ajudam quando o Wi-Fi perde pacotes.
- Desative VPN no celular ou no PC durante a transferência.

## Problemas comuns

<details>
<summary><b>O celular não aparece no PC (ou o contrário)</b></summary>

1. Confira se os dois estão no **mesmo roteador**. Rede de convidados (*guest*) e “isolamento de AP” impedem aparelhos de se enxergarem.
2. No PC, clique em **Liberar** (firewall), como descrito acima.
3. Desligue VPNs.
4. Use **Adicionar pelo IP**: o IP do PC aparece no topo da janela do Zeus; o IP do celular aparece no topo do app. Isso funciona mesmo quando a rede bloqueia a descoberta automática.
</details>

<details>
<summary><b>“Não foi possível abrir a porta 52525”</b></summary>

Outro programa está usando a porta TCP 52525. (Abrir o Zeus de novo não causa isso: a segunda abertura só traz para frente a janela do Zeus que já está rodando na bandeja.)
</details>

<details>
<summary><b>A transferência para quando a tela do celular apaga</b></summary>

O Zeus segura o Wi-Fi e a CPU acordados durante a transferência. Algumas versões da MIUI/HyperOS fecham apps em segundo plano mesmo assim. Em *Configurações → Apps → Zeus → Economia de bateria*, escolha **Sem restrições**.
</details>

## Como funciona

```
 Celular (Wi-Fi)                         PC (cabo ou Wi-Fi)
 ┌──────────────┐   UDP 52526 broadcast  ┌──────────────┐
 │   Zeus app   │ ◀────── HELLO ───────▶ │  Zeus desktop│   descoberta
 │              │                        │              │
 │              │ ── TCP: pedido ──────▶ │  [Aceitar?]  │   controle
 │              │ ◀─ aceito, N conexões ─│              │
 │              │ ══ TCP #1 ═══════════▶ │              │
 │              │ ══ TCP #2 ═══════════▶ │  gravação    │   dados em pedaços
 │              │ ══ TCP #… ═══════════▶ │  posicional  │   de 16 MB, em paralelo
 │              │ ◀─ OK (tudo gravado) ──│              │
 └──────────────┘                        └──────────────┘
```

- **Descoberta**: cada aparelho anuncia `ZEUS|1|HELLO|id|porta|plataforma|nome` por broadcast UDP (porta 52526) em todas as sub-redes, a cada 2 s.
- **Controle** (TCP 52525): o remetente manda a lista de arquivos (caminho relativo + tamanho). O destinatário mostra o pedido; se aceito, responde com o número de conexões.
- **Dados**: os arquivos são divididos em pedaços de 16 MB distribuídos entre N conexões TCP. O envio usa `FileChannel.transferTo` (zero-copy no kernel); o recebimento grava cada pedaço direto na posição certa do arquivo (`FileChannel.write(buf, posição)`), então as conexões não esperam umas pelas outras.
- **Retomada** (protocolo v2): cada envio tem uma chave. O destinatário guarda quais pedaços já gravou (em `%APPDATA%\Zeus\resume` no PC, nos arquivos internos do app no Android) e, ao retomar, responde com essa lista; o remetente manda só o resto. Os dois lados se reconectam sozinhos: quem foi interrompido tenta de novo com espera crescente, e quem pausou pode pedir para continuar. Compatível com a versão 1.x (que não tem retomada).
- **Integridade**: cada arquivo só é finalizado (renomeado de `.zeuspart` no PC, ou liberado no MediaStore do Android) quando todos os bytes chegaram. No fim, o destinatário confirma que gravou tudo. Os caminhos recebidos são saneados (sem `..`, sem caminhos absolutos, sem nomes reservados do Windows).

Especificação detalhada do protocolo: [`core/src/main/kotlin/zeus/core/Protocol.kt`](core/src/main/kotlin/zeus/core/Protocol.kt).

- **Acesso remoto** (tipo de conexão 4 na mesma porta TCP 52525): autenticação por senha com **SRP-6a** (grupo de 2048 bits do RFC 3526, SHA-256, PBKDF2 na senha). A senha nunca trafega, o PC guarda só o verificador e quem está no meio do caminho não consegue testar senhas fora da conexão. As duas pontas se provam uma à outra e, a partir daí, tudo vai cifrado com **AES-256-GCM** (chaves derivadas por HKDF). Imagem: o PC captura a tela (GDI), compara em blocos de 64 px com o último quadro enviado e manda só os retângulos que mudaram, em JPEG; no máximo 2 quadros sem confirmação, então em rede lenta os quadros intermediários são pulados em vez de acumular atraso. Mouse e teclado entram pelo `SendInput` do Windows (texto como Unicode). Especificação: [`core/.../remote/RemoteProtocol.kt`](core/src/main/kotlin/zeus/core/remote/RemoteProtocol.kt).
- **Acesso antes do login**: o serviço `ZeusService` (SYSTEM, sessão 0) mantém um agente na sessão que está na tela do PC, o único lugar de onde se alcançam as áreas de trabalho protegidas do Windows. App e agente dividem a porta 52525: com o app aberto, é ele quem atende e só repassa ao agente (por 127.0.0.1:52528) quem chega com uma tela protegida na frente. Código: [`desktop/.../service/`](desktop/src/main/kotlin/zeus/desktop/service/LoginService.kt).

### Segurança
**Transferência de arquivos**: foi feita para a **sua rede doméstica**. Para máxima velocidade, os arquivos **não são criptografados**: qualquer pessoa na mesma rede com um sniffer conseguiria ver o conteúdo. Ninguém consegue **enviar** nada sem você aceitar (a não ser que você tenha marcado o aparelho como confiável). Evite usar em redes públicas (café, aeroporto). Pelo Tailscale, tudo já vai criptografado pela VPN.

**Acesso remoto**: é **desligado por padrão** e exige a senha criada no PC. Tudo é cifrado (AES-256-GCM), inclusive na rede local. Depois de 5 senhas erradas seguidas o PC bloqueia novas tentativas por 5 minutos e avisa na bandeja. Os últimos acessos ficam registrados em **Acesso remoto**. Quem entra com a senha também pode mandar arquivos para o PC sem confirmação, só enquanto a sessão estiver aberta.

**Acesso antes do login**: também vem desligado. O serviço roda de uma cópia em Arquivos de Programas, que só administradores alteram, e usa a mesma senha, a mesma criptografia e o mesmo bloqueio por tentativas. Quem tem a senha do Zeus vê a tela de login, mas ainda precisa da senha do Windows para entrar. Com ele ligado, quem tem a senha do Zeus também pode aceitar as janelas de administrador (UAC): use uma senha forte.

## Por que Kotlin

Uma linguagem só para os dois lados. O protocolo e o motor de transferência (`core/`) são **o mesmo código** no Android e no PC, então não existe o risco de uma ponta interpretar o protocolo diferente da outra. Kotlin é a linguagem nativa do Android e, na JVM, dá acesso direto às APIs de E/S de alto desempenho (`FileChannel.transferTo`, buffers diretos, escrita posicional). A interface usa Jetpack Compose no Android e Compose Multiplatform no Windows. O instalador do PC já embute um runtime Java enxuto (jlink), então o usuário não precisa instalar nada.

## Compilando

Requisitos: JDK 17+ e Android SDK (API 37). O Gradle Wrapper baixa o resto.

```bash
# Testes do núcleo (envia 345 MB por loopback e confere SHA-256) e do serviço do PC
./gradlew :core:test :desktop:test

# APK (debug)
./gradlew :android:assembleDebug
# APK assinado: crie keystore.properties na raiz (storeFile, storePassword, keyAlias, keyPassword)
./gradlew :android:assembleRelease

# App desktop
./gradlew :desktop:run
# Instaladores do Windows (MSI e EXE; o WiX é baixado automaticamente)
./gradlew :desktop:packageMsi :desktop:packageExe

# Item "Enviar com Zeus" do Explorador. Já vem compilado; rode só se mudar algo em desktop/winshell (Visual Studio Build Tools + Windows SDK)
pwsh desktop/winshell/build.ps1

# Linha de comando, sem interface
./gradlew :core:cli --args="receive C:/Recebidos"
./gradlew :core:cli --args="send 192.168.0.20 video.mkv pasta/ --streams 6"
# --id <nome> mantém a mesma identidade entre execuções (para "Sempre aceitar" do outro lado)
```

Para gerar os ícones a partir de uma nova arte: `python art/make_icons.py caminho/da/arte.png` (requer Pillow).

### Estrutura

```
core/      Protocolo, descoberta, motor de transferência e CLI (Kotlin/JVM, compartilhado)
core/…/remote/  Acesso remoto: SRP, canal AES-GCM, mensagens, servidor e visualizador
android/   App Android (Jetpack Compose, serviço em primeiro plano, MediaStore, tela de acesso remoto)
desktop/   App Windows/Linux (Compose Multiplatform, bandeja, arrastar e soltar, firewall)
desktop/…/remote/  Captura de tela, SendInput, microfone e controle virtuais (JNA), janela de acesso, Tailscale
desktop/…/service/ Serviço do Windows do "Acesso antes do login"
art/       Arte do ícone e script que gera ICO/PNG/ícone adaptativo
```

## Licença

[MIT](LICENSE)
