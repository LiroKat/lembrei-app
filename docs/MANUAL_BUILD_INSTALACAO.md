# Build, instalação e verificação

## APK de depuração

1. Configure `JAVA_HOME` para o JDK 21 e `ANDROID_HOME` para o Android SDK. O build usa a plataforma 35 e Build Tools 35.0.0. Para instalar em emulador, inclua Platform Tools e uma imagem de API 26 ou superior.
2. Na pasta que contém `settings.gradle.kts`, execute `.\gradlew.bat :app:assembleDebug`. Em sistemas Unix, use `sh gradlew :app:assembleDebug`. Com o wrapper e os artefatos já em cache, é possível passar `--offline` ao Gradle.
3. O APK fica em `app/build/outputs/apk/debug/app-debug.apk`. Com um único emulador de teste conectado, `.\gradlew.bat :app:installDebug` instala essa variante. Abra **Lembrei!** no emulador e selecione o perfil desejado.
4. Conceda notificações, acesso a alarmes exatos e microfone pelas telas normais do Android conforme o fluxo que pretende validar.

O SDK usa sua chave de depuração local. A variante `release` gera APK sem assinatura de publicação. Uma futura assinatura de distribuição é feita separadamente com um keystore local do responsável. Por exemplo, o `apksigner` aceita `--ks <KEYSTORE_LOCAL> --ks-key-alias <ALIAS_LOCAL> --ks-pass env:<VARIAVEL_DA_SENHA>`. Os marcadores devem ser substituídos apenas no ambiente de quem assina.

## Testes JVM e do broker

```powershell
.\gradlew.bat :domain:test :app:testDebugUnitTest :app:lintDebug
node --test broker/broker.test.mjs
```

O broker usa módulos nativos do Node.js 22+. A suíte acima gera os pares de chaves durante o teste e exercita o broker em memória.

## Instrumentação Android no Windows

Use um emulador descartável. O roteiro instala os APKs, ativa o modo avião e exige Wi-Fi desativado. A suíte usa um canal ADB local para o servidor de ensaio. O modo avião pode permanecer ligado no emulador ao final. Em versões anteriores à API 30, ative o modo avião manualmente antes de rodar.

```powershell
.\scripts\New-SpeechFixture.ps1
.\Verify.ps1 -Serial emulator-5554
```

Substitua o serial pelo do emulador de teste. O primeiro comando usa a síntese de voz local do Windows com uma voz pt-BR funcional. Gera a frase de teste em PCM mono de 16 bits a 16 kHz em `app/build/generated/speech-fixture/oculos.pcm`. A amostra entra apenas no APK de instrumentação. Uma execução avulsa de `OfflineSpeechTest` registra a ausência da amostra como teste pulado. Se a geração falhar, o roteiro prossegue com a suíte e registra que a verificação ficou incompleta. A aprovação integral exige as asserções de reconhecimento.

`Verify.ps1` monta os APKs, executa lint e testes, instala no emulador, inicia o broker de teste em loopback e provisiona identidades efêmeras no cache privado de debug. O roteiro passa à instrumentação o identificador dessa execução e remove a fixture ao final. Os resultados locais ficam em `build/evidence/`.

Para testar alarmes após encerramento e reinicialização, mantenha o APK debug e o de instrumentação instalados, selecione o perfil de usuário e autorize notificações e alarmes exatos. Execute `.\Verify-ReminderReboot.ps1 -Serial emulator-5554`. O roteiro também exercita uma restauração isolada. A verificação do certificado da variante interna tem seu próprio roteiro.

## Assinatura de laboratório opcional no Windows

O conjunto `Initialize-InternalSigning.ps1`, `Build-Internal.ps1` e `Verify-Internal.ps1` serve ao ensaio de atualização com a variante `internal`. Use um diretório exclusivo fora do projeto e configure `LEMBREI_INTERNAL_SIGNING_DIR` e `LEMBREI_INTERNAL_KEY_ALIAS` no processo local. Para criar uma identidade de laboratório, use um diretório vazio. O inicializador usa o `keytool` do JDK e protege a senha aleatória com o DPAPI do Windows. Preserve os arquivos se for atualizar a mesma instalação de ensaio.

Com as ferramentas de linha de comando do SDK disponíveis em `cmdline-tools/latest`, execute o build interno. No emulador de API 30 ou superior, o verificador exige as permissões normais e o perfil de usuário. Para o ensaio com reinicialização pelo ADB, use `.\Verify-Internal.ps1 -Serial emulator-5554 -RebootMode Adb`. O modo `Cold` exige também `-AvdName` com o nome do AVD que o roteiro vai reiniciar.

`Preparar-EntregaV1.ps1` confere os hashes dos resultados locais de debug, da variante interna e do teste de reinicialização antes de montar um pacote de laboratório em `build/entregas/`. Gere esses resultados na mesma árvore de build que será empacotada. No emulador autorizado, o APK `Lembrei-interno.apk` pode ser instalado com `adb -s <SERIAL_DO_EMULADOR> install -r Lembrei-interno.apk`. Confira o SHA-256 do pacote antes de instalar. Atualizar uma instalação interna exige o mesmo certificado. [Ensaio de reinicialização e restauração](REMINDER_DEVICE_LIFECYCLE.md)

## Executar o servidor do broker

A partir de `broker/`, copie `.env.example` para `.env`. Prepare o arquivo JSON indicado em `LEMBREI_PUBLIC_KEYS_FILE` com um objeto que mapeia de um a quatro identificadores de dispositivo a suas chaves **públicas** em formato PEM. O cliente identifica cada dispositivo pelo SHA-256 da chave pública SPKI DER em hexadecimal minúsculo. Um exemplo meramente estrutural é `{"<IDENTIFICADOR>":"<CHAVE_PUBLICA_PEM>"}`.

Execute `node --env-file=.env server.mjs`. O servidor lê a configuração ao iniciar e escuta em `127.0.0.1:8787`. A fixture de instrumentação tem ciclo de vida separado e é iniciada por `Verify.ps1`.
