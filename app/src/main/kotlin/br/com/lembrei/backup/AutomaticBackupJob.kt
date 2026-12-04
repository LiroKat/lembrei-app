package br.com.lembrei.backup

import android.app.job.JobService
import android.app.job.JobParameters
import android.content.Context
import android.content.ComponentName
import android.app.job.JobInfo
import android.app.job.JobScheduler
import br.com.lembrei.LembreiApp
import kotlinx.coroutines.*

object AutomaticBackupScheduler {
    const val JOB_ID=24011
    fun schedule(context:Context):Boolean {
        if(AutomaticBackupStore(context).read()?.enabled!=true)return false
        val info=JobInfo.Builder(JOB_ID,ComponentName(context,AutomaticBackupJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
            .setPeriodic(15*60_000L).setBackoffCriteria(30_000,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build()
        return context.getSystemService(JobScheduler::class.java).schedule(info)==JobScheduler.RESULT_SUCCESS
    }
    fun cancel(context:Context) {
        try {AutomaticBackupStore(context).disable()}
        finally {context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)}
    }
}
class AutomaticBackupJob:JobService() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var running:Job?=null
    private var generation=0L
    override fun onStartJob(params:JobParameters):Boolean {
        val token=++generation
        running?.cancel()
        running=scope.launch {
            val success=try {AutomaticBackupRunner(this@AutomaticBackupJob,(application as LembreiApp).db).runOnce()}
            catch(e:CancellationException){throw e}
            catch(_:Exception){false}
            if(token==generation) {running=null;jobFinished(params,!success)}
        }
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean {generation++;running?.cancel();running=null;return true}
    override fun onDestroy() {generation++;scope.cancel();super.onDestroy()}
}
