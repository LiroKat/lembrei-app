package br.com.lembrei.domain
import java.net.*
import java.io.*
class PacketListener(bind:String,preferredPort:Int=0,handler:(String,ByteArray)->ByteArray):AutoCloseable {
    private val server=ServerSocket().apply {
        try {
            require(preferredPort in 0..65535)
            reuseAddress=true
            bind(InetSocketAddress(InetAddress.getByName(bind),preferredPort),4)
        } catch(e:Exception) {close();throw e}
    }
    private val acceptLock=Any()
    @Volatile private var closed=false
    @Volatile private var active:Socket?=null
    val port:Int get()=server.localPort
    private val thread=Thread({
        while(!closed) {
            try {
                val accepted=synchronized(acceptLock) {
                    if(closed)return@Thread
                    server.accept().also {active=it}
                }
                accepted.use {socket->
                    if(closed)return@use
                    socket.soTimeout=10000
                    val input=DataInputStream(socket.getInputStream())
                    val sender=input.readUTF();require(sender.length in 1..128)
                    val size=input.readInt();require(size in 1..131072)
                    val packet=ByteArray(size).also(input::readFully)
                    val response=handler(sender,packet);require(response.size<=64*1024*1024+16384)
                    val output=DataOutputStream(socket.getOutputStream());output.writeInt(response.size);output.write(response);output.flush()
                }
            } catch(_:Exception) { /* Reject malformed or unauthorized peers without exposing details. */ }
            finally {active=null}
        }
    },"lembrei-lan").apply {isDaemon=true;start()}
    override fun close() {
        closed=true
        server.close()
        // Android can keep the listening port bound until the blocked accept returns.
        synchronized(acceptLock) {active?.close()}
        thread.interrupt()
    }
}
object PacketTransport {
    fun exchange(host:String,port:Int,sender:String,bytes:ByteArray):ByteArray {
        require(port in 1..65535 && sender.length in 1..128 && bytes.size in 1..131072)
        val address=InetAddress.getByName(host)
        require(address.isSiteLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress) {"Somente rede local"}
        return Socket().use {socket->
            socket.connect(InetSocketAddress(address,port),5000);socket.soTimeout=15000
            val output=DataOutputStream(socket.getOutputStream());output.writeUTF(sender);output.writeInt(bytes.size);output.write(bytes);output.flush()
            val input=DataInputStream(socket.getInputStream());val size=input.readInt();require(size in 1..64*1024*1024+16384)
            ByteArray(size).also(input::readFully)
        }
    }
}
