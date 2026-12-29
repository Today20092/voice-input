package org.futo.voiceinput.settings.pages

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.futo.voiceinput.ENGLISH_MODELS
import org.futo.voiceinput.BuildConfig
import org.futo.voiceinput.LANGUAGE_LIST
import org.futo.voiceinput.MULTILINGUAL_MODELS
import org.futo.voiceinput.ModelData
import org.futo.voiceinput.R
import org.futo.voiceinput.modelNeedsDownloading
import org.futo.voiceinput.openURI
import org.futo.voiceinput.downloader.startRecognitionModelDownloadActivity
import org.futo.voiceinput.migration.ConditionalModelUpdate
import org.futo.voiceinput.migration.NeedsMigration
import org.futo.voiceinput.settings.DISMISS_MIGRATION_TIP
import org.futo.voiceinput.settings.ENABLE_MULTILINGUAL
import org.futo.voiceinput.settings.ENGLISH_MODEL_INDEX
import org.futo.voiceinput.settings.MODELS_MIGRATED
import org.futo.voiceinput.settings.MULTILINGUAL_MODEL_INDEX
import org.futo.voiceinput.settings.NavigationItem
import org.futo.voiceinput.settings.RowIcon
import org.futo.voiceinput.settings.ScreenTitle
import org.futo.voiceinput.settings.SettingItem
import org.futo.voiceinput.settings.SettingsCard
import org.futo.voiceinput.settings.SettingsDestination
import org.futo.voiceinput.settings.SettingsKey
import org.futo.voiceinput.settings.SettingsSeparator
import org.futo.voiceinput.settings.ScrollableList
import org.futo.voiceinput.settings.SettingsViewModel
import org.futo.voiceinput.settings.Tip
import org.futo.voiceinput.settings.useDataStore
import org.futo.voiceinput.settings.useModelLanguage
import org.futo.voiceinput.settings.useModelSelection
import org.futo.voiceinput.startModelDownloadActivity
import org.futo.voiceinput.recognition.AUTO_LANGUAGE
import org.futo.voiceinput.recognition.CatalogRefreshFailureKind
import org.futo.voiceinput.recognition.CatalogRefreshResult
import org.futo.voiceinput.recognition.CatalogSource
import org.futo.voiceinput.recognition.RecognitionCatalogRepository
import org.futo.voiceinput.recognition.PerformanceClass
import org.futo.voiceinput.recognition.RecognitionModelCard
import org.futo.voiceinput.recognition.RecognitionModelLifecycle
import org.futo.voiceinput.recognition.RecognitionModel
import org.futo.voiceinput.recognition.RecognitionModelSelection
import org.futo.voiceinput.recognition.RecognitionModelReadiness
import org.futo.voiceinput.recognition.RecognitionModelRepairReason
import org.futo.voiceinput.recognition.WHISPER_MODEL_ID
import org.futo.voiceinput.recognition.updateRecognitionModelSelection
import org.futo.voiceinput.transcribecpp.LocalGgufImportResult
import org.futo.voiceinput.transcribecpp.LocalGgufImportStore
import java.text.DateFormat
import java.util.Date

@Composable
private fun observeModelReadinessChanges(): Long {
    val revision by RecognitionModelLifecycle.invalidations.collectAsState()
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) RecognitionModelLifecycle.publishChange()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return revision
}

/** The model in use, in a few words, and whether the user must act before it can run. */
data class ModelSummary(val label: String, val needsAttention: Boolean)

@Composable
fun useModelSummary(): ModelSummary? {
    observeModelReadinessChanges()
    val context = LocalContext.current
    val selection = useModelSelection() ?: return null
    val english = ENGLISH_MODELS[useDataStore(ENGLISH_MODEL_INDEX).value.coerceIn(ENGLISH_MODELS.indices)]
    val multilingual = MULTILINGUAL_MODELS[
        useDataStore(MULTILINGUAL_MODEL_INDEX).value.coerceIn(MULTILINGUAL_MODELS.indices)]
    val multilingualEnabled = useDataStore(ENABLE_MULTILINGUAL).value
    val readiness = remember(context) {
        RecognitionModelLifecycle.create(context.filesDir, BuildConfig.BUNDLE_PARAKEET_MODEL)
    }.readiness(selection)
    val name = selectedRecognitionModelSummary(
        selection.runtimeId, readiness?.model, english, multilingual, multilingualEnabled)
    val missing = if (selection.runtimeId == WHISPER_MODEL_ID) {
        context.modelNeedsDownloading(english) ||
            (multilingualEnabled && context.modelNeedsDownloading(multilingual))
    } else readiness?.isReady != true
    val updateDismissed = readiness?.optionalUpgrade?.let {
        context.getSharedPreferences("model_upgrade_notices", 0).getBoolean("${it.id}@${it.version}", false)
    } ?: false
    return ModelSummary(
        label = when {
            missing -> "$name • ${missingModelStatus(readiness?.model?.localImported == true)}"
            readiness?.optionalUpgrade != null && !updateDismissed -> "$name • Optional update"
            else -> name
        },
        needsAttention = missing
    )
}

private const val MODELS_SHOWN_FIRST = 6
private val COMMON_LANGUAGES = listOf("en", "ar", "es", "fr")

@Composable
fun ManagedRecognitionModelCatalog() {
    val revision = observeModelReadinessChanges()
    val context = LocalContext.current
    // Wait for the saved selection before choosing the first language and what is open.
    val selection = useModelSelection() ?: return
    val catalog by remember(context) { RecognitionCatalogRepository.getInstance(context).current }.collectAsState()
    val modelLifecycle = remember(context) {
        RecognitionModelLifecycle.create(context.filesDir, BuildConfig.BUNDLE_PARAKEET_MODEL)
    }
    val selectedModel = modelLifecycle.readiness(selection)?.model
    val whisperSelected = selection.runtimeId == WHISPER_MODEL_ID
    val savedLanguage = selectedModel?.let { useModelLanguage(it) }
    var pickedLanguage by rememberSaveable { mutableStateOf<String?>(null) }
    val language = pickedLanguage ?: savedLanguage?.takeIf { it != AUTO_LANGUAGE } ?: "en"
    val languageName = recognitionLanguageName(language)
    val whisperSpeaks = LANGUAGE_LIST.any { it.id == language }

    val models = remember(catalog, language) { modelsForLanguage(catalog.cards, language) }
    val installed = remember(models, revision) { models.filter { modelLifecycle.isReady(it) }.map { it.id }.toSet() }
    var showAll by rememberSaveable(language) { mutableStateOf(false) }
    val shown = if (showAll) models else models.filterIndexed { index, model ->
        index < MODELS_SHOWN_FIRST || model.id in installed || model.id == selectedModel?.id
    }

    LanguageChoice(catalog.cards, language) { pickedLanguage = it }

    SettingsSeparator("$languageName models")
    Text("More bars mean more work for your phone.",
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (models.isEmpty()) {
        Text("There is no newer model for $languageName yet." +
            if (whisperSpeaks) " The Whisper models below can write it." else "",
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodyMedium)
    } else SettingsCard {
        shown.forEach { model ->
            key(model.id) { ManagedRecognitionModelItem(model, selectedModel?.id, modelLifecycle) }
        }
        if (shown.size < models.size) {
            SettingItem("Show all $languageName models", onClick = { showAll = true }) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    if (whisperSpeaks || whisperSelected) {
        var expanded by rememberSaveable(models.isEmpty()) { mutableStateOf(whisperSelected || models.isEmpty()) }
        SettingsCard {
            Box(Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }) {
                SettingItem("Whisper (legacy)", subtitle = "Older models. Text when you stop.",
                    onClick = { expanded = !expanded }) {
                    Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (expanded) WhisperModelOptions(whisperSelected)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanguageChoice(cards: List<RecognitionModelCard>, language: String, onSelect: (String) -> Unit) {
    val all = remember(cards) {
        // Below 1000 hours of training, Whisper is too weak to suggest.
        (cards.flatMap { it.models }.flatMap { it.languagePolicy.supportedCodes() } +
            LANGUAGE_LIST.filter { it.trainedHourCount > 1000 }.map { it.id })
            .distinct().filter { it != UNKNOWN_LANGUAGE }
            .map { it to recognitionLanguageName(it) }.sortedBy { it.second }
    }
    var open by remember { mutableStateOf(false) }
    SettingsSeparator("I speak")
    FlowRow(
        Modifier.padding(horizontal = 16.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        (COMMON_LANGUAGES + language).distinct().forEach { code ->
            FilterChip(selected = code == language, onClick = { onSelect(code) }, shape = CircleShape,
                label = { Text(recognitionLanguageName(code)) })
        }
        Box {
            FilterChip(selected = false, onClick = { open = true }, shape = CircleShape,
                label = { Text("More") },
                trailingIcon = { Icon(Icons.Default.KeyboardArrowDown, contentDescription = null) })
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                all.forEach { (code, name) ->
                    DropdownMenuItem(text = { Text(name) }, onClick = { open = false; onSelect(code) })
                }
            }
        }
    }
}

/** How much work a model is for the phone: one to three bars, or words when nobody measured it. */
@Composable
private fun LoadMeter(load: PerformanceClass) {
    val bars = when (load) {
        PerformanceClass.LIGHT -> 1
        PerformanceClass.BALANCED -> 2
        PerformanceClass.DEMANDING -> 3
        PerformanceClass.UNMEASURED -> 0
    }
    if (bars == 0) {
        Text("Not rated", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val on = MaterialTheme.colorScheme.onSurfaceVariant
    val off = MaterialTheme.colorScheme.outlineVariant
    Row(
        Modifier.semantics { contentDescription = "Work for your phone: $bars of 3" },
        horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom
    ) {
        repeat(3) { index ->
            Box(Modifier.size(width = 5.dp, height = (8 + index * 4).dp)
                .background(if (index < bars) on else off, RoundedCornerShape(2.dp)))
        }
    }
}

@Composable
private fun ModelRow(
    title: String,
    facts: String,
    load: PerformanceClass,
    installed: Boolean,
    selected: Boolean,
    onSelect: () -> Unit,
    onDetails: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) colors.secondaryContainer else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .heightIn(min = 64.dp).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // A download arrow means "not on this phone yet"; a radio button means it can be used now.
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (installed) RadioButton(selected = selected, onClick = null)
            else Icon(painterResource(R.drawable.ph_download), contentDescription = null, tint = colors.primary)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(facts, style = MaterialTheme.typography.bodySmall,
                color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
        }
        LoadMeter(load)
        IconButton(onClick = onDetails) {
            Icon(painterResource(R.drawable.ph_info), contentDescription = "Details about $title",
                tint = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun ManagedRecognitionModelItem(
    model: RecognitionModel,
    selectedModelId: String?,
    modelLifecycle: RecognitionModelLifecycle
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val bundled = modelLifecycle.isIncluded(model)
    val revision by RecognitionModelLifecycle.invalidations.collectAsState()
    val readiness = remember(model, revision) { modelLifecycle.readiness(modelLifecycle.selectionFor(model)) }
    val installed = readiness?.isReady == true
    val selected = selectedModelId == model.id
    val needsImport = !installed && model.localImported
    var showDetails by remember { mutableStateOf(false) }
    var deleteError by remember(model.id) { mutableStateOf<String?>(null) }

    ModelRow(
        title = model.fullName,
        facts = modelFacts(model, installed),
        load = model.performanceClass,
        installed = installed,
        selected = selected,
        onSelect = {
            if (installed) modelLifecycle.select(model, context::updateRecognitionModelSelection)
            else if (needsImport) showDetails = true
            else context.startRecognitionModelDownloadActivity(model)
        },
        onDetails = { showDetails = true }
    )
    if (showDetails) ModelDetailsDialog(
        presentRecognitionModel(readiness?.installedModel ?: model, installed, selected),
        onDismiss = { showDetails = false }
    ) {
        readiness?.optionalUpgrade?.let { successor ->
            Button(onClick = { context.startRecognitionModelDownloadActivity(successor) },
                modifier = Modifier.fillMaxWidth()) { Text("Update") }
        }
        if (needsImport) Text("The file is missing or damaged. Use Import a model file at the end of the page to add it again.",
            style = MaterialTheme.typography.bodyMedium)
        if ((installed || model.localImported) && !bundled) {
            if (selected) Text("You are using this model. Choose another one before you delete it.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                onClick = {
                    deleteError = null
                    lifecycleOwner.lifecycleScope.launch {
                        try {
                            modelLifecycle.delete(model, selectedModelId)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            deleteError = "The model could not be deleted. It may be in use. Try again later."
                        }
                    }
                }
            ) { Text("Delete from this phone") }
        }
        deleteError?.let {
            Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun WhisperModelRows(
    languages: String,
    models: List<ModelData>,
    setting: SettingsKey<Int>,
    whisperSelected: Boolean,
    variantSelected: Boolean
) {
    val context = LocalContext.current
    val modelIndex = useDataStore(setting)
    observeModelReadinessChanges()
    models.forEachIndexed { index, model ->
        val installed = !context.modelNeedsDownloading(model)
        val selected = whisperSelected && variantSelected && modelIndex.value == index
        var showDetails by remember(model.ggml.ggml_file) { mutableStateOf(false) }
        ModelRow(
            title = model.name,
            facts = whisperFacts(model, languages, installed),
            load = PerformanceClass.UNMEASURED,
            installed = installed,
            selected = selected,
            onSelect = {
                context.updateRecognitionModelSelection(RecognitionModelSelection(WHISPER_MODEL_ID))
                if (modelIndex.value == index && !installed) {
                    context.startModelDownloadActivity(listOf(model))
                } else {
                    modelIndex.setValue(index)
                }
            },
            onDetails = { showDetails = true }
        )
        if (showDetails) ModelDetailsDialog(
            presentWhisperModel(model, languages, installed, selected), onDismiss = { showDetails = false })
    }
}

@Composable
private fun WhisperModelOptions(whisperSelected: Boolean) {
    val multilingualEnabled = useDataStore(ENABLE_MULTILINGUAL).value
    WhisperModelRows("English", ENGLISH_MODELS, ENGLISH_MODEL_INDEX, whisperSelected, variantSelected = true)
    WhisperModelRows("Multilingual", MULTILINGUAL_MODELS, MULTILINGUAL_MODEL_INDEX, whisperSelected,
        variantSelected = multilingualEnabled)
    Text(
        stringResource(R.string.parameter_count_tip),
        modifier = Modifier.padding(16.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun ModelDetailsDialog(
    presentation: ModelPresentation,
    onDismiss: () -> Unit,
    actions: @Composable ColumnScope.() -> Unit = {}
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(presentation.title, style = MaterialTheme.typography.titleLarge) },
        text = {
            SelectionContainer {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(presentation.description, style = MaterialTheme.typography.bodyLarge)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        actions()
                        presentation.informationLinks.forEach { link ->
                            OutlinedButton(
                                onClick = { context.openURI(link.url) },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(link.label) }
                        }
                    }
                    HorizontalDivider()
                    presentation.fields.forEach { (label, value) ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(value, style = MaterialTheme.typography.bodyMedium)
                            if (label == "Model size") {
                                Text(
                                    "Size of the unpacked model files stored on your phone. Memory use while transcribing can be different.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

@Composable
fun RecognitionModelNotice(
    readiness: RecognitionModelReadiness?,
    dismissed: Boolean,
    onDownload: (RecognitionModel) -> Unit,
    onDismiss: () -> Unit
) {
    if (readiness == null) return
    if (!readiness.isReady) {
        val action = if (readiness.repairReason == RecognitionModelRepairReason.INVALID_OR_INCOMPATIBLE)
            "Repair" else "Download"
        Tip("${readiness.model.displayName}: $action required")
        TextButton(onClick = { onDownload(readiness.model) }) { Text("$action model") }
    } else if (readiness.optionalUpgrade != null && !dismissed) {
        Tip("An optional update is available for ${readiness.model.displayName}. " +
            "You can keep using the installed version.", onDismiss = onDismiss)
        TextButton(onClick = { onDownload(readiness.optionalUpgrade) }) { Text("Update model") }
    }
}

@Composable
private fun SelectedModelCard(navController: NavHostController) {
    observeModelReadinessChanges()
    val context = LocalContext.current
    val selection = useModelSelection() ?: return
    val whisper = selection.runtimeId == WHISPER_MODEL_ID
    val lifecycle = remember(context) {
        RecognitionModelLifecycle.create(context.filesDir, BuildConfig.BUNDLE_PARAKEET_MODEL)
    }
    val readiness = lifecycle.readiness(selection)
    val successor = readiness?.optionalUpgrade
    val key = successor?.let { "${it.id}@${it.version}" }
    val preferences = remember(context) { context.getSharedPreferences("model_upgrade_notices", 0) }
    val dismissed = remember(key) { mutableStateOf(key?.let { preferences.getBoolean(it, false) } ?: false) }
    val englishIndex = useDataStore(ENGLISH_MODEL_INDEX).value.coerceIn(ENGLISH_MODELS.indices)
    val multilingualIndex = useDataStore(MULTILINGUAL_MODEL_INDEX).value.coerceIn(MULTILINGUAL_MODELS.indices)
    val multilingualEnabled = useDataStore(ENABLE_MULTILINGUAL).value
    val english = ENGLISH_MODELS[englishIndex]
    val multilingual = MULTILINGUAL_MODELS[multilingualIndex]
    val legacyDownloads = (listOf(english) + if (multilingualEnabled) listOf(multilingual) else emptyList())
        .filter { context.modelNeedsDownloading(it) }
    val title = selectedRecognitionModelSummary(
        selection.runtimeId, readiness?.model, english, multilingual, multilingualEnabled)
    val needsDownload = readiness?.isReady == false || (whisper && legacyDownloads.isNotEmpty())
    val repair = readiness?.repairReason == RecognitionModelRepairReason.INVALID_OR_INCOMPATIBLE
    val needsImport = readiness != null && !readiness.isReady && readiness.model.localImported
    SettingsCard {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("In use", style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, style = MaterialTheme.typography.titleLarge)
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(if (needsDownload) R.drawable.ph_warning else R.drawable.ph_check),
                    contentDescription = null, modifier = Modifier.size(20.dp),
                    tint = if (needsDownload) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                Text(if (needsImport) "Import needed" else if (repair) "Repair needed"
                    else if (needsDownload) "Download needed" else "Ready to use",
                    style = MaterialTheme.typography.bodyMedium)
            }
            if (needsImport) {
                Text("Use Import a model file at the end of this page to add the file again.",
                    style = MaterialTheme.typography.bodyMedium)
            } else if (needsDownload) {
                Button(onClick = {
                    if (readiness != null) context.startRecognitionModelDownloadActivity(readiness.model)
                    else context.startModelDownloadActivity(legacyDownloads)
                }, modifier = Modifier.fillMaxWidth()) {
                    Text("${if (repair) "Repair" else "Download"} $title")
                }
            } else if (successor != null && !dismissed.value) {
                Text("An optional update is available. Your installed model is still usable.",
                    style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { context.startRecognitionModelDownloadActivity(successor) },
                    modifier = Modifier.fillMaxWidth()) { Text("Update model") }
                TextButton(onClick = {
                    dismissed.value = true
                    key?.let { preferences.edit().putBoolean(it, true).apply() }
                    RecognitionModelLifecycle.publishChange()
                }) { Text("Keep installed version") }
            }
        }
        val languageValue = readiness?.model?.takeIf { it.languagePolicy.selectableCodes().isNotEmpty() }
            ?.let { recognitionLanguageName(useModelLanguage(it)) }
        if (whisper || languageValue != null) NavigationItem(
            title = if (whisper) stringResource(R.string.languages) else "Recognition language",
            navigate = { navController.navigate(SettingsDestination.Languages.route) },
            icon = painterResource(R.drawable.ph_translate),
            value = languageValue
        )
    }
}

private fun catalogRefreshMessage(result: CatalogRefreshResult): String = when (result) {
    is CatalogRefreshResult.Updated -> {
        val changes = listOfNotNull(
            result.addedCount.takeIf { it > 0 }?.let { if (it == 1) "1 new model" else "$it new models" },
            result.updatedCount.takeIf { it > 0 }?.let { if (it == 1) "1 changed model" else "$it changed models" })
        if (changes.isEmpty()) "The catalog is up to date. There are no new models."
        else "Catalog updated: ${changes.joinToString(" and ")}."
    }
    is CatalogRefreshResult.NotModified -> "The catalog is up to date. There are no new models."
    is CatalogRefreshResult.Failed -> when (result.kind) {
        CatalogRefreshFailureKind.NETWORK ->
            "Could not reach the model catalog. Check your connection and try again."
        CatalogRefreshFailureKind.HTTP -> "The model catalog is not available right now. Try again later."
        CatalogRefreshFailureKind.SIZE_LIMIT -> "The downloaded catalog is too large, so it was not used."
        CatalogRefreshFailureKind.SIGNATURE ->
            "The downloaded catalog could not be verified, so it was not used."
        CatalogRefreshFailureKind.SCHEMA -> "This app version cannot use the downloaded catalog."
        CatalogRefreshFailureKind.IO -> "The catalog could not be saved. Check your free storage and try again."
        CatalogRefreshFailureKind.UNAVAILABLE -> "Catalog updates are not available in this app."
        CatalogRefreshFailureKind.ROLLBACK ->
            "The downloaded catalog is older than the current catalog, so it was not used."
    }
}

private fun Context.documentName(uri: Uri): String? = runCatching {
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
}.getOrNull()

@Composable
private fun ModelCatalogSection() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val repository = remember(context) { RecognitionCatalogRepository.getInstance(context) }
    val catalog by repository.current.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun runTask(progress: String, failure: String, action: suspend () -> String) {
        if (busy) return
        busy = true
        message = progress
        lifecycleOwner.lifecycleScope.launch {
            try {
                message = action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = failure
            } finally {
                busy = false
            }
        }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runTask("Importing the model. Keep this screen open.", "The selected file could not be imported.") {
            val result = withContext(Dispatchers.IO) {
                LocalGgufImportStore(context.filesDir).importFromUri(context, uri, context.documentName(uri))
            }
            when (result) {
                is LocalGgufImportResult.Imported -> {
                    repository.reloadInstalledModels()
                    RecognitionModelLifecycle.publishChange()
                    "Imported ${result.model.displayName}. Tap it in the list above to use it."
                }
                is LocalGgufImportResult.Rejected -> "The model was not imported. ${result.reason}"
            }
        }
    }

    SettingsCard {
        SettingItem("Check for new models",
            subtitle = catalog.lastCheckedEpochMs?.let {
                "Last checked ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))}"
            },
            disabled = busy,
            icon = { RowIcon(painterResource(R.drawable.ph_refresh)) },
            onClick = {
                runTask("Checking for new models.", "The check did not finish. Try again.") {
                    val result = repository.refresh()
                    RecognitionModelLifecycle.publishChange()
                    catalogRefreshMessage(result)
                }
            }) {}
        SettingItem("Import a model file", subtitle = "A GGUF file on this phone",
            disabled = busy,
            icon = { RowIcon(painterResource(R.drawable.ph_import)) },
            onClick = {
                // Some devices have no app that can open documents.
                runCatching { importer.launch(arrayOf("*/*")) }
                    .onFailure { message = "No file picker is available on this device." }
            }) {}
        if (catalog.source != CatalogSource.BUNDLED) {
            SettingItem("Go back to the built-in list", subtitle = "Downloaded models are kept",
                disabled = busy,
                icon = { RowIcon(painterResource(R.drawable.ph_retry)) },
                onClick = {
                    runTask("Resetting the catalog.", "The catalog could not be reset. Try again.") {
                        repository.clearRemoteCache()
                        RecognitionModelLifecycle.publishChange()
                        "Using the built-in catalog. Installed models were kept."
                    }
                }) {}
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        message?.let {
            Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium)
        }
        val skipped = catalog.skippedIncompatibleCount
        if (skipped > 0) {
            Text(if (skipped == 1) "1 newer model requires an app update."
                else "$skipped newer models require an app update.", style = MaterialTheme.typography.bodyMedium)
        }
        val source = if (catalog.source == CatalogSource.BUNDLED) "Built-in" else "Updated"
        Text("$source model list (v${catalog.catalogVersion})", modifier = Modifier.padding(bottom = 20.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
@Preview
fun ModelsScreen(
    settingsViewModel: SettingsViewModel = viewModel(),
    navController: NavHostController = rememberNavController()
) {
    val whisperSelected = useModelSelection()?.runtimeId == WHISPER_MODEL_ID

    NeedsMigration()

    val wasMigrated = useDataStore(setting = MODELS_MIGRATED)
    val dismissMigrationTip = useDataStore(setting = DISMISS_MIGRATION_TIP)

    ScrollableList {
        ScreenTitle(stringResource(R.string.model), showBack = true, navController = navController)
        SelectedModelCard(navController)

        if (whisperSelected) {
            ConditionalModelUpdate()

            if(wasMigrated.value && !dismissMigrationTip.value) {
                Tip(stringResource(R.string.new_model_features_tip), onDismiss = { dismissMigrationTip.setValue(true) })
            }

        }

        ManagedRecognitionModelCatalog()
        ModelCatalogSection()
    }
}

@Composable
fun PersonalDictionaryScreen(navController: NavHostController = rememberNavController()) {
    ScrollableList {
        ScreenTitle(stringResource(R.string.personal_dictionary), showBack = true, navController = navController)
        PersonalDictionaryEditor(disabled = false, showTitle = false)
    }
}
