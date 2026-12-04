package br.com.lembrei

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import br.com.lembrei.data.*
import br.com.lembrei.domain.*
import br.com.lembrei.routine.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.time.*
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as LembreiApp
    private val records = app.db.records()
    val reminders = records.reminders().map {rows->rows.filterNot {it.retired}}.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val routineStore=RoutineStore(app,app.db)
    val routinePlans=routineStore.observe().stateIn(viewModelScope,SharingStarted.WhileSubscribed(5000),emptyList())
    val memories = records.memories().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val attempts = records.attempts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val audit = records.auditEvents().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val personalPhoto = records.personalPhoto().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val preferences = app.preferences.flow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Preferences())
    val profile = app.profile.flow.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val helpCalls = app.db.help().observeCalls().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val helpStore=br.com.lembrei.family.HelpStore(app,app.db)
    private var helpAdvancer:Job?=null
    val message = MutableStateFlow<String?>(null)
    val progress = MutableStateFlow(0)
    val scheduler = ReminderScheduler(app)
    private var adminExpires = 0L
    private var adminExpiryJob: Job? = null
    val adminUnlocked=MutableStateFlow(false)
    fun authenticateAdmin() {
        adminExpiryJob?.cancel()
        adminExpires = android.os.SystemClock.elapsedRealtime() + 5 * 60_000
        adminUnlocked.value=true
        adminExpiryJob=viewModelScope.launch { delay(5 * 60_000L); lockAdmin() }
    }
    fun lockAdmin() { adminExpiryJob?.cancel(); adminExpiryJob=null; adminExpires = 0;adminUnlocked.value=false }
    private fun requireAdmin() {
        if (adminExpires <= android.os.SystemClock.elapsedRealtime()) lockAdmin()
        check(adminUnlocked.value) { "Autentique novamente o modo família" }
    }
    private fun task(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: CancellationException) { throw e }
        catch (_: Exception) { message.value = "Não foi possível concluir. Confira os dados e tente novamente." }
    }
    fun savePreferences(value: Preferences) = task { app.preferences.save(value) }
    fun saveRoutine(draft:RoutineDraft,existing:RoutineEntry?=null)=task {
        requireAdmin()
        check(app.profile.flow.first().role==DeviceRole.USER) {"O familiar deve enviar a configuração à origem"}
        if(existing==null)routineStore.create(draft)
        else routineStore.update(existing.id,existing.revision,draft)
        message.value="Configuração salva neste aparelho. Os avisos dependem das permissões do Android."
    }
    fun reconcileRoutineOnEntry()=task {
        if(app.profile.flow.first().role==DeviceRole.USER)routineStore.reconcile()
    }
    fun selectRole(role: DeviceRole) = task {
        check(profile.value != null) { "Aguarde carregar o perfil" }
        val previousRole=app.profile.flow.first().role
        if(role == DeviceRole.ADMIN || previousRole != null) requireAdmin()
        app.foregroundLan.close()
        app.foregroundRemote.close()
        br.com.lembrei.family.SourceConnectionService.stop(app)
        // Block source mutations before suspending; repeat on return to recover an interrupted transition.
        if(role==DeviceRole.ADMIN)app.profile.select(DeviceRole.ADMIN)
        if(role == DeviceRole.ADMIN || previousRole==DeviceRole.ADMIN) {
            val suspended=app.db.withTransaction {
                app.db.routinePlans().all().forEach {app.db.routinePlans().save(it.copy(schedulingEnabled=false))}
                records.allReminders().onEach { records.saveReminder(it.copy(schedulingEnabled=false)) }
            }
            suspended.forEach {scheduler.cancel(it.id)}
            AppointmentAlertStore(app,app.db).cancelAll()
            requireAdmin()
        }
        if(role==DeviceRole.USER)withContext(Dispatchers.IO) {br.com.lembrei.backup.AutomaticBackupScheduler.cancel(app)}
        app.profile.select(role)
        if(role == DeviceRole.USER) lockAdmin()
    }
    fun addReminder(title: String, notes: String, date: String, time: String, medication: Boolean, daily: Boolean, steps: String,
        dayBefore:Boolean=false,prepareMinutes:Int?=null,leaveMinutes:Int?=null) = task {
        requireAdmin()
        check(app.profile.flow.first().role == DeviceRole.USER) { "O aparelho familiar deve enviar um comando à origem" }
        require(title.trim().length in 1..120 && notes.length <= 2000 && steps.length <= 4000)
        val zone = ZoneId.systemDefault()
        val localTime = LocalTime.parse(time)
        val now = Instant.now()
        val at = if(daily && medication) nextDaily(localTime, zone, now) else LocalDate.parse(date).atTime(localTime).atZone(zone).toInstant()
        require(at > now) { "Escolha um horário futuro" }
        val row = Reminder(title=title.trim(), notes=notes.trim(), at=at.toEpochMilli(),
            kind=if(medication) "MEDICATION" else "APPOINTMENT", daily=daily && medication, time=time, zone=zone.id, steps=steps)
        app.db.withTransaction {
            records.saveReminder(row)
            if(!medication)AppointmentAlertStore(app,app.db).configure(row.id,dayBefore,prepareMinutes,leaveMinutes)
            records.audit(Audit(actor="LOCAL_AUTHENTICATED", action="CREATE", entityId=row.id))
        }
        if(medication)scheduler.schedule(row) else AppointmentAlertStore(app,app.db).reconcile()
        message.value = "Lembrete salvo. A precisão depende das permissões do aparelho."
    }
    fun respond(id: String, action: DoseAction) = task {
        check(app.profile.flow.first().role == DeviceRole.USER) { "Somente a usuária registra a própria resposta" }
        app.db.withTransaction {
            val row = records.reminder(id) ?: return@withTransaction
            val state = row.toOccurrence().respond(action, System.currentTimeMillis())
            val updated = row.copy(state=state.state.name, confirmedAt=state.confirmedAt, snoozeUntil=state.snoozeUntil, revision=row.revision+1)
            records.saveReminder(updated)
            records.audit(Audit(actor="USER", action=action.name, entityId=id))
            if (action == DoseAction.CONFIRM) { scheduler.cancel(id); ensureNext(app.db, row, System.currentTimeMillis(), scheduler) }
            else if(action == DoseAction.NOT_YET) {
                if(updated.at > System.currentTimeMillis()) scheduler.schedule(updated)
                else message.value="Relato corrigido. Para receber outro aviso desta ocorrência, use Adiar."
            }
        }
    }
    fun snooze(id: String, minutes: Int) = task {
        check(app.profile.flow.first().role == DeviceRole.USER) { "Avisos só podem ser adiados no aparelho da usuária" }
        app.db.withTransaction {
            val row = records.reminder(id) ?: return@withTransaction
            check(!row.retired && row.toDraft().permitsSnooze(minutes)) { "Este adiamento não está disponível para o lembrete" }
            val state = row.toOccurrence().snooze(System.currentTimeMillis(), minutes)
            val updated = row.copy(snoozeUntil=state.snoozeUntil, alerts=0, revision=row.revision+1)
            records.saveReminder(updated); records.audit(Audit(actor="USER", action="SNOOZE_$minutes", entityId=id)); scheduler.schedule(updated)
        }
    }
    fun loadProgress(id: String) = task { progress.value = records.progress(id)?.step ?: 0 }
    fun setProgress(id: String, step: Int) = task { require(step >= 0); records.saveProgress(Progress(id, step)); progress.value=step }
    suspend fun saveMemory(title: String, transcript: String, file: File) {
        require(title.trim().isNotEmpty() && title.length <= 200)
        val root = File(app.filesDir,"audio").canonicalFile
        app.db.withTransaction {
            require(file.canonicalFile.parentFile == root && file.isFile && file.length() > 0)
            if(!records.referencesAudio(file.name))
                records.saveMemory(MemoryRecord(title=title.trim(), transcript=transcript, path=file.name))
        }
        message.value="Gravação salva neste aparelho."
    }
    fun deleteMemory(record: MemoryRecord) = task {
        val file = File(File(app.filesDir, "audio"), record.path)
        require(file.canonicalFile.parentFile == File(app.filesDir,"audio").canonicalFile)
        records.deleteMemory(record.id)
        // An unreferenced private file is safer than a live row pointing to a deleted recording.
        app.db.withTransaction {
            if(!records.referencesAudio(file.name) && file.exists() && !file.delete())
                message.value="Registro removido da lista; o arquivo privado aguarda limpeza."
        }
    }
    suspend fun renameMemory(record:MemoryRecord,title:String) {
        requireAdmin()
        br.com.lembrei.family.SourceMetadataStore(app,app.db).renameMemory(record.id,record.revision,title)
        message.value="Nome corrigido neste aparelho. A gravação original foi preservada."
    }
    fun savePersonalPhoto(file: File) = task {
        require(file.canonicalFile.parentFile == app.filesDir.canonicalFile && file.isFile && file.length() in 1..8*1024*1024)
        records.savePhoto(PersonalPhoto(path=file.name))
    }
    fun savePersonalPhotoLabel(label: String) = task {
        require(label.trim().length in 1..120)
        app.db.withTransaction {
            val photo = checkNotNull(records.currentPhoto())
            records.savePhoto(photo.copy(label=label.trim()))
        }
    }
    fun attempt(category: String, level: Int, correct: Boolean, hints: Int, durationMs: Long) = task {
        require(level in 1..5 && hints in 0..2 && durationMs >= 0)
        records.addAttempt(Attempt(category=category, level=level, correct=correct, hints=hints, durationMs=durationMs))
    }
    suspend fun trainingPolicy(category:String):TrainingState = TrainingState(
        level=records.progress("training:$category:level")?.step ?: 1,
        hints=records.progress("training:$category:hints")?.step ?: 0,
        streak=records.progress("training:$category:streak")?.step ?: 0)
    fun saveTrainingPolicy(category:String,state:TrainingState)=task {
        app.db.withTransaction {
            records.saveProgress(Progress("training:$category:level",state.level))
            records.saveProgress(Progress("training:$category:hints",state.hints))
            records.saveProgress(Progress("training:$category:streak",state.streak))
        }
    }
    fun pauseTraining(id:String)=task { TrainingStore(app.db).pause(id) }
    fun openLocalConnection()=task {
        requireAdmin()
        app.foregroundLan.open(viewModelScope)
    }
    fun requestHelp()=task {
        check(app.profile.flow.first().role==DeviceRole.USER)
        try {helpStore.create()} catch(e:CancellationException) {throw e}
        catch(_:Exception) { /* The help screen keeps its explicit not-delivered state and phone fallback. */ }
    }
    fun cancelHelp(id:String)=task {
        check(app.profile.flow.first().role==DeviceRole.USER)
        helpStore.cancel(id)
    }
    fun helpForeground(active:Boolean) {
        helpAdvancer?.cancel();helpAdvancer=null
        if(active) helpAdvancer=viewModelScope.launch {
            while(isActive) {
                if(app.profile.flow.first().role==DeviceRole.USER) runCatching {helpStore.advance()}
                delay(1_000)
            }
        }
    }
    suspend fun configureHelpTimeout(seconds:Int,baseRevision:Long):br.com.lembrei.family.HelpSettings {
        requireAdmin();check(app.profile.flow.first().role==DeviceRole.USER)
        val saved=br.com.lembrei.family.SourceMetadataStore(app,app.db).updateHelpTimeout(baseRevision,seconds*1_000L)
        message.value="Prazo de ajuda salvo para os próximos pedidos."
        return saved
    }
    fun enableReviewedAlarms()=task {
        requireAdmin()
        check(app.profile.flow.first().role == DeviceRole.USER) { "Avisos só podem ser ativados no aparelho da usuária" }
        routineStore.reviewRestoredAlarms()
        message.value="Avisos futuros revisados. Os antigos não serão disparados em sequência."
    }
}
