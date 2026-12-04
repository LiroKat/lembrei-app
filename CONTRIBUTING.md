# Contribuir com o Lembrei!

Prepare o JDK 21 e o Android SDK com a plataforma 35 e as Build Tools 35.0.0. Aponte `JAVA_HOME` para o JDK e `ANDROID_HOME` para o SDK. O Gradle também aceita o caminho do SDK em `local.properties` local. Use o wrapper do projeto. O broker só precisa de Node.js 22 ou superior.

Antes de abrir uma contribuição, execute na raiz do projeto os testes, o lint, a montagem de depuração e a varredura local com Gitleaks v8.

```powershell
.\gradlew.bat :domain:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
node --test broker/broker.test.mjs
gitleaks dir . --redact
```

Em sistemas Unix, substitua `.\gradlew.bat` por `sh gradlew`. Para conferir o empacotamento e os controles de verificação no Windows com dados sintéticos, execute os roteiros `scripts/Test-*.ps1` em processos PowerShell separados. Para mudanças em telas, voz, alarmes, persistência ou transporte, execute também os ensaios de emulador correspondentes. [Manual de build e instalação](docs/MANUAL_BUILD_INSTALACAO.md)

Descreva o comportamento esperado, como reproduzi-lo com dados fictícios e quais verificações executou. Use vozes sintéticas e imagens de origem documentada nos testes. Mantenha bancos, chaves, áudios pessoais e relatórios locais fora da contribuição. Registre problemas de segurança pelo canal privado. [Política de segurança](SECURITY.md)
