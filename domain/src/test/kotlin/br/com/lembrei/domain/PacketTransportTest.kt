package br.com.lembrei.domain
import kotlin.test.*
class PacketTransportTest {
    @Test fun occupiedConfiguredPortFailsInsteadOfChangingTheEndpoint() {
        java.net.ServerSocket(0).use {reserved ->
            assertFailsWith<java.net.BindException> {
                PacketListener("127.0.0.1",reserved.localPort) {_,bytes->bytes}.close()
            }
        }
    }
    @Test fun configuredPortCanBeReopenedAfterClosingTheListener() {
        val port=PacketListener("127.0.0.1") {_,bytes->bytes}.use {it.port}
        PacketListener("127.0.0.1",port) {_,bytes->bytes}.use {server ->
            assertEquals(port,server.port)
            assertContentEquals(byteArrayOf(7),PacketTransport.exchange("127.0.0.1",port,"fixture",byteArrayOf(7)))
        }
    }
    @Test fun transfersRealBytesOverLoopbackAndClosesListener() {
        PacketListener("127.0.0.1") {sender,bytes->check(sender=="a");bytes.reversedArray()}.use {server->
            assertContentEquals(byteArrayOf(3,2,1),PacketTransport.exchange("127.0.0.1",server.port,"a",byteArrayOf(1,2,3)))
        }
    }
}
