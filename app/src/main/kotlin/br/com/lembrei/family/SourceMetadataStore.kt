package br.com.lembrei.family

import android.content.Context
import br.com.lembrei.data.*
import androidx.room.withTransaction
import kotlinx.coroutines.flow.first

class SourceMetadataStore(private val context:Context,private val db:LembreiDatabase) {
    suspend fun currentPreferences():PortablePreferences=PreferenceStore(context,db).current()
    suspend fun currentHelpSettings():HelpSettings=db.help().settings() ?: HelpSettings()
    fun verifiedSettings()=db.sync().verifiedSettings()
    suspend fun updatePreferences(baseRevision:Long,value:Preferences,actor:String="LOCAL_AUTHENTICATED"):PortablePreferences = db.withTransaction {
        check(mutatePreferences(baseRevision,value,actor)=="ACK_APPLIED") {"As preferências mudaram. Atualize a cópia."}
        currentPreferences()
    }
    suspend fun updateHelpTimeout(baseRevision:Long,timeoutMs:Long,actor:String="LOCAL_AUTHENTICATED"):HelpSettings = db.withTransaction {
        check(mutateHelpTimeout(baseRevision,timeoutMs,actor)=="ACK_APPLIED") {"O prazo mudou. Atualize a cópia."}
        currentHelpSettings()
    }
    internal suspend fun mutatePreferences(baseRevision:Long,value:Preferences,actor:String):String {
        check(DeviceProfileStore(context).flow.first().role==DeviceRole.USER);require(baseRevision>0)
        val current=currentPreferences()
        if(current.revision!=baseRevision)return "CONFLICT"
        db.records().savePreferences(current.copy(voice=value.voice,images=value.images,largeText=value.largeText,revision=Math.addExact(current.revision,1)))
        db.records().audit(Audit(actor=actor,action="UPDATE_SOURCE_PREFERENCES",entityId="preferences"))
        return "ACK_APPLIED"
    }
    internal suspend fun mutateHelpTimeout(baseRevision:Long,timeoutMs:Long,actor:String):String {
        check(DeviceProfileStore(context).flow.first().role==DeviceRole.USER);require(baseRevision>0 && timeoutMs in 30_000..900_000)
        val current=currentHelpSettings()
        if(current.revision!=baseRevision)return "CONFLICT"
        db.help().save(current.copy(timeoutMs=timeoutMs,revision=Math.addExact(current.revision,1)))
        db.records().audit(Audit(actor=actor,action="UPDATE_HELP_TIMEOUT",entityId="help-settings"))
        return "ACK_APPLIED"
    }
    suspend fun renameMemory(id:String,baseRevision:Long,title:String,actor:String="LOCAL_AUTHENTICATED"):MemoryRecord = db.withTransaction {
        check(mutateMemory(id,baseRevision,title,actor)=="ACK_APPLIED") {"O registro mudou ou não está disponível. Atualize a lista."}
        checkNotNull(db.records().memory(id))
    }

    internal suspend fun mutateMemory(id:String,baseRevision:Long,title:String,actor:String):String {
        check(DeviceProfileStore(context).flow.first().role==DeviceRole.USER)
        require(id.length in 1..150 && baseRevision>0)
        val label=title.trim();require(label.length in 1..200 && title.length<=200)
        val row=db.records().memory(id) ?: return "NOT_FOUND"
        if(row.revision!=baseRevision)return "CONFLICT"
        db.records().saveMemory(row.copy(title=label,revision=Math.addExact(row.revision,1)))
        db.records().audit(Audit(actor=actor,action="UPDATE_MEMORY_LABEL",entityId=id))
        return "ACK_APPLIED"
    }
}
