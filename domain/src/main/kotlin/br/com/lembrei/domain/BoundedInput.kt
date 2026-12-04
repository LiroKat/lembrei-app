package br.com.lembrei.domain
import java.io.InputStream
import java.io.ByteArrayOutputStream
fun InputStream.readBounded(limit:Int):ByteArray {
    require(limit>0)
    val output=ByteArrayOutputStream();val buffer=ByteArray(8192)
    while(true) {val n=read(buffer);if(n<0)break;require(output.size().toLong()+n<=limit) {"Arquivo grande demais"};output.write(buffer,0,n)}
    return output.toByteArray()
}
