package org.ytm.app

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.ytm.app.core.Dimens
import uniffi.ytm_ffi.aiSearchText

@Composable
internal fun AiSearchEntry(compact: Boolean = false, open: () -> Unit) {
    if (compact) {
        IconButton(onClick = open) { Icon(Icons.Filled.TravelExplore, aiSearchText("title")) }
    } else {
        TextButton(onClick = open, modifier = Modifier.padding(horizontal = Dimens.gutter)) {
            Icon(Icons.Filled.TravelExplore, null, Modifier.padding(end = 8.dp))
            Text(aiSearchText("title"))
        }
    }
}
