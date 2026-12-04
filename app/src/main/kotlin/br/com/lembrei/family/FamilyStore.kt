package br.com.lembrei.family

import android.content.Context
import android.util.AtomicFile
import org.json.*
import java.io.File

data class FamilyGrant(val id:String,val name:String,val publicCode:String,val consentAt:Long,val revokedAt:Long?=null)
class FamilyStore(context:Context) {
    private val file=AtomicFile(File(context.filesDir,"family-grants.json"))
    fun all():List<FamilyGrant> = synchronized(lock) {
        if(!file.baseFile.exists()) return emptyList()
        val array=JSONArray(file.readFully().toString(Charsets.UTF_8))
        return (0 until array.length()).map {i->array.getJSONObject(i).let {
            FamilyGrant(it.getString("id"),it.getString("name"),it.getString("public"),it.getLong("consentAt"),if(it.isNull("revokedAt")) null else it.getLong("revokedAt"))
        }}
    }
    fun grant(name:String,code:String):FamilyGrant = synchronized(lock) {
        require(name.trim().length in 1..80)
        val key=DeviceIdentity.publicKey(code)
        require((key as java.security.interfaces.RSAPublicKey).modulus.bitLength()>=2048)
        val id=DeviceIdentity.fingerprint(key)
        val rows=all()
        require(rows.none {it.id==id}) {"Dispositivo já conhecido; novo pareamento após revogação exige nova identidade"}
        require(rows.count {it.revokedAt==null}<3) {"Máximo de três familiares"}
        val row=FamilyGrant(id,name.trim(),code,System.currentTimeMillis())
        save(rows+row);return row
    }
    fun revoke(id:String) = synchronized(lock) { save(all().map {if(it.id==id) it.copy(revokedAt=System.currentTimeMillis()) else it}) }
    private fun save(rows:List<FamilyGrant>) {
        val json=JSONArray()
        rows.forEach {json.put(JSONObject().put("id",it.id).put("name",it.name).put("public",it.publicCode).put("consentAt",it.consentAt).put("revokedAt",it.revokedAt ?: JSONObject.NULL))}
        val out=file.startWrite()
        try {out.write(json.toString().toByteArray());file.finishWrite(out)} catch(e:Exception) {file.failWrite(out);throw e}
    }
    companion object {val lock=Any()}
}
