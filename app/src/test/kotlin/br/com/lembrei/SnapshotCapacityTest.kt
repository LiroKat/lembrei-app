package br.com.lembrei

import br.com.lembrei.domain.*
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipInputStream
import kotlin.io.path.createTempDirectory
import org.junit.Assert.*
import org.junit.Test

class SnapshotCapacityTest {
    @Test fun thirteenFullLengthSilentRecordingsCanBePackedWithoutHoldingTheirPcmInMemory() {
        val dir=createTempDirectory("snapshot-stream").toFile()
        try {
            val media=(1..13).associate { n ->
                val file=File(dir,"$n.pcm")
                RandomAccessFile(file,"rw").use {it.setLength(3_840_000L);it.write(n)}
                "audio/$n.pcm" to file
            }
            val bytes=SnapshotArchive.packFiles("{}".toByteArray(),media)
            val found=mutableSetOf<String>()
            ZipInputStream(bytes.inputStream()).use {zip ->
                val buffer=ByteArray(8192)
                while(true) {
                    val entry=zip.nextEntry ?: break
                    if(entry.name=="records.json")continue
                    assertTrue(found.add(entry.name))
                    assertEquals(entry.name.substringAfter('/').substringBefore('.').toInt(),zip.read())
                    var size=1L
                    while(true) {val count=zip.read(buffer);if(count<0)break;size+=count}
                    assertEquals(3_840_000L,size)
                }
            }
            assertEquals(media.keys,found)
        } finally {dir.deleteRecursively()}
    }
    @Test fun rejectsFourteenValidRecordingsBeforeReadingThemIntoHeap() {
        val dir = createTempDirectory("snapshot-capacity").toFile()
        try {
            val files = (1..14).associate { n ->
                val file = File(dir, "$n.pcm")
                RandomAccessFile(file,"rw").use { it.setLength(3_840_000L) }
                "audio/$n.pcm" to file
            }
            assertThrows(SnapshotCapacityException::class.java) { SnapshotArchive.packFiles("{}".toByteArray(), files) }
            files.values.forEach { assertEquals(3_840_000L, it.length()) }
        } finally { dir.deleteRecursively() }
    }

    @Test fun mediaArchiveOpensInExistingReaderAndPreservesBytes() {
        val dir = createTempDirectory("snapshot-compat").toFile()
        try {
            val recording = byteArrayOf(23, 0, 12, 0)
            val photo = byteArrayOf(3, 2, 1)
            val records = "{}".toByteArray()
            val media = mapOf("audio/example.pcm" to File(dir,"example.pcm").apply { writeBytes(recording) },
                "personal.jpg" to File(dir,"personal.jpg").apply { writeBytes(photo) })
            val actual = SnapshotArchive.unpack(SnapshotArchive.packFiles(records,media))
            assertEquals(media.keys + "records.json", actual.keys)
            assertArrayEquals(records, actual["records.json"])
            assertArrayEquals(recording, actual["audio/example.pcm"])
            assertArrayEquals(photo, actual["personal.jpg"])
        } finally { dir.deleteRecursively() }
    }
}
