package org.ytm.app.search

import android.content.Context

/** Forgets every recent search kept on this phone (Settings › Clear search history). */
suspend fun clearSearchHistory(context: Context) {
    SearchHistory(context).clear()
}
