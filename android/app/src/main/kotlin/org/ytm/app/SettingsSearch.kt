package org.ytm.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import org.ytm.app.core.Dimens
import org.ytm.app.core.Shapes

@Composable
internal fun SettingsSearchField(query: String, onQueryChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 8.dp),
        placeholder = { Text("Search settings") },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { onQueryChange("") }) {
                Icon(Icons.Filled.Close, contentDescription = "Clear settings search")
            }
        },
        singleLine = true,
        shape = Shapes.card,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
}

internal class SettingsRows {
    data class Row(val title: String, val detail: String?, val content: @Composable () -> Unit)

    val rows = mutableListOf<Row>()

    fun setting(title: String, detail: String? = null, content: @Composable () -> Unit) {
        rows += Row(title, detail, content)
    }

    fun toggle(title: String, checked: Boolean, subtitle: String? = null, keywords: String? = null, onChange: (Boolean) -> Unit) {
        setting(title, listOfNotNull(subtitle, keywords).joinToString(" ")) {
            SettingSwitch(title, checked, subtitle = subtitle, change = onChange)
        }
    }

    fun action(title: String, subtitle: String? = null, action: () -> Unit) {
        setting(title, subtitle) { SettingAction(title, subtitle, action) }
    }
}

internal class SettingsSection(
    val page: SettingsPage,
    val title: String,
    val rows: List<SettingsRows.Row>,
    val grouped: Boolean = true,
) {
    constructor(page: SettingsPage, title: String, keywords: String, content: @Composable () -> Unit) :
        this(page, title, listOf(SettingsRows.Row(title, keywords, content)), grouped = false)

    fun matching(query: List<String>): SettingsSection? {
        val matches = rows.filter { row ->
            val text = normalizeSettingSearch("${page.label} $title ${row.title} ${row.detail.orEmpty()}")
            query.all { text.contains(it, ignoreCase = true) }
        }
        return if (matches.isEmpty()) null else SettingsSection(page, title, matches, grouped)
    }
}

internal fun MutableList<SettingsSection>.section(page: SettingsPage, title: String, content: SettingsRows.() -> Unit) {
    add(SettingsSection(page, title, SettingsRows().apply(content).rows))
}

private val settingPunctuation = Regex("[\\p{Pd}’']")
private val settingSpaces = Regex("\\s+")

private fun normalizeSettingSearch(text: String): String = text.replace(settingPunctuation, "")

internal fun settingSearchTerms(query: String): List<String> =
    normalizeSettingSearch(query).trim().split(settingSpaces).filter(String::isNotEmpty)
