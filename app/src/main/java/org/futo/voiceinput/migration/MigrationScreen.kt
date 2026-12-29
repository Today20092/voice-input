package org.futo.voiceinput.migration

import android.util.Log
import org.futo.voiceinput.diagnostics.DiagnosticFailure

import android.app.Activity
import android.app.job.JobScheduler
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.futo.voiceinput.R
import org.futo.voiceinput.downloader.DownloadScreen
import org.futo.voiceinput.downloader.EXAMPLE_MODELS
import org.futo.voiceinput.downloader.ModelInfo
import org.futo.voiceinput.downloader.ModelItem
import org.futo.voiceinput.isUsingTfliteLegacy
import org.futo.voiceinput.settings.IS_ALREADY_PAID
import org.futo.voiceinput.settings.MODELS_MIGRATED
import org.futo.voiceinput.settings.NavigationItem
import org.futo.voiceinput.settings.useDataStore
import java.io.IOException
import org.futo.voiceinput.settings.AppPage
import org.futo.voiceinput.settings.BodyText
import org.futo.voiceinput.settings.MoreDetails
import org.futo.voiceinput.settings.PrimaryButton
import org.futo.voiceinput.settings.SecondaryButton
import org.futo.voiceinput.settings.MessagePage
import org.futo.voiceinput.settings.MessageText
import androidx.compose.ui.res.painterResource


@Composable
fun NeedsMigration(): Boolean {
    val context = LocalContext.current
    val needsUpdate = context.isUsingTfliteLegacy()
    val wasMigrated = useDataStore(setting = MODELS_MIGRATED)
    return needsUpdate && !wasMigrated.value
}

@Composable
fun ConditionalModelUpdate() {
    val context = LocalContext.current
    if(NeedsMigration()) {
        NavigationItem(
            title = stringResource(R.string.model_update),
            subtitle = stringResource(R.string.update_requires_your_attention),
            navigate = {
                val intent = Intent(context, MigrationActivity::class.java)

                if(context !is Activity) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

                context.startActivity(intent)
            }
        )
    }
}

@Composable
fun MigrateModelScreen(files: List<ModelInfo>, proceed: () -> Unit, cancel: () -> Unit) {
    MessagePage(painterResource(R.drawable.ph_refresh), stringResource(R.string.model_update)) {
        MessageText(stringResource(R.string.model_update_notice))
        BodyText(stringResource(R.string.model_update_question))
        PrimaryButton(stringResource(R.string.update_now), proceed, icon = painterResource(R.drawable.ph_download))
        SecondaryButton(stringResource(R.string.update_later), cancel)
        MoreDetails(stringResource(R.string.download_files, files.size)) {
            files.forEach { ModelItem(model = it, showProgress = false) }
        }
    }
}

@Composable
fun MigrateModelCompleted(onFinish: () -> Unit) {
    val isAlreadyPaid = useDataStore(IS_ALREADY_PAID)
    MessagePage(painterResource(R.drawable.ph_check), stringResource(R.string.model_update_finish_title)) {
        MessageText(stringResource(R.string.model_update_finish))
        if (isAlreadyPaid.value) MessageText(stringResource(R.string.support_thank_you_notice))
        PrimaryButton(stringResource(R.string.continue_), onFinish)
    }
}

@Composable
fun MigrateModelNoInternet(onCancel: () -> Unit, onSettings: () -> Unit) {
    MessagePage(painterResource(R.drawable.ph_warning), stringResource(R.string.model_update_network_error_title)) {
        MessageText(stringResource(R.string.model_update_network_error_1))
        BodyText(stringResource(R.string.model_update_network_error_2))
        PrimaryButton(stringResource(R.string.check_permissions), onSettings)
        SecondaryButton(stringResource(R.string.update_later), onCancel)
    }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
fun MigrateModelScreenPreview() = MigrateModelScreen(EXAMPLE_MODELS, {}, {})

@Preview(showBackground = true, showSystemUi = true)
@Composable
fun MigrateModelNoInternetPreview() = MigrateModelNoInternet({}, {})

class MigrationActivity : ComponentActivity() {
    private lateinit var modelsToDownload: List<ModelInfo>
    private val httpClient = OkHttpClient()
    private var isDownloading = false

    private fun openSettings() {
        val packageName = applicationContext.packageName
        val myAppSettings = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse(
                "package:$packageName"
            )
        )
        myAppSettings.addCategory(Intent.CATEGORY_DEFAULT)
        myAppSettings.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        applicationContext.startActivity(myAppSettings)

        cancel()
    }
    private fun updateContent() {
        setContent {
            AppPage {
                if (isDownloading) {
                    if(modelsToDownload.all { it.finished }) {
                        MigrateModelCompleted(onFinish = { finishSuccessfully() })
                    } else {
                        DownloadScreen(models = modelsToDownload)
                    }
                } else {
                    if(modelsToDownload.any { it.error }) {
                        MigrateModelNoInternet(
                            onCancel = { cancel() },
                            onSettings = { openSettings() }
                        )
                    } else {
                        MigrateModelScreen(
                            files = modelsToDownload,
                            proceed = { startDownload() },
                            cancel = { cancel() }
                        )
                    }
                }
            }
        }
    }

    private fun startDownload() {
        isDownloading = true
        updateContent()

        downloadModels(applicationContext, modelsToDownload, httpClient,
            updateContent = { lifecycleScope.launch { withContext(Dispatchers.Main) { updateContent() } } },
            onFinish = { lifecycleScope.launch { withContext(Dispatchers.Main) { downloadsFinished() } } }
        )
    }

    private fun cancel() {
        val returnIntent = Intent()
        setResult(RESULT_CANCELED, returnIntent)
        finish()
    }

    private fun finishSuccessfully() {
        val returnIntent = Intent()
        setResult(RESULT_OK, returnIntent)
        finish()
    }

    private fun downloadsFinished() {
        deleteLegacyModels(applicationContext)
        updateContent()
    }

    private fun obtainModelSizes() {
        modelsToDownload.forEach {
            val request =
                Request.Builder().method("HEAD", null).header("accept-encoding", "identity")
                    .url(it.url).build()

            httpClient.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    it.error = true
                    updateContent()
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        it.size = response.headers["content-length"]!!.toLong()
                    } catch (e: Exception) {
                        println("url failed ${it.url}")
                        println(response.headers)
                        Log.e("MigrationScreen", "Model migration failed (${DiagnosticFailure.from(e).kind})")
                        it.error = true
                    }

                    if (response.code != 200) {
                        println("Bad response code ${response.code}")
                        it.error = true
                    }
                    updateContent()
                }
            })
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val jobScheduler = applicationContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        jobScheduler.cancel(MIGRATION_JOB_ID)

        modelsToDownload = getModelsToDownload(applicationContext)

        if (modelsToDownload.isEmpty()) {
            downloadsFinished()
            finishSuccessfully()
        }

        isDownloading = false
        updateContent()

        obtainModelSizes()
    }
}
