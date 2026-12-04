# Lembrei!

Aplicativo Android para pessoas com dificuldade de memória e seus cuidadores. No perfil de usuário, a pessoa consulta a rotina, responde a lembretes e registra onde guardou objetos. No perfil de administrador, o cuidador se autentica pelo Android para configurar o aplicativo. O acesso de um aparelho a outro exige pareamento e autorização na origem.

**Estágio do projeto.** Este é um protótipo interno, ainda não liberado para uso geral. Não há testes com usuários publicados. Os testes automatizados e os roteiros de emulador servem à verificação de engenharia.

## O que funciona localmente

- Agenda de compromissos com etapas de preparação e aviso de saída. Os lembretes de medicação permitem registrar uma resposta, corrigi-la e adiar o aviso conforme a rotina configurada.
- Gravação e reprodução de memórias de objetos. O modelo Vosk embarcado transcreve a fala para busca por palavras. Também é possível revisar os rótulos.
- Guias passo a passo com retomada, exercícios de memória e um treino de cuidados com Pix que usa exemplos fictícios. A narração depende de uma voz pt-BR offline instalada.
- Preferências de texto, imagens e voz. O Android controla o acesso ao microfone, às notificações e aos alarmes exatos.

O aplicativo também tem pedidos de ajuda, revogação de vínculos, troca de alterações e backups cifrados entre aparelhos autorizados. Essas operações dependem de uma conexão. O broker Node incluído é de laboratório e escuta em loopback. Quem instala o aplicativo começa sem endereço de serviço remoto configurado.

## Compilar e testar

Use JDK 21, Android SDK Platform 35 e Build Tools 35.0.0. O aplicativo requer Android 8.0 (API 26) ou superior. O broker e sua suíte usam Node.js 22 ou superior. Configure `JAVA_HOME` e `ANDROID_HOME`. A partir desta pasta, no Windows, execute os comandos abaixo.

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :domain:test :app:testDebugUnitTest :app:lintDebug
node --test broker/broker.test.mjs
```

Em Linux ou macOS, use `sh gradlew` nos mesmos comandos Gradle. O primeiro build precisa da distribuição do wrapper e das dependências em cache ou acessíveis aos repositórios declarados. O APK de desenvolvimento fica em `app/build/outputs/apk/debug/app-debug.apk` e usa a assinatura de depuração do SDK.

Para verificar os fluxos Android em um emulador de testes no Windows, siga o preparo da amostra de fala e execute `.\Verify.ps1 -Serial emulator-5554` com o serial do emulador. [Manual de build e instalação](docs/MANUAL_BUILD_INSTALACAO.md)

## Documentação

- [Arquitetura](ARQUITETURA.md) e [mapa de telas](MAPA_DE_TELAS.md)
- [Dados e sincronização](DADOS_SINCRONIZACAO.md) e [segurança do aplicativo](SEGURANCA_PRIVACIDADE.md)
- [Critérios de aceitação](TESTES_ACEITACAO.md) e [guia de contribuição](CONTRIBUTING.md)
- [Relato privado de vulnerabilidades](SECURITY.md) e [componentes de terceiros](THIRD_PARTY_NOTICES.md)

## Licença

Código sob a [Licença Apache 2.0](LICENSE). Componentes de terceiros mantêm as próprias licenças; veja [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
