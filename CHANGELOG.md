# Changelog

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

