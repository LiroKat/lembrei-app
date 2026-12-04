package br.com.lembrei.domain
import kotlin.test.*
class BoundedInputTest {
    @Test fun exactLimitIsAcceptedAndExcessRejected() {
        assertContentEquals(byteArrayOf(1,2),byteArrayOf(1,2).inputStream().readBounded(2))
        assertFailsWith<IllegalArgumentException> {byteArrayOf(1,2,3).inputStream().readBounded(2)}
    }
}
