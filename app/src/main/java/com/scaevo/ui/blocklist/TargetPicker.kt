package com.scaevo.ui.blocklist

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.scaevo.ui.components.InstalledIcon
import com.scaevo.ui.components.CategoryIcon
import com.scaevo.ui.theme.LocalAppearance
import com.scaevo.ui.theme.seriesColor

internal const val EditorNameWeight = 1.35f

@Composable
internal fun TargetPicker(
    categories: Map<String, String>, apps: Map<String, String>, selected: Set<String>,
    single: Boolean, icons: Map<String, String>, filterSelection: Boolean = false,
    hint: String? = null, onChange: (Set<String>) -> Unit
) {
    var search by rememberSaveable { mutableStateOf("") }
    var onlySelected by rememberSaveable(filterSelection) { mutableStateOf(filterSelection) }
    val visible = selected.takeIf { onlySelected }
    val matches: (Map.Entry<String, String>) -> Boolean = {
        (visible == null || it.key in visible) &&
            (it.key.contains(search.trim(), true) || it.value.contains(search.trim(), true))
    }
    val groups = remember(categories, search, visible) { categories.entries.filter(matches).sortedBy { it.value.lowercase() } }
    val applications = remember(apps, search, visible) { apps.entries.filter(matches) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TargetSearch(search, { search = it }, Modifier.weight(EditorNameWeight))
            if (filterSelection) Row(Modifier.weight(1f).heightIn(min = 48.dp)
                .toggleable(onlySelected, role = Role.Checkbox) { onlySelected = it },
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(onlySelected, null)
                Text("Selected only", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (groups.isEmpty() && applications.isEmpty()) {
            Text(if (onlySelected && selected.isEmpty()) "Nothing selected yet" else "No matching targets")
            if (onlySelected) TextButton(onClick = { onlySelected = false }) {
                Text(if (search.isBlank()) "Show all" else "Search all targets")
            }
            return@Column
        }
        LazyVerticalGrid(GridCells.Fixed(5), Modifier.heightIn(max = 340.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (groups.isNotEmpty()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                Text("Categories", style = MaterialTheme.typography.titleSmall)
            }
            items(groups, key = { it.key }) { entry ->
                TargetCell(entry.key, entry.value, entry.key in selected, icons[entry.key] ?: "Folder") {
                    onChange(if (single) setOf(entry.key) else selected.toggle(entry.key))
                }
            }
            if (applications.isNotEmpty()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                Text("Apps", style = MaterialTheme.typography.titleSmall)
            }
            items(applications, key = { it.key }) { entry ->
                TargetCell(entry.key, entry.value, entry.key in selected, null) {
                    onChange(if (single) setOf(entry.key) else selected.toggle(entry.key))
                }
            }
        }
    }
}

@Composable
private fun TargetSearch(value: String, onChange: (String) -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = value, onValueChange = onChange, singleLine = true,
        modifier = modifier.heightIn(min = 48.dp).onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = "Search targets" },
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() })
    ) { input ->
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.fillMaxWidth().heightIn(min = 40.dp)
                .border(if (focused) 2.dp else 1.dp, if (focused) colors.primary else colors.outline,
                    RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text("Search targets", Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                input()
            }
        }
    }
}

private fun Set<String>.toggle(id: String): Set<String> = if (id in this) this - id else this + id

@Composable
private fun TargetCell(id: String, label: String, selected: Boolean, symbol: String?, click: () -> Unit) {
    val paint = remember { Paint().apply {
        colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    } }
    val showLabel = symbol != null || LocalAppearance.current.showAppNames
    val cellHeight = if (showLabel) 48.dp + 16.dp * LocalDensity.current.fontScale.coerceAtLeast(1f) else 48.dp
    Column(Modifier.fillMaxWidth().height(cellHeight)
        .clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.primary.copy(alpha = if (selected) .15f else 0f))
        .border(if (selected) 2.dp else 0.dp, if (selected) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(12.dp))
        .semantics { contentDescription = label }
        .toggleable(selected, role = Role.Checkbox) { click() }.padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box((if (selected) Modifier else Modifier.drawWithContent {
                drawIntoCanvas { canvas ->
                    canvas.saveLayer(androidx.compose.ui.geometry.Rect(androidx.compose.ui.geometry.Offset.Zero, size), paint)
                    drawContent()
                    canvas.restore()
                }
            }).clearAndSetSemantics {}) {
            if (symbol != null) CategoryIcon(symbol, Modifier.size(28.dp), seriesColor(id))
            else InstalledIcon(id, 32.dp)
        }
        if (showLabel) Text(label, Modifier.padding(top = 4.dp).clearAndSetSemantics {},
            textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
