package br.com.lembrei.domain
data class Tutorial(val id: String, val topic: String, val title: String, val steps: List<String>, val version: Int = 1, val verifiedVersion: String? = null)
val tutorials: List<Tutorial> = listOf(
    Tutorial("pix", "Pix Banrisul", "Cuidados antes do Pix", listOf(
        "Encerre qualquer compartilhamento de tela antes de abrir o banco. O Lembrei! não faz pagamentos.",
        "A chave veio escrita, falada, dos contatos ou do papel? Se possível, peça a chave por escrito à pessoa.",
        "Copie a chave exata. Se foi falada ou anotada, confirme os dígitos com a pessoa. Não adivinhe DDD ou nono dígito.",
        "+55 identifica o Brasil. O DDD identifica a região. O campo do banco pode já incluir +55: confira para não repetir.",
        "Abra somente o aplicativo oficial do Banrisul. Os caminhos da versão instalada ainda precisam ser conferidos pela família.",
        "Confira o nome da pessoa, o valor e o motivo no banco. Se houver dúvida ou algo diferente, não pague. Cancele e peça ajuda.",
        "Senha e confirmação ficam somente no Banrisul. Nenhuma transferência foi feita pelo Lembrei!.")),
    Tutorial("video", "Videochamadas WhatsApp", "Fazer uma videochamada", listOf(
        "Abra o WhatsApp e procure a conversa da pessoa. Confira o nome.",
        "Procure o botão de chamada de vídeo. Se ele estiver diferente, peça ajuda; a versão instalada ainda precisa de revisão.",
        "Durante a chamada, procure o símbolo de câmera. Um símbolo riscado pode indicar câmera desligada.",
        "Para mostrar o que está à sua frente, procure a opção de trocar câmera. Sua posição varia conforme a versão.",
        "Procure o microfone e confira se está silenciado. Avise a pessoa se não estiver ouvindo.",
        "Para terminar, procure o botão de encerrar chamada.")),
    Tutorial("find", "Mensagens WhatsApp", "Encontrar uma pessoa", listOf("Abra o WhatsApp.", "Procure o campo de busca e escreva o nome conhecido.", "Confira a pessoa antes de abrir a conversa.")),
    Tutorial("text", "Mensagens WhatsApp", "Escrever uma mensagem", listOf("Abra a conversa e confira a pessoa.", "Toque no campo da mensagem e escreva.", "Leia o texto e confira o destinatário antes de enviar.")),
    Tutorial("voice", "Mensagens WhatsApp", "Mandar áudio", listOf("Abra a conversa da pessoa.", "Procure o botão de microfone. A forma de gravar varia com a versão.", "Grave apenas o que deseja compartilhar. Se não souber parar ou revisar, peça ajuda antes de enviar.")),
    Tutorial("photo", "Mensagens WhatsApp", "Enviar foto ou vídeo", listOf("Abra a conversa e confira a pessoa.", "Procure a opção de anexar ou câmera.", "Escolha a foto ou vídeo. Confira o conteúdo e a pessoa antes de enviar.")),
    Tutorial("copy", "Mensagens WhatsApp", "Copiar número ou mensagem", listOf("Encontre a mensagem que deseja copiar.", "Toque e segure a mensagem. Procure Copiar; o caminho deve ser conferido na versão instalada.", "No destino correto, procure Colar. Confira o conteúdo antes de enviar.")),
    Tutorial("problem", "Mensagens WhatsApp", "Resolver um problema", listOf("Se não ouve o áudio, confira o volume do celular.", "Se faltam notificações, peça ajuda para conferir as permissões do WhatsApp nas configurações do Android.", "Mensagens apagadas não têm recuperação garantida. O Lembrei! não lê suas conversas nem restaura o WhatsApp.", "Se um botão mudou ou você se perdeu, pare e peça ajuda."))
)
