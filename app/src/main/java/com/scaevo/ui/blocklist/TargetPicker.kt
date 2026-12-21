package com.scaevo.ui.blocklist

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.scaevo.ui.components.InstalledIcon

@Composable
internal fun TargetPicker(
    categories: Map<String, String>, apps: Map<String, String>, selected: Set<String>,
    single: Boolean, onChange: (Set<String>) -> Unit
) {
    var search by rememberSaveable { mutableStateOf("") }
    val matches: (Map.Entry<String, String>) -> Boolean = {
        it.key.contains(search, true) || it.value.contains(search, true)
    }
    val groups = remember(categories, search) { categories.entries.filter(matches).sortedBy { it.value.lowercase() } }
    val applications = remember(apps, search) { apps.entries.filter(matches) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text("Search targets") })
        LazyVerticalGrid(GridCells.Adaptive(84.dp), Modifier.heightIn(max = 340.dp),
            contentPadding = PaddingValues(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (groups.isNotEmpty()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                Text("Categories", style = MaterialTheme.typography.titleSmall)
            }
            items(groups, key = { it.key }) { entry ->
                TargetCell(entry.key, entry.value, entry.key in selected, true) {
                    onChange(if (single) setOf(entry.key) else selected.toggle(entry.key))
                }
            }
            if (applications.isNotEmpty()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                Text("Apps", style = MaterialTheme.typography.titleSmall)
            }
            items(applications, key = { it.key }) { entry ->
                TargetCell(entry.key, entry.value, entry.key in selected, false) {
                    onChange(if (single) setOf(entry.key) else selected.toggle(entry.key))
                }
            }
            if (groups.isEmpty() && applications.isEmpty()) item { Text("No matches") }
        }
    }
}

private fun Set<String>.toggle(id: String): Set<String> = if (id in this) this - id else this + id

@Composable
private fun TargetCell(id: String, label: String, selected: Boolean, category: Boolean, click: () -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(min = 96.dp)
        .padding(2.dp).clip(RoundedCornerShape(14.dp))
        .background(MaterialTheme.colorScheme.primary.copy(alpha = if (selected) .15f else 0f))
        .toggleable(selected, role = Role.Checkbox) { click() }.padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (category) Text("▣", style = MaterialTheme.typography.headlineMedium) else InstalledIcon(id)
        Text(label, Modifier.padding(vertical = 6.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
        Checkbox(selected, onCheckedChange = null)
    }
}
