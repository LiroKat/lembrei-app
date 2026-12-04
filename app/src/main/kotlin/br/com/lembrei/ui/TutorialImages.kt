package br.com.lembrei.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import br.com.lembrei.*
import br.com.lembrei.domain.Tutorial
import br.com.lembrei.domain.tutorials

@Composable private fun installedBuild(packageId: String): Long? {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var build by remember(packageId, owner) { mutableStateOf<Long?>(null) }
    DisposableEffect(context, owner, packageId) {
        @Suppress("DEPRECATION")
        fun refresh() {
            build = if (packageId.isEmpty() || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) null
                else try { PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(packageId, 0)) }
                catch (_: PackageManager.NameNotFoundException) { null }
                catch (_: SecurityException) { null }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
            if (event == Lifecycle.Event.ON_PAUSE) build = null
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.data?.schemeSpecificPart == packageId) refresh()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        owner.lifecycle.addObserver(observer)
        refresh()
        onDispose { owner.lifecycle.removeObserver(observer); context.unregisterReceiver(receiver) }
    }
    return build
}

@Composable internal fun currentTutorialImage(guide: Tutorial, step: Int): ReviewedTutorialImage? {
    val build = installedBuild(guide.externalPackage)
    return guide.reviewedImage(step, guide.externalPackage, build)
}

@Composable internal fun TutorialImageContent(image: ReviewedTutorialImage?, showImages: Boolean) {
    if (image == null) {
        Text("Use este roteiro com um familiar. A tela desta etapa ainda precisa de revisão para o aplicativo deste aparelho.")
    } else if (showImages) {
        Image(painterResource(image.drawable), image.description, modifier = Modifier.fillMaxWidth())
    }
}

@Composable internal fun LocalTutorialReview() {
    var opened by remember { mutableStateOf(false) }
    LargeButton(if (opened) "Fechar revisão dos guias" else "Revisar guias deste aparelho") { opened = !opened }
    if (opened) tutorials.groupBy { it.externalPackage }.forEach { (pkg, guides) ->
        key(pkg) {
            val build = installedBuild(pkg)
            guides.forEach { guide ->
                val missing = guide.steps.indices.filter { guide.reviewedImage(it, pkg, build) == null }
                Text(if (missing.isEmpty()) "${guide.title} — todas as etapas conferidas neste aparelho."
                    else "${guide.title} — revisar etapas ${missing.joinToString { (it + 1).toString() }}.")
            }
        }
    }
}
