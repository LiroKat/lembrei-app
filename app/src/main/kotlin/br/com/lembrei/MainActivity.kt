package br.com.lembrei

import android.os.Bundle
import android.content.Intent
import androidx.compose.runtime.mutableIntStateOf
import android.view.WindowManager
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.biometric.BiometricPrompt
import androidx.biometric.BiometricManager.Authenticators
import androidx.core.content.ContextCompat
import br.com.lembrei.ui.LembreiScreen

class MainActivity : FragmentActivity() {
    private val model: MainViewModel by viewModels()
    private val launchSequence=mutableIntStateOf(0)
    private var reminderId:String?=null
    private var appointmentKind:String?=null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        reminderId=savedInstanceState?.getString("routeId") ?: intent.getStringExtra("reminderId")
        appointmentKind=if(savedInstanceState?.containsKey("routeKind")==true)savedInstanceState.getString("routeKind")
            else intent.getStringExtra("appointmentKind")
        launchSequence.intValue=savedInstanceState?.getInt("routeSequence") ?: 0
        setContent {LembreiScreen(model,reminderId,appointmentKind,launchSequence.intValue,::authenticate)}
    }
    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("reminderId")?.let {
            reminderId=it;appointmentKind=intent.getStringExtra("appointmentKind");launchSequence.intValue++
        }
    }
    override fun onSaveInstanceState(outState:Bundle) {
        outState.putString("routeId",reminderId)
        outState.putString("routeKind",appointmentKind)
        outState.putInt("routeSequence",launchSequence.intValue)
        super.onSaveInstanceState(outState)
    }
    private fun authenticate(done: (Boolean) -> Unit) {
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { model.authenticateAdmin(); done(true) }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { done(false) }
        })
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Modo família do Lembrei!")
            .setSubtitle("Confirme sua identidade neste aparelho")
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL).build())
    }
    override fun onStart() {
        super.onStart()
        model.reconcileRoutineOnEntry()
    }
    override fun onStop() {
        (application as LembreiApp).foregroundLan.close()
        (application as LembreiApp).foregroundRemote.close()
        model.lockAdmin();super.onStop()
    }
}
