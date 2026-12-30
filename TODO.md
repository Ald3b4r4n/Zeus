# Lista de pendências

O que ficou para depois. Itens marcados com [x] já saíram numa versão.

## Acesso remoto: funções grandes (aguardando)

- [ ] **Som do PC no celular**: capturar o áudio do Windows (WASAPI loopback, código nativo), comprimir (Opus) e tocar no celular, com botão para ligar/desligar.
- [ ] **Tela do PC apagada durante o acesso** (privacidade): janela preta por cima em todos os monitores, excluída da captura (`WDA_EXCLUDEFROMCAPTURE`), e mouse/teclado locais bloqueados opcionalmente.
- [x] **Tela de login, de bloqueio e UAC**: serviço do Windows ligado em "Acesso antes do login" (2.6.0).
- [ ] **Ctrl+Alt+Del** pelo acesso remoto: `SendSAS` a partir do serviço, que exige liberar a política `SoftwareSASGeneration`. Só faz falta em PC que pede Ctrl+Alt+Del para entrar.
- [ ] **Programas abertos como administrador**: repassar mouse e teclado pelo serviço também na área de trabalho comum.
- [ ] **Controlar o celular pelo PC**: MediaProjection para a imagem e um serviço de acessibilidade para toques e gestos (exige o usuário ligar a acessibilidade no Android).
- [ ] **Chat** entre quem acessa e quem está no PC.
- [ ] **Abas / várias sessões** na janela do PC (acessar mais de um PC ao mesmo tempo).
- [ ] **Gravar a sessão** em vídeo.
- [ ] Ligar o PC à distância (Wake-on-LAN, só funciona na mesma rede ou com um aparelho sempre ligado na rede de casa).

## Acesso remoto: melhorias menores

- [ ] Gerenciador de arquivos: renomear, apagar (para a Lixeira), criar pasta e ordenar por data/tamanho.
- [ ] Gerenciador de arquivos no PC que acessa outro PC (hoje só no celular).
- [ ] Mostrar o andamento dos downloads do PC dentro da tela de acesso, sem sair dela.
- [ ] Teclado físico/Bluetooth ligado ao celular mandando teclas direto (incluindo atalhos).
- [ ] Mais de um monitor ao mesmo tempo (hoje é um por vez).
- [ ] Microfone também na janela do PC que acessa outro PC (hoje só no celular).
- [ ] Microfone: escolher entre o do celular e o do fone (o Bluetooth precisa ser pedido ao Android).
- [ ] Microfone: redução de ruído opcional, para lugares barulhentos.
- [ ] Gamepad: usar um controle físico ligado ao celular (GameSir, Xbox…) e repassar os comandos ao PC.
- [ ] Gamepad: vibração do jogo no celular.
- [ ] Gamepad: mudar o tamanho, a posição e a transparência dos botões.

## Testes que dependem do celular

- [x] Microfone do celular no PC: ditado pelo acesso remoto, em ambiente externo (2.4.0).
- [ ] Gamepad e painel do Mouse compacto: conferir no Poco X8 Pro (2.5.0).
- [ ] Microfone do celular no PC: gravar um áudio no Antigravity pelo acesso remoto (2.4.0).
- [ ] Conferir no Poco X8 Pro: barra de teclas, painel Mouse, Atalhos, Energia, Voltar (2.0.2–2.0.3).
- [ ] Conferir o gerenciador de arquivos: navegar, baixar, abrir no PC, enviar para a pasta (2.1.0).
- [ ] Conexão direta pelo Tailscale (sem o relé "sao") depois de ligar o UPnP no roteador.
