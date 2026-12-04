# Alarmes após encerramento e reinicialização

Este roteiro de Windows PowerShell observa uma notificação real de teste com o processo do aplicativo encerrado. Ele precisa de um emulador dedicado, do Android SDK em `ANDROID_HOME` e dos dois APKs instalados (aplicativo e instrumentação da mesma variante). No perfil de usuário, autorize notificações e alarmes exatos pelas telas do Android.

Para a variante debug, use o serial do emulador. É possível escolher um UUID de execução para relacionar todas as fases ao mesmo ensaio.

```powershell
$run = [guid]::NewGuid().ToString()
.\Verify-ReminderReboot.ps1 -Serial emulator-5554 -RunId $run
```

O roteiro prepara uma ocorrência fictícia, encerra o processo e verifica no sistema a presença da notificação antes de abrir a instrumentação para conferi-la. Ele repete a observação em outra fase após reinicializar o emulador. A restauração ocorre em um ensaio separado, com bancos isolados, mídia sintética e conferência da suspensão dos avisos até a revisão da agenda.

O resultado em `build/evidence/reminder-lifecycle-<UUID>/result.json` identifica a execução e os hashes dos APKs instalados. Se uma execução for interrompida, use o mesmo serial, pacote e UUID com `-CleanupOnly` para remover a fixture. Essa operação grava um relatório próprio. Uma falha anterior continua registrada.

O modo `-RebootMode Cold` exige `-AvdName <NOME_DO_AVD>` e a confirmação de que o processo pertence ao mesmo AVD e porta. Para a variante interna, o verificador de assinatura coordena o ensaio e confere a correspondência dos resultados. [Manual de build e instalação](MANUAL_BUILD_INSTALACAO.md)
