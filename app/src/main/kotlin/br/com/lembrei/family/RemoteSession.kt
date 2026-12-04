package br.com.lembrei.family

class RemoteSession(private val client:RemoteBrokerClient) {
    fun sendRequest(sourceCode:String,packet:ByteArray,id:String):String = client.send(sourceCode,packet,id)
    fun serveOnce(trustedCodes:Collection<String>,handler:(String,ByteArray)->ByteArray):Int {
        val trusted=trustedCodes.associateBy {DeviceIdentity.fingerprint(DeviceIdentity.publicKey(it))}
        var count=0
        for(message in client.poll(trustedCodes).filter {!it.response}) {
            // The authoritative handler must recheck grants and persist idempotency before returning its ACK.
            val response=try {handler(message.sender,message.packet)}
            catch(e:kotlinx.coroutines.CancellationException) {throw e}
            catch(_:Exception) {continue}
            client.send(checkNotNull(trusted[message.sender]),response,message.requestId,response=true)
            client.acknowledge(message)
            count++
        }
        return count
    }
    fun peekResponse(sourceCode:String,id:String):RemoteMessage? {
        require(id.matches(Regex("[a-zA-Z0-9-]{1,80}")))
        return client.poll(listOf(sourceCode)).firstOrNull {it.response && it.requestId==id}
    }
    fun acknowledgeResponse(message:RemoteMessage) {require(message.response);client.acknowledge(message)}
}
