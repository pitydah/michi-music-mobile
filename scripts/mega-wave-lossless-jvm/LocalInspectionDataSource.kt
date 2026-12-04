package androidx.media3.datasource
import android.content.Context
import android.net.Uri
import androidx.media3.common.DataReader
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Host double: real random-access files, no Android/SAF certification. */
class DataSpec private constructor(val uri:Uri,val position:Long) {
    class Builder {
        private var uri:Uri?=null
        private var position=0L
        fun setUri(v:Uri)=apply{uri=v}
        fun setPosition(v:Long)=apply{position=v}
        fun build()=DataSpec(requireNotNull(uri),position)
    }
}
interface DataSource:DataReader {
    val uri:Uri?
    fun open(spec:DataSpec):Long
    fun close()
}
object LocalInspectionFixture {
    val contentFiles=mutableMapOf<String,File>()
    var opens=0;var closes=0;var active=0
    var unknownLength=false;var failOpen=false;var wrongUri=false
    fun reset(){check(active==0);opens=0;closes=0;unknownLength=false;failOpen=false;wrongUri=false}
}
open class FileDataSource:DataSource {
    private var f:RandomAccessFile?=null
    private var opened=false
    final override var uri:Uri?=null;private set
    override fun open(spec:DataSpec):Long {
        check(!opened);opened=true;LocalInspectionFixture.opens++;LocalInspectionFixture.active++
        if(LocalInspectionFixture.failOpen)throw IOException("partial open")
        val path=if(spec.uri.scheme=="content") LocalInspectionFixture.contentFiles[spec.uri.toString()] ?: throw IOException("revoked grant")
            else File(java.net.URI(spec.uri.toString()))
        val file=RandomAccessFile(path,"r");f=file
        if(spec.position !in 0..file.length())throw IOException("out of bounds")
        file.seek(spec.position)
        uri=if(LocalInspectionFixture.wrongUri)Uri.parse("file:///redirected")else spec.uri
        return if(LocalInspectionFixture.unknownLength)-1L else file.length()-spec.position
    }
    override fun read(buffer:ByteArray,offset:Int,length:Int)=requireNotNull(f).read(buffer,offset,minOf(length,257))
    override fun close(){if(opened){opened=false;LocalInspectionFixture.active--;LocalInspectionFixture.closes++};try{f?.close()}finally{f=null;uri=null}}
}
class ContentDataSource(context:Context):FileDataSource()
