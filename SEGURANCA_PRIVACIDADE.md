# Segurança e privacidade do aplicativo

O perfil de usuário abre a rotina no aparelho. O acesso ao painel administrativo usa o autenticador do Android, que admite biometria forte ou a credencial do dispositivo. A concessão de acesso a outro aparelho exige autorização na origem e comprovação de posse da chave no pareamento. A origem mantém os vínculos e aceita sua revogação. Cópias já exportadas podem continuar em outros aparelhos.

Cada instalação gera sua identidade localmente. A chave de proteção dessa identidade fica no Android Keystore. Os pacotes são cifrados para o destinatário e assinados pelo remetente. A recuperação de identidade usa material cifrado protegido pela senha escolhida para a operação. O manifesto desativa o backup automático do Android. O banco Room e as mídias de uso corrente ficam na área privada do aplicativo.

O microfone é usado para gravar memórias ou consultas quando autorizado. A transcrição roda no aparelho. A narração seleciona uma voz pt-BR que o motor declara funcionar offline. O treino pode usar uma imagem escolhida pela própria pessoa. O conteúdo coletado para testes deve ser fictício.

O cliente remoto aceita um endereço configurado pelo usuário. Em debug, o HTTP em loopback permite testar contra o broker local. A configuração de produção exige HTTPS. O broker conhece as identidades públicas cadastradas, o remetente, o destinatário e os metadados de entrega dos envelopes.

Para comunicar uma falha, use o canal privado do repositório. [Política de relato](SECURITY.md)
