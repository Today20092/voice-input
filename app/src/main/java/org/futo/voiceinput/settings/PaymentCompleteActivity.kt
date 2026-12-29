package org.futo.voiceinput.settings

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import org.futo.voiceinput.R
import org.futo.voiceinput.settings.pages.PaymentThankYouScreen
import org.futo.voiceinput.settings.pages.ShareFeedbackOption
import org.futo.voiceinput.startAppActivity

class PaymentCompleteActivity : ComponentActivity() {
    private fun updateContent() {
        setContent {
            AppPage {
                PaymentThankYouScreen(onExit = {
                    startAppActivity(SettingsActivity::class.java, clearTop = true)
                    finish()
                })
            }
        }
    }

    private fun onPaid(license: String) {
        lifecycleScope.launch {
            dataStore.edit {
                it[IS_ALREADY_PAID.key] = true
                it[IS_PAYMENT_PENDING.key] = false
                it[EXT_LICENSE_KEY.key] = license
            }

            repeatOnLifecycle(Lifecycle.State.STARTED) {
                updateContent()
            }
        }
    }

    private fun onInvalidKey() {
        lifecycleScope.launch {
            if(applicationContext.getSetting(IS_ALREADY_PAID)) {
                finish()
            } else {
                setContent {
                    AppPage {
                        MessagePage(painterResource(R.drawable.ph_warning), stringResource(R.string.payment_error)) {
                            MessageText(stringResource(R.string.license_check_failed))
                            SettingsCard { ShareFeedbackOption() }
                        }
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val targetData = intent.dataString
        if((targetData?.startsWith("futo-keyboard://license/") == true) || (targetData?.startsWith("futo-voice-input://license/") == true)) {
            onPaid(targetData)
        } else {
            Log.e("PaymentCompleteActivity", "futo-voice-input launched with invalid payment data")
            finish()
        }
    }

    override fun onStart() {
        super.onStart()
    }

    override fun onResume() {
        super.onResume()
    }

    override fun onRestart() {
        super.onRestart()
    }
}
