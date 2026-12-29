package org.futo.voiceinput.benchmark

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.futo.voiceinput.settings.CardHeading
import org.futo.voiceinput.settings.InnerBox

@Composable
internal fun ComparisonModelFamily(
    title: String, models: List<BenchmarkModel>, selected: Set<String>, installed: Set<String>,
    language: String, enabled: Boolean, onToggle: (String, Boolean) -> Unit
) {
    val selectedCount = models.count { it.id in selected }
    Column {
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CardHeading(title)
            Text("$selectedCount selected · ${models.count { it.id in installed }} installed · ${models.size} ${if (models.size == 1) "model" else "models"}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        models.forEach { candidate ->
            val checked = candidate.id in selected
            val supported = candidate.supportsLanguage(language)
            InnerBox(color = if (checked) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(
                        value = checked, enabled = enabled && supported, role = Role.Checkbox,
                        onValueChange = { onToggle(candidate.id, it) }
                    ).padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Checkbox(checked, onCheckedChange = null, enabled = enabled && supported)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(candidate.name, style = MaterialTheme.typography.bodyLarge)
                        Text(if (supported) {
                            if (candidate.id in installed) "Installed · %.1f MB".format(candidate.storageBytes / 1_000_000.0)
                            else "Download %.1f MB".format(candidate.transferBytes / 1_000_000.0)
                        }
                            else "Unavailable for this recording language", style = MaterialTheme.typography.bodySmall)
                        Text(candidate.languages, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
