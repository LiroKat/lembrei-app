# Critérios de aceitação

Use um emulador de testes e registros fictícios. Os casos abaixo descrevem o comportamento que precisa ser demonstrado em cada ambiente.

| Área | Resultado que o ensaio deve observar | Cobertura no projeto |
| --- | --- | --- |
| Perfis | O cancelamento da autenticação mantém o painel protegido. O acesso aos dados da origem exige vínculo válido. | `AdminProfileGateTest`, `PairingFlowTest` |
| Agenda | A confirmação e a correção de uma resposta sobrevivem à navegação. Uma restauração exige revisão antes da reativação dos avisos. | `MedicationConfirmationFlowTest`, `LocalRoutineRestorationTest` |
| Alarmes | O sistema publica o aviso com o processo encerrado e após a reinicialização, antes de a instrumentação reabrir o aplicativo. | `Verify-ReminderReboot.ps1` e `ReminderLifecycleFixtureTest` |
| Memória de objetos | O Vosk transcreve fala sintética offline e a busca encontra as duas palavras esperadas. A falta da amostra é registrada como teste pulado na instrumentação avulsa. | `OfflineSpeechTest`, `scripts/New-SpeechFixture.ps1` |
| Treino e navegação | A pessoa consegue retomar uma sessão e alcançar os controles com texto ampliado. | `TrainingSessionTest`, `LargeTextNavigationTest` |
| Dados e backup | Migrações preservam registros. O destinatário verifica conteúdo e recibo. Um pacote adulterado é recusado. | `MetadataMigrationTest`, `BackupIntegrationTest`, `BackupReceiptTest` |
| Sincronização | A fila preserva comandos pendentes até a resposta da origem e trata conflitos. A suíte do broker verifica expiração, repetição e limites. | `SyncOutboxTest`, `RemoteBrokerTest`, `broker/broker.test.mjs` |

Execute os testes JVM e de emulador pelo manual. Resultados de engenharia no emulador e avaliações com pessoas são verificações distintas. [Manual de build e instalação](docs/MANUAL_BUILD_INSTALACAO.md)
