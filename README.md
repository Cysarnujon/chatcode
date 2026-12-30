# ChatCode

App Android de chat com agentes de IA. Funciona de graça, sem chave, com provedores gratuitos, e aceita qualquer serviço compatível com a API da OpenAI.

## O que tem

- **Tela inicial:** provedor e modelo no topo, campo de mensagem com anexo de imagem e microfone, e embaixo os seletores de modelo e de agente e o Cérebro.
- **Provedores (menu lateral):** adicionar, editar e excluir provedores (nome, URL base, chave opcional e modelos), com busca automática dos modelos e teste de conexão. Os modelos aparecem no seletor da tela inicial.
- **Agentes:** Principal, Código, Pesquisa, Escrita, Estudos e Análise, cada um com instruções e ferramentas próprias. Dá para criar agentes. O Principal passa partes da tarefa para os outros e mostra o plano com os passos.
- **Ferramentas:** busca na internet, abrir página, calculadora, data e hora e memória. Cada uma pode ficar desligada, perguntar antes ou liberada.
- **Cérebro:** instruções para todas as conversas e memória com o que os agentes devem lembrar.
- **Voz:** ditado pelo microfone e chamada de voz (ouve, responde e fala).
- **Atualização:** o app procura a versão nova em Releases e instala por cima.

## Como é feito

Kotlin e Jetpack Compose. O GitHub Actions compila o APK, roda os testes do núcleo (inclusive conversas de verdade com o Kilo) e os testes de tela num emulador, e só então publica a versão em Releases.

As chaves de API ficam criptografadas no aparelho. O arquivo `app/chatcode-ci.keystore` só assina o APK, para que cada versão instale por cima da anterior.
