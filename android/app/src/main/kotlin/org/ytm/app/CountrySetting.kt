package org.ytm.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.readableMessage
import uniffi.ytm_ffi.Country

/**
 * The country home, charts and new releases are picked for, so you can follow what's
 * trending elsewhere. "Phone's region" goes back to the device's own.
 */
@Composable
internal fun CountrySetting(music: MusicRepository, saved: String?) {
    var countries by remember { mutableStateOf<List<Country>>(emptyList()) }
    var picking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        try { countries = music.client().countries() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.readableMessage() }
    }
    val name = saved?.let { code -> countries.firstOrNull { it.code == code }?.name ?: code }
    SettingAction("Country for trending", error ?: (name ?: "Phone's region") + " · Home, charts and new releases") {
        if (countries.isNotEmpty()) picking = true
    }
    if (!picking) return
    var filter by remember { mutableStateOf("") }
    fun pick(code: String?) {
        picking = false
        scope.launch {
            try { music.settings.country(code) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.readableMessage() }
        }
    }
    AlertDialog(
        onDismissRequest = { picking = false },
        title = { Text("Country for trending") },
        text = {
            androidx.compose.foundation.layout.Column {
                OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("Search countries") })
                val shown = countries.filter { filter.isBlank() || it.name.contains(filter.trim(), ignoreCase = true) ||
                    it.code.equals(filter.trim(), ignoreCase = true) }
                LazyColumn(Modifier.heightIn(max = 380.dp).padding(top = 8.dp)) {
                    if (filter.isBlank()) item { CountryRow("Phone's region", saved == null) { pick(null) } }
                    items(shown, key = { it.code }) { country ->
                        CountryRow(country.name, country.code == saved) { pick(country.code) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } },
    )
}

@Composable
private fun CountryRow(name: String, selected: Boolean, pick: () -> Unit) {
    val glass = LocalGlass.current
    Row(Modifier.fillMaxWidth().clickable(onClick = pick).padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = glass.ink)
        if (selected) Icon(Icons.Filled.Check, "Selected", Modifier.size(20.dp), tint = glass.glow)
    }
}
