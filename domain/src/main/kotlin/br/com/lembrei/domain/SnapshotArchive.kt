package br.com.lembrei.domain
import java.io.*
import java.util.zip.*
class SnapshotCapacityException : IllegalArgumentException("O acervo excede o limite de 48 MiB ou 1.000 arquivos por backup.")
object SnapshotArchive {
    private const val MAX=48*1024*1024
    private fun valid(name:String)=name=="records.json" || name.matches(Regex("audio/[a-zA-Z0-9_-]{1,100}\\.pcm")) || name=="personal.jpg"
    fun packFiles(records:ByteArray,media:Map<String,File>):ByteArray {
        if(media.size>=1000 || records.size>MAX)throw SnapshotCapacityException()
        var total=records.size.toLong()
        val sizes=media.mapValues {(name,file)->
            require(name!="records.json" && valid(name) && file.isFile)
            val size=file.length()
            require(size in 0..(if(name=="personal.jpg")8L*1024*1024 else 4_000_000L))
            total+=size
            if(total>MAX)throw SnapshotCapacityException()
            size
        }
        val result=ByteArrayOutputStream()
        ZipOutputStream(result).use {zip->
            zip.putNextEntry(ZipEntry("records.json"));zip.write(records);zip.closeEntry()
            val buffer=ByteArray(8192)
            media.toSortedMap().forEach {(name,file)->
                zip.putNextEntry(ZipEntry(name))
                var remaining=sizes.getValue(name)
                file.inputStream().use {input->
                    while(remaining>0) {
                        val read=input.read(buffer,0,minOf(buffer.size.toLong(),remaining).toInt())
                        check(read>0) {"Arquivo mudou durante o backup"}
                        zip.write(buffer,0,read);remaining-=read
                    }
                    check(input.read()==-1) {"Arquivo mudou durante o backup"}
                }
                zip.closeEntry()
            }
        }
        return result.toByteArray()
    }
    fun pack(files:Map<String,ByteArray>):ByteArray {
        require(files.size<=1000 && "records.json" in files && files.keys.all(::valid) && files.values.sumOf {it.size.toLong()}<=MAX)
        return ByteArrayOutputStream().also {out->ZipOutputStream(out).use {zip->
            files.toSortedMap().forEach {(name,data)->zip.putNextEntry(ZipEntry(name));zip.write(data);zip.closeEntry()}
        }}.toByteArray()
    }
    fun unpack(bytes:ByteArray):Map<String,ByteArray> {
        require(bytes.size<=MAX+1024*1024)
        val files=linkedMapOf<String,ByteArray>()
        var total=0
        ZipInputStream(ByteArrayInputStream(bytes)).use {zip->
            while(true) {
                val entry=zip.nextEntry ?: break
                require(files.size<1000 && valid(entry.name) && entry.name !in files && !entry.isDirectory)
                val out=ByteArrayOutputStream()
                val buffer=ByteArray(8192)
                while(true) {
                    val n=zip.read(buffer);if(n<0)break
                    total+=n;require(total<=MAX) {"Snapshot excede limite"};out.write(buffer,0,n)
                }
                files[entry.name]=out.toByteArray();zip.closeEntry()
            }
        }
        require("records.json" in files)
        return files
    }
}
