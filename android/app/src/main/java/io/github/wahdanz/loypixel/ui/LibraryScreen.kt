package io.github.wahdanz.loypixel.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.wahdanz.loypixel.LoyPixelApp
import io.github.wahdanz.loypixel.data.LocalLibrary
import io.github.wahdanz.loypixel.display.DisplayController

@Composable
fun LibraryScreen() {
    val app = LoyPixelApp.instance
    val s by DisplayController.state.collectAsStateWithLifecycle()
    val favorites by DisplayController.prefs.favorites.collectAsStateWithLifecycle()
    val mine by app.library.items.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf("all") }
    var toDelete by remember { mutableStateOf<LocalLibrary.Item?>(null) }
    val filters = listOf("all" to "All", "fav" to "Favorites") + app.catalog.categories + ("mine" to "Mine")
    val gifs = app.catalog.gifs.filter {
        when (filter) {
            "all" -> true
            "fav" -> it.file in favorites
            "mine" -> false
            else -> it.category == filter
        }
    }
    val showMine = filter == "mine" || filter == "all" || filter == "fav"
    val myItems = mine.filter { filter != "fav" || "mine:${it.id}" in favorites }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Library", style = MaterialTheme.typography.headlineSmall)
                s.transfer?.let { TransferBar(it, DisplayController::cancelTransfer) }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(filters) { (id, label) -> FilterChip(selected = filter == id, onClick = { filter = id }, label = { Text(label) }) }
                }
                if (!s.connected) Hint("Not connected: tap an item after connecting (or start the simulator on Home).")
            }
        }
        if (showMine && myItems.isNotEmpty()) {
            if (filter != "mine") item(span = { GridItemSpan(maxLineSpan) }) { Text("Mine", style = MaterialTheme.typography.titleSmall) }
            items(myItems, key = { "mine:" + it.id }) { item ->
                Tile(
                    label = item.label, thumbKey = "mine:${item.id}:${item.file.lastModified()}", load = { item.file.readBytes() },
                    favorite = "mine:${item.id}" in favorites, onFavorite = { DisplayController.prefs.toggleFavorite("mine:${item.id}") },
                    onClick = { Send.saved(item) }, onDelete = { toDelete = item },
                )
            }
            if (filter != "mine") item(span = { GridItemSpan(maxLineSpan) }) { Text("Built in", style = MaterialTheme.typography.titleSmall) }
        }
        if (filter == "mine" && myItems.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { Hint("Drawings, text and photos you save in Studio appear here. They stay on this phone.") }
        }
        if (filter == "fav" && gifs.isEmpty() && myItems.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { Hint("Tap the star on any item to keep it here.") }
        }
        items(gifs, key = { it.file }) { g ->
            Tile(
                label = g.label, thumbKey = "gif:${g.file}", load = { app.catalog.bytes(g.file) },
                favorite = g.file in favorites, onFavorite = { DisplayController.prefs.toggleFavorite(g.file) },
                onClick = { Send.builtIn(g) },
            )
        }
    }
    toDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete \"${item.label}\"?") },
            text = { Text("It is removed from this phone. Anything already on the display stays there.") },
            confirmButton = { TextButton(onClick = { app.library.delete(item.id); toDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Keep") } },
        )
    }
}

@Composable
private fun Tile(
    label: String, thumbKey: String, load: () -> ByteArray, favorite: Boolean, onFavorite: () -> Unit, onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    Column(Modifier.clickable(onClick = onClick)) {
        Box {
            GifThumb(thumbKey, load, Modifier.fillMaxWidth())
            Row(Modifier.align(Alignment.TopEnd)) {
                if (onDelete != null) IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.onSurface)
                }
                IconButton(onClick = onFavorite, modifier = Modifier.size(32.dp)) {
                    Icon(
                        if (favorite) Icons.Filled.Star else Icons.Outlined.Star,
                        contentDescription = if (favorite) "Remove from favorites" else "Add to favorites",
                        tint = if (favorite) Pink else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.7f),
                    )
                }
            }
        }
        Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}
