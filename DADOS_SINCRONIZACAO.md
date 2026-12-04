# Dados e sincronização

## No aparelho

As tabelas Room representam a agenda, planos, ocorrências, memórias, exercícios, pedidos de ajuda, configurações portáveis e registros de sincronização. Os esquemas históricos acompanham o código em `app/schemas/`. Dados do perfil local e arquivos de identidade têm armazenamento próprio. Áudio PCM e imagens são referenciados pelos registros da aplicação.

## Entre aparelhos

A origem mantém o conjunto de dados de referência. O administrador trabalha com a cópia recebida e pode enfileirar alterações autorizadas. A fila guarda a identificação do conjunto de origem e a revisão esperada. A origem verifica a identidade, o vínculo, a revisão e o comando antes de responder. A tela diferencia alterações pendentes, aplicadas, conflitos e conjuntos desatualizados.

A transmissão pode ocorrer em rede local durante uma sessão permitida ou por um serviço remoto configurado. O broker de testes registra chaves públicas e armazena envelopes temporariamente em memória. O recibo de enfileiramento apenas informa que ele recebeu o envelope. Para mostrar uma alteração como aplicada, o cliente precisa da resposta autenticada da origem.

## Backup e restauração

O pacote reúne `records.json` e mídias aceitas pelo formato, com limites de 48 MiB de conteúdo antes da compactação e 1.000 entradas. A origem prepara o pacote para a identidade destinatária. A verificação na recepção precede o recibo. A restauração verifica o pacote, recupera os dados e mantém os alarmes restaurados suspensos até a revisão da agenda. Há testes de capacidade, adulteração, retomada e restauração com bancos isolados.

[Critérios e testes correspondentes](TESTES_ACEITACAO.md)
