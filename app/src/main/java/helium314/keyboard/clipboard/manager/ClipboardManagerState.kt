// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.manager

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ClipboardManagerTab { HISTORY, SNIPPETS, CATEGORIES, FAVORITES, ARCHIVE, TRASH }

class ClipboardManagerState {
    var tab by mutableStateOf(ClipboardManagerTab.HISTORY)
    var query by mutableStateOf("")
    var sort by mutableStateOf(ClipboardSort.UPDATED_DESC)
    var page by mutableStateOf(ClipboardPage(emptyList(), 0, false))
    var categories by mutableStateOf<List<ClipboardFolder>>(emptyList())
    var stats by mutableStateOf(ClipboardStats(0, 0, 0, 0, 0, 0))
    var selected by mutableStateOf<Set<String>>(emptySet())
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)

    fun query(offset: Int = 0) = when (tab) {
        ClipboardManagerTab.HISTORY -> ClipboardQuery(query, ClipboardItemKind.CLIP, sort = sort, offset = offset)
        ClipboardManagerTab.SNIPPETS -> ClipboardQuery(query, ClipboardItemKind.SNIPPET, sort = sort, offset = offset)
        ClipboardManagerTab.FAVORITES -> ClipboardQuery(query, favoriteOnly = true, sort = sort, offset = offset)
        ClipboardManagerTab.ARCHIVE -> ClipboardQuery(query, state = ClipboardItemState.ARCHIVED, sort = sort, offset = offset)
        ClipboardManagerTab.TRASH -> ClipboardQuery(query, state = ClipboardItemState.TRASHED, sort = sort, offset = offset)
        ClipboardManagerTab.CATEGORIES -> ClipboardQuery(query, limit = 1)
    }
}
