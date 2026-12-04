# Arquitetura

O Lembrei! mantém a agenda, as memórias e os exercícios no aparelho. A pessoa pode usar esses recursos sem conectar um cuidador. Ao conectar dois aparelhos, a origem confere o vínculo e processa cada solicitação.

| Componente | Responsabilidade |
| --- | --- |
| `app` | Aplicativo Android nativo. A `MainActivity` hospeda as telas Compose e a autenticação do sistema. O `MainViewModel` coordena ações da interface. |
| `domain` | Regras Kotlin/JVM para ocorrências, tutoriais, treino, pareamento, envelopes e arquivos de backup. Os testes deste módulo rodam sem emulador. |
| `broker` | Processo Node opcional de laboratório. Mantém na memória uma fila limitada de envelopes opacos com expiração. |

Room mantém registros estruturados e migrações explícitas. O DataStore mantém escolhas locais, como o perfil. O aplicativo guarda áudio e imagens preparados para o treino em arquivos privados. A transcrição usa o modelo Vosk embarcado.

Os receptores Android reconciliam alarmes após eventos como reinicialização ou mudança do relógio. Notificações e precisão dependem das permissões concedidas. O serviço de conexão visível e os trabalhos de backup têm condições e ciclos de vida próprios. A interface distingue solicitações pendentes, recebimento e aplicação na origem.

[Dados e sincronização](DADOS_SINCRONIZACAO.md) · [Segurança e privacidade](SEGURANCA_PRIVACIDADE.md)
