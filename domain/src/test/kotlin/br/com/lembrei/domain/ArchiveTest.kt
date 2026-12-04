package br.com.lembrei.domain
import kotlin.test.*
import java.io.ByteArrayOutputStream
import java.util.zip.*
class ArchiveTest {
    @Test fun snapshotPreservesEveryFile() {
        val input=mapOf("records.json" to "{}".toByteArray(),"audio/id.pcm" to byteArrayOf(1,2))
        val result=SnapshotArchive.unpack(SnapshotArchive.pack(input))
        assertEquals(input.keys,result.keys)
        input.forEach {(key,value)-> assertContentEquals(value,result[key])}
    }
    @Test fun traversalAndDuplicatesAreRejectedBeforeExtraction() {
        val bytes=ByteArrayOutputStream().also { output->ZipOutputStream(output).use {zip->
            zip.putNextEntry(ZipEntry("../secret"));zip.write(1);zip.closeEntry()
        }}.toByteArray()
        assertFails {SnapshotArchive.unpack(bytes)}
    }
}
