# Changelog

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

