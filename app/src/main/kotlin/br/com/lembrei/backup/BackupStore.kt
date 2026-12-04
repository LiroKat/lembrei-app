package br.com.lembrei.backup

import android.content.Context
import android.util.AtomicFile
import androidx.room.withTransaction
import br.com.lembrei.data.*
import br.com.lembrei.domain.*
import br.com.lembrei.family.*
import br.com.lembrei.routine.ReminderScheduler
import br.com.lembrei.routine.RoutineJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import org.json.*
import java.io.File
import java.security.MessageDigest
import java.util.UUID

class BackupStore(private val context:Context,private val db:LembreiDatabase) {
    private fun revision(json:JSONObject):Long {
        if(!json.has("revision"))return 1
        val value=json.get("revision")
        require(value is Int || value is Long)
        return (value as Number).toLong().also {require(it>0)}
    }
    private val identity=DeviceIdentity(context)
    private val root=File(context.filesDir,"backups").apply {mkdirs()}
    suspend fun snapshot():ByteArray = withContext(Dispatchers.IO) {
        val fallback=PreferenceStore(context,db).flow.first()
        db.withTransaction {
            val records=db.records()
            val dataset=db.sync().sourceDataset() ?: SourceDataset(epoch=UUID.randomUUID().toString()).also {db.sync().save(it)}
            val json=JSONObject().put("schema",4).put("createdAt",System.currentTimeMillis()).put("sourceEpoch",dataset.epoch)
            val plans=JSONArray();db.routinePlans().all().forEach {p ->plans.put(JSONObject().put("id",p.id).put("revision",p.revision).put("draft",JSONObject(p.draft)))}
            json.put("routinePlans",plans)
            val settings=records.currentPreferences() ?: PortablePreferences(voice=fallback.voice,images=fallback.images,largeText=fallback.largeText)
            json.put("preferences",JSONObject().put("voice",settings.voice).put("images",settings.images).put("largeText",settings.largeText).put("revision",settings.revision))
            json.put("photoLabel",records.currentPhoto()?.label ?: "")
            val reminders=JSONArray()
            records.allReminders().forEach {row-> reminders.put(JSONObject()
                .put("id",row.id).put("title",row.title).put("at",row.at).put("kind",row.kind).put("notes",row.notes)
                .put("zone",row.zone).put("daily",row.daily).put("time",row.time).put("steps",row.steps)
                .put("state",row.state).put("confirmedAt",row.confirmedAt ?: JSONObject.NULL).put("alerts",row.alerts)
                .put("revision",row.revision).put("repeatLimit",row.repeatLimit).put("repeatMinutes",row.repeatMinutes).put("planId",row.planId)
                .put("snoozeUntil",row.snoozeUntil ?: JSONObject.NULL).put("configuration",row.configuration).put("retired",row.retired)) }
            json.put("reminders",reminders)
            val appointmentAlerts=JSONArray();db.appointmentAlerts().all().forEach {a -> appointmentAlerts.put(JSONObject()
                .put("id",a.id).put("reminderId",a.reminderId).put("kind",a.kind).put("at",a.at).put("state",a.state)
                .put("attemptedAt",a.attemptedAt ?: JSONObject.NULL).put("notificationRequestedAt",a.notificationRequestedAt ?: JSONObject.NULL))}
            json.put("appointmentAlerts",appointmentAlerts)
            val memories=JSONArray();val files=linkedMapOf<String,File>()
            records.allMemories().forEach {row->
                require(row.path.matches(Regex("[a-zA-Z0-9_-]{1,100}\\.pcm")))
                val file=File(File(context.filesDir,"audio"),row.path)
                check(file.isFile && file.canonicalFile.parentFile==File(context.filesDir,"audio").canonicalFile)
                files["audio/${row.path}"]=file
                memories.put(JSONObject().put("id",row.id).put("title",row.title).put("path",row.path).put("transcript",row.transcript).put("createdAt",row.createdAt).put("revision",row.revision))
            }
            json.put("memories",memories)
            val attempts=JSONArray();records.allAttempts().forEach {row->attempts.put(JSONObject().put("id",row.id).put("category",row.category)
                .put("level",row.level).put("correct",row.correct).put("hints",row.hints).put("durationMs",row.durationMs).put("at",row.at).put("policy",row.policy)
                .put("sessionId",row.sessionId).put("exerciseId",row.exerciseId))}
            json.put("attempts",attempts)
            val sessions=JSONArray()
            db.training().all().forEach {s -> sessions.put(JSONObject()
                .put("id",s.id).put("category",s.category).put("startedAt",s.startedAt).put("endedAt",s.endedAt ?: JSONObject.NULL)
                .put("activeMillis",s.activeMillis).put("targetMillis",s.targetMillis).put("round",s.round)
                .put("level",s.level).put("hints",s.hints).put("streak",s.streak).put("correct",s.correct).put("errors",s.errors)
                .put("showing",s.showing).put("attemptMillis",s.attemptMillis).put("policy",s.policy)) }
            json.put("sessions",sessions)
            val calls=JSONArray();db.help().allCalls().forEach {c -> calls.put(JSONObject()
                .put("id",c.id).put("createdAt",c.createdAt).put("admins",c.admins).put("timeoutMs",c.timeoutMs)
                .put("adminIndex",c.adminIndex).put("deadlineAt",c.deadlineAt).put("state",c.state)
                .put("acceptedBy",c.acceptedBy ?: JSONObject.NULL).put("closedAt",c.closedAt ?: JSONObject.NULL))}
            val helpAttempts=JSONArray();db.help().allAttempts().forEach {a -> helpAttempts.put(JSONObject()
                .put("id",a.id).put("requestId",a.requestId).put("adminId",a.adminId).put("attemptIndex",a.attemptIndex)
                .put("startedAt",a.startedAt).put("deadlineAt",a.deadlineAt).put("receivedAt",a.receivedAt ?: JSONObject.NULL)
                .put("finishedAt",a.finishedAt ?: JSONObject.NULL).put("result",a.result))}
            json.put("help",JSONObject().put("calls",calls).put("attempts",helpAttempts)
                .put("timeoutMs",db.help().settings()?.timeoutMs ?: 120_000).put("revision",db.help().settings()?.revision ?: 1))
            val progress=JSONArray();records.allProgress().forEach {progress.put(JSONObject().put("id",it.id).put("step",it.step))};json.put("progress",progress)
            val audit=JSONArray();records.allAudit().forEach {audit.put(JSONObject().put("id",it.id).put("actor",it.actor).put("action",it.action).put("entityId",it.entityId).put("at",it.at))};json.put("audit",audit)
            val photoPath=records.currentPhoto()?.path ?: "training-personal.jpg"
            if(photoPath.isNotEmpty()) {
                val photo=File(context.filesDir,photoPath)
                require(photo.canonicalFile.parentFile==context.filesDir.canonicalFile)
                if(photo.exists())files["personal.jpg"]=photo
            }
            SnapshotArchive.packFiles(json.toString().toByteArray(),files)
        }
    }
    suspend fun createFor(grant:FamilyGrant):File = withContext(Dispatchers.IO) {
        check(FamilyStore(context).all().any {it.id==grant.id && it.revokedAt==null}) {"Acesso revogado"}
        val packet=SignedPacket.seal(snapshot(),identity.keys().private,DeviceIdentity.publicKey(grant.publicCode),grant.id)
        check(FamilyStore(context).all().any {it.id==grant.id && it.revokedAt==null})
        val file=File(root,"${grant.id.take(16)}-${UUID.randomUUID()}.lmb")
        check(root.usableSpace>packet.size*2L+1024*1024) {"Espaço insuficiente"}
        atomic(file,packet)
        val verifiedHash=hash(file)
        check(MessageDigest.getInstance("SHA-256").digest(packet).joinToString("") {"%02x".format(it)}==verifiedHash)
        db.backupDeliveries().save(BackupDelivery(hash=verifiedHash,recipient=grant.id,createdAt=System.currentTimeMillis(),bytes=file.length(),path=file.name))
        root.listFiles {candidate->candidate.name.startsWith("${grant.id.take(16)}-") && candidate.extension=="lmb"}
            ?.sortedByDescending {it.lastModified()}?.drop(3)?.forEach {it.delete()}
        // Only reports local creation. Transfer and successful restore require separate receipts.
        file
    }
    suspend fun acknowledgeReceipt(sender:String,packetHash:String):BackupDelivery = withContext(Dispatchers.IO) {
        require(packetHash.matches(Regex("[a-f0-9]{64}")))
        synchronized(FamilyStore.lock) {
            check(FamilyStore(context).all().any {it.id==sender && it.revokedAt==null}) {"Acesso revogado"}
            kotlinx.coroutines.runBlocking {db.withTransaction {
                val issued=checkNotNull(db.backupDeliveries().get(packetHash)) {"Pacote desconhecido"}
                check(issued.recipient==sender) {"Destinatário incorreto"}
                if(issued.receivedAt!=null) issued else issued.copy(receivedAt=System.currentTimeMillis()).also {
                    db.backupDeliveries().save(it)
                    db.records().audit(Audit(actor=sender,action="BACKUP_RECEIPT_VERIFIED",entityId=packetHash))
                }
            }}
        }
    }
    suspend fun verify(packet:ByteArray,sourceCode:String):Map<String,ByteArray> = withContext(Dispatchers.IO) {
        val plain=SignedPacket.open(packet,DeviceIdentity.publicKey(sourceCode),identity.keys().private,identity.id())
        SnapshotArchive.unpack(plain).also {validate(it)}
    }
    private fun validate(files:Map<String,ByteArray>) {
        val data=JSONObject(checkNotNull(files["records.json"]).toString(Charsets.UTF_8))
        require(data.getInt("schema") in 1..4 && data.getLong("createdAt")>=0)
        if(data.getInt("schema")>=4) {
            require(data.getJSONObject("preferences").has("revision") && data.getJSONObject("help").has("revision"))
        }
        if(data.getInt("schema")>=2) require(data.getString("sourceEpoch").length in 1..100)
        readRoutinePlans(data)
        require(data.optString("photoLabel","").length<=200)
        if(data.has("preferences")) require(data.get("preferences") is JSONObject)
        data.optJSONObject("preferences")?.let {settings ->
            listOf("voice","images","largeText").forEach {require(settings.get(it) is Boolean)}
            revision(settings)
        }
        readSessions(data)
        readHelp(data)
        readProgress(data)
        listOf("reminders","memories","attempts","progress","audit").forEach {require(data.getJSONArray(it).length()<=10000)}
        val ids=mutableSetOf<String>()
        val rows=data.getJSONArray("reminders")
        for(i in 0 until rows.length()) {
            val r=rows.getJSONObject(i);require(ids.add(r.getString("id")) && r.getString("id").length<=150)
            require(r.getString("title").length in 1..120 && r.getString("notes").length<=2000 && r.getString("steps").length<=4000)
            require(r.getString("kind") in setOf("MEDICATION","APPOINTMENT"));DoseState.valueOf(r.getString("state"))
            java.time.ZoneId.of(r.getString("zone"));java.time.LocalTime.parse(r.getString("time"))
            require(r.getInt("repeatLimit") in 1..10 && r.getInt("repeatMinutes") in 1..1440 && r.getInt("alerts") in 0..10)
            val configuration=r.optString("configuration","");require(configuration.length<=12000)
            if(configuration.isNotBlank())RoutineJson.decode(JSONObject(configuration))
            if(r.has("retired"))require(r.get("retired") is Boolean)
        }
        val memories=data.getJSONArray("memories")
        for(i in 0 until memories.length()) {val r=memories.getJSONObject(i);require(r.getString("title").length in 1..200);revision(r);require(files.containsKey("audio/${r.getString("path")}"))}
        require((files["personal.jpg"]?.size ?: 0)<=8*1024*1024)
        readAppointmentAlerts(data)
    }
    suspend fun restore(packet:ByteArray,sourceCode:String,confirmed:Boolean) = withContext(Dispatchers.IO) {
        require(confirmed) {"Confirmação explícita necessária"}
        val files=verify(packet,sourceCode)
        val data=JSONObject(files.getValue("records.json").toString(Charsets.UTF_8))
        val settings=data.optJSONObject("preferences")?.let {
            PortablePreferences(voice=it.getBoolean("voice"),images=it.getBoolean("images"),largeText=it.getBoolean("largeText"),revision=revision(it))
        }
        val sessions=readSessions(data)
        val help=readHelp(data)
        val appointmentAlerts=readAppointmentAlerts(data)
        val routinePlans=readRoutinePlans(data)
        val rows=(0 until data.getJSONArray("reminders").length()).map {i->data.getJSONArray("reminders").getJSONObject(i).let {r->
            Reminder(id=r.getString("id"),title=r.getString("title"),at=r.getLong("at"),kind=r.getString("kind"),notes=r.getString("notes"),
                zone=r.getString("zone"),daily=r.getBoolean("daily"),time=r.getString("time"),steps=r.getString("steps"),state=r.getString("state"),
                confirmedAt=if(r.isNull("confirmedAt"))null else r.getLong("confirmedAt"),alerts=r.getInt("alerts"),revision=r.getLong("revision"),
                repeatLimit=r.getInt("repeatLimit"),repeatMinutes=r.getInt("repeatMinutes"),planId=r.getString("planId"),snoozeUntil=if(r.isNull("snoozeUntil"))null else r.getLong("snoozeUntil"),schedulingEnabled=false,
                configuration=r.optString("configuration",""),retired=r.optBoolean("retired",false))
        }}
        val memories=(0 until data.getJSONArray("memories").length()).map {i->data.getJSONArray("memories").getJSONObject(i).let {r->
            MemoryRecord(r.getString("id"),r.getString("title"),r.getString("path"),r.getString("transcript"),r.getLong("createdAt"),revision(r))}}
        val attempts=(0 until data.getJSONArray("attempts").length()).map {i->data.getJSONArray("attempts").getJSONObject(i).let {r->
            Attempt(r.getString("id"),r.getString("category"),r.getInt("level"),r.getBoolean("correct"),r.getInt("hints"),r.getLong("durationMs"),r.getLong("at"),r.getInt("policy"),r.optString("sessionId",""),r.optString("exerciseId",""))}}
        require(attempts.all {it.level in 1..5 && it.hints in 0..2 && it.durationMs>=0})
        val progress=readProgress(data)
        val audit=(0 until data.getJSONArray("audit").length()).map {i->data.getJSONArray("audit").getJSONObject(i).let {r->Audit(r.getString("id"),r.getString("actor"),r.getString("action"),r.getString("entityId"),r.getLong("at"))}}
        val before=snapshot()
        atomic(File(root,"before-restore-${System.currentTimeMillis()}.lmb"),SignedPacket.seal(before,identity.keys().private,identity.keys().public,identity.id()))
        val audioRoot=File(context.filesDir,"audio").apply {mkdirs()}
        val staged=mutableListOf<File>()
        var committed=false
        val scheduler=ReminderScheduler(context)
        val previous=db.records().allReminders()
        val previousAppointmentAlerts=db.appointmentAlerts().all()
        try {
            // Commit a pointer to an immutable staged photo with the rest of the dataset.
            val photoPath=files["personal.jpg"]?.let {bytes->
                val file=File(context.filesDir,"personal-${UUID.randomUUID()}.jpg")
                staged+=file;atomic(file,bytes);file.name
            } ?: ""
            val remapped=memories.map {r->
                val name="${UUID.randomUUID()}.pcm";val file=File(audioRoot,name)
                atomic(file,files.getValue("audio/${r.path}"));staged+=file;r.copy(path=name)
            }
            db.withTransaction {
                db.records().clearReminders();db.records().clearMemories();db.records().clearProgress();db.records().clearAttempts()
                db.appointmentAlerts().clear();appointmentAlerts.forEach {db.appointmentAlerts().save(it)}
                db.routinePlans().clear();routinePlans.forEach {db.routinePlans().save(it)}
                db.sync().save(SourceDataset(epoch=UUID.randomUUID().toString()))
                db.sync().save(CacheSource(sourceCode=sourceCode,epoch=data.optString("sourceEpoch",""),snapshotAt=data.getLong("createdAt"),receivedAt=System.currentTimeMillis()))
                db.sync().clearSettingsSnapshot()
                if(data.getInt("schema")>=4) {
                    val preferences=checkNotNull(settings)
                    val helpSettings=data.getJSONObject("help")
                    db.sync().save(SourceSettingsSnapshot(sourceCode=sourceCode,epoch=data.getString("sourceEpoch"),snapshotAt=data.getLong("createdAt"),
                        voice=preferences.voice,images=preferences.images,largeText=preferences.largeText,preferencesRevision=preferences.revision,
                        helpTimeoutMs=helpSettings.getLong("timeoutMs"),helpRevision=revision(helpSettings)))
                }
                db.training().clear();sessions.forEach {db.training().save(it)}
                db.help().clearAttempts();db.help().clearCalls()
                help?.let {(calls,attempts,timeout) ->
                    calls.forEach {c -> db.help().save(if(c.state in setOf("QUEUED","DELIVERED","ACCEPTED"))
                        c.copy(state="CANCELLED",closedAt=System.currentTimeMillis()) else c)}
                    attempts.forEach {a -> db.help().save(if(a.finishedAt==null)
                        a.copy(result="RESTORED_CANCELLED",finishedAt=System.currentTimeMillis()) else a)}
                    db.help().save(HelpSettings(timeoutMs=timeout,revision=revision(data.getJSONObject("help"))))
                }
                rows.forEach {db.records().saveReminder(it)};remapped.forEach {db.records().saveMemory(it)}
                progress.forEach {db.records().saveProgress(it)};attempts.forEach {db.records().addAttempt(it)}
                db.records().savePhoto(PersonalPhoto(path=photoPath,label=data.optString("photoLabel","")))
                settings?.let {db.records().savePreferences(it)}
                audit.forEach {db.records().audit(it)}
                db.records().audit(Audit(actor="LOCAL_AUTHENTICATED",action="RESTORE_ALARMS_NOT_ACTIVATED",entityId=UUID.randomUUID().toString()))
            }
            committed=true
            previous.forEach {runCatching {scheduler.cancel(it.id)}}
            previousAppointmentAlerts.forEach {runCatching {scheduler.cancelAppointmentAlert(it.id)}}
            // Restore never activates synthetic or stale alarms; explicit review is required afterwards.
        } catch(e:Exception) {if(!committed)staged.forEach {it.delete()};throw e}
    }
    fun hash(file:File):String {
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().use {input ->
            val buffer=ByteArray(8192)
            while(true) {val n=input.read(buffer);if(n<0)break;digest.update(buffer,0,n)}
        }
        return digest.digest().joinToString("") {"%02x".format(it)}
    }
    private fun readRoutinePlans(data:JSONObject):List<RoutinePlan> {
        if(!data.has("routinePlans")) {require(data.getInt("schema")<3);return emptyList()}
        val array=data.getJSONArray("routinePlans");require(array.length()<=10000)
        val plans=(0 until array.length()).map {index ->array.getJSONObject(index).let {p ->
            val draft=RoutineJson.decode(p.getJSONObject("draft"))
            RoutinePlan(p.getString("id"),p.getLong("revision"),RoutineJson.encode(draft).toString(),false)
        }}
        require(plans.map {it.id}.toSet().size==plans.size && plans.all {it.id.length in 1..150 && it.revision>0})
        return plans
    }
    private fun readSessions(data:JSONObject):List<TrainingSession> {
        if(!data.has("sessions")) return emptyList()
        val array=data.getJSONArray("sessions");require(array.length()<=10000)
        val sessions=(0 until array.length()).map {i -> array.getJSONObject(i).let {s ->
            TrainingSession(id=s.getString("id"),category=s.getString("category"),startedAt=s.getLong("startedAt"),
                endedAt=if(s.isNull("endedAt"))null else s.getLong("endedAt"),activeMillis=s.getLong("activeMillis"),
                targetMillis=s.getLong("targetMillis"),round=s.getInt("round"),level=s.getInt("level"),hints=s.getInt("hints"),
                streak=s.getInt("streak"),correct=s.getInt("correct"),errors=s.getInt("errors"),showing=s.getBoolean("showing"),
                paused=true,attemptMillis=s.getLong("attemptMillis"),policy=s.getInt("policy"))
        }}
        require(sessions.map {it.id}.toSet().size==sessions.size && sessions.count {it.endedAt==null}<=1)
        require(sessions.all {it.id.length in 1..150 && it.category in setOf("Cotidiano","Palavras","Atenção","Visual","Pessoal") &&
            it.startedAt>=0 && (it.endedAt==null || it.endedAt>=it.startedAt) && it.activeMillis>=0 && it.targetMillis in 300_000..900_000 &&
            it.round>=0 && it.level in 1..5 && it.hints in 0..2 && it.streak in 0..2 && it.correct>=0 && it.errors>=0 &&
            it.attemptMillis in 0..it.activeMillis && it.policy==1})
        sessions.fold(0L) {total,session->Math.addExact(total,session.activeMillis)}
        return sessions
    }
    private fun readProgress(data:JSONObject):List<Progress> {
        val array=data.getJSONArray("progress");require(array.length()<=10000)
        val rows=(0 until array.length()).map {i -> array.getJSONObject(i).let {Progress(it.getString("id"),it.getInt("step"))}}
        require(rows.map {it.id}.toSet().size==rows.size)
        require(rows.all {p -> p.id.length in 1..200 && p.step in 0..1000 &&
            (!p.id.startsWith("training:") || when(p.id.substringAfterLast(':')) {
                "level" -> p.step in 1..5; "hints","streak" -> p.step in 0..2; else -> true
            })})
        return rows
    }
    private fun readAppointmentAlerts(data:JSONObject):List<AppointmentAlert> {
        if(!data.has("appointmentAlerts"))return emptyList()
        val rows=data.getJSONArray("appointmentAlerts");require(rows.length()<=40000)
        val reminders=data.getJSONArray("reminders")
        val parents=(0 until reminders.length()).associate {i -> reminders.getJSONObject(i).let {it.getString("id") to it}}
        val alerts=(0 until rows.length()).map {i -> rows.getJSONObject(i).let {a ->
            AppointmentAlert(id=a.getString("id"),reminderId=a.getString("reminderId"),kind=a.getString("kind"),at=a.getLong("at"),
                state=a.getString("state"),attemptedAt=if(a.isNull("attemptedAt"))null else a.getLong("attemptedAt"),
                notificationRequestedAt=if(a.isNull("notificationRequestedAt"))null else a.getLong("notificationRequestedAt"))}}
        require(alerts.map {it.id}.toSet().size==alerts.size)
        require(alerts.all {a ->
            val parent=parents[a.reminderId]
            parent!=null && parent.getString("kind")=="APPOINTMENT" &&
                (a.id=="${a.reminderId}:${a.kind}" || (a.id.length==36 && runCatching {UUID.fromString(a.id).toString()==a.id}.getOrDefault(false))) &&
                a.kind in setOf("START","DAY_BEFORE","PREPARE","LEAVE") && a.at<=parent.getLong("at") && a.at>=0 &&
                a.state in setOf("PENDING","MISSED","REQUESTED","UNAVAILABLE","CANCELLED") &&
                (a.notificationRequestedAt==null || a.attemptedAt!=null)
        })
        return alerts
    }
    private fun readHelp(data:JSONObject):Triple<List<HelpCall>,List<HelpAttempt>,Long>? {
        if(!data.has("help")) return null
        val help=data.getJSONObject("help");revision(help);val timeout=help.getLong("timeoutMs");require(timeout in 30_000..900_000)
        val callArray=help.getJSONArray("calls");val attemptArray=help.getJSONArray("attempts")
        require(callArray.length()<=10000 && attemptArray.length()<=30000)
        val calls=(0 until callArray.length()).map {i -> callArray.getJSONObject(i).let {c ->
            HelpCall(id=c.getString("id"),createdAt=c.getLong("createdAt"),admins=c.getString("admins"),timeoutMs=c.getLong("timeoutMs"),
                adminIndex=c.getInt("adminIndex"),deadlineAt=c.getLong("deadlineAt"),state=c.getString("state"),
                acceptedBy=if(c.isNull("acceptedBy"))null else c.getString("acceptedBy"),closedAt=if(c.isNull("closedAt"))null else c.getLong("closedAt"))}}
        val attempts=(0 until attemptArray.length()).map {i -> attemptArray.getJSONObject(i).let {a ->
            HelpAttempt(id=a.getString("id"),requestId=a.getString("requestId"),adminId=a.getString("adminId"),attemptIndex=a.getInt("attemptIndex"),
                startedAt=a.getLong("startedAt"),deadlineAt=a.getLong("deadlineAt"),receivedAt=if(a.isNull("receivedAt"))null else a.getLong("receivedAt"),
                finishedAt=if(a.isNull("finishedAt"))null else a.getLong("finishedAt"),result=a.getString("result"))}}
        val ids=calls.map {it.id}.toSet()
        require(ids.size==calls.size && attempts.map {it.id}.toSet().size==attempts.size)
        require(calls.all {c -> c.id.length in 1..150 && c.createdAt>=0 && c.timeoutMs in 30_000..900_000 && c.adminIndex in 0..3 &&
            c.admins.length<=500 && c.admins.split(',').size<=3 && c.state in setOf("QUEUED","DELIVERED","ACCEPTED","RESOLVED","UNANSWERED","CANCELLED")})
        require(attempts.all {a -> a.id.length in 1..200 && a.requestId in ids && a.adminId.length in 1..150 && a.attemptIndex in 0..2 &&
            a.startedAt>=0 && a.result.length in 1..80})
        return Triple(calls,attempts,timeout)
    }
    private fun atomic(file:File,data:ByteArray) {
        val atomic=AtomicFile(file);val out=atomic.startWrite()
        try {out.write(data);atomic.finishWrite(out)} catch(e:Exception) {atomic.failWrite(out);throw e}
    }
}
