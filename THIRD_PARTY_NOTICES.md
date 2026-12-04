# Componentes de terceiros

## Modelo de reconhecimento de fala

O aplicativo inclui `vosk-model-small-pt-0.3` em `app/src/main/assets/`, da Alpha Cephei (projeto Vosk). Licença: **Apache 2.0**, conforme o [catálogo oficial de modelos Vosk](https://alphacephei.com/vosk/models). Os arquivos desta cópia têm o mesmo SHA-256 do arquivo `vosk-model-small-pt-0.3.zip` baixado do catálogo oficial (conferido em 04/12/2026).

## Ferramentas e bibliotecas

| Componente declarado no projeto | Uso e versão declarada | Licença indicada na cópia |
| --- | --- | --- |
| Gradle Wrapper | Distribuição configurada em 8.11.1 | Apache License, Version 2.0 nos scripts do wrapper e em `META-INF/LICENSE` dentro de `gradle-wrapper.jar`. |
| Android Gradle Plugin, Kotlin e Compose Compiler, KSP | AGP 8.9.2, Kotlin 2.1.20, KSP 2.1.20-1.0.32 | Sem campo de licença no catálogo de versões. |
| AndroidX Compose e Activity | BOM 2025.04.01, Material 3, UI tooling/preview, UI test JUnit4/manifest e Activity Compose 1.10.1 | Sem declaração individual nos arquivos de dependências. |
| AndroidX Lifecycle, DataStore, Room | Lifecycle Compose 2.9.0, Preferences 1.1.4, Room runtime, KTX e compiler 2.7.1 | Sem declaração individual nos arquivos de dependências. |
| AndroidX Core, Fragment e Biometric | Core KTX 1.16.0, Fragment KTX 1.8.6, Biometric 1.1.0 | Sem declaração individual nos arquivos de dependências. |
| Vosk Android e JNA | `vosk-android` 0.3.47 e `jna` 5.13.0 em AAR | Vosk API: Apache 2.0 (repositório alphacep/vosk-api). JNA: Apache 2.0 ou LGPL 2.1, à escolha. |
| Testes | JUnit 4.13.2, AndroidX Test Ext JUnit 1.2.1, Runner 1.6.2, Kotlin Test e kotlinx-coroutines-test 1.7.3 | Sem declaração individual nos arquivos de dependências. |
| Node.js | Runtime 22+ para o broker. O manifesto npm não declara dependências externas. | O manifesto do broker não declara licença para o runtime. |

O build menciona arquivos de recursos `META-INF/AL2.0` e `META-INF/LGPL2.1` em sua política de empacotamento. Isso não identifica quais artefatos adotam cada licença. Antes de redistribuir o APK, confira os avisos e as licenças dos AARs, JARs e dependências transitivas efetivamente resolvidos, inclusive avisos que precisem acompanhar o binário. [Build Android](app/build.gradle.kts) · [Catálogo Gradle](gradle/libs.versions.toml) · [Build do domínio](domain/build.gradle.kts) · [Manifesto npm](broker/package.json)
